package com.datecloak.engine

import com.datecloak.engine.format.EngineApplyResult
import com.datecloak.engine.format.EngineVerifyResult
import com.datecloak.engine.fs.FileTimeEngine
import com.datecloak.engine.fs.MediaStoreRefresher
import com.datecloak.engine.fs.OldValueScanner
import com.datecloak.engine.fs.PathGuard
import com.datecloak.engine.fs.StagedFile
import com.datecloak.engine.fs.StagedHook
import com.datecloak.engine.fs.StagedOptions
import com.datecloak.engine.fs.StagedRecovery
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.FileKind
import com.datecloak.engine.model.FilePlan
import com.datecloak.engine.model.PlanWarning
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyCheck
import com.datecloak.engine.model.VerifyReport
import com.datecloak.engine.util.Magic
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class EngineFileResult(
    val success: Boolean,
    val path: String,
    val engineId: String,
    val fieldsChanged: Int,
    val verify: VerifyReport,
    val warnings: List<PlanWarning>,
    val message: String? = null,
    val backupPath: String? = null,
)

/**
 * End-to-end file application: plan -> route -> (staged atomic rewrite or
 * filesystem-only in-place) -> engine verification -> old-value gate ->
 * optional MediaStore refresh. This is the single entry point used by the
 * device UserService and by host integration tests.
 */
class EngineRunner(
    private val timestampEngine: TimestampEngine = TimestampEngine(),
    private val pathGuard: PathGuard = PathGuard(),
    private val fileTimes: FileTimeEngine = FileTimeEngine(),
    private val mediaStore: MediaStoreRefresher = MediaStoreRefresher,
) {
    fun applyFile(
        path: String,
        target: TargetMoment,
        options: ApplyOptions = ApplyOptions(),
        hooks: List<StagedHook> = emptyList(),
    ): EngineFileResult {
        val plan = timestampEngine.plan(path, target, options)
        if (!plan.supported) {
            return EngineFileResult(
                false, path, plan.engineId, 0,
                VerifyReport(false, listOf(VerifyCheck("plan.supported", false, "Unsupported path"))),
                plan.warnings, "Unsupported or missing file",
            )
        }
        val blockingWarnings = plan.warnings.filter { it.blocking }
        if (blockingWarnings.isNotEmpty()) {
            return EngineFileResult(
                false, path, plan.engineId, 0,
                VerifyReport(false, listOf(VerifyCheck("plan.blockingWarnings", false, blockingWarnings.joinToString { it.code }))),
                plan.warnings, "Blocked: ${blockingWarnings.joinToString { it.message }}",
            )
        }
        val file = File(path)
        val engine = Engines.of(plan.engineId)
        val fsOnly = plan.archivePolicy || !plan.supported || !options.setEmbedded ||
            plan.engineId in setOf("TxtEngine", "FsOnlyEngine", "ArchiveFsOnlyEngine")
        if (fsOnly) return applyFsOnly(file, plan, engine, target, options)

        if (options.keepInode) {
            return applyKeepInode(file, plan, engine, target, options)
        }
        try {
            file.toPath().parent?.let { StagedRecovery.recoverDirectory(it, pathGuard) }
        } catch (_: Exception) {
        }

        val staged = StagedFile(
            originalPath = file.toPath(),
            targetEpochSeconds = if (options.setFsTimes) target.epochSeconds else null,
            guard = pathGuard,
            options = StagedOptions(keepBackup = options.keepBackup),
            hooks = hooks,
        )
        val workspace = try {
            staged.workspace()
        } catch (e: Exception) {
            return EngineFileResult(
                false, path, plan.engineId, 0,
                VerifyReport(false, listOf(VerifyCheck("stage.preflight", false, e.message))),
                plan.warnings, e.message,
            )
        }
        var applied = EngineApplyResult(0)
        try {
            if (options.setEmbedded) {
                applied = engine.apply(workspace.toFile(), target, options)
            }
        } catch (e: Exception) {
            staged.rollback()
            return EngineFileResult(
                false, path, plan.engineId, 0,
                VerifyReport(false, listOf(VerifyCheck("engine.apply", false, e.message ?: e.javaClass.simpleName))),
                plan.warnings, e.message,
            )
        }
        var latestVerify = EngineVerifyResult(false, emptyList())
        val stagedResult = staged.commit { p ->
            if (!options.setEmbedded) return@commit true
            latestVerify = engine.verify(p.toFile(), target, options)
            latestVerify.ok
        }
        if (!stagedResult.success) {
            return EngineFileResult(
                false, path, plan.engineId, 0,
                VerifyReport(false, latestVerify.checks, plan.warnings + latestVerify.warnings,
                    OldValueScanner().scanOldFile(file, deep = true).size),
                plan.warnings + latestVerify.warnings, stagedResult.error,
            )
        }
        if (!options.setEmbedded) {
            val checks = listOf(VerifyCheck("embedded.skipped", true, "setEmbedded=false"))
            if (options.refreshMediaStore && plan.kind != FileKind.OTHER) mediaStore.refresh(path)
            return EngineFileResult(
                true, path, plan.engineId, 0,
                VerifyReport(true, checks, plan.warnings + applied.warnings),
                plan.warnings + applied.warnings,
                backupPath = stagedResult.backupPath?.toString(),
            )
        }
        val report = buildReport(file, engine, target, options, plan, plan.archivePolicy)
        val allWarnings = (plan.warnings + applied.warnings + latestVerify.warnings + report.warnings).distinctBy { it.code + it.message }
        if (options.refreshMediaStore && report.ok && plan.kind != FileKind.OTHER) {
            mediaStore.refresh(path)
        }
        if (options.setFsTimes) fileTimes.setAtimeMtime(file.toPath(), target.epochSeconds)
        return EngineFileResult(report.ok, path, plan.engineId, applied.fieldsChanged, report, allWarnings)
    }

    private fun applyFsOnly(
        file: File,
        plan: FilePlan,
        engine: com.datecloak.engine.format.FormatEngine,
        target: TargetMoment,
        options: ApplyOptions,
    ): EngineFileResult {
        val before = md5(file)
        try {
            pathGuard.requireAllowed(file.toPath())
            if (options.setFsTimes) fileTimes.setAtimeMtime(file.toPath(), target.epochSeconds)
        } catch (e: Exception) {
            return EngineFileResult(
                false, file.path, plan.engineId, 0,
                VerifyReport(false, listOf(VerifyCheck("fsOnly.times", false, e.message))),
                plan.warnings, e.message,
            )
        }
        val after = md5(file)
        val engineVerify = if (!options.setEmbedded) {
            com.datecloak.engine.format.EngineVerifyResult(
                ok = true,
                checks = listOf(VerifyCheck("embedded.skipped", true, "setEmbedded=false")),
            )
        } else {
            engine.verify(file, target, options)
        }
        val old = try { OldValueScanner().scanOldFile(file, deep = true) } catch (_: Exception) { emptyList() }
        val intentional = !options.setEmbedded || plan.archivePolicy || plan.kind == FileKind.ARCHIVE
        val checks = mutableListOf<VerifyCheck>()
        checks += engineVerify.checks
        checks += VerifyCheck("bytes.unchanged", before == after, "before=$before after=$after")
        checks += VerifyCheck("fsOnly.oldValues", intentional || old.isEmpty(), "remaining=${old.size}")
        val ok = checks.all { it.ok }
        val warnings = (plan.warnings + engineVerify.warnings).distinctBy { it.code + it.message }
        if (options.refreshMediaStore && ok && plan.kind != FileKind.OTHER) mediaStore.refresh(file.path)
        if (options.setFsTimes) fileTimes.setAtimeMtime(file.toPath(), target.epochSeconds)
        return EngineFileResult(
            ok, file.path, plan.engineId, 0,
            VerifyReport(ok, checks, warnings, if (intentional) 0 else old.size),
            warnings,
            if (ok) null else "Verification failed",
        )
    }

    private fun applyKeepInode(
        file: File,
        plan: FilePlan,
        engine: com.datecloak.engine.format.FormatEngine,
        target: TargetMoment,
        options: ApplyOptions,
    ): EngineFileResult {
        val backup = File(file.parentFile, ".${file.name}.datecloak-inplace.bak")
        try {
            pathGuard.requireAllowed(file.toPath())
            Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            val applied = if (options.setEmbedded) engine.apply(file, target, options) else EngineApplyResult(0)
            val verify = if (options.setEmbedded) engine.verify(file, target, options) else EngineVerifyResult(true, listOf(VerifyCheck("fsOnly", true)))
            if (!verify.ok) throw IllegalStateException("Verification failed after in-place edit")
            if (options.setFsTimes) fileTimes.setAtimeMtime(file.toPath(), target.epochSeconds)
            val report = buildReport(file, engine, target, options, plan, false)
            if (!options.keepBackup) backup.delete()
            if (options.refreshMediaStore && report.ok) mediaStore.refresh(file.path)
            if (options.setFsTimes) fileTimes.setAtimeMtime(file.toPath(), target.epochSeconds)
            return EngineFileResult(
                report.ok, file.path, plan.engineId, applied.fieldsChanged, report,
                (plan.warnings + applied.warnings + report.warnings).distinctBy { it.code + it.message },
                if (report.ok) null else "Verification failed",
                if (options.keepBackup) backup.path else null,
            )
        } catch (e: Exception) {
            try {
                if (backup.exists()) {
                    Files.copy(backup.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    if (!options.keepBackup) backup.delete()
                }
            } catch (_: Exception) {
            }
            return EngineFileResult(
                false, file.path, plan.engineId, 0,
                VerifyReport(false, listOf(VerifyCheck("keepInode.apply", false, e.message))),
                plan.warnings, e.message,
            )
        }
    }

    /** Verifies an already-edited file and its old-value gate. */
    fun verifyFile(path: String, target: TargetMoment, options: ApplyOptions = ApplyOptions()): VerifyReport {
        val plan = timestampEngine.plan(path, target, options)
        val engine = Engines.of(plan.engineId)
        val file = File(path)
        val result = engine.verify(file, target, options)
        val old = try { OldValueScanner().scanOldFile(file, deep = true) } catch (_: Exception) { emptyList() }
        val intentional = plan.archivePolicy || plan.kind == FileKind.ARCHIVE || plan.engineId in setOf("TxtEngine", "FsOnlyEngine")
        val checks = result.checks + VerifyCheck("old.values", intentional || old.isEmpty(), "remaining=${old.size}")
        return VerifyReport(
            ok = checks.all { it.ok },
            checks = checks,
            warnings = result.warnings,
            remainingOldValues = if (intentional) 0 else old.size,
        )
    }

    private fun buildReport(
        file: File,
        engine: com.datecloak.engine.format.FormatEngine,
        target: TargetMoment,
        options: ApplyOptions,
        plan: FilePlan,
        intentionalOld: Boolean,
    ): VerifyReport {
        val result = engine.verify(file, target, options)
        val old = try { OldValueScanner().scanOldFile(file, deep = true) } catch (_: Exception) { emptyList() }
        val checks = result.checks + VerifyCheck("old.values", intentionalOld || old.isEmpty(), "remaining=${old.size}")
        val ok = checks.all { it.ok }
        return VerifyReport(
            ok = ok,
            checks = checks,
            warnings = result.warnings,
            remainingOldValues = if (intentionalOld) 0 else old.size,
        )
    }

    private fun md5(file: File): String = try {
        val d = java.security.MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                d.update(buf, 0, n)
            }
        }
        d.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        ""
    }
}

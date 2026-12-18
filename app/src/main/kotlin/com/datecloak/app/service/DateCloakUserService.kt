package com.datecloak.app.service

import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.RemoteException
import com.datecloak.engine.EngineRunner
import com.datecloak.engine.TimestampEngine
import com.datecloak.engine.model.ApplyOutcome
import com.datecloak.engine.model.BridgeDone
import com.datecloak.engine.model.BridgeRequest
import com.datecloak.engine.model.BridgeServiceInfo
import com.datecloak.engine.model.EventJson
import com.datecloak.engine.model.JobEvent
import com.datecloak.engine.model.MediaIndexRequest
import com.datecloak.engine.model.MediaIndexResponse
import com.datecloak.engine.model.TargetMoment
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shizuku UserService running as UID 2000 (shell). It performs every file
 * read/write; the app process only sends small JSON path lists over Binder.
 * Methods never throw across Binder: failures are delivered as events.
 */
class DateCloakUserService : IDateCloakService.Stub() {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "datecloak-user-service").apply { isDaemon = true }
    }
    private val browser = FileBrowser()
    private val mediaStore = MediaStoreLoader()
    private val jobs = ConcurrentHashMap<String, AtomicBoolean>()
    @Volatile private var shuttingDown = false

    override fun getInfo(): String {
        val perm = try {
            // Binding succeeded, which means the app already holds Shizuku permission;
            // this call is informational only and must not depend on a client binder.
            true
        } catch (_: Exception) {
            false
        }
        return EventJson.encode(
            BridgeServiceInfo(
                uid = Process.myUid(),
                pid = Process.myPid(),
                api = Build.VERSION.SDK_INT,
                perm = perm,
            ),
        )
    }

    override fun listDir(requestJson: String): String = try {
        try {
            val req = EventJson.decode<com.datecloak.engine.model.BridgeListRequest>(requestJson)
            val dir = java.io.File(req.path)
            if (browser.isAllowed(req.path) && dir.isDirectory && !java.nio.file.Files.isSymbolicLink(dir.toPath())) {
                com.datecloak.engine.fs.StagedRecovery.recoverDirectory(dir.toPath(), com.datecloak.engine.fs.PathGuard())
            }
        } catch (_: Exception) {
        }
        browser.listDir(requestJson)
    } catch (e: Exception) {
        EventJson.encode(com.datecloak.engine.model.BridgeListResponse("", error = e.message ?: "List failed"))
    }

    override fun mediaIndex(requestJson: String): String = try {
        val request = EventJson.decode<MediaIndexRequest>(requestJson)
        EventJson.encode(mediaStore.index(request))
    } catch (e: Exception) {
        EventJson.encode(MediaIndexResponse(error = e.message ?: "Could not read the media library"))
    }

    override fun thumbnail(path: String, maxSize: Int): ByteArray? = try {
        if (!browser.isAllowed(path)) null else MediaStoreLoader.renderThumbnail(path, maxSize)
    } catch (_: Throwable) {
        null
    }

    override fun startScan(requestJson: String, cb: IDateCloakCallback?) {
        val request = try {
            EventJson.decode<BridgeRequest>(requestJson)
        } catch (e: Exception) {
            send(cb, JobEvent(type = "error", jobId = "", message = "Invalid scan request"))
            return
        }
        val cancel = AtomicBoolean(false)
        jobs[request.jobId] = cancel
        executor.submit {
            try {
                val items = expandWithTargets(request, cb)
                // Recover any interrupted staged transaction in these directories
                // before planning (a previous job may have been killed mid-swap).
                try {
                    items.mapNotNull { java.io.File(it.first).parentFile }.distinct().forEach { dir ->
                        com.datecloak.engine.fs.StagedRecovery.recoverDirectory(dir.toPath(), com.datecloak.engine.fs.PathGuard())
                    }
                } catch (_: Exception) {
                }
                val timestampEngine = TimestampEngine()
                var scanned = 0
                val total = items.size
                for ((index, item) in items.withIndex()) {
                    val path = item.first
                    val target = item.second
                    if (shuttingDown || cancel.get()) {
                        send(cb, JobEvent(type = "done", jobId = request.jobId,
                            message = EventJson.encode(BridgeDone(request.jobId, scanned = scanned, cancelled = true))))
                        return@submit
                    }
                    val plan = try {
                        timestampEngine.plan(path, target, request.options)
                    } catch (e: Exception) {
                        send(cb, JobEvent(type = "error", jobId = request.jobId, index = index, message = e.message))
                        continue
                    }
                    scanned++
                    send(cb, JobEvent(type = "plan", jobId = request.jobId, index = index, plan = plan))
                    send(cb, JobEvent(type = "progress", jobId = request.jobId, index = index,
                        message = "${index + 1}/$total"))
                }
                send(cb, JobEvent(type = "done", jobId = request.jobId,
                    message = EventJson.encode(BridgeDone(request.jobId, scanned = scanned,
                        cancelled = cancel.get()))))
            } catch (e: Throwable) {
                send(cb, JobEvent(type = "error", jobId = request.jobId, message = e.message ?: "Scan failed"))
                send(cb, JobEvent(type = "done", jobId = request.jobId,
                    message = EventJson.encode(BridgeDone(request.jobId, message = e.message))))
            } finally {
                jobs.remove(request.jobId, cancel)
            }
        }
    }

    override fun startApply(requestJson: String, cb: IDateCloakCallback?) {
        val request = try {
            EventJson.decode<BridgeRequest>(requestJson)
        } catch (e: Exception) {
            send(cb, JobEvent(type = "error", jobId = "", message = "Invalid apply request"))
            return
        }
        val cancel = AtomicBoolean(false)
        jobs[request.jobId] = cancel
        executor.submit {
            try {
                val items = expandWithTargets(request, cb)
                val runner = EngineRunner()
                val total = items.size
                var succeeded = 0
                var failed = 0
                for ((index, item) in items.withIndex()) {
                    val path = item.first
                    val target = item.second
                    if (shuttingDown || cancel.get()) {
                        send(cb, JobEvent(type = "done", jobId = request.jobId,
                            message = EventJson.encode(BridgeDone(request.jobId, succeeded = succeeded,
                                failed = failed, cancelled = true))))
                        return@submit
                    }
                    send(cb, JobEvent(type = "progress", jobId = request.jobId, index = index,
                        message = "${index + 1}/$total"))
                    val result = try {
                        runner.applyFile(path, target, request.options)
                    } catch (e: Throwable) {
                        send(cb, JobEvent(type = "result", jobId = request.jobId, index = index,
                            outcome = ApplyOutcome.Failed(e.message ?: e.javaClass.simpleName), message = e.message))
                        failed++
                        continue
                    }
                    if (result.success) succeeded++ else failed++
                    send(cb, JobEvent(
                        type = "result",
                        jobId = request.jobId,
                        index = index,
                        outcome = if (result.success) ApplyOutcome.Success(result.fieldsChanged)
                        else ApplyOutcome.Failed(result.message ?: "Verification failed"),
                        verify = result.verify,
                        message = result.message,
                    ))
                }
                send(cb, JobEvent(type = "done", jobId = request.jobId,
                    message = EventJson.encode(BridgeDone(request.jobId, succeeded = succeeded,
                        failed = failed, cancelled = cancel.get()))))
            } catch (e: Throwable) {
                send(cb, JobEvent(type = "error", jobId = request.jobId, message = e.message ?: "Apply failed"))
                send(cb, JobEvent(type = "done", jobId = request.jobId,
                    message = EventJson.encode(BridgeDone(request.jobId, message = e.message))))
            } finally {
                mediaStore.invalidate()
                jobs.remove(request.jobId, cancel)
            }
        }
    }

    override fun cancel(jobId: String) {
        jobs[jobId]?.set(true)
    }

    override fun shutdown() {
        shuttingDown = true
        jobs.values.forEach { it.set(true) }
        executor.shutdown()
    }

    override fun destroy() {
        // Shizuku's reserved transaction id (16777114): called when the
        // UserService version/APK changes or Shizuku cleans up. Stop accepting
        // work, let any in-flight staged transaction finish or time out, exit.
        shuttingDown = true
        jobs.values.forEach { it.set(true) }
        executor.shutdown()
        try {
            if (!executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                executor.shutdownNow()
            }
        } catch (_: InterruptedException) {
            executor.shutdownNow()
        }
        Process.killProcess(Process.myPid())
    }

    private fun expandWithTargets(request: BridgeRequest, cb: IDateCloakCallback?): List<Pair<String, TargetMoment>> {
        val out = LinkedHashMap<String, TargetMoment>()
        for ((index, path) in request.paths.withIndex()) {
            val target = request.targets.getOrNull(index) ?: request.target
            val expanded = browser.expandFiles(listOf(path), request.recursive)
            if (expanded.isEmpty()) {
                send(cb, JobEvent(type = "error", jobId = request.jobId, message = "Path not allowed or missing: $path"))
            } else {
                for (filePath in expanded) out.putIfAbsent(filePath, target)
            }
        }
        return out.map { it.key to it.value }
    }

    private fun send(cb: IDateCloakCallback?, event: JobEvent) {
        if (cb == null) return
        try {
            cb.onEvent(EventJson.encode(event))
        } catch (_: RemoteException) {
        } catch (_: Exception) {
        }
    }
}

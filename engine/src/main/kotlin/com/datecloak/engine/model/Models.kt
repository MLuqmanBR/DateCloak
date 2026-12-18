package com.datecloak.engine.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ScanNode(
    val path: String,
    val name: String,
    val size: Long = 0,
    val isDir: Boolean,
    val isSymlink: Boolean = false,
    val readable: Boolean = true,
    val kind: FileKind? = null,
    val children: List<ScanNode> = emptyList(),
)

@Serializable
data class FieldPlan(
    val key: String,
    val label: String,
    val oldValue: String? = null,
    val newValue: String,
    val required: Boolean = true,
)

@Serializable
data class PlanWarning(
    val code: String,
    val message: String,
    val blocking: Boolean = false,
)

@Serializable
data class FilePlan(
    val path: String,
    val size: Long,
    val md5Prefix: String? = null,
    val kind: FileKind,
    val engineId: String,
    val supported: Boolean,
    val archivePolicy: Boolean,
    val fields: List<FieldPlan> = emptyList(),
    val warnings: List<PlanWarning> = emptyList(),
    val target: TargetMoment? = null,
)

@Serializable
data class ApplyOptions(
    val setFsTimes: Boolean = true,
    val setEmbedded: Boolean = true,
    val refreshMediaStore: Boolean = true,
    val keepInode: Boolean = false,
    val allowC2paEdit: Boolean = false,
    val keepBackup: Boolean = false,
)

@Serializable
sealed interface ApplyOutcome {
    @Serializable
    @SerialName("success")
    data class Success(val fieldsChanged: Int) : ApplyOutcome

    @Serializable
    @SerialName("failed")
    data class Failed(val reason: String) : ApplyOutcome
}

@Serializable
data class VerifyCheck(
    val name: String,
    val ok: Boolean,
    val detail: String? = null,
)

@Serializable
data class VerifyReport(
    val ok: Boolean,
    val checks: List<VerifyCheck> = emptyList(),
    val warnings: List<PlanWarning> = emptyList(),
    val remainingOldValues: Int = 0,
)

@Serializable
enum class JobState {
    DRAFT,
    PREVIEWED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
    ROLLED_BACK,
}

@Serializable
enum class FileStatus {
    PENDING,
    READY,
    SKIPPED,
    SUCCEEDED,
    WARNING,
    FAILED,
    ROLLED_BACK,
}

@Serializable
data class FileJob(
    val path: String,
    val name: String,
    val kind: FileKind,
    val engineId: String,
    val status: FileStatus = FileStatus.PENDING,
    val fields: List<FieldPlan> = emptyList(),
    val warnings: List<PlanWarning> = emptyList(),
    val message: String? = null,
)

@Serializable
data class Job(
    val id: String,
    val target: TargetMoment,
    val options: ApplyOptions = ApplyOptions(),
    val state: JobState = JobState.DRAFT,
    val files: List<FileJob> = emptyList(),
    val createdAtEpochMillis: Long = 0L,
)

@Serializable
data class JobEvent(
    val type: String,
    val jobId: String,
    val index: Int? = null,
    val plan: FilePlan? = null,
    val outcome: ApplyOutcome? = null,
    val verify: VerifyReport? = null,
    val message: String? = null,
)

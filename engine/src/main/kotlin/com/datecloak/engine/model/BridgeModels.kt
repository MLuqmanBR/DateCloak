package com.datecloak.engine.model

import kotlinx.serialization.Serializable

@Serializable
data class BridgeServiceInfo(
    val uid: Int,
    val pid: Int,
    val api: Int,
    val perm: Boolean,
)

@Serializable
data class BridgeListRequest(val path: String)

@Serializable
data class BridgeDirEntry(
    val name: String,
    val isDir: Boolean,
    val size: Long = 0,
    val isSymlink: Boolean = false,
    val hidden: Boolean = false,
    val kind: FileKind? = null,
)

@Serializable
data class BridgeListResponse(
    val path: String,
    val entries: List<BridgeDirEntry> = emptyList(),
    val error: String? = null,
)

@Serializable
data class BridgeRequest(
    val jobId: String,
    val paths: List<String>,
    val target: TargetMoment,
    val targets: List<TargetMoment> = emptyList(),
    val options: ApplyOptions = ApplyOptions(),
    val recursive: Boolean = false,
)

@Serializable
data class BridgeDone(
    val jobId: String,
    val scanned: Int = 0,
    val succeeded: Int = 0,
    val failed: Int = 0,
    val cancelled: Boolean = false,
    val message: String? = null,
)

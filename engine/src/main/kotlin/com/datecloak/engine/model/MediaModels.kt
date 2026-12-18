package com.datecloak.engine.model

import kotlinx.serialization.Serializable

/** One row from the device media library (MediaStore). */
@Serializable
data class MediaEntry(
    val path: String,
    val name: String,
    val mediaType: String,
    val size: Long = 0L,
    val modifiedEpochSeconds: Long = 0L,
    val takenEpochMillis: Long = 0L,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val bucket: String = "",
    val relativePath: String = "",
    val mime: String = "",
) {
    val dateMillis: Long get() = if (takenEpochMillis > 0L) takenEpochMillis else modifiedEpochSeconds * 1000L
}

@Serializable
data class MediaBucket(
    val key: String,
    val name: String,
    val path: String,
    val count: Int,
)

@Serializable
data class MediaIndexRequest(
    val types: List<String> = listOf("image", "video", "audio"),
    val sort: String = "newest",
    val offset: Int = 0,
    val limit: Int = 120,
    val albumKey: String? = null,
)

@Serializable
data class MediaIndexResponse(
    val items: List<MediaEntry> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val hasMore: Boolean = false,
    val albums: List<MediaBucket> = emptyList(),
    val error: String? = null,
)

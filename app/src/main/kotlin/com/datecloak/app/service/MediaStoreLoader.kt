package com.datecloak.app.service

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.datecloak.engine.model.MediaBucket
import com.datecloak.engine.model.MediaEntry
import com.datecloak.engine.model.MediaIndexRequest
import com.datecloak.engine.model.MediaIndexResponse
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Reads the device media library through the shell `content` CLI (the
 * UserService itself runs as UID 2000, which holds media read access) and
 * renders thumbnails with the framework decoders. Results are cached per
 * media type for the lifetime of the UserService; applying a job invalidates
 * the cache.
 */
class MediaStoreLoader {
    private val cache = ConcurrentHashMap<String, List<MediaEntry>>()
    private val locks = ConcurrentHashMap<String, Any>()

    fun invalidate() {
        cache.clear()
    }

    fun index(request: MediaIndexRequest): MediaIndexResponse {
        val types = request.types.filter { it in ALL_TYPES }.ifEmpty { ALL_TYPES }
        val all = ArrayList<MediaEntry>()
        for (type in types) {
            val rows = cache[type] ?: loadType(type).also { loaded ->
                cache[type] = loaded
            }
            all.addAll(rows)
        }
        val albums = all.groupBy { it.relativePath to it.bucket }
            .map { (key, items) ->
                MediaBucket(
                    key = bucketKey(key.first, key.second),
                    name = key.second.ifBlank { key.first.trimEnd('/').substringAfterLast('/').ifBlank { "Other" } },
                    path = key.first,
                    count = items.size,
                )
            }
            .sortedWith(compareBy<MediaBucket> { it.name.lowercase() }.thenBy { it.path })
        val filtered = if (request.albumKey.isNullOrBlank()) all else all.filter {
            bucketKey(it.relativePath, it.bucket) == request.albumKey
        }
        val sorted = when (request.sort) {
            "oldest" -> filtered.sortedBy { it.dateMillis }
            "name" -> filtered.sortedWith(compareBy<MediaEntry> { it.name.lowercase() }.thenByDescending { it.dateMillis })
            "largest" -> filtered.sortedByDescending { it.size }
            else -> filtered.sortedByDescending { it.dateMillis }
        }
        val offset = request.offset.coerceAtLeast(0)
        val limit = request.limit.coerceIn(1, 300)
        val page = if (offset >= sorted.size) emptyList() else sorted.subList(offset, minOf(offset + limit, sorted.size)).toList()
        return MediaIndexResponse(
            items = page,
            total = sorted.size,
            offset = offset,
            hasMore = offset + page.size < sorted.size,
            albums = if (offset == 0) albums else emptyList(),
        )
    }

    private fun bucketKey(path: String, bucket: String): String = "$path\u0000$bucket"

    private fun loadType(type: String): List<MediaEntry> {
        val lock = locks.computeIfAbsent(type) { Any() }
        synchronized(lock) {
            cache[type]?.let { return it }
            val uri = when (type) {
                "image" -> "content://media/external/images/media"
                "video" -> "content://media/external/video/media"
                else -> "content://media/external/audio/media"
            }
            val projection = when (type) {
                "image" -> "_id:_display_name:_data:date_modified:datetaken:_size:mime_type:bucket_display_name:relative_path:width:height"
                "video" -> "_id:_display_name:_data:date_modified:datetaken:_size:mime_type:bucket_display_name:relative_path:width:height:duration"
                else -> "_id:_display_name:_data:date_modified:_size:mime_type:bucket_display_name:relative_path:duration:title"
            }
            val sort = if (type == "audio") "date_modified DESC" else "datetaken DESC"
            val keys = projection.split(":")
            val output = runContentQuery(uri, projection, sort)
                ?: return emptyList()
            val parsed = ArrayList<MediaEntry>()
            for (line in output.lineSequence()) {
                if (!line.startsWith("Row:")) continue
                val values = parseRow(line, keys) ?: continue
                val path = values["_data"].orEmpty()
                if (path.isBlank() || path.contains('\u0000')) continue
                if (!path.startsWith("/storage/")) continue
                val name = values["_display_name"].orEmpty().ifBlank { path.substringAfterLast('/') }
                val modified = values["date_modified"]?.toLongOrNull() ?: 0L
                val taken = values["datetaken"]?.toLongOrNull() ?: 0L
                val duration = values["duration"]?.toLongOrNull() ?: 0L
                parsed.add(
                    MediaEntry(
                        path = path,
                        name = name,
                        mediaType = type,
                        size = values["_size"]?.toLongOrNull() ?: 0L,
                        modifiedEpochSeconds = modified,
                        takenEpochMillis = taken,
                        durationMs = duration,
                        width = values["width"]?.toIntOrNull() ?: 0,
                        height = values["height"]?.toIntOrNull() ?: 0,
                        bucket = values["bucket_display_name"].orEmpty(),
                        relativePath = values["relative_path"].orEmpty(),
                        mime = values["mime_type"].orEmpty(),
                    ),
                )
            }
            return parsed
        }
    }

    private fun parseRow(line: String, keys: List<String>): Map<String, String>? {
        val rowPrefix = Regex("^Row:\\s*\\d+\\s+")
        val body = rowPrefix.replaceFirst(line, "")
        if (body.isBlank()) return null
        val keyRegex = Regex("(?:^|, )(${keys.joinToString("|")})=")
        val matches = keyRegex.findAll(body).toList()
        if (matches.isEmpty()) return null
        val out = HashMap<String, String>(keys.size)
        for (i in matches.indices) {
            val m = matches[i]
            val valueStart = m.range.last + 1
            val valueEnd = if (i + 1 < matches.size) matches[i + 1].range.first else body.length
            if (valueStart > valueEnd) continue
            out[m.groupValues[1]] = body.substring(valueStart, valueEnd).trim()
        }
        return out
    }

    private fun runContentQuery(uri: String, projection: String, sort: String): String? {
        val process = try {
            ProcessBuilder(
                "/system/bin/content", "query",
                "--uri", uri,
                "--projection", projection,
                "--sort", sort,
            ).redirectErrorStream(false).start()
        } catch (_: Exception) {
            return null
        }
        val stdout = StringBuilder()
        val stderr = StringBuilder()
        val outReader = Thread {
            try {
                process.inputStream.bufferedReader().use { reader -> stdout.append(reader.readText()) }
            } catch (_: Exception) {
            }
        }
        val errReader = Thread {
            try {
                process.errorStream.bufferedReader().use { reader -> stderr.append(reader.readText()) }
            } catch (_: Exception) {
            }
        }
        outReader.start()
        errReader.start()
        val finished = try {
            process.waitFor(25, TimeUnit.SECONDS)
        } catch (_: Exception) {
            false
        }
        if (!finished) {
            try { process.destroyForcibly() } catch (_: Exception) {}
            outReader.join(500)
            errReader.join(500)
            return null
        }
        try { outReader.join(3000) } catch (_: Exception) {}
        try { errReader.join(1000) } catch (_: Exception) {}
        if (process.exitValue() != 0) return null
        return stdout.toString()
    }

    companion object {
        val ALL_TYPES = listOf("image", "video", "audio")

        fun renderThumbnail(path: String, maxSize: Int): ByteArray? {
            if (path.isBlank() || maxSize !in 32..1024) return null
            var bitmap: Bitmap? = null
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    var sample = 1
                    val longest = maxOf(bounds.outWidth, bounds.outHeight)
                    while (longest / (sample * 2) >= maxSize) sample *= 2
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    bitmap = BitmapFactory.decodeFile(path, opts)
                }
                if (bitmap == null) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(path)
                        bitmap = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } catch (_: Exception) {
                    } finally {
                        try { retriever.release() } catch (_: Exception) {}
                    }
                }
                val source = bitmap ?: return null
                val longest = maxOf(source.width, source.height)
                val scaled = if (longest > maxSize) {
                    val ratio = maxSize.toFloat() / longest.toFloat()
                    val w = maxOf(1, (source.width * ratio).toInt())
                    val h = maxOf(1, (source.height * ratio).toInt())
                    Bitmap.createScaledBitmap(source, w, h, true)
                } else source
                val stream = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, stream)
                if (scaled !== source) scaled.recycle()
                source.recycle()
                bitmap = null
                return stream.toByteArray()
            } catch (_: Throwable) {
                return null
            } finally {
                try { bitmap?.recycle() } catch (_: Throwable) {}
            }
        }
    }
}

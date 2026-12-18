package com.datecloak.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.datecloak.app.BuildConfig
import com.datecloak.app.DateCloakApplication
import com.datecloak.app.service.IDateCloakCallback
import com.datecloak.app.service.ShizukuState
import com.datecloak.engine.model.BridgeDone
import com.datecloak.engine.model.BridgeListRequest
import com.datecloak.engine.model.BridgeRequest
import com.datecloak.engine.model.EventJson
import com.datecloak.engine.model.JobEvent
import com.datecloak.engine.model.MediaIndexRequest
import com.datecloak.engine.model.MediaIndexResponse
import com.datecloak.engine.model.TargetMoment
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Debug-only, shell-issued bridge harness. Never opens UI and never asks for
 * Shizuku permission. Paths are restricted to the proof workspace
 * /storage/emulated/0/Temp/_timestamp_proof/. This receiver exists only in
 * debug builds and is stripped from release manifests.
 */
class DebugCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.DEBUG) return
        val pending = goAsync()
        val app = context.applicationContext as DateCloakApplication
        val action = intent.action ?: ""
        val path = intent.getStringExtra("path") ?: ""
        val epoch = intent.getLongExtra("targetEpoch", 1797519899L)
        val zone = intent.getStringExtra("zone") ?: "Asia/Kolkata"
        val jobId = "debug-" + System.currentTimeMillis()
        Thread({
            try {
                if (action.endsWith(".INFO")) {
                    val controller = app.shizukuController
                    controller.refresh()
                    val service = runBlocking { controller.awaitService(6000) }
                    val info = try { service?.info } catch (e: Exception) { "error:${e.message}" }
                    log("INFO", mapOf("state" to controller.state.value.toString(), "info" to info, "uid" to android.os.Process.myUid()))
                } else if (action.endsWith(".LIST")) {
                    if (!allowed(path)) { log("ERROR", mapOf("message" to "path outside proof workspace")); return@Thread }
                    val service = runBlocking { app.shizukuController.awaitService(6000) }
                    if (service == null) { log("ERROR", mapOf("message" to "service unavailable")); return@Thread }
                    val response = service.listDir(EventJson.encode(BridgeListRequest(path)))
                    log("LIST", mapOf("response" to response))
                } else if (action.endsWith(".MEDIA")) {
                    val service = runBlocking { app.shizukuController.awaitService(6000) }
                    if (service == null) { log("ERROR", mapOf("message" to "service unavailable")); return@Thread }
                    val types = intent.getStringExtra("types")?.split(',')?.filter { it.isNotBlank() } ?: listOf("image", "video", "audio")
                    val sort = intent.getStringExtra("sort") ?: "newest"
                    val limit = intent.getIntExtra("limit", 20)
                    val request = MediaIndexRequest(types = types, sort = sort, offset = 0, limit = limit, albumKey = null)
                    val started = System.currentTimeMillis()
                    val raw = service.mediaIndex(EventJson.encode(request))
                    val elapsed = System.currentTimeMillis() - started
                    val response = EventJson.decode<MediaIndexResponse>(raw)
                    log(
                        "MEDIA",
                        mapOf(
                            "ms" to elapsed,
                            "total" to response.total,
                            "items" to response.items.size,
                            "hasMore" to response.hasMore,
                            "albums" to response.albums.size,
                            "error" to response.error,
                            "sample" to response.items.take(4).joinToString("|") { "${it.name}@${it.path}@${it.size}@${it.dateMillis}@${it.mediaType}" },
                            "albumSample" to response.albums.take(3).joinToString("|") { "${it.name}@${it.path}@${it.count}" },
                        ),
                    )
                } else if (action.endsWith(".THUMB")) {
                    if (!allowed(path)) { log("ERROR", mapOf("message" to "path outside proof workspace")); return@Thread }
                    val service = runBlocking { app.shizukuController.awaitService(6000) }
                    if (service == null) { log("ERROR", mapOf("message" to "service unavailable")); return@Thread }
                    val size = intent.getIntExtra("maxSize", 256)
                    val started = System.currentTimeMillis()
                    val bytes = service.thumbnail(path, size)
                    val elapsed = System.currentTimeMillis() - started
                    val head = bytes?.take(4)?.joinToString(" ") { "%02x".format(it) } ?: ""
                    log("THUMB", mapOf("ms" to elapsed, "bytes" to (bytes?.size ?: -1), "magic" to head))
                } else if (action.endsWith(".APPLY_MULTI")) {
                    val path2 = intent.getStringExtra("path2") ?: ""
                    val epoch2 = intent.getLongExtra("targetEpoch2", epoch + 3600L)
                    if (!allowed(path) || !allowed(path2)) { log("ERROR", mapOf("message" to "path outside proof workspace")); return@Thread }
                    val service = runBlocking { app.shizukuController.awaitService(6000) }
                    if (service == null) { log("ERROR", mapOf("message" to "service unavailable")); return@Thread }
                    val t1 = TargetMoment(epoch, zone)
                    val t2 = TargetMoment(epoch2, zone)
                    val request = BridgeRequest(
                        jobId = jobId,
                        paths = listOf(path, path2),
                        target = t1,
                        targets = listOf(t1, t2),
                        recursive = false,
                    )
                    val latch = CountDownLatch(1)
                    val cb = object : IDateCloakCallback.Stub() {
                        override fun onEvent(eventJson: String) {
                            log("APPLY_MULTI_EVENT", mapOf("event" to eventJson))
                            if (eventJson.contains("\"type\":\"done\"")) latch.countDown()
                        }
                    }
                    service.startApply(EventJson.encode(request), cb)
                    val ok = latch.await(120, TimeUnit.SECONDS)
                    log("DONE_MULTI", mapOf("jobId" to jobId, "completed" to ok, "t1" to epoch, "t2" to epoch2))
                } else if (action.endsWith(".SCAN") || action.endsWith(".APPLY")) {
                    if (!allowed(path)) { log("ERROR", mapOf("message" to "path outside proof workspace")); return@Thread }
                    val service = runBlocking { app.shizukuController.awaitService(6000) }
                    if (service == null) { log("ERROR", mapOf("message" to "service unavailable")); return@Thread }
                    val request = BridgeRequest(
                        jobId = jobId,
                        paths = listOf(path),
                        target = TargetMoment(epoch, zone),
                        recursive = path.endsWith("/"),
                    )
                    val latch = CountDownLatch(1)
                    val cb = object : IDateCloakCallback.Stub() {
                        override fun onEvent(eventJson: String) {
                            log(if (action.endsWith(".SCAN")) "SCAN_EVENT" else "APPLY_EVENT", mapOf("event" to eventJson))
                            if (eventJson.contains("\"type\":\"done\"")) latch.countDown()
                        }
                    }
                    if (action.endsWith(".SCAN")) service.startScan(EventJson.encode(request), cb)
                    else service.startApply(EventJson.encode(request), cb)
                    val ok = latch.await(120, TimeUnit.SECONDS)
                    log("DONE", mapOf("jobId" to jobId, "completed" to ok))
                } else {
                    log("ERROR", mapOf("message" to "unknown action $action"))
                }
            } catch (e: Throwable) {
                log("ERROR", mapOf("message" to "${e::class.java.simpleName}: ${e.message}"))
            } finally {
                pending.finish()
            }
        }, "datecloak-debug-harness").start()
    }

    private fun allowed(path: String): Boolean {
        if (!path.startsWith(PROOF_ROOT)) return false
        if (path.split('/').any { it == ".." }) return false
        return true
    }

    private fun log(tag: String, data: Map<String, Any?>) {
        val text = buildString {
            append("{")
            data.entries.forEachIndexed { i, (k, v) ->
                if (i > 0) append(",")
                append("\"").append(k).append("\":\"").append(v.toString().replace("\"", "\\\"")).append("\"")
            }
            append("}")
        }
        Log.i(LOG_TAG, "$tag $text")
    }

    companion object {
        const val LOG_TAG = "DateCloakHarness"
        const val PROOF_ROOT = "/storage/emulated/0/Temp/_timestamp_proof"
        const val ACTION_INFO = "com.datecloak.app.debug.INFO"
        const val ACTION_LIST = "com.datecloak.app.debug.LIST"
        const val ACTION_SCAN = "com.datecloak.app.debug.SCAN"
        const val ACTION_APPLY = "com.datecloak.app.debug.APPLY"
        const val ACTION_MEDIA = "com.datecloak.app.debug.MEDIA"
        const val ACTION_THUMB = "com.datecloak.app.debug.THUMB"
    }
}

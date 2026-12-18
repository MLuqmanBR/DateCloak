package com.datecloak.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.datecloak.app.DateCloakApplication
import com.datecloak.app.MainActivity
import com.datecloak.app.R
import com.datecloak.app.data.JobRepository
import com.datecloak.engine.model.BridgeDone
import com.datecloak.engine.model.BridgeRequest
import com.datecloak.engine.model.EventJson
import com.datecloak.engine.model.FileStatus
import com.datecloak.engine.model.JobEvent
import com.datecloak.engine.model.JobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Foreground worker (dataSync) that runs one apply job through the Shizuku
 * UserService and persists every event to Room. UI observes Room only.
 */
class ApplyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var activeJobId: String? = null
    @Volatile private var cancelRequested: Boolean = false
    private var orchestrator: JobOrchestrator? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as DateCloakApplication
        orchestrator = JobOrchestrator(app.jobRepository, app.shizukuController)
        ensureChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_JOB_ID)
                if (id != null && activeJobId == id) {
                    cancelRequested = true
                    orchestrator?.cancel(id)
                }
                return START_NOT_STICKY
            }
            else -> {
                val jobId = intent?.getStringExtra(EXTRA_JOB_ID)
                if (jobId == null) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (activeJobId != null) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                cancelRequested = false
                activeJobId = jobId
                startInForeground("Preparing…", 0, 0)
                scope.launch { runJob(jobId) }
                return START_NOT_STICKY
            }
        }
    }

    private fun startInForeground(text: String, done: Int, total: Int) {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_datecloak)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (total > 0) builder.setProgress(total, done, false)
        val cancelIntent = PendingIntent.getService(
            this, 1,
            Intent(this, ApplyService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOB_ID, activeJobId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        builder.addAction(0, getString(R.string.cancel), cancelIntent)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, builder.build(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }

    private suspend fun runJob(jobId: String) {
        val app = application as DateCloakApplication
        val repo = app.jobRepository
        var job = repo.job(jobId)
        val orch = orchestrator
        if (job == null || orch == null) {
            finishWithoutJob(jobId)
            return
        }
        job = job.copy(state = JobState.RUNNING)
        repo.updateJob(job)
        val items = repo.items(jobId)
        val pending = items.filter { it.status != FileStatus.SKIPPED && it.status != FileStatus.FAILED }
        if (pending.isEmpty()) {
            finishJob(jobId, JobState.FAILED, "No files selected")
            return
        }
        val jobTarget = JobRepository.targetOf(job)
        var currentDone = 0
        var succeeded = 0
        var failed = 0
        var lastError: String? = null
        var cancelled = false
        try {
            for (chunk in pending.chunked(MAX_PATHS_PER_CALL)) {
                if (cancelRequested) {
                    cancelled = true
                    break
                }
                val chunkPaths = chunk.map { it.path }
                val chunkTargets = chunk.map { item ->
                    val t = JobRepository.targetOf(item)
                    if (t.epochSeconds > 0L && t.zoneId.isNotBlank()) t else jobTarget
                }
                val request = BridgeRequest(
                    jobId = jobId,
                    paths = chunkPaths,
                    target = chunkTargets.first(),
                    targets = chunkTargets,
                    options = JobRepository.optionsFrom(job.optionsJson),
                    recursive = false,
                )
                orch.applyEvents(request).collect { event: JobEvent ->
                    when (event.type) {
                        "progress" -> {
                            startInForeground("Applying ${event.message ?: ""} · ${currentDone}/${pending.size}", currentDone, pending.size)
                        }
                        "result" -> {
                            val path = event.index?.let { idx -> chunk.getOrNull(idx)?.path }
                            if (path != null) {
                                val success = event.outcome is com.datecloak.engine.model.ApplyOutcome.Success
                                if (success) succeeded++ else failed++
                                currentDone++
                                repo.updateItemResult(
                                    jobId = jobId,
                                    path = path,
                                    status = if (success) FileStatus.SUCCEEDED else FileStatus.FAILED,
                                    message = if (success) null else ((event.outcome as? com.datecloak.engine.model.ApplyOutcome.Failed)?.reason ?: event.message ?: "Failed"),
                                    verify = event.verify,
                                )
                                val fresh = repo.job(jobId)
                                if (fresh != null) {
                                    repo.updateJob(fresh.copy(done = currentDone, succeeded = succeeded, failed = failed))
                                }
                                startInForeground("Applied ${currentDone}/${pending.size} · $succeeded ok, $failed failed", currentDone, pending.size)
                            }
                        }
                        "error" -> {
                            lastError = event.message
                        }
                        "done" -> {
                            val done = try {
                                event.message?.let { EventJson.decode<BridgeDone>(it) }
                            } catch (_: Exception) { null }
                            if (done?.cancelled == true || cancelRequested) cancelled = true
                        }
                    }
                }
            }
            if (cancelled || cancelRequested) {
                markRemainingSkipped(repo, jobId, "Cancelled")
                finishJob(jobId, JobState.CANCELLED, "Cancelled by user")
            } else {
                val finalState = when {
                    failed > 0 -> JobState.FAILED
                    succeeded == 0 -> JobState.FAILED
                    else -> JobState.COMPLETED
                }
                val msg = when {
                    failed > 0 -> "$failed of ${pending.size} files failed"
                    succeeded == 0 -> lastError ?: "No files were applied"
                    else -> null
                }
                if (succeeded + failed < pending.size) markRemainingSkipped(repo, jobId, msg ?: "Not processed")
                finishJob(jobId, finalState, msg)
            }
        } catch (e: Exception) {
            markRemainingSkipped(repo, jobId, "Interrupted: ${e.message}")
            finishJob(jobId, JobState.FAILED, e.message ?: "Apply job failed")
        } finally {
            activeJobId = null
            cancelRequested = false
        }
    }

    private suspend fun markRemainingSkipped(repo: JobRepository, jobId: String, reason: String) {
        repo.items(jobId).filter { it.status == FileStatus.PENDING || it.status == FileStatus.READY || it.status == FileStatus.WARNING }
            .forEach { item ->
                repo.updateItemResult(jobId, item.path, FileStatus.SKIPPED, reason, null)
            }
    }

    private suspend fun finishJob(jobId: String, state: JobState, message: String?) {
        val app = application as DateCloakApplication
        val repo = app.jobRepository
        val job = repo.job(jobId)
        if (job != null) {
            repo.updateJob(job.copy(state = state, message = message, finishedAt = System.currentTimeMillis()))
        }
        activeJobId = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun finishWithoutJob(jobId: String) {
        activeJobId = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.apply_channel), NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(R.string.apply_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.datecloak.app.action.APPLY_START"
        const val ACTION_CANCEL = "com.datecloak.app.action.APPLY_CANCEL"
        const val EXTRA_JOB_ID = "jobId"
        const val CHANNEL_ID = "apply_progress"
        const val NOTIFICATION_ID = 4201
        const val MAX_PATHS_PER_CALL = 64

        fun start(context: Context, jobId: String) {
            val intent = Intent(context, ApplyService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_JOB_ID, jobId)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

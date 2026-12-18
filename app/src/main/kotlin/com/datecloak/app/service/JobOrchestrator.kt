package com.datecloak.app.service

import com.datecloak.app.data.JobItemEntity
import com.datecloak.app.data.JobRepository
import com.datecloak.engine.model.ApplyOutcome
import com.datecloak.engine.model.BridgeDone
import com.datecloak.engine.model.BridgeRequest
import com.datecloak.engine.model.EventJson
import com.datecloak.engine.model.FileStatus
import com.datecloak.engine.model.JobEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import java.util.concurrent.atomic.AtomicBoolean

/** Thin typed adapter over the AIDL callback and Shizuku controller. */
class JobOrchestrator(
    private val repository: JobRepository,
    private val controller: ShizukuController,
) {
    fun scanEvents(request: BridgeRequest): Flow<JobEvent> = bridgeFlow(request.jobId) { service, cb ->
        service.startScan(EventJson.encode(request), cb)
    }

    fun applyEvents(request: BridgeRequest): Flow<JobEvent> = bridgeFlow(request.jobId) { service, cb ->
        service.startApply(EventJson.encode(request), cb)
    }

    private fun bridgeFlow(jobId: String, start: (IDateCloakService, IDateCloakCallback) -> Unit): Flow<JobEvent> =
        callbackFlow {
            val service = controller.awaitService(6000)
            if (service == null) {
                trySend(JobEvent(type = "error", jobId = jobId, message = "Shizuku UserService is not ready"))
                trySend(JobEvent(type = "done", jobId = jobId, message = EventJson.encode(BridgeDone(jobId, message = "Service unavailable"))))
                close()
                return@callbackFlow
            }
            val finished = AtomicBoolean(false)
            val callback = object : IDateCloakCallback.Stub() {
                override fun onEvent(eventJson: String) {
                    val event = try {
                        EventJson.decode<JobEvent>(eventJson)
                    } catch (_: Exception) {
                        return
                    }
                    trySend(event)
                    if (event.type == "done") {
                        finished.set(true)
                        close()
                    }
                }
            }
            try {
                start(service, callback)
            } catch (e: Exception) {
                trySend(JobEvent(type = "error", jobId = jobId, message = e.message ?: "Binder call failed"))
                trySend(JobEvent(type = "done", jobId = jobId, message = EventJson.encode(BridgeDone(jobId, message = e.message))))
                finished.set(true)
                close()
            }
            awaitClose {
                if (!finished.get()) {
                    try {
                        service.cancel(jobId)
                    } catch (_: Exception) {
                    }
                }
            }
        }.buffer(Channel.UNLIMITED)

    fun cancel(jobId: String) {
        try {
            controller.currentService()?.cancel(jobId)
        } catch (_: Exception) {
        }
    }

    fun applyEventToItem(item: JobItemEntity, event: JobEvent): Pair<FileStatus, String?> {
        return when (val outcome = event.outcome) {
            is ApplyOutcome.Success -> FileStatus.SUCCEEDED to null
            is ApplyOutcome.Failed -> FileStatus.FAILED to (outcome.reason.ifBlank { event.message ?: "Failed" })
            null -> item.status to event.message
        }
    }
}

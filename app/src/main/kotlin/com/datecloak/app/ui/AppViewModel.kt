package com.datecloak.app.ui

import android.app.Application
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.datecloak.app.DateCloakApplication
import com.datecloak.app.data.AppSettings
import com.datecloak.app.data.JobEntity
import com.datecloak.app.data.JobItemEntity
import com.datecloak.app.data.JobRepository
import com.datecloak.app.data.ThemeMode
import com.datecloak.app.service.ApplyService
import com.datecloak.app.service.JobOrchestrator
import com.datecloak.app.service.ShizukuState
import com.datecloak.engine.model.BridgeDirEntry
import com.datecloak.engine.model.BridgeListRequest
import com.datecloak.engine.model.BridgeListResponse
import com.datecloak.engine.model.BridgeRequest
import com.datecloak.engine.model.EventJson
import com.datecloak.engine.model.FileJob
import com.datecloak.engine.model.FileKind
import com.datecloak.engine.model.FilePlan
import com.datecloak.engine.model.FileStatus
import com.datecloak.engine.model.JobEvent
import com.datecloak.engine.model.JobState
import com.datecloak.engine.model.MediaBucket
import com.datecloak.engine.model.MediaEntry
import com.datecloak.engine.model.MediaIndexRequest
import com.datecloak.engine.model.MediaIndexResponse
import com.datecloak.engine.model.PlanWarning
import com.datecloak.engine.model.TargetMoment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** An archive's inner entries are never changed by design, not a warning. */
fun List<PlanWarning>.userVisible(): List<PlanWarning> =
    filterNot { it.code == "ARCHIVE_INNER_UNTOUCHED" }

data class SelectedItem(
    val path: String,
    val name: String,
    val size: Long = 0L,
    val kind: FileKind? = null,
    val isDir: Boolean = false,
    val mediaType: String? = null,
    val durationMs: Long = 0L,
    val dateMillis: Long = 0L,
    val album: String = "",
)

data class AppUiState(
    val settings: AppSettings = AppSettings(),
    val shizuku: ShizukuState = ShizukuState.Connecting,
    val browserPath: String = "/storage/emulated/0",
    val browserEntries: List<BridgeDirEntry> = emptyList(),
    val browserLoading: Boolean = false,
    val browserError: String? = null,
    val selectedItems: Map<String, SelectedItem> = emptyMap(),
    val selectedTargets: Map<String, TargetMoment> = emptyMap(),
    val plans: List<FilePlan> = emptyList(),
    val previewExcluded: Set<String> = emptySet(),
    val scanning: Boolean = false,
    val scanProgress: String = "",
    val scanError: String? = null,
    val currentJobId: String? = null,
    val mediaItems: List<MediaEntry> = emptyList(),
    val mediaTotal: Int = 0,
    val mediaLoading: Boolean = false,
    val mediaLoadingMore: Boolean = false,
    val mediaError: String? = null,
    val mediaTypes: Set<String> = setOf("image", "video", "audio"),
    val mediaSort: String = "newest",
    val mediaAlbumKey: String? = null,
    val mediaAlbums: List<MediaBucket> = emptyList(),
    val mediaHasMore: Boolean = false,
) {
    val selectedCount: Int get() = selectedItems.size
    val selectedTotalBytes: Long get() = selectedItems.values.sumOf { it.size }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as DateCloakApplication
    private val prefs = app.settingsRepository
    private val repo = app.jobRepository
    private val controller = app.shizukuController
    private val orchestrator = JobOrchestrator(repo, controller)

    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    val jobs: StateFlow<List<JobEntity>> = repo.observeJobs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val currentJob: StateFlow<JobEntity?> = _state
        .map { it.currentJobId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else repo.observeJob(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val currentItems: StateFlow<List<JobItemEntity>> = _state
        .map { it.currentJobId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repo.observeItems(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var scanJobId: String? = null
    private val mediaGeneration = AtomicInteger(0)

    private val thumbCache = LruCache<String, ImageBitmap>(THUMB_CACHE_ENTRIES)
    private val thumbPermits = Semaphore(4)

    companion object {
        const val SCAN_PATHS_PER_CALL = 64
        const val MEDIA_PAGE_SIZE = 120
        private const val THUMB_CACHE_ENTRIES = 120
    }

    init {
        viewModelScope.launch {
            prefs.settings.collect { s ->
                _state.update { cur -> cur.copy(settings = s) }
            }
        }
        viewModelScope.launch {
            controller.state.collect { st -> _state.update { it.copy(shizuku = st) } }
        }
        controller.refresh()
    }

    fun refreshShizuku() = controller.refresh()
    fun requestShizukuPermission() = controller.requestPermission()

    fun deleteJobs(ids: Set<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch { repo.deleteJobs(ids) }
    }

    /** Resets the whole selection flow so every picker session starts clean. */
    fun beginSelection() {
        _state.update {
            it.copy(
                selectedItems = emptyMap(),
                selectedTargets = emptyMap(),
                plans = emptyList(),
                previewExcluded = emptySet(),
                scanning = false,
                scanProgress = "",
                scanError = null,
                browserPath = "/storage/emulated/0",
                browserEntries = emptyList(),
                browserLoading = false,
                browserError = null,
            )
        }
    }

    fun resetFlow() {
        _state.update {
            it.copy(
                selectedItems = emptyMap(),
                selectedTargets = emptyMap(),
                plans = emptyList(),
                previewExcluded = emptySet(),
                scanning = false,
                scanProgress = "",
                scanError = null,
                browserPath = "/storage/emulated/0",
                browserEntries = emptyList(),
                browserLoading = false,
                browserError = null,
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) { viewModelScope.launch { prefs.update { it.copy(themeMode = mode) } } }
    fun setDynamicColor(enabled: Boolean) { viewModelScope.launch { prefs.update { it.copy(dynamicColor = enabled) } } }
    fun selectPreset(id: String) { viewModelScope.launch { prefs.update { it.copy(accentPreset = id, customSeed = null) } } }
    fun setCustomSeed(argb: Long?) { viewModelScope.launch { prefs.update { it.copy(customSeed = argb) } } }
    fun setAllowC2pa(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(allowC2paEdit = enabled) } }
        if (_state.value.plans.isNotEmpty()) rescan()
    }
    fun setKeepBackup(enabled: Boolean) { viewModelScope.launch { prefs.update { it.copy(keepBackup = enabled) } } }
    fun setKeepInode(enabled: Boolean) { viewModelScope.launch { prefs.update { it.copy(keepInode = enabled) } } }
    fun setRefreshMediaStore(enabled: Boolean) { viewModelScope.launch { prefs.update { it.copy(refreshMediaStore = enabled) } } }

    // ---- Advanced folder browser ----

    fun browse(path: String) {
        _state.update { it.copy(browserLoading = true, browserError = null, browserPath = path) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val service = controller.awaitService(6000)
                if (service == null) {
                    _state.update { it.copy(browserLoading = false, browserError = "Shizuku is not connected yet") }
                    return@launch
                }
                val response = EventJson.decode<BridgeListResponse>(service.listDir(EventJson.encode(BridgeListRequest(path))))
                _state.update { cur ->
                    if (cur.browserPath != path) cur
                    else cur.copy(
                        browserLoading = false,
                        browserEntries = response.entries,
                        browserError = response.error,
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(browserLoading = false, browserError = e.message ?: "Could not open this folder") }
            }
        }
    }

    fun goUp() {
        val cur = _state.value.browserPath.trimEnd('/')
        if (cur == "/storage/emulated/0" || cur.isEmpty()) return
        val parent = cur.substringBeforeLast('/', "")
        if (parent.startsWith("/storage/emulated/0")) browse(parent)
    }

    fun openEntry(entry: BridgeDirEntry) {
        if (!entry.isDir || entry.isSymlink) return
        val base = _state.value.browserPath.trimEnd('/')
        browse("$base/${entry.name}")
    }

    fun toggleBrowserSelect(path: String, entry: BridgeDirEntry) {
        _state.update { cur ->
            if (path in cur.selectedItems) {
                cur.copy(
                    selectedItems = cur.selectedItems - path,
                    selectedTargets = cur.selectedTargets - path,
                )
            } else {
                val item = SelectedItem(
                    path = path,
                    name = entry.name,
                    size = entry.size,
                    kind = entry.kind,
                    isDir = entry.isDir,
                )
                cur.copy(
                    selectedItems = cur.selectedItems + (path to item),
                    selectedTargets = cur.selectedTargets + (path to TargetMoment.now()),
                )
            }
        }
    }

    fun selectAllVisible() {
        val cur = _state.value
        val base = cur.browserPath.trimEnd('/')
        val add = cur.browserEntries.filter { !it.isDir && !it.isSymlink }.associate { e ->
            val full = "$base/${e.name}"
            full to SelectedItem(path = full, name = e.name, size = e.size, kind = e.kind)
        }
        if (add.isEmpty()) return
        val existingPaths = cur.selectedItems.keys
        val now = TargetMoment.now()
        val newTargets = add.keys.filter { it !in existingPaths }.associateWith { now }
        _state.update { s ->
            s.copy(
                selectedItems = LinkedHashMap(s.selectedItems).apply { putAll(add) },
                selectedTargets = s.selectedTargets + newTargets,
            )
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedItems = emptyMap(), selectedTargets = emptyMap()) }
    }

    // ---- Media library picker ----

    fun loadMedia(reset: Boolean = true) {
        val s = _state.value
        if (!reset && (s.mediaLoading || s.mediaLoadingMore || !s.mediaHasMore)) return
        val offset = if (reset) 0 else s.mediaItems.size
        val gen = if (reset) mediaGeneration.incrementAndGet() else mediaGeneration.get()
        val types = s.mediaTypes
        val sort = s.mediaSort
        val album = s.mediaAlbumKey
        _state.update {
            if (reset) it.copy(
                mediaItems = emptyList(),
                mediaTotal = 0,
                mediaLoading = true,
                mediaLoadingMore = false,
                mediaError = null,
                mediaHasMore = false,
                mediaAlbums = if (album == null) it.mediaAlbums else it.mediaAlbums,
            ) else it.copy(mediaLoadingMore = true, mediaError = null)
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val service = controller.awaitService(6000)
                if (service == null) {
                    if (gen == mediaGeneration.get()) _state.update {
                        it.copy(mediaLoading = false, mediaLoadingMore = false, mediaError = "Connect Shizuku to browse your library.")
                    }
                    return@launch
                }
                val request = MediaIndexRequest(
                    types = types.toList(),
                    sort = sort,
                    offset = offset,
                    limit = MEDIA_PAGE_SIZE,
                    albumKey = album,
                )
                val response = EventJson.decode<MediaIndexResponse>(service.mediaIndex(EventJson.encode(request)))
                if (gen != mediaGeneration.get()) return@launch
                _state.update { cur ->
                    if (cur.mediaTypes != types || cur.mediaSort != sort || cur.mediaAlbumKey != album) {
                        cur
                    } else {
                        val merged = if (reset) response.items else (cur.mediaItems + response.items).distinctBy { it.path }
                        cur.copy(
                            mediaItems = merged,
                            mediaTotal = response.total,
                            mediaLoading = false,
                            mediaLoadingMore = false,
                            mediaError = response.error,
                            mediaHasMore = response.hasMore,
                            mediaAlbums = if (reset) response.albums else cur.mediaAlbums,
                        )
                    }
                }
            } catch (e: Exception) {
                if (gen == mediaGeneration.get()) _state.update {
                    it.copy(mediaLoading = false, mediaLoadingMore = false, mediaError = e.message ?: "Could not load your library.")
                }
            }
        }
    }

    fun loadMoreMedia() {
        val s = _state.value
        if (s.mediaLoading || s.mediaLoadingMore || !s.mediaHasMore) return
        loadMedia(reset = false)
    }

    fun setMediaTypes(types: Set<String>) {
        if (types.isEmpty()) return
        _state.update { it.copy(mediaTypes = types, mediaAlbumKey = null) }
        loadMedia(reset = true)
    }

    fun setMediaSort(sort: String) {
        if (_state.value.mediaSort == sort) return
        _state.update { it.copy(mediaSort = sort) }
        loadMedia(reset = true)
    }

    fun setMediaAlbum(albumKey: String?) {
        if (_state.value.mediaAlbumKey == albumKey) return
        _state.update { it.copy(mediaAlbumKey = albumKey) }
        loadMedia(reset = true)
    }

    fun toggleMediaSelection(entry: MediaEntry) {
        _state.update { cur ->
            if (entry.path in cur.selectedItems) {
                cur.copy(
                    selectedItems = cur.selectedItems - entry.path,
                    selectedTargets = cur.selectedTargets - entry.path,
                )
            } else {
                val item = SelectedItem(
                    path = entry.path,
                    name = entry.name,
                    size = entry.size,
                    kind = when (entry.mediaType) {
                        "image" -> FileKind.IMAGE
                        "video" -> FileKind.VIDEO
                        "audio" -> FileKind.AUDIO
                        else -> null
                    },
                    mediaType = entry.mediaType,
                    durationMs = entry.durationMs,
                    dateMillis = entry.dateMillis,
                    album = entry.bucket,
                )
                cur.copy(
                    selectedItems = cur.selectedItems + (entry.path to item),
                    selectedTargets = cur.selectedTargets + (entry.path to TargetMoment.now()),
                )
            }
        }
    }

    /** Loads a thumbnail through the Shizuku UserService; cached in memory. */
    suspend fun thumbnail(path: String, maxSize: Int = 256): ImageBitmap? {
        val key = "$path@$maxSize"
        thumbCache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            thumbPermits.withPermit {
                thumbCache.get(key)?.let { return@withPermit it }
                try {
                    val service = controller.currentService() ?: controller.awaitService(2000)
                    val bytes = service?.thumbnail(path, maxSize)
                    if (bytes == null || bytes.isEmpty()) {
                        null
                    } else {
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()?.also {
                            thumbCache.put(key, it)
                        }
                    }
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    fun clearThumbnailCache() = thumbCache.evictAll()

    // ---- Per-file dates & scan ----

    fun prepareDatesForSelection() {
        val fallback = TargetMoment.now()
        _state.update { cur ->
            val targets = cur.selectedItems.keys.associateWith { cur.selectedTargets[it] ?: fallback }
            cur.copy(
                selectedTargets = targets,
                plans = emptyList(),
                previewExcluded = emptySet(),
                scanError = null,
                scanProgress = "",
            )
        }
    }

    fun setTargetFor(path: String, target: TargetMoment) {
        _state.update { it.copy(selectedTargets = it.selectedTargets + (path to target)) }
    }

    fun applyCommonTarget(target: TargetMoment) {
        _state.update { cur ->
            cur.copy(selectedTargets = cur.selectedItems.keys.associateWith { target })
        }
    }

    fun removeSelected(path: String) {
        _state.update {
            it.copy(
                selectedItems = it.selectedItems - path,
                selectedTargets = it.selectedTargets - path,
            )
        }
    }

    fun scanSelected() {
        val s = _state.value
        if (s.scanning) return
        val entries = s.selectedItems.values.toList()
        if (entries.isEmpty()) return
        scanJobId = "scan-" + UUID.randomUUID()
        _state.update {
            it.copy(
                scanning = true,
                plans = emptyList(),
                previewExcluded = emptySet(),
                scanProgress = "0/${entries.size}",
                scanError = null,
            )
        }
        viewModelScope.launch {
            val options = prefs.snapshot().applyOptions()
            val fallback = TargetMoment.now()
            try {
                for (chunk in entries.chunked(SCAN_PATHS_PER_CALL)) {
                    val chunkTargets = chunk.map { s.selectedTargets[it.path] ?: fallback }
                    val request = BridgeRequest(
                        jobId = scanJobId!!,
                        paths = chunk.map { it.path },
                        target = chunkTargets.first(),
                        targets = chunkTargets,
                        options = options,
                        recursive = true,
                    )
                    orchestrator.scanEvents(request).collect { event: JobEvent ->
                        when (event.type) {
                            "plan" -> event.plan?.let { plan ->
                                val withTarget = if (plan.target != null) plan else plan.copy(target = chunkTargets.first())
                                _state.update { cur ->
                                    val rest = cur.plans.filterNot { it.path == withTarget.path }
                                    cur.copy(plans = rest + withTarget)
                                }
                            }
                            "progress" -> _state.update { it.copy(scanProgress = event.message ?: "") }
                            "error" -> _state.update { it.copy(scanError = event.message ?: "Scan error") }
                        }
                    }
                }
                _state.update { it.copy(scanning = false) }
            } catch (e: Exception) {
                _state.update { it.copy(scanning = false, scanError = e.message ?: "Scan failed") }
            }
            _state.update { cur ->
                if (cur.plans.isEmpty() && cur.scanError == null && !cur.scanning) cur.copy(scanError = "No files were scanned") else cur
            }
        }
    }

    fun rescan() = scanSelected()

    fun togglePlanExcluded(path: String) {
        _state.update { cur ->
            cur.copy(previewExcluded = if (path in cur.previewExcluded) cur.previewExcluded - path else cur.previewExcluded + path)
        }
    }

    fun eligibleSelectedPlans(): List<FilePlan> = _state.value.let { s ->
        s.plans.filter { p ->
            p.path !in s.previewExcluded && p.supported && p.warnings.userVisible().none { it.blocking }
        }
    }

    fun startApply(onStarted: (String) -> Unit = {}) {
        val plans = eligibleSelectedPlans()
        if (plans.isEmpty()) return
        val s = _state.value
        val fallback = TargetMoment.now()
        val targets = plans.associate { p ->
            p.path to (p.target ?: s.selectedTargets[p.path] ?: fallback)
        }
        val jobId = UUID.randomUUID().toString()
        viewModelScope.launch {
            val options = prefs.snapshot().applyOptions()
            val files = plans.map { p ->
                val warnings = p.warnings.userVisible()
                FileJob(
                    path = p.path,
                    name = p.path.substringAfterLast('/'),
                    kind = p.kind,
                    engineId = p.engineId,
                    status = if (warnings.isNotEmpty()) FileStatus.WARNING else FileStatus.READY,
                    fields = p.fields,
                    warnings = warnings,
                )
            }
            repo.createJob(
                id = jobId,
                target = targets.values.firstOrNull() ?: fallback,
                options = options,
                files = files,
                state = JobState.PREVIEWED,
                targets = targets,
            )
            _state.update {
                it.copy(
                    currentJobId = jobId,
                    selectedItems = emptyMap(),
                    selectedTargets = emptyMap(),
                    plans = emptyList(),
                    previewExcluded = emptySet(),
                    scanning = false,
                    scanProgress = "",
                    scanError = null,
                    mediaItems = emptyList(),
                    mediaTotal = 0,
                    mediaAlbums = emptyList(),
                    mediaHasMore = false,
                    mediaError = null,
                )
            }
            clearThumbnailCache()
            ApplyService.start(app, jobId)
            onStarted(jobId)
        }
    }

    fun setCurrentJob(jobId: String?) {
        _state.update { it.copy(currentJobId = jobId) }
    }

    fun cancelCurrentJob(jobId: String) = orchestrator.cancel(jobId)

    fun observeJob(jobId: String) = repo.observeJob(jobId)
    fun observeItems(jobId: String) = repo.observeItems(jobId)
}

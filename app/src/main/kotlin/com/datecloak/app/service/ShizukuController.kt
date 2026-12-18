package com.datecloak.app.service

import android.app.Application
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import com.datecloak.app.BuildConfig
import com.datecloak.engine.model.BridgeServiceInfo
import com.datecloak.engine.model.EventJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

sealed interface ShizukuState {
    data object NotInstalled : ShizukuState
    data object NotRunning : ShizukuState
    data object PermissionNeeded : ShizukuState
    data object Connecting : ShizukuState
    data class Ready(val service: IDateCloakService, val info: BridgeServiceInfo) : ShizukuState
    data class Error(val message: String) : ShizukuState
}

/**
 * Owns the Shizuku binder lifecycle and the bound UserService. Never asks for
 * permission automatically: requestPermission() is only called from an
 * explicit user tap in the Shizuku gate screen.
 */
class ShizukuController(private val app: Application) {
    private val _state = MutableStateFlow<ShizukuState>(ShizukuState.Connecting)
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    @Volatile private var service: IDateCloakService? = null
    @Volatile private var info: BridgeServiceInfo? = null
    @Volatile private var binding = false
    private val serviceArgs = Shizuku.UserServiceArgs(
        ComponentName(app.packageName, DateCloakUserService::class.java.name),
    ).daemon(true).processNameSuffix("datecloak").tag("datecloak").version(BuildConfig.VERSION_CODE)

    private fun dlog(msg: String) {
        if (BuildConfig.DEBUG) Log.i(TAG, msg)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            dlog("onServiceConnected name=$name binder=$binder")
            try {
                val s = IDateCloakService.Stub.asInterface(binder)
                if (s == null) {
                    _state.value = ShizukuState.Error("UserService binder is null")
                    return
                }
                service = s
                val parsed = try {
                    EventJson.decode<BridgeServiceInfo>(s.info)
                } catch (_: Exception) {
                    BridgeServiceInfo(uid = -1, pid = -1, api = 0, perm = true)
                }
                dlog("service ready info=$parsed")
                info = parsed
                _state.value = ShizukuState.Ready(s, parsed)
            } catch (e: Exception) {
                dlog("onServiceConnected failed: ${e.message}")
                _state.value = ShizukuState.Error("Could not attach to UserService: ${e.message}")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            dlog("onServiceDisconnected name=$name")
            binding = false
            service = null
            info = null
            if (_state.value !is ShizukuState.NotInstalled && _state.value !is ShizukuState.NotRunning) {
                _state.value = ShizukuState.NotRunning
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            dlog("onBindingDied name=$name")
            binding = false
            service = null
            info = null
            _state.value = ShizukuState.NotRunning
        }

        override fun onNullBinding(name: ComponentName?) {
            dlog("onNullBinding name=$name")
            binding = false
            _state.value = ShizukuState.Error("UserService returned a null binding")
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { dlog("binderReceived"); refresh() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        dlog("binderDead")
        service = null
        info = null
        _state.value = ShizukuState.NotRunning
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        dlog("permissionResult requestCode=$requestCode grantResult=$grantResult")
        if (requestCode == REQUEST_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                _state.value = ShizukuState.Connecting
                refresh()
            } else {
                _state.value = ShizukuState.PermissionNeeded
            }
        }
    }

    init {
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionListener)
        } catch (_: Throwable) {
            // ShizukuProvider may not have initialised yet in preview/unit contexts.
        }
    }

    fun isShizukuInstalled(): Boolean = try {
        val pm = app.packageManager
        pm.getPackageInfo("moe.shizuku.privileged.api", 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        try {
            app.packageManager.getPackageInfo("rikka.shizuku", 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    } catch (_: Exception) {
        false
    }

    /** Called from UI resume and listener callbacks; safe to call repeatedly. */
    fun refresh() {
        if (_state.value is ShizukuState.Ready && service != null) return
        _state.value = ShizukuState.Connecting
        dlog("refresh start")
        Thread({
            try {
                val alive = waitForBinder(5000)
                dlog("waitForBinder=$alive")
                if (!alive) {
                    _state.value = ShizukuState.NotRunning
                    dlog("binder missing -> ${_state.value}")
                    return@Thread
                }
                val perm = try { Shizuku.checkSelfPermission() } catch (e: Throwable) {
                    dlog("checkSelfPermission threw: $e")
                    throw e
                }
                dlog("checkSelfPermission=$perm granted=${PackageManager.PERMISSION_GRANTED}")
                if (perm != PackageManager.PERMISSION_GRANTED) {
                    _state.value = ShizukuState.PermissionNeeded
                    dlog("state -> PermissionNeeded")
                    return@Thread
                }
                bindIfNeeded()
                // Bound state is delivered through connection.onServiceConnected.
                // If a previous service instance is already alive, surface it.
                val existing = service
                if (existing != null) {
                    val i = info ?: BridgeServiceInfo(-1, -1, 0, true)
                    _state.value = ShizukuState.Ready(existing, i)
                }
                dlog("refresh end state=${_state.value}")
            } catch (e: Throwable) {
                dlog("refresh threw: $e")
                _state.value = ShizukuState.Error(e.message ?: "Shizuku unavailable")
            }
        }, "shizuku-refresh").start()
    }

    private fun waitForBinder(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            try {
                if (Shizuku.pingBinder()) return true
            } catch (_: Throwable) {
            }
            Thread.sleep(100)
        }
        return false
    }

    @Synchronized
    private fun bindIfNeeded() {
        if (service != null || binding) return
        binding = true
        try {
            dlog("bindUserService starting tag=datecloak version=${BuildConfig.VERSION_CODE}")
            Shizuku.bindUserService(serviceArgs, connection)
            dlog("bindUserService returned")
        } catch (e: Exception) {
            binding = false
            dlog("bindUserService threw: $e")
            _state.value = ShizukuState.Error("bindUserService failed: ${e.message}")
        }
    }

    /** ONLY called from an explicit user tap on the Shizuku gate screen. */
    fun requestPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                refresh()
                return
            }
            Shizuku.requestPermission(REQUEST_CODE)
        } catch (e: Exception) {
            _state.value = ShizukuState.Error("Permission request failed: ${e.message}")
        }
    }

    fun unbind() {
        try {
            Shizuku.unbindUserService(serviceArgs, connection, true)
        } catch (_: Throwable) {
        }
        service = null
        info = null
    }

    suspend fun awaitService(timeoutMs: Long): IDateCloakService? = withTimeoutOrNull(timeoutMs) {
        while (true) {
            val s = when (val st = _state.value) {
                is ShizukuState.Ready -> st.service
                else -> null
            }
            if (s != null) return@withTimeoutOrNull s
            delay(100)
        }
        null
    } ?: withContext(Dispatchers.Default) {
        val s = service
        if (s != null) s else null
    }

    fun currentService(): IDateCloakService? = service

    companion object {
        private const val TAG = "DateCloakShizuku"
        const val REQUEST_CODE = 4101
    }
}

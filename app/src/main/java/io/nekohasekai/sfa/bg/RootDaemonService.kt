// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkCapabilities
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.MutableLiveData
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.constant.Action
import io.nekohasekai.sfa.constant.Alert
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Local foreground service controlling the upstream privileged supervisor.
 * Root modes keep the normal SFA service/status and command client UI.
 */
class RootDaemonService : Service() {
    companion object {
        const val EXTRA_MONITOR = "syj_monitor"
        const val EXTRA_BOOT = "syj_boot"
        private val phaseState = MutableStateFlow("")
        val phase = phaseState.asStateFlow()
    }
    private val status = MutableLiveData(Status.Stopped)
    private lateinit var binder: ServiceBinder
    private lateinit var notification: ServiceNotification
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var worker: Job? = null
    private val stopRequested = AtomicBoolean(false)
    private val owner = Binder()
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Action.SERVICE_CLOSE) requestStop()
        }
    }

    override fun onCreate() {
        super.onCreate()
        binder = ServiceBinder(status)
        notification = ServiceNotification(status, this)
        ContextCompat.registerReceiver(this, receiver, IntentFilter(Action.SERVICE_CLOSE), ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (worker?.isActive == true || status.value != Status.Stopped) return START_NOT_STICKY
        stopRequested.set(false)
        status.value = Status.Starting
        notification.show("SingBox_YJ", R.string.status_starting)
        val boot = intent?.getBooleanExtra(EXTRA_BOOT, false) == true
        val monitor = intent?.getBooleanExtra(EXTRA_MONITOR, false) == true
        worker = scope.launch { runBackend(boot, monitor) }
        return START_NOT_STICKY
    }


    /**
     * The supervisor can report its child as running before the core has
     * finished post-start inbound setup (notably TUN auto-redirect/iptables).
     * Treat connection-refused during that window as transient; immediately
     * closing the supervisor here would kill the in-flight iptables command.
     */
    private suspend fun awaitRootCoreApi(target: io.nekohasekai.sfa.database.RemoteServer, session: IRootDaemonSession): Boolean {
        var lastError: Exception? = null
        var lastStatusCheck = 0L
        val ready = withTimeoutOrNull(60_000) {
            while (true) {
                if (stopRequested.get()) return@withTimeoutOrNull false
                val now = android.os.SystemClock.elapsedRealtime()
                if (lastStatusCheck == 0L || now - lastStatusCheck >= 1000L) {
                    val phase = withContext(Dispatchers.IO) { session.status.orEmpty() }
                    if (phase.startsWith("failed") || phase == "stopped") {
                        throw IOException("Root supervisor ended while waiting for core API: " + phase)
                    }
                    lastStatusCheck = now
                }
                val connected = try {
                    withContext(Dispatchers.IO) {
                        val client = Libbox.newStandaloneRemoteCommandClient(CommandTarget.libboxOptions(target))
                        try {
                            client.startedAt > 0
                        } finally {
                            runCatching { client.disconnect() }
                        }
                    }
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    lastError = error
                    false
                }
                if (connected) return@withTimeoutOrNull true
                delay(250)
            }
            false
        } ?: false
        if (stopRequested.get()) return false
        if (!ready) {
            val detail = lastError?.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
            throw IOException("Root core API did not become ready within 60 seconds$detail", lastError)
        }
        return true
    }

    private fun requestStop() {
        if (status.value == Status.Stopped || status.value == Status.Stopping) return
        stopRequested.set(true)
        status.value = Status.Stopping
        // Do not cancel an in-flight Binder start: keep the returned session
        // and perform the supervisor's normal owned-resource cleanup.
    }

    private suspend fun runBackend(boot: Boolean, requestedMonitor: Boolean) {
        var session: IRootDaemonSession? = null
        var diagnosticsDir: File? = null
        var targetSet = false
        var failure: String? = null
        var stage = "prepare configuration"
        try {
            val prepared = withContext(Dispatchers.IO) {
                Settings.dataStore.initialize()
                if (boot) {
                    check(Settings.rootBootEnabled && ServiceMode.isRoot(Settings.rootMode)) { "Root boot disabled" }
                    Settings.rebuildServiceMode()
                }
                check(Build.VERSION.SDK_INT >= 26) { "Root modes require Android 8 or newer" }
                check(ServiceMode.isRoot(Settings.serviceMode)) { "Select a Root mode first" }
                check(Application.connectivity.allNetworks.none {
                    Application.connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }) { "Stop other VPN services before starting Root mode" }
                check(RootClient.checkRootAvailable()) { "Root permission not available" }
                val profile = ProfileManager.get(Settings.selectedProfile) ?: error("No profile selected")
                val content = File(profile.typed.path).readText()
                check(content.isNotBlank()) { "Empty profile" }
                RootDaemonConfig.prepare(this@RootDaemonService, Settings.serviceMode, content).also { prepared ->
                    val request = org.json.JSONObject(prepared.daemonConfig.readText()).optJSONObject("dnsEnhancement")
                    if (request != null) RootExtraActions.requireOwnEnhancement(this@RootDaemonService)
                }
            }
            diagnosticsDir = prepared.daemonConfig.parentFile
            withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "prepared") }
            if (stopRequested.get()) return
            val scheduled = Settings.rootScheduleEnabled
            val monitor = requestedMonitor || (boot && scheduled)
            check(!monitor || scheduled) { "Enable scheduled control before entering standby" }
            stage = "start Root supervisor"
            withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "supervisor_start") }
            session = withContext(Dispatchers.IO) {
                RootClient.bindService().startRootBackend(prepared.daemonConfig.absolutePath, owner, monitor)
            }
            val active = checkNotNull(session) { "Root backend returned no session" }
            stage = "read Root supervisor status"
            var last = ""
            var transitionSince = android.os.SystemClock.elapsedRealtime()
            var observedResident = false
            while (!stopRequested.get()) {
                val current = withContext(Dispatchers.IO) {
                    active.status?.takeIf { it.isNotBlank() && it != "null" }
                        ?: throw IOException("Root supervisor returned an empty Binder status")
                }
                check(!current.isNullOrBlank() && current != "null") { "Root supervisor returned an empty status" }
                if (current != last) {
                    withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "phase_" + current) }
                    if (current == "running" || current == "paused" || (current == "stopped" && scheduled)) {
                        if (current == "running") {
                            if (!targetSet) {
                                stage = "connect Root core API"
                                withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "core_api_wait") }
                                if (!awaitRootCoreApi(prepared.target, active) || stopRequested.get()) break
                                withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "core_api_ready") }
                                CommandTarget.setRootServer(prepared.target)
                                targetSet = true
                                stage = "read Root supervisor status"
                            }
                        } else if (targetSet) {
                            withContext(Dispatchers.IO) { CommandTarget.setRootServer(null) }
                            targetSet = false
                        }
                        phaseState.value = current
                        status.value = Status.Started // Resident supervisor stays stoppable.
                        Settings.startedByUser = true
                        runCatching { notification.close() }
                        notification.show("SingBox_YJ · " + prepared.mode.uppercase(),
                            if (current == "running") R.string.status_started else R.string.yj_schedule_standby)
                        if (current == "running") notification.start()
                        observedResident = true
                        transitionSince = android.os.SystemClock.elapsedRealtime()
                    } else {
                        check(current in listOf("validating", "acquiring", "starting", "applying-rules", "stopping")) {
                            "Root backend: $current"
                        }
                        if (last in listOf("running", "paused", "stopped")) transitionSince = android.os.SystemClock.elapsedRealtime()
                        phaseState.value = current
                        if (!observedResident) status.value = Status.Starting
                    }
                    last = current
                }
                if (current !in listOf("running", "paused", "stopped")) {
                    check(android.os.SystemClock.elapsedRealtime() - transitionSince < 65_000) { "Root transition timed out: $current" }
                }
                delay(750)
            }
        } catch (e: Exception) {
            if (!stopRequested.get()) {
                failure = stage + ": " + (e.message?.takeIf { it.isNotBlank() && it != "null" } ?: e.javaClass.simpleName)
                Log.e("RootBackend", "Root service error", e)
            }
        } finally {
            withContext(NonCancellable) {
                status.value = Status.Stopping
                withContext(Dispatchers.IO) {
                    if (failure != null) RootDiagnostics.record(diagnosticsDir, "service_failed")
                    if (stopRequested.get()) RootDiagnostics.record(diagnosticsDir, "stop_requested")
                    RootDiagnostics.record(diagnosticsDir, "shutdown_begin")
                }
                runCatching { notification.close() }
                if (targetSet) withContext(Dispatchers.IO) { runCatching { CommandTarget.setRootServer(null) } }
                val owned = session
                if (owned != null) {
                    withContext(Dispatchers.IO) {
                        runCatching { owned.close() }
                            .onSuccess { RootDiagnostics.record(diagnosticsDir, "supervisor_exited") }
                            .onFailure {
                                RootDiagnostics.record(diagnosticsDir, "shutdown_incomplete")
                                Log.e("RootBackend", "Root cleanup failed", it)
                                val cleanupError = "Root shutdown incomplete; see Settings > Service > Root diagnostics"
                                failure = failure?.let { message -> "$message / $cleanupError" } ?: cleanupError
                            }
                    }
                }
                Settings.startedByUser = false
                withContext(Dispatchers.IO) { runCatching { Settings.dataStore.flush() } }
                failure?.let { message -> binder.broadcast { it.onServiceAlert(Alert.StartService.ordinal, message) } }
                phaseState.value = ""
                status.value = Status.Stopped
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        stopRequested.set(true)
        if (registered) runCatching { unregisterReceiver(receiver) }
        // The worker's non-cancellable finally owns shutdown; leave it alive
        // until it has released its supervisor, then dispose of the scope.
        val current = worker
        if (current?.isActive == true) current.invokeOnCompletion { scope.cancel() }
        else scope.cancel()
        binder.close()
        super.onDestroy()
    }
}

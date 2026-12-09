package io.nekohasekai.sfa.bg

import android.app.Service
import android.content.Intent
import android.net.NetworkCapabilities
import android.os.Binder
import android.os.IBinder
import android.os.Build
import android.util.Log
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** A real kernel TUN supplied by the existing libsu privileged service. */
class RootTunService : Service(), PlatformInterfaceWrapper {
    private val box = BoxService(this, this, ::closeRootTun)
    private val owner = Binder()
    private var session: IRootTunSession? = null
    private val death = IBinder.DeathRecipient {
        Log.e("RootTunService", "Root TUN service died")
        BoxService.stop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = box.onStartCommand()
    override fun onBind(intent: Intent) = box.onBind()
    override fun onDestroy() {
        box.onDestroy()
        // The session is also owned by the client's Binder death token.
        // A dedicated thread avoids blocking Android's main thread in cleanup.
        Thread({ closeRootTun() }, "RootTun-cleanup").start()
        super.onDestroy()
    }

    // Route capture excludes the application's UID; no VPN protect() needed.
    override fun autoDetectInterfaceControl(fd: Int) = Unit

    @Synchronized
    override fun openTun(options: TunOptions): Int {
        check(Build.VERSION.SDK_INT >= 26) { "Root TUN requires Android 8 or newer" }
        check(options.autoRoute) { "Root TUN requires auto_route: true" }
        check(!Settings.perAppProxyEnabled && !options.includePackage.hasNext() && !options.excludePackage.hasNext()) {
            "Root TUN per-app include/exclude is not supported in this test build"
        }
        check(!options.isHTTPProxyEnabled) { "Root TUN does not support VPN HTTP proxy settings" }
        check(Application.connectivity.allNetworks.none {
            Application.connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }) { "Stop other VPN services before starting Root TUN" }

        fun RoutePrefixIterator.prefixes(): List<String> = buildList {
            while (hasNext()) {
                val item = next()
                add(item.address() + "/" + item.prefix())
            }
        }
        val addresses = options.inet4Address.prefixes() + options.inet6Address.prefixes()
        val routes = options.inet4RouteRange.prefixes() + options.inet6RouteRange.prefixes()
        closeRootTun()
        val opened = runBlocking(Dispatchers.IO) {
            check(RootClient.checkRootAvailable()) { "Root permission not available" }
            RootClient.bindService().openRootTun(options.mtu, addresses.toTypedArray(), routes.toTypedArray(), owner)
        }
        try {
            opened.asBinder().linkToDeath(death, 0)
            val fd = opened.tunFd ?: error("Root service did not return a TUN descriptor")
            box.fileDescriptor = fd
            session = opened
            Log.i("RootTunService", "Root TUN descriptor attached to sing-box")
            return fd.fd
        } catch (e: Throwable) {
            runCatching { opened.asBinder().unlinkToDeath(death, 0) }
            runCatching { opened.close() }
            throw e
        }
    }

    @Synchronized
    private fun closeRootTun() {
        val old = session
        session = null
        if (old != null) {
            runCatching { old.asBinder().unlinkToDeath(death, 0) }
            runCatching { old.close() }.onFailure { Log.w("RootTunService", "Close root TUN", it) }
        }
        runCatching { box.fileDescriptor?.close() }
        box.fileDescriptor = null
    }

    override fun usePlatformAutoRedirect(): Boolean = false
    override fun sendNotification(notification: Notification) = box.sendNotification(notification)
    override fun cancelNotification(identifier: String, typeID: Int) = box.cancelNotification(identifier, typeID)
}

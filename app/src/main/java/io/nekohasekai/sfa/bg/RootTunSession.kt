package io.nekohasekai.sfa.bg

import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.Keep
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@Keep
internal object RootTunNative {
    init { System.loadLibrary("syj_tun") }
    external fun openTun(name: String): Int
}

/**
 * First-stage Root TUN: current Android user's application traffic only.
 * The app's own UID and system UIDs bypass the dedicated routing table so
 * the core's outbound connections cannot loop into its own TUN.
 * No system DNS, firewall, VPN or other application's routing table is changed.
 */
internal class RootTunSession(
    uid: Int,
    mtu: Int,
    addresses: List<String>,
    routes: List<String>,
    private val owner: IBinder,
    private val onClosed: (RootTunSession) -> Unit,
) : IRootTunSession.Stub(), IBinder.DeathRecipient {
    companion object {
        private const val TABLE = "19731"
        private const val PRIORITY = "10900"
        private const val TAG = "RootTun"
    }

    private val name = "syjtun" + uid.toString(16)
    private val undo = ArrayDeque<List<String>>()
    private var descriptor: ParcelFileDescriptor? = null
    private var closed = false

    init {
        require(Build.VERSION.SDK_INT >= 26) { "Root TUN requires Android 8 or newer" }
        require(uid >= 10000 && uid % 100000 >= 10000) { "Root TUN requires an application UID" }
        require(mtu in 1280..65535) { "Unsupported TUN MTU: $mtu" }
        require(addresses.isNotEmpty() && routes.isNotEmpty()) { "Root TUN needs addresses and auto_route ranges" }
        require(addresses.size <= 16 && routes.size <= 256) { "Root TUN test build supports at most 16 addresses and 256 route prefixes" }
        val parsedAddresses = addresses.distinct().map { it to family(it) }
        val parsedRoutes = routes.distinct().map { it to family(it) }
        val families = parsedRoutes.map { it.second }.distinct()
        require(families.all { f -> parsedAddresses.any { it.second == f } }) {
            "Root TUN routes require a matching interface address family"
        }

        try {
            for (f in families) {
                val rules = ip(f, "rule", "show").requireOk()
                require(rules.lineSequence().none {
                    it.trimStart().startsWith("$PRIORITY:") ||
                        it.split(Regex("\\s+")).windowed(2).any { pair -> pair == listOf("lookup", TABLE) || pair == listOf("table", TABLE) }
                }) { "Root TUN policy priority/table already in use: $PRIORITY/$TABLE" }
                val table = ip(f, "route", "show", "table", TABLE)
                require(if (table.code == 0) table.output.isBlank() else table.output.contains("table does not exist", true)) {
                    "Root TUN routing table $TABLE unavailable or already in use: ${table.output}"
                }
            }

            descriptor = ParcelFileDescriptor.adoptFd(RootTunNative.openTun(name))
            ip("link", "set", "dev", name, "mtu", mtu.toString(), "up").requireOk()
            for ((prefix, f) in parsedAddresses) {
                ip(f, "addr", "add", prefix, "dev", name, "noprefixroute").requireOk()
            }
            for ((prefix, f) in parsedRoutes) {
                change(listOf(f, "route", "add", prefix, "dev", name, "table", TABLE),
                    listOf(f, "route", "del", prefix, "dev", name, "table", TABLE))
            }
            val userBase = (uid / 100000) * 100000
            val ranges = listOf((userBase + 10000)..(uid - 1), (uid + 1)..(userBase + 99999))
                .filter { !it.isEmpty() }
            for (f in families) {
                for (range in ranges) {
                    val selector = listOf("pref", PRIORITY, "uidrange", "${range.first}-${range.last}", "lookup", TABLE)
                    change(listOf(f, "rule", "add") + selector, listOf(f, "rule", "del") + selector)
                }
            }
            owner.linkToDeath(this, 0)
            check(owner.isBinderAlive) { "Root TUN client disconnected" }
            Log.i(TAG, "Opened $name with routing table $TABLE")
        } catch (e: Throwable) {
            cleanup()
            throw e
        }
    }

    private fun family(prefix: String): String {
        val parts = prefix.split('/')
        require(parts.size == 2) { "Invalid IP prefix" }
        val ip = parts[0]
        val v6 = ':' in ip
        if (v6) {
            require(ip.matches(Regex("[0-9a-fA-F:.]+")) && InetAddress.getByName(ip).address.size == 16)
        } else {
            require(ip.split('.').size == 4 && ip.split('.').all {
                it.matches(Regex("[0-9]{1,3}")) && (it.toIntOrNull() ?: -1) in 0..255
            })
        }
        require((parts[1].toIntOrNull() ?: -1) in 0..(if (v6) 128 else 32))
        return if (v6) "-6" else "-4"
    }

    private data class Result(val code: Int, val output: String) {
        fun requireOk(): String {
            if (code != 0) throw IOException("Root TUN ip command failed ($code): $output")
            return output
        }
    }

    private fun ip(vararg arguments: String): Result {
        val process = ProcessBuilder(listOf("/system/bin/ip") + arguments.toList())
            .redirectErrorStream(true).start()
        var output = ""
        val reader = thread(isDaemon = true, name = "root-tun-ip-output") {
            runCatching { output = process.inputStream.bufferedReader().use { it.readText() } }
        }
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            reader.join(1000)
            throw IOException("Root TUN ip command timed out: ${arguments.take(3).joinToString(" ")}")
        }
        reader.join(1000)
        return Result(process.exitValue(), output.trim())
    }

    private fun change(add: List<String>, remove: List<String>) {
        ip(*add.toTypedArray()).requireOk()
        undo.addFirst(remove)
    }

    @Synchronized
    override fun getTunFd(): ParcelFileDescriptor {
        return ParcelFileDescriptor.dup(checkNotNull(descriptor) { "Root TUN already closed" }.fileDescriptor)
    }

    @Synchronized
    private fun cleanup() {
        if (closed) return
        closed = true
        while (undo.isNotEmpty()) {
            val command = undo.removeFirst()
            runCatching { ip(*command.toTypedArray()).requireOk() }
                .onFailure { Log.w(TAG, "Could not remove owned routing entry", it) }
        }
        runCatching { descriptor?.close() }
        descriptor = null
        runCatching { owner.unlinkToDeath(this, 0) }
    }

    override fun close() {
        cleanup()
        onClosed(this)
    }

    override fun binderDied() = close()
}

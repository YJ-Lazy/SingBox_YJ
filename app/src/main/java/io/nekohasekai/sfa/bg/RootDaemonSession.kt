// Supervisor lifecycle based on AsteriskBOX/asteriskd v2.4.1.
// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Own exactly one supervisor process. Never shut down another Asterisk client. */
internal class RootDaemonSession(
    private val daemon: File,
    private val config: File,
    private val owner: IBinder,
    private val onClosed: (RootDaemonSession) -> Unit,
) : IRootDaemonSession.Stub(), IBinder.DeathRecipient {
    private val closed = AtomicBoolean(false)
    private val lock = Any()
    private var process: java.lang.Process? = null
    @Volatile private var pid = -1
    private val mode = JSONObject(config.readText()).getString("mode")

    // Process.isAlive and timed Process.waitFor are Android API 26 methods.
    // Use exitValue (available on API 24 and older) and a monotonic clock
    // to preserve the same bounded waits without disabling release lint.
    private fun Process.hasExited(): Boolean = try {
        exitValue()
        true
    } catch (_: IllegalThreadStateException) {
        false
    }

    private fun Process.waitForExit(timeoutMillis: Long): Boolean {
        val start = SystemClock.elapsedRealtime()
        while (!hasExited()) {
            val remaining = timeoutMillis - (SystemClock.elapsedRealtime() - start)
            if (remaining <= 0L) return hasExited()
            Thread.sleep(minOf(remaining, 50L))
        }
        return true
    }

    private data class Result(val exit: Int, val json: JSONObject?)
    private fun command(vararg arguments: String): Result {
        val child = ProcessBuilder(listOf(daemon.absolutePath) + arguments.toList())
            .redirectErrorStream(true).start()
        var output = ""
        val reader = thread(isDaemon = true, name = "syj-root-control") {
            runCatching { output = child.inputStream.bufferedReader().use { it.readText() } }
        }
        if (!child.waitForExit(8_000)) {
            child.destroy()
            throw IOException("Root supervisor control timed out")
        }
        reader.join(1000)
        return Result(child.exitValue(), runCatching { JSONObject(output.trim()) }.getOrNull())
    }

    private fun Result.snapshot(): JSONObject? {
        val reply = json ?: return null
        if (reply.optInt("protocolVersion") != 1) return null
        return reply.optJSONObject("result")?.optJSONObject("snapshot")
    }

    fun start(monitor: Boolean = false) {
        synchronized(lock) {
            check(!closed.get())
            // asteriskd intentionally uses one global abstract socket and a
            // shared rule catalog. If ANY supervisor exists, refuse to start.
            val preflight = command("status")
            check(preflight.exit == 3 && preflight.json?.optJSONObject("result")?.optString("code") == "not_running") {
                "Another Asterisk root service is active or supervisor preflight failed"
            }
            owner.linkToDeath(this, 0)
            check(owner.isBinderAlive)
            // Print the exact child PID before exec. No profile content is used
            // as a shell argument; executable and config are positional args.
            val child = ProcessBuilder(
                "/system/bin/sh", "-c", "echo \$\$; exec \"\$@\"",
                "syj-root", daemon.absolutePath, if (monitor) "monitor" else "start", "--config", config.absolutePath,
            ).redirectErrorStream(true).start()
            process = child
            val pidReady = CountDownLatch(1)
            thread(isDaemon = true, name = "syj-supervisor") {
                try {
                    child.inputStream.bufferedReader().use { reader ->
                        pid = reader.readLine()?.trim()?.toIntOrNull() ?: -1
                        pidReady.countDown()
                        // Upstream writes structured logs to the private
                        // logPath. Drain this stream without logging config.
                        while (reader.readLine() != null) Unit
                    }
                } finally { pidReady.countDown() }
            }
            check(pidReady.await(5, TimeUnit.SECONDS) && pid > 0) { "Cannot identify Root supervisor" }
        }
    }

    override fun getStatus(): String {
        val child = synchronized(lock) { process } ?: return "stopped"
        if (child.hasExited()) return "failed: Root supervisor exited (${child.exitValue()}); see tools/logs"
        val response = command("status")
        if (response.exit == 3) return "starting"
        val snapshot = response.snapshot() ?: throw IOException("Invalid Root supervisor response")
        check(snapshot.optInt("supervisorPid") == pid && snapshot.optString("mode") == mode &&
            snapshot.optString("owner") == "asteriskbox" && snapshot.optString("coreType") == "sing-box") {
            "Root supervisor ownership changed"
        }
        val phase = snapshot.optString("phase")
        return if (phase == "failed") "failed: " + (snapshot.optJSONObject("error")?.optString("message") ?: "backend failed")
        else phase
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            synchronized(lock) {
                val child = process
                if (child != null && !child.hasExited()) {
                    // Send global shutdown only after checking our own PID.
                    val ours = runCatching {
                        command("status").snapshot()?.let {
                            it.optInt("supervisorPid") == pid && it.optString("mode") == mode &&
                                it.optString("owner") == "asteriskbox"
                        } == true
                    }.getOrDefault(false)
                    if (ours) {
                        runCatching { command("shutdown") }.onFailure { Log.w("RootBackend", "Supervisor shutdown failed", it) }
                    }
                    // Asteriskd handles SIGTERM with its own reverse cleanup.
                    // Process.destroy targets this child, not a process name.
                    if (!child.waitForExit(10_000)) {
                        child.destroy()
                        if (!child.waitForExit(15_000)) {
                            Log.e("RootBackend", "Owned supervisor did not exit after SIGTERM; refusing unsafe SIGKILL")
                        }
                    }
                }
            }
        } finally {
            runCatching { owner.unlinkToDeath(this, 0) }
            onClosed(this)
        }
    }

    override fun binderDied() = close()
}

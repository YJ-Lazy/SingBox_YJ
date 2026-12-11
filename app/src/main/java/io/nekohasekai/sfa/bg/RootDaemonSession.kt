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
    private val protocolVersion = 2
    @Volatile private var startupResult = ""
    @Volatile private var startupDiagnostic = ""
    @Volatile private var lastFailure = ""
    private var outputReader: Thread? = null
    private var errorReader: Thread? = null

    // asteriskd emits structured diagnostics before its private logger exists.
    // Never forward arbitrary native output or profile secrets.
    private fun captureDiagnostic(line: String) {
        if (line.length > 65536) return
        val log = runCatching { JSONObject(line) }.getOrNull() ?: return
        if (log.optString("level") != "error") return
        val component = token(log.opt("component")) ?: return
        val message = log.optString("message")
        val early = Regex("""^supervisor exited before ready: mode=(start|monitor|boot) status=(-?\d+) code=(\d+) detail=(.*)$""")
            .matchEntire(message)
        val known = listOf(
            "invalid runtime configuration", "unsupported owner/core/mode combination",
            "verified publication locks are required", "failed to block supervisor signals",
            "control bind failed", "signalfd initialization failed",
            "runtime logger or state store initialization failed",
            "telemetry state initialization failed", "service control clock initialization failed",
            "service control event source initialization failed", "control server initialization failed",
            "reactor initialization failed", "owned resource reconciliation failed",
        )
        val detail = early?.groupValues?.get(4)
        val safeDetail = known.firstOrNull { it == (detail ?: message) }
        val summary = if (early != null) {
            "$component / native code=" + early.groupValues[3] +
                (safeDetail?.let { " / $it" } ?: "")
        } else if (safeDetail != null) {
            "$component / $safeDetail"
        } else if (message.matches(Regex("""supervisor (setsid|fork) failed: errno=\d+"""))) {
            message
        } else if (startupDiagnostic.isBlank()) {
            "$component / native startup error"
        } else return
        startupDiagnostic = summary
    }

    private fun exitedStatus(child: java.lang.Process): String {
        // Give both pipes a bounded chance to deliver the terminal diagnostic.
        outputReader?.join(500)
        errorReader?.join(500)
        val logHint = runCatching { RootDiagnostics.failureHint(config.parentFile) }.getOrDefault("")
        val detail = listOf(startupResult, startupDiagnostic, lastFailure, logHint).filter { it.isNotBlank() }
            .distinct().joinToString(" / ")
        return "failed: Root supervisor exited (" + child.exitValue() + ")" +
            (if (detail.isNotEmpty()) " / $detail" else "") + "; see Settings > Service > Root diagnostics"
    }
    private val phases = setOf("validating", "acquiring", "starting", "applying-rules",
        "running", "stopping", "stopped", "failed", "paused")

    // Report protocol tokens, not raw profile contents, secrets or URLs.
    private fun token(value: Any?): String? = (value as? String)
        ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) && it != "null" }
    private fun resultCode(json: JSONObject?): String? = token(json?.optJSONObject("result")?.opt("code"))
    private fun failureDetail(snapshot: JSONObject): String {
        val error = snapshot.optJSONObject("error")
        return listOfNotNull(token(error?.opt("component")), token(error?.opt("code")),
            error?.opt("exitCode")?.let { (it as? Number)?.toInt()?.let { n -> "exit=$n" } },
            error?.opt("signal")?.let { (it as? Number)?.toInt()?.let { n -> "signal=$n" } })
            .joinToString(" / ").ifBlank { "backend reported failure without error detail" }
    }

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
        val child = ProcessBuilder(listOf(daemon.absolutePath) + arguments.toList()).start()
        var output = ""
        val reader = thread(isDaemon = true, name = "syj-root-control") {
            runCatching { output = child.inputStream.bufferedReader().use { it.readText() } }
        }
        // stderr is diagnostic text, not protocol JSON.
        val stderr = thread(isDaemon = true, name = "syj-root-control-stderr") {
            runCatching { child.errorStream.bufferedReader().use { stream -> while (stream.readLine() != null) Unit } }
        }
        if (!child.waitForExit(8_000)) {
            child.destroy()
            throw IOException("Root supervisor control timed out")
        }
        reader.join(1000)
        stderr.join(1000)
        val reply = runCatching { JSONObject(output.trim()) }.getOrNull()
        check(reply == null || reply.optString("requestId") == arguments.first()) { "Root control response request ID mismatch" }
        return Result(child.exitValue(), reply)
    }

    private fun Result.snapshot(): JSONObject? {
        val reply = json ?: return null
        if (reply.optInt("protocolVersion") != protocolVersion) return null
        return reply.optJSONObject("result")?.optJSONObject("snapshot")
    }

    fun start(monitor: Boolean = false) {
        synchronized(lock) {
            check(!closed.get())
            // asteriskd intentionally uses one global abstract socket and a
            // shared rule catalog. If ANY supervisor exists, refuse to start.
            val preflight = command("status")
            check(preflight.json?.optInt("protocolVersion") == protocolVersion) {
                "Root control protocol mismatch: expected v$protocolVersion, received " +
                    (preflight.json?.optInt("protocolVersion") ?: "no JSON response") + " (exit " + preflight.exit + ")"
            }
            check(preflight.exit == 3 && resultCode(preflight.json) == "not_running") {
                "Root preflight failed: " + (resultCode(preflight.json) ?: "invalid response") + " (exit " + preflight.exit +
                    "). Stop any other active AsteriskBOX service first."
            }
            owner.linkToDeath(this, 0)
            check(owner.isBinderAlive)
            // Print the exact child PID before exec. No profile content is used
            // as a shell argument; executable and config are positional args.
            val child = ProcessBuilder(
                "/system/bin/sh", "-c", "echo \$\$; exec \"\$@\"",
                "syj-root", daemon.absolutePath, if (monitor) "monitor" else "start", "--config", config.absolutePath,
            ).start()
            process = child
            val pidReady = CountDownLatch(1)
            errorReader = thread(isDaemon = true, name = "syj-supervisor-stderr") {
                runCatching { child.errorStream.bufferedReader().useLines { lines -> lines.forEach(::captureDiagnostic) } }
            }
            outputReader = thread(isDaemon = true, name = "syj-supervisor") {
                try {
                    child.inputStream.bufferedReader().use { reader ->
                        pid = reader.readLine()?.trim()?.toIntOrNull() ?: -1
                        pidReady.countDown()
                        // Save only machine-readable result codes for the UI;
                        // upstream core and helper logs stay in the private log directory.
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.length <= 65536) {
                                runCatching { JSONObject(line) }.getOrNull()?.let { reply ->
                                    resultCode(reply)?.let { startupResult = it }
                                }
                            }
                        }
                    }
                } finally { pidReady.countDown() }
            }
            check(pidReady.await(5, TimeUnit.SECONDS) && pid > 0) { "Cannot identify Root supervisor" }
        }
    }

    override fun getStatus(): String = try {
        readStatus()
    } catch (e: Exception) {
        // Return a terminal diagnostic across Binder instead of attempting
        // to marshal unsupported checked exceptions such as IOException.
        val reason = e.message?.takeIf { it.isNotBlank() && it != "null" } ?: e.javaClass.simpleName
        Log.w("RootBackend", "Status failed: $reason")
        "failed: $reason"
    }

    private fun readStatus(): String {
        val child = synchronized(lock) { process } ?: return "stopped"
        if (child.hasExited()) return exitedStatus(child)
        val response = command("status")
        if (child.hasExited()) return exitedStatus(child)
        val code = resultCode(response.json)
        if (response.json?.optInt("protocolVersion") != protocolVersion) {
            throw IOException("Invalid Root control protocol (expected v$protocolVersion; exit " + response.exit + ")")
        }
        if (response.exit == 3 && code == "not_running") return "starting"
        if (response.exit != 0 || code != "ok") {
            throw IOException("Root status: " + (code ?: "invalid response") + " (exit " + response.exit + ")")
        }
        val snapshot = response.snapshot() ?: throw IOException("Root status response lacks a snapshot")
        check(snapshot.optInt("supervisorPid") == pid && snapshot.optString("mode") == mode &&
            snapshot.optString("owner") == "asteriskbox" && snapshot.optString("coreType") == "sing-box") {
            "Root supervisor ownership changed"
        }
        val phase = token(snapshot.opt("phase"))
        check(phase != null && phase in phases) { "Root status response contains an invalid phase" }
        return if (phase == "failed") {
            lastFailure = failureDetail(snapshot)
            "failed: " + lastFailure
        } else phase
    }

    // A timed-out close must not release ownership while its process is alive.
    fun canReplace(): Boolean = closed.get() && synchronized(lock) { process?.hasExited() != false }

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
                            throw IllegalStateException("Root supervisor still stopping; another start is blocked")
                        }
                    }
                }
            }
        } finally {
            runCatching { owner.unlinkToDeath(this, 0) }
            if (canReplace()) onClosed(this)
        }
    }

    override fun binderDied() = close()
}

// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Read only fixed, app-owned Root session files. The shareable report contains
 * protocol tokens, lifecycle events and fixed diagnostic categories, never raw
 * core output, profile contents, addresses, URLs, secrets or command arguments.
 */
internal object RootDiagnostics {
    private const val MAX_TAIL_BYTES = 96 * 1024
    private val modes = setOf("tun", "tproxy", "tun2socks", "ebpf", "bpf2socks")
    private val phases = setOf("validating", "acquiring", "starting", "applying-rules",
        "running", "stopping", "stopped", "failed", "paused")
    private val components = setOf("runtime", "core", "helper", "matcher", "rules", "network", "state", "log", "control")
    private val codes = setOf("start_failed", "readiness_timeout", "child_exited", "state_invalid",
        "state_incompatible", "resource_collision", "io_error", "stop_failed", "internal_error",
        "config_invalid", "unsupported_combination", "already_running", "not_running")
    private val levels = setOf("debug", "info", "warning", "error")
    private val events = setOf("starting", "running", "stopping", "stopped", "child-output", "state-loaded",
        "state-saved", "state-invalid", "network-changed", "capability-adjusted", "io-error", "diagnostic")
    private val appEvents = setOf("prepared", "supervisor_start", "core_api_wait", "core_api_ready",
        "stop_requested", "shutdown_begin", "supervisor_exited", "shutdown_incomplete", "service_failed") +
        phases.map { "phase_" + it }
    private val patterns = linkedMapOf(
        "resource_collision" to listOf("resource_collision", "resource collision", "file exists", "already exists", "address already in use"),
        "owned_resource_reconcile" to listOf("owned resource", "rules reconcile", "reconciliation"),
        "cleanup_incomplete" to listOf("cleanup incomplete", "cleanup failed", "verify-absent", "verify-delete"),
        "permission_denied" to listOf("permission denied", "operation not permitted", "avc: denied"),
        "unsupported_operation" to listOf("not supported", "unsupported", "protocol not available"),
        "iptables" to listOf("iptables", "ip6tables", "xtables"),
        "policy_routing" to listOf("rtnetlink", "netlink", "route rule", "routing rule", "ip rule"),
        "tproxy" to listOf("tproxy", "transparent proxy", "ip_transparent"),
        "tun" to listOf("tun interface", "tunnel device", "auto_redirect", "auto-redirect"),
        "config_error" to listOf("invalid runtime configuration", "invalid configuration", "decode config", "unknown field", "invalid config", "parse config", "unsupported inbound"),
        "control_socket" to listOf("control bind failed", "control socket", "control server", "ownership changed"),
        "dns_enhancement" to listOf("dns enhancement", "dns-enhancement", "aen1"),
        "core_start" to listOf("core start failed", "core exited", "core process", "child exited"),
        "readiness_timeout" to listOf("readiness timeout", "timed out", "timeout"),
        "connect_refused" to listOf("connection refused"),
        "missing_file" to listOf("no such file", "not found"),
        "invalid_argument" to listOf("invalid argument"),
        "network_unreachable" to listOf("network is unreachable"),
        "native_signal" to listOf("fatal signal", "segmentation fault", "signal terminated"),
    )
    private val numberPattern = Regex("""\b(?:errno|setupErrno|exitCode|exit|signal|status|code)=(-?\d{1,6})\b""", RegexOption.IGNORE_CASE)
    private val stagePattern = Regex("""\bstage=(process-spec|backend-init|readiness-preflight|spawn|clock|setup-wait|setup-result|identity|rules-snapshot-before-reconcile|rules-reconcile|rules-snapshot-after-reconcile)\b""")

    internal fun classify(message: String): String {
        val lower = message.lowercase(Locale.ROOT)
        val tags = patterns.filterValues { words -> words.any { lower.contains(it) } }.keys.toList()
        val details = numberPattern.findAll(message).map { it.value.lowercase(Locale.ROOT) }.distinct().take(5).toList()
        val stage = stagePattern.find(message)?.value
        return (tags + listOfNotNull(stage) + details).joinToString(" ")
    }

    private fun allowed(value: String?, choices: Set<String>) = value?.takeIf { it in choices } ?: "-"
    private fun safeFile(parent: File, name: String): File? = runCatching {
        val file = File(parent, name)
        file.takeIf { it.isFile && it.canonicalFile == File(parent.canonicalFile, name) }
    }.getOrNull()

    private fun tail(parent: File, name: String, max: Int = MAX_TAIL_BYTES): String? {
        val file = safeFile(parent, name) ?: return null
        return runCatching {
            RandomAccessFile(file, "r").use { input ->
                val length = input.length()
                val offset = (length - max).coerceAtLeast(0L)
                input.seek(offset)
                val bytes = ByteArray((length - offset).toInt())
                input.readFully(bytes)
                val text = bytes.toString(Charsets.UTF_8)
                if (offset > 0) text.substringAfter('\n', "") else text
            }
        }.getOrNull()
    }

    private fun stateLine(dir: File): String? {
        val state = tail(dir, "asteriskd.state")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val failure = state.optJSONObject("failure")
        val rules = state.optJSONObject("rules")
        return buildString {
            append("mode=").append(allowed(state.optString("mode"), modes))
            append(" phase=").append(allowed(state.optString("phase"), phases))
            if (rules != null) {
                append(" rules_active=").append(rules.optBoolean("active"))
                append(" generation=").append(rules.optLong("generation", 0L))
            }
            if (failure != null) {
                append(" component=").append(allowed(failure.optString("component"), components))
                append(" code=").append(allowed(failure.optString("code"), codes))
                for (key in listOf("exitCode", "signal")) {
                    (failure.opt(key) as? Number)?.let { append(" ").append(key).append("=").append(it.toInt()) }
                }
                val category = classify(failure.optString("message"))
                if (category.isNotEmpty()) append(" ").append(category)
            }
        }
    }

    private fun logDir(dir: File): File? = runCatching {
        File(dir, "logs").takeIf { it.isDirectory && it.canonicalFile == File(dir.canonicalFile, "logs") }
    }.getOrNull()

    private fun supervisorLines(dir: File): List<String> {
        val logs = logDir(dir) ?: return emptyList()
        return tail(logs, "asteriskd.log")?.lineSequence()?.mapNotNull { line ->
            val json = runCatching { JSONObject(line) }.getOrNull() ?: return@mapNotNull null
            val level = allowed(json.optString("level"), levels)
            val component = allowed(json.optString("component"), components)
            val event = allowed(json.optString("event"), events)
            val category = classify(json.optString("message"))
            if (level !in setOf("warning", "error") && event !in setOf("starting", "running", "stopping", "stopped", "state-invalid", "io-error")) return@mapNotNull null
            "$level $component $event" + if (category.isEmpty()) "" else " $category"
        }?.toList()?.takeLast(60).orEmpty()
    }

    private fun coreLines(dir: File): List<String> {
        val logs = logDir(dir) ?: return emptyList()
        return tail(logs, "error.log")?.lineSequence()?.mapNotNull { line ->
            val category = classify(line)
            if (category.isEmpty()) null else category
        }?.toList()?.takeLast(30).orEmpty()
    }

    fun failureHint(dir: File?): String {
        if (dir == null) return ""
        val state = stateLine(dir)?.takeIf { it.contains("phase=failed") || it.contains(" code=") }
        val errors = supervisorLines(dir).filter { it.startsWith("error ") || it.startsWith("warning ") }.takeLast(2)
        return (listOfNotNull(state) + errors + coreLines(dir).takeLast(1)).distinct().joinToString(" / ").take(800)
    }

    // App-side lifecycle events are written without the original exception or profile.
    fun record(dir: File?, event: String) {
        if (dir == null || event !in appEvents) return
        runCatching {
            val file = File(dir, "app-diagnostics.log")
            if (file.exists() && file.canonicalFile != File(dir.canonicalFile, file.name)) return@runCatching
            if (file.length() > 64 * 1024) file.writeText("")
            file.appendText(System.currentTimeMillis().toString() + " " + event + "\n")
        }
    }

    fun collect(context: Context): String {
        val base = File(context.filesDir, "syj-root")
        val sessions = base.listFiles()?.filter {
            it.isDirectory && it.name.matches(Regex("session-[0-9a-f-]{36}")) &&
                runCatching { it.canonicalFile == File(base.canonicalFile, it.name) }.getOrDefault(false)
        }?.sortedByDescending { it.lastModified() }?.take(4).orEmpty()
        return buildString {
            appendLine("YJ-Network Root diagnostics (safe summary; no raw configuration or core output)")
            appendLine("Android SDK=" + android.os.Build.VERSION.SDK_INT)
            if (sessions.isEmpty()) appendLine("No Root session logs found.")
            for ((index, dir) in sessions.withIndex()) {
                appendLine()
                appendLine("Session " + (index + 1) + " (newest first)")
                appendLine("State: " + (stateLine(dir) ?: "unavailable"))
                appendLine("App lifecycle:")
                val trace = tail(dir, "app-diagnostics.log")?.lineSequence()?.mapNotNull { line ->
                    val parts = line.split(' ', limit = 2)
                    if (parts.size == 2 && parts[0].matches(Regex("[0-9]{1,16}")) && parts[1] in appEvents) line else null
                }?.toList()?.takeLast(40).orEmpty()
                appendLine(trace.joinToString("\n").ifBlank { "unavailable" })
                appendLine("asteriskd.log:")
                appendLine(supervisorLines(dir).joinToString("\n").ifBlank { "no matching events or unavailable" })
                appendLine("error.log (classified):")
                appendLine(coreLines(dir).joinToString("\n").ifBlank { "no matching errors or unavailable" })
            }
        }.take(48000)
    }
}

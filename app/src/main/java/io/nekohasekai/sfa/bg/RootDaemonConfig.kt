// Based on AsteriskBOX v1.2.4's root mode/config contracts.
// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.content.Context
import android.os.Process
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.database.RemoteServer
import io.nekohasekai.sfa.database.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.ServerSocket
import java.security.SecureRandom

internal object RootDaemonConfig {
    data class Prepared(val daemonConfig: File, val target: RemoteServer, val mode: String)
    private const val INTERFACE = "syj0"
    private fun obj(vararg entries: Pair<String, Any?>): JSONObject = JSONObject().apply {
        entries.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
    }
    private fun arr(values: Iterable<*> = emptyList<Any>()): JSONArray = JSONArray().apply {
        values.forEach { put(it) }
    }
    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else
        (0 until length()).map { getJSONObject(it) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else
        (0 until length()).map { getString(it) }
    private fun port(exclude: Set<Int> = emptySet()): Int {
        repeat(20) {
            val value = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
            if (value !in exclude) return value
        }
        error("No available local control port")
    }

    fun prepare(context: Context, mode: String, content: String): Prepared {
        val wireMode = ServiceMode.daemonMode(mode)
        val shared = Settings.rootHotspotInterfaces.split(Regex("[,\\s]+")).filter { it.isNotBlank() }.distinct()
        require(shared.all { it.matches(Regex("[A-Za-z0-9_.-]{1,15}")) && it != "lo" }) {
            "Hotspot interfaces must be exact interface names (for example ap0 or wlan1)"
        }
        val schedule = Settings.rootScheduleEnabled
        if (schedule) {
            require(listOf(Settings.rootStartCron, Settings.rootStopCron).all { cron ->
                cron.trim().split(Regex("\\s+")).size == 5 && cron.matches(Regex("[0-9*/,\\-\\s]+"))
            } && Settings.rootStartCron.trim() != Settings.rootStopCron.trim()) { "Invalid or conflicting five-field Cron expressions" }
        }
        val enhance = Settings.rootDnsEnhancement && mode in listOf(
            ServiceMode.ROOT_TPROXY, ServiceMode.ROOT_TUN2SOCKS, ServiceMode.ROOT_BPF2SOCKS)
        require(!enhance || mode != ServiceMode.ROOT_BPF2SOCKS || android.os.Build.VERSION.SDK_INT >= 33) {
            "BPF2SOCKS DNS enhancement requires Android 13 or newer"
        }
        val base = File(context.filesDir, "syj-root").apply { check(isDirectory || mkdirs()) }
        check(base.canonicalFile.parentFile == context.filesDir.canonicalFile)
        val dir = File(base, "session-" + java.util.UUID.randomUUID().toString()).apply { check(mkdir()) }
        check(dir.canonicalFile.parentFile == base.canonicalFile)
        val logs = File(dir, "logs").apply { check(isDirectory || mkdirs()) }
        check(logs.canonicalFile.parentFile == dir.canonicalFile)
        val work = context.getExternalFilesDir(null) ?: context.filesDir
        val native = File(context.applicationInfo.nativeLibraryDir)
        fun executable(name: String): String = File(native, name).also {
            check(it.isFile && it.canExecute()) { "Missing Root backend component: $name" }
        }.absolutePath
        executable("libasteriskd.so")
        val core = executable("libsing-box.so")
        val root = JSONObject(content)
        // Root CLI uses sing-box 1.15, which requires explicit HTTP clients
        // for legacy Clash UI download detours. Never mutate the saved profile.
        root.optJSONObject("experimental")?.optJSONObject("clash_api")?.let { clash ->
            val legacyDetour = clash.optString("external_ui_download_detour", "")
            clash.remove("external_ui_download_detour")
            val currentClient = clash.opt("external_ui_http_client")
            val hasClient = currentClient != null && currentClient != JSONObject.NULL &&
                !(currentClient is String && currentClient.isBlank()) &&
                !(currentClient is JSONObject && currentClient.length() == 0)
            if (legacyDetour.isNotBlank() && legacyDetour != "null" && !hasClient) {
                clash.put("external_ui_http_client", obj("detour" to legacyDetour))
            }
        }
        val inbounds = root.optJSONArray("inbounds").objects()
        val tun = inbounds.filter { it.optString("type") == "tun" }
        require(tun.size <= 1) { "Root mode currently supports a single TUN inbound" }
        require(inbounds.none { it.optString("type") in listOf("tproxy", "ebpf") }) {
            "Remove existing transparent inbounds before choosing an app-managed Root mode"
        }
        val original = tun.firstOrNull()
        val tag = original?.optString("tag")?.takeIf { it.isNotBlank() } ?: "syj-root-in"
        require(inbounds.none { it !== original && it.optString("tag") == tag }) { "Root inbound tag already exists" }
        val addresses = original?.optJSONArray("address").strings()
        val ipv6 = original == null || addresses.any { ':' in it }
        val uid = Process.myUid()
        val uids = if (Settings.perAppProxyEnabled) Settings.getEffectivePerAppProxyList().map { name ->
            context.packageManager.getApplicationInfo(name, 0).uid
        }.distinct().sorted() else emptyList()
        val appPolicy = when {
            !Settings.perAppProxyEnabled -> "global"
            Settings.getEffectivePerAppProxyMode() == Settings.PER_APP_PROXY_INCLUDE -> "whitelist"
            else -> "blacklist"
        }
        val included = if (appPolicy == "whitelist") uids.filter { it != uid && it != 0 } else emptyList()
        val excluded = (listOf(uid) + if (appPolicy == "blacklist") uids else emptyList()).distinct()
        require(appPolicy != "whitelist" || included.isNotEmpty()) { "Root whitelist has no eligible applications" }
        // Profile package policies are native Android VPN-specific. Refuse to
        // silently weaken them when replacing the transport.
        require(listOf("include_package", "exclude_package").all { key ->
            val value = original?.opt(key)
            value == null || value == JSONObject.NULL || (value is JSONArray && value.length() == 0)
        }) {
            "Use the app's per-app policy settings instead of TUN package fields for Root mode"
        }
        if (mode != ServiceMode.ROOT_TUN) {
            val unsupported = listOf("route_address", "route_exclude_address", "route_address_set", "route_exclude_address_set",
                "include_uid", "exclude_uid", "include_interface", "exclude_interface", "include_android_user")
            require(unsupported.none { original?.has(it) == true }) {
                "This profile uses TUN-only capture policies. Use Root TUN to preserve them, or edit a separate profile."
            }
        }
        val occupied = inbounds.map { it.optInt("listen_port") }.toMutableSet()
        val apiPort = port(occupied).also { occupied.add(it) }
        val capturePort = port(occupied).also { occupied.add(it) }
        val bridgePort = port(occupied)
        val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }

        val rootInbound = when (mode) {
            ServiceMode.ROOT_TUN -> (original?.let { JSONObject(it.toString()) } ?: obj(
                "type" to "tun", "tag" to tag, "address" to arr(listOf("172.19.0.1/30", "fdfe:dcba:9876::1/126")),
                "mtu" to 1500, "dns_mode" to "hijack",
            )).apply {
                // sing-tun 1.15 uses its native TCP/IP stack by default.
                remove("stack")
                put("interface_name", INTERFACE)
                put("auto_route", true)
                put("auto_redirect", true)
                remove("platform")
                remove("include_package")
                remove("exclude_package")
                if (shared.isNotEmpty()) {
                    require(!has("exclude_interface")) { "Remove profile exclude_interface before enabling hotspot sharing" }
                    put("include_interface", arr((listOf("lo") + optJSONArray("include_interface").strings() + shared).distinct()))
                } else if (!has("include_interface") && !has("exclude_interface")) put("include_interface", arr(listOf("lo")))
                if (appPolicy != "global") {
                    require(!has("include_uid") && !has("exclude_uid")) { "Do not combine profile UID policy with app policy" }
                    if (included.isNotEmpty()) put("include_uid", arr(included))
                }
                val old = opt("exclude_uid")
                val combined = JSONArray()
                when (old) {
                    is JSONArray -> for (i in 0 until old.length()) combined.put(old.get(i))
                    is Number -> combined.put(old)
                    is String -> combined.put(old)
                }
                excluded.forEach { combined.put(it) }
                put("exclude_uid", combined)
            }
            ServiceMode.ROOT_TPROXY -> obj("type" to "tproxy", "tag" to tag,
                "listen" to if (ipv6) "::" else "0.0.0.0", "listen_port" to capturePort)
            ServiceMode.ROOT_TUN2SOCKS, ServiceMode.ROOT_BPF2SOCKS -> obj(
                "type" to "socks", "tag" to tag, "listen" to "127.0.0.1", "listen_port" to capturePort)
            ServiceMode.ROOT_EBPF -> obj("type" to "ebpf", "tag" to tag, "local" to obj(
                "enabled" to true, "data_plane" to "cgroup", "dns_mode" to "hijack",
                "ipv6" to ipv6, "bypass_private_address" to true,
                "exclude_uid" to arr(excluded),
            ).apply { if (included.isNotEmpty()) put("include_uid", arr(included)) }).apply {
                if (shared.isNotEmpty()) put("shared", obj("enabled" to true, "data_plane" to "packet_rewrite",
                    "dns_mode" to "hijack", "interface" to arr(shared), "ipv6" to ipv6,
                    "bypass_private_address" to true))
            }
            else -> error("Unsupported Root mode")
        }

        // Preserve the original inbound position and tag so routing references,
        // outbound groups and remote rule sets keep their original meaning.
        val nextInbounds = if (original == null) inbounds + rootInbound
            else inbounds.map { if (it === original) rootInbound else it }
        root.put("inbounds", arr(nextInbounds))
        // Only the private authenticated local API is app-managed.
        val services = root.optJSONArray("services").objects().filterNot { it.optString("type") == "api" }
        root.put("services", arr(services + obj(
            "type" to "api", "tag" to "syj-root-api", "listen" to "127.0.0.1", "listen_port" to apiPort,
            "secret" to secret, "dashboard" to false,
        )))
        // The Root executable owns actual network routing; retain the full
        // outbound/DNS/route configuration and do not rewrite the saved profile.
        if (enhance) {
            require(root.optJSONObject("dns") != null) { "DNS enhancement requires a DNS configuration" }
            val route = root.optJSONObject("route") ?: JSONObject()
            val rules = route.optJSONArray("rules").objects()
            // AsteriskBOX puts a port-53 hijack rule ahead of its normal routing
            // when local DNS is enabled. Restrict ours to the managed capture inbound.
            route.put("rules", arr(listOf(obj("inbound" to arr(listOf(tag)), "port" to 53,
                "action" to "hijack-dns")) + rules))
            root.put("route", route)
        }
        val coreConfig = File(dir, "config.json")
        val coreContent = root.toString()
        writePrivate(coreConfig, coreContent)
        val generation = (java.nio.ByteBuffer.wrap(java.security.MessageDigest.getInstance("SHA-256")
            .digest(coreContent.toByteArray(Charsets.UTF_8))).long and Long.MAX_VALUE).coerceAtLeast(1L)

        val coreManaged = mode == ServiceMode.ROOT_TUN || mode == ServiceMode.ROOT_EBPF
        val wifiRule = obj("enabled" to false, "ssids" to arr(), "bssids" to arr())
        val helper = when (mode) {
            ServiceMode.ROOT_TUN2SOCKS -> obj(
                "type" to "hev-socks5-tunnel", "executablePath" to executable("libhev-socks5-tunnel-cli.so"),
                "socksHost" to "127.0.0.1", "socksPort" to capturePort, "tunnelName" to INTERFACE,
                "mtu" to 1500, "ipv4Address" to "172.19.0.1", "ipv6Address" to if (ipv6 || enhance) "fdfe:dcba:9876::1" else null,
                "multiQueue" to true, "tcpFastOpen" to true,
                "tcpReadWriteTimeoutMilliseconds" to 300000, "udpReadWriteTimeoutMilliseconds" to 60000)
            ServiceMode.ROOT_BPF2SOCKS -> obj(
                "type" to "bpf2socks", "executablePath" to executable("libbpf2socks.so"),
                "bridgeListenAddress" to "0.0.0.0", "bridgePort" to bridgePort, "socksHost" to "127.0.0.1",
                "socksPort" to capturePort, "workerCount" to 0, "tcpBufferSize" to 0, "maxTcpSessions" to 4096,
                "connectTimeoutMilliseconds" to 10000, "tcpIdleTimeoutMilliseconds" to 0,
                "udpSocketBufferSize" to 524288, "udpBatchSize" to 32, "maxUdpSessions" to 4096,
                "maxUdpBindings" to 16384, "udpIdleTimeoutMilliseconds" to 60000,
                "maxUdpPendingBytes" to 67108864, "dnsTransactionTimeoutMilliseconds" to 60000)
            else -> null
        }
        val daemon = obj(
            "schemaVersion" to 7, "owner" to "asteriskbox", "coreType" to "sing-box", "mode" to wireMode,
            "coreExecutablePath" to core, "coreConfigPath" to coreConfig.absolutePath,
            "statePath" to File(dir, "asteriskd.state").absolutePath,
            "logPath" to File(logs, "asteriskd.log").absolutePath,
            "core" to obj("workingDirectory" to work.absolutePath, "readinessTimeoutMilliseconds" to 45000, "ageSecretKey" to null),
            "network" to obj(
                "enableIpv6" to ipv6, "disableSystemIpv6" to false, "enableLocalDns" to enhance,
                "enableFakeDns" to false, "fakeDnsIpv4Pool" to null, "ignoredInterfaces" to arr(),
                "virtualInterfaces" to arr(if (mode == ServiceMode.ROOT_TUN2SOCKS) listOf(INTERFACE) else emptyList()),
                "hotspotInterfaces" to arr(if (mode == ServiceMode.ROOT_EBPF) emptyList() else shared), "proxyPrivateCidrs" to arr(),
                "bypassPrivateCidrs" to arr(if (coreManaged) emptyList() else
                    listOf("127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16") +
                        (if (ipv6) listOf("::1/128", "fc00::/7", "fe80::/10") else emptyList())),
                "appPolicy" to obj("mode" to if (coreManaged) "global" else appPolicy,
                    "uids" to arr(if (coreManaged || appPolicy == "global") emptyList() else uids),
                    "bypassUids" to arr(if (coreManaged) emptyList() else listOf(uid)),
                    "directCidrPathV4" to null, "directCidrPathV6" to null)),
            "modeOptions" to obj("transparentPort" to if (mode == ServiceMode.ROOT_TPROXY) capturePort else null,
                "tunnelName" to if (mode == ServiceMode.ROOT_TUN) INTERFACE else null),
            "matcher" to null, "helper" to helper,
            "serviceControl" to obj("enabled" to schedule,
                "schedule" to obj("enabled" to schedule, "startCron" to if (schedule) Settings.rootStartCron.trim() else "",
                    "stopCron" to if (schedule) Settings.rootStopCron.trim() else ""),
                "wifi" to obj("enabled" to false, "connectStart" to wifiRule, "connectStop" to wifiRule,
                    "disconnectStart" to wifiRule, "disconnectStop" to wifiRule),
                "keyguard" to obj("enabled" to false, "lockStart" to false, "lockStop" to false,
                    "unlockStart" to false, "unlockStop" to false)),
            "dnsEnhancement" to if (enhance) obj("required" to true, "consumerVersion" to 2,
                "coreDnsGeneration" to generation) else null, "runtimeEventReceiver" to null)
        val daemonConfig = File(dir, "asteriskd.json")
        writePrivate(daemonConfig, daemon.toString())
        return Prepared(daemonConfig, RemoteServer(name = "Local Root", url = "127.0.0.1:$apiPort", secret = secret), wireMode)
    }

    private fun writePrivate(file: File, content: String) {
        val temporary = File.createTempFile(".config-", ".tmp", file.parentFile)
        try {
            temporary.setReadable(false, false)
            temporary.setWritable(false, false)
            check(temporary.setReadable(true, true) && temporary.setWritable(true, true))
            temporary.writeText(content)
            check(temporary.renameTo(file)) { "Cannot publish Root configuration" }
        } finally { temporary.delete() }
    }
}

package io.nekohasekai.sfa.constant

object ServiceMode {
    const val NORMAL = "normal"
    const val VPN = "vpn"
    const val ROOT_TUN = "root_tun"
    const val ROOT_TPROXY = "root_tproxy"
    const val ROOT_TUN2SOCKS = "root_tun2socks"
    const val ROOT_EBPF = "root_ebpf"
    const val ROOT_BPF2SOCKS = "root_bpf2socks"

    val rootModes = listOf(ROOT_TUN, ROOT_TPROXY, ROOT_TUN2SOCKS, ROOT_EBPF, ROOT_BPF2SOCKS)
    fun isRoot(mode: String) = mode in rootModes
    fun daemonMode(mode: String): String {
        require(isRoot(mode)) { "Unsupported Root mode" }
        return mode.removePrefix("root_")
    }
}

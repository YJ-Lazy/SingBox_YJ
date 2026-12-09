package io.nekohasekai.sfa.utils

import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.RemoteConnectionOptions
import io.nekohasekai.sfa.database.RemoteServer

object CommandTarget {
    private val access = Any()
    private var activeRemoteServer: RemoteServer? = null
    private var activeRootServer: RemoteServer? = null
    private var sharedTarget: RemoteServer? = null

    fun localRootServer(): RemoteServer? = synchronized(access) { activeRootServer }

    fun setRootServer(server: RemoteServer?) {
        val previous = synchronized(access) {
            activeRootServer = server
            val client = sharedRemoteClient
            sharedRemoteClient = null
            sharedTarget = null
            client
        }
        previous?.let { runCatching { it.disconnect() } }
    }

    fun connectionServer(localOnly: Boolean): RemoteServer? = synchronized(access) {
        (if (localOnly) null else activeRemoteServer) ?: activeRootServer
    }

    // One gRPC channel per remote session: standalone calls reuse it instead of
    // paying a TCP+TLS handshake (and leaking the connection) on every action.
    private var sharedRemoteClient: io.nekohasekai.libbox.CommandClient? = null

    val remoteServer: RemoteServer?
        get() = synchronized(access) { activeRemoteServer }

    val isRemote: Boolean
        get() = remoteServer != null

    fun setRemoteServer(server: RemoteServer?) {
        val previousClient: io.nekohasekai.libbox.CommandClient?
        synchronized(access) {
            previousClient = sharedRemoteClient
            sharedRemoteClient = null
            sharedTarget = null
            activeRemoteServer = server
        }
        previousClient?.apply {
            runCatching {
                disconnect()
            }
        }
    }

    fun libboxOptions(server: RemoteServer): RemoteConnectionOptions {
        val options = RemoteConnectionOptions()
        options.setURL(RemoteServer.connectURL(server.url))
        options.secret = server.secret
        return options
    }

    // Returns a client for one-shot calls and streamed sessions. In remote mode the
    // client is shared for the whole session — callers must not disconnect it.
    fun standaloneClient(): io.nekohasekai.libbox.CommandClient = synchronized(access) {
        val server = activeRemoteServer ?: activeRootServer ?: return Libbox.newStandaloneCommandClient()
        if (sharedTarget === server) sharedRemoteClient?.let { return it }
        sharedRemoteClient?.let { runCatching { it.disconnect() } }
        val client = Libbox.newStandaloneRemoteCommandClient(libboxOptions(server))
        sharedTarget = server
        sharedRemoteClient = client
        client
    }

    // Returns a dedicated client owned by the caller, who is responsible for
    // disconnecting it (e.g. the SSH terminal closes its client on session end).
    fun ownedStandaloneClient(): io.nekohasekai.libbox.CommandClient {
        val server = connectionServer(false) ?: return Libbox.newStandaloneCommandClient()
        return Libbox.newStandaloneRemoteCommandClient(libboxOptions(server))
    }
}

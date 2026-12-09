package io.nekohasekai.sfa.utils

import android.content.Context
import android.content.pm.PackageInfo
import android.util.Log
import android.os.RemoteException
import io.nekohasekai.sfa.bg.ParceledListSlice
import io.nekohasekai.sfa.xposed.HookStatusKeys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object HookStatusClient {
    data class Status(val active: Boolean, val lastPatchedAt: Long, val version: Int, val systemPid: Int)

    private val statusFlow = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = statusFlow

    @Volatile
    private var appContext: Context? = null

    fun register(context: Context) {
        appContext = context.applicationContext
        refresh()
    }

    // A separately installed upstream module may legitimately reject this
    // application's package or signature. Treat it as unavailable, never bypass
    // the server's authorization or crash the UI while querying it.
    private inline fun <T> queryOrNull(block: () -> T): T? = try {
        block()
    } catch (e: SecurityException) {
        Log.w("HookStatusClient", "Privileged module denied access", e)
        null
    } catch (e: RemoteException) {
        Log.w("HookStatusClient", "Privileged module unavailable", e)
        null
    } catch (e: RuntimeException) {
        Log.w("HookStatusClient", "Invalid privileged module response", e)
        null
    }

    fun refresh() {
        val context = appContext ?: return
        statusFlow.value = queryOrNull {
            val binder = ConnectivityBinderUtils.getBinder(context) ?: return@queryOrNull null
            ConnectivityBinderUtils.withParcel { data, reply ->
                data.writeInterfaceToken(HookStatusKeys.DESCRIPTOR)
                if (!binder.transact(HookStatusKeys.TRANSACTION_STATUS, data, reply, 0)) {
                    return@withParcel null
                }
                reply.readException()
                Status(
                    active = reply.readInt() != 0,
                    lastPatchedAt = reply.readLong(),
                    version = reply.readInt(),
                    systemPid = reply.readInt(),
                )
            }
        }
    }

    fun getInstalledPackages(context: Context, flags: Long, userId: Int): List<PackageInfo>? = queryOrNull {
        val binder = ConnectivityBinderUtils.getBinder(context) ?: return@queryOrNull null
        ConnectivityBinderUtils.withParcel { data, reply ->
            data.writeInterfaceToken(HookStatusKeys.DESCRIPTOR)
            data.writeLong(flags)
            data.writeInt(userId)
            if (!binder.transact(HookStatusKeys.TRANSACTION_GET_INSTALLED_PACKAGES, data, reply, 0)) {
                return@withParcel null
            }
            reply.readException()
            val slice = ParceledListSlice.CREATOR.createFromParcel(reply, PackageInfo::class.java.classLoader)
            @Suppress("UNCHECKED_CAST")
            (slice as ParceledListSlice<PackageInfo>).list
        }
    }
}

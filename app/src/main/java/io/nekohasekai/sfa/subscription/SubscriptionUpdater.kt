package io.nekohasekai.sfa.subscription

import android.util.AtomicFile
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.database.TypedProfile
import io.nekohasekai.sfa.utils.HTTPClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Date
import java.util.UUID

class SubscriptionValidationException(cause: Exception) :
    Exception(cause.message ?: "Invalid sing-box configuration", cause)

object SubscriptionUpdater {
    private val lock = Mutex()
    private fun snapshot(profile: Profile) = File(profile.typed.path + ".original.json")
    private fun statusFile(profile: Profile) = File(profile.typed.path + ".override-status.json")
    private fun read(file: File): ByteArray? = if (file.exists() || File(file.path + ".bak").exists()) AtomicFile(file).readFully() else null

    private fun write(file: File, data: ByteArray?) {
        val atomic = AtomicFile(file)
        if (data == null) { atomic.delete(); return }
        val stream = atomic.startWrite()
        try {
            stream.write(data)
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }

    private fun cachedRaw(profile: Profile): String? {
        val data = read(snapshot(profile)) ?: return null
        val obj = Json.parseToJsonElement(data.toString(Charsets.UTF_8)).jsonObject
        if (obj["url"]?.jsonPrimitive?.content != profile.typed.remoteURL) return null
        return obj["raw"]?.jsonPrimitive?.content
    }

    private fun fetch(profile: Profile): String = HTTPClient().use { it.getString(profile.typed.remoteURL) }

    data class ExecutionStatus(val time: Long, val success: Boolean)

    fun status(profile: Profile): ExecutionStatus? = runCatching {
        val data = read(statusFile(profile)) ?: return null
        val obj = Json.parseToJsonElement(data.toString(Charsets.UTF_8)).jsonObject
        ExecutionStatus(
            obj.getValue("time").jsonPrimitive.content.toLong(),
            obj.getValue("success").jsonPrimitive.content == "true",
        )
    }.getOrNull()

    private fun recordStatus(profile: Profile, success: Boolean) {
        runCatching {
            val record = JsonObject(mapOf(
                "time" to JsonPrimitive(System.currentTimeMillis()),
                "success" to JsonPrimitive(success),
            ))
            write(statusFile(profile), record.toString().toByteArray(Charsets.UTF_8))
        }
    }

    private suspend fun tracked(profile: Profile, operation: suspend () -> Profile): Profile {
        try {
            val result = operation()
            recordStatus(result, true)
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordStatus(profile, false)
            throw e
        }
    }

    // Save a provider snapshot at first import, before the profile becomes selectable.
    fun saveInitial(
        profile: Profile,
        raw: String,
        overrideMode: Int = TypedProfile.OVERRIDE_NONE,
    ) {
        require(raw.toByteArray(Charsets.UTF_8).size <= OverrideEngine.MAX_CONFIG) {
            "Subscription exceeds 4 MiB"
        }
        val effective = when (overrideMode) {
            TypedProfile.OVERRIDE_NONE -> raw
            TypedProfile.OVERRIDE_BUILT_IN -> {
                val template = Application.application.assets.open("subscription/star-v7.json")
                    .bufferedReader().use { it.readText() }
                OverrideEngine.builtin(raw, template, profile.name)
            }
            else -> error("Only the built-in rewrite can be selected while creating a new remote profile")
        }
        // Validate the rewritten/effective config, not the legacy provider payload.
        Libbox.checkConfig(effective)
        val record = JsonObject(mapOf("url" to JsonPrimitive(profile.typed.remoteURL), "raw" to JsonPrimitive(raw)))
        write(snapshot(profile), record.toString().toByteArray(Charsets.UTF_8))
        write(File(profile.typed.path), effective.toByteArray(Charsets.UTF_8))
        profile.typed.subscriptionOverrideMode = overrideMode
    }

    suspend fun refresh(id: Long): Profile = lock.withLock {
        val profile = ProfileManager.get(id) ?: error("Profile not found")
        require(profile.typed.type == TypedProfile.Type.Remote)
        tracked(profile) {
            val script = if (profile.typed.subscriptionOverrideMode == TypedProfile.OVERRIDE_CUSTOM) {
                val file = File(profile.typed.customOverrideScriptPath)
                require(file.isFile && file.length() <= OverrideEngine.MAX_SCRIPT) { "Invalid custom script file" }
                file.readText()
            } else ""
            apply(profile, fetch(profile), profile.typed.subscriptionOverrideMode, script, false)
        }
    }

    /**
     * Retry a failed subscription with the built-in 星 v7 rewrite using a fresh provider response.
     * This intentionally switches the profile's future update mode to the built-in rewrite.
     */
    suspend fun rewriteWithBuiltin(id: Long): Profile = lock.withLock {
        val profile = ProfileManager.get(id) ?: error("Profile not found")
        require(profile.typed.type == TypedProfile.Type.Remote)
        tracked(profile) {
            apply(profile, fetch(profile), TypedProfile.OVERRIDE_BUILT_IN, "", false)
        }
    }

    suspend fun configure(id: Long, mode: Int, script: String): Profile = lock.withLock {
        val profile = ProfileManager.get(id) ?: error("Profile not found")
        require(profile.typed.type == TypedProfile.Type.Remote)
        require(mode in TypedProfile.OVERRIDE_NONE..TypedProfile.OVERRIDE_CUSTOM)
        if (mode == TypedProfile.OVERRIDE_NONE && profile.typed.subscriptionOverrideMode == mode) return@withLock profile
        tracked(profile) {
            // Always use a provider snapshot, never the previous transformed result.
            val raw = cachedRaw(profile) ?: fetch(profile)
            apply(profile, raw, mode, script, true)
        }
    }

    private suspend fun apply(profile: Profile, raw: String, mode: Int, script: String, changing: Boolean): Profile {
        if (mode != TypedProfile.OVERRIDE_NONE) require(raw.toByteArray(Charsets.UTF_8).size <= OverrideEngine.MAX_CONFIG) { "Subscription exceeds 4 MiB" }
        require(script.toByteArray(Charsets.UTF_8).size <= OverrideEngine.MAX_SCRIPT) { "Script exceeds 256 KiB" }
        val effective = when (mode) {
            TypedProfile.OVERRIDE_NONE -> raw
            TypedProfile.OVERRIDE_BUILT_IN -> OverrideEngine.builtin(raw,
                Application.application.assets.open("subscription/star-v7.json").bufferedReader().use { it.readText() },
                profile.name)
            TypedProfile.OVERRIDE_CUSTOM -> OverrideEngine.custom(raw, script)
            else -> error("Unknown override mode")
        }
        try {
            Libbox.checkConfig(effective)
        } catch (e: Exception) {
            throw SubscriptionValidationException(e)
        }
        val active = File(profile.typed.path)
        val original = snapshot(profile)
        val beforeActive = read(active)
        val beforeRaw = read(original)
        val bytes = effective.toByteArray(Charsets.UTF_8)
        val changed = beforeActive?.contentEquals(bytes) != true
        val oldScript = profile.typed.customOverrideScriptPath
        val oldMode = profile.typed.subscriptionOverrideMode
        val oldUpdated = profile.typed.lastUpdated
        var newScript: File? = null
        withContext(NonCancellable) {
            try {
                if (changing && mode == TypedProfile.OVERRIDE_CUSTOM) {
                    val dir = File(Application.application.filesDir, "subscription-scripts").apply { mkdirs() }
                    val candidate = File(dir, "profile-" + profile.id + "-" + UUID.randomUUID() + ".json")
                    newScript = candidate
                    write(candidate, script.toByteArray(Charsets.UTF_8))
                    profile.typed.customOverrideScriptPath = candidate.absolutePath
                }
                val rawRecord = JsonObject(mapOf("url" to JsonPrimitive(profile.typed.remoteURL), "raw" to JsonPrimitive(raw)))
                write(original, rawRecord.toString().toByteArray(Charsets.UTF_8))
                if (changed) write(active, bytes)
                profile.typed.subscriptionOverrideMode = mode
                if (!changing) profile.typed.lastUpdated = Date()
                check(ProfileManager.updateSubscription(profile) == 1) { "Profile update failed" }
            } catch (e: Exception) {
                runCatching { write(active, beforeActive) }.onFailure { e.addSuppressed(it) }
                runCatching { write(original, beforeRaw) }.onFailure { e.addSuppressed(it) }
                profile.typed.subscriptionOverrideMode = oldMode
                profile.typed.customOverrideScriptPath = oldScript
                profile.typed.lastUpdated = oldUpdated
                newScript?.delete()
                throw e
            }
            newScript?.let { committed ->
                if (oldScript.isNotEmpty() && oldScript != committed.absolutePath) {
                    val previous = File(oldScript)
                    if (previous.parentFile == committed.parentFile) previous.delete()
                }
            }
        }
        if (changed && profile.id == Settings.selectedProfile) {
            runCatching { Libbox.newStandaloneCommandClient().serviceReload() }
        }
        return profile
    }
}

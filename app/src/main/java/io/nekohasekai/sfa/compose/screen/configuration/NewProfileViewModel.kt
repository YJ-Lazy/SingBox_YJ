package io.nekohasekai.sfa.compose.screen.configuration

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.TypedProfile
import io.nekohasekai.sfa.utils.HTTPClient
import io.nekohasekai.sfa.subscription.OverrideEngine
import io.nekohasekai.sfa.subscription.SubscriptionUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.Date

data class NewProfileUiState(
    val name: String = "",
    val profileType: ProfileType = ProfileType.Local,
    val profileSource: ProfileSource = ProfileSource.CreateNew,
    // Remote profile fields
    val remoteUrl: String = "",
    val autoUpdate: Boolean = true,
    val isRewriting: Boolean = false,
    val rewriteReady: Boolean = false,
    val rewriteMessage: String? = null,
    val preparedRemoteRaw: String? = null,
    val preparedRemoteUrl: String? = null,
    val autoUpdateInterval: Int = 60,
    // File import
    val importUri: Uri? = null,
    val importFileName: String? = null,
    // QRS import
    val qrsData: ByteArray? = null,
    // State
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val isSuccess: Boolean = false,
    val createdProfile: Profile? = null,
    // Field errors
    val nameError: String? = null,
    val remoteUrlError: String? = null,
    val importError: String? = null,
)

enum class ProfileType {
    Local,
    Remote,
}

enum class ProfileSource {
    CreateNew,
    Import,
}

class NewProfileViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(NewProfileUiState())
    val uiState: StateFlow<NewProfileUiState> = _uiState.asStateFlow()

    fun initializeFromQRImport(name: String?, url: String?) {
        if (name != null && url != null) {
            _uiState.update {
                it.copy(
                    name = name,
                    profileType = ProfileType.Remote,
                    remoteUrl = url,
                )
            }
        }
    }

    fun initializeFromQRSImport(name: String?, qrsData: ByteArray) {
        _uiState.update {
            it.copy(
                name = name ?: "",
                profileType = ProfileType.Local,
                profileSource = ProfileSource.Import,
                qrsData = qrsData,
            )
        }
    }

    fun updateName(name: String) {
        _uiState.update {
            it.copy(
                name = name,
                nameError = if (name.isNotBlank()) null else it.nameError,
                rewriteReady = false,
                rewriteMessage = null,
                preparedRemoteRaw = null,
                preparedRemoteUrl = null,
            )
        }
    }

    fun updateProfileType(type: ProfileType) {
        _uiState.update {
            it.copy(
                profileType = type,
                rewriteReady = false,
                rewriteMessage = null,
                preparedRemoteRaw = null,
                preparedRemoteUrl = null,
            )
        }
    }

    fun updateProfileSource(source: ProfileSource) {
        _uiState.update {
            it.copy(
                profileSource = source,
                importError = null, // Clear import error when changing source
            )
        }
    }

    fun updateRemoteUrl(url: String) {
        _uiState.update {
            it.copy(
                remoteUrl = url,
                remoteUrlError = if (url.isNotBlank()) null else it.remoteUrlError,
                rewriteReady = false,
                rewriteMessage = null,
                preparedRemoteRaw = null,
                preparedRemoteUrl = null,
            )
        }
    }

    /**
     * Fetches a remote sing-box subscription, applies the built-in 星 v7 rewrite,
     * and validates the rewritten result against the bundled 1.15 core before
     * allowing the user to create the profile.
     */
    fun rewriteRemoteSubscription() {
        val state = _uiState.value
        val context = getApplication<Application>()
        if (state.remoteUrl.isBlank()) {
            _uiState.update { it.copy(remoteUrlError = context.getString(R.string.profile_input_required)) }
            return
        }
        if (state.name.isBlank()) {
            _uiState.update { it.copy(nameError = context.getString(R.string.profile_input_required)) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRewriting = true,
                    rewriteReady = false,
                    rewriteMessage = null,
                    preparedRemoteRaw = null,
                    preparedRemoteUrl = null,
                )
            }
            try {
                val raw = withContext(Dispatchers.IO) {
                    HTTPClient().use { it.getString(state.remoteUrl) }
                        .also { require(it.isNotBlank()) { context.getString(R.string.error_empty_configuration) } }
                }
                withContext(Dispatchers.IO) {
                    val template = context.assets.open("subscription/star-v7.json")
                        .bufferedReader().use { it.readText() }
                    val rewritten = OverrideEngine.builtin(raw, template, state.name)
                    Libbox.checkConfig(rewritten)
                }
                _uiState.update { current ->
                    if (current.remoteUrl != state.remoteUrl || current.name != state.name) {
                        current.copy(
                            isRewriting = false,
                            rewriteReady = false,
                            rewriteMessage = context.getString(R.string.subscription_rewrite_stale),
                        )
                    } else {
                        current.copy(
                            isRewriting = false,
                            rewriteReady = true,
                            rewriteMessage = context.getString(R.string.subscription_rewrite_success),
                            preparedRemoteRaw = raw,
                            preparedRemoteUrl = state.remoteUrl,
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isRewriting = false,
                        rewriteReady = false,
                        rewriteMessage = context.getString(
                            R.string.subscription_rewrite_failed,
                            e.message ?: context.getString(R.string.error_invalid_configuration, ""),
                        ),
                        preparedRemoteRaw = null,
                        preparedRemoteUrl = null,
                    )
                }
            }
        }
    }

    fun updateAutoUpdate(enabled: Boolean) {
        _uiState.update { it.copy(autoUpdate = enabled) }
    }

    fun updateAutoUpdateInterval(interval: String) {
        val intValue = interval.toIntOrNull() ?: 60
        _uiState.update { it.copy(autoUpdateInterval = intValue.coerceAtLeast(15)) }
    }

    fun setImportUri(uri: Uri, fileName: String?) {
        _uiState.update {
            it.copy(
                importUri = uri,
                importFileName = fileName,
                importError = null, // Clear error when file is selected
                name =
                if (it.name.isEmpty()) {
                    fileName?.substringBeforeLast(".") ?: "Imported Profile"
                } else {
                    it.name
                },
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun validateAndCreateProfile(): Boolean {
        val state = _uiState.value
        val context = getApplication<Application>()
        if (state.isRewriting) return false

        // Clear previous errors
        _uiState.update {
            it.copy(
                nameError = null,
                remoteUrlError = null,
                importError = null,
            )
        }

        var hasError = false

        // Validate name
        if (state.name.isBlank()) {
            _uiState.update { it.copy(nameError = context.getString(R.string.profile_input_required)) }
            hasError = true
        }

        // Validate based on profile type
        when (state.profileType) {
            ProfileType.Local -> {
                if (state.profileSource == ProfileSource.Import && state.importUri == null && state.qrsData == null) {
                    _uiState.update { it.copy(importError = context.getString(R.string.profile_input_required)) }
                    hasError = true
                }
            }
            ProfileType.Remote -> {
                if (state.remoteUrl.isBlank()) {
                    _uiState.update { it.copy(remoteUrlError = context.getString(R.string.profile_input_required)) }
                    hasError = true
                }
            }
        }

        if (hasError) {
            return false
        }

        // If validation passes, create the profile
        createProfile()
        return true
    }

    private fun createProfile() {
        viewModelScope.launch {
            val state = _uiState.value
            _uiState.update { it.copy(isSaving = true, errorMessage = null) }

            try {
                val profile =
                    withContext(Dispatchers.IO) {
                        when (state.profileType) {
                            ProfileType.Local -> createLocalProfile(state)
                            ProfileType.Remote -> createRemoteProfile(state)
                        }
                    }

                _uiState.update {
                    it.copy(
                        isSaving = false,
                        isSuccess = true,
                        createdProfile = profile,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = e.message ?: "Unknown error",
                    )
                }
            }
        }
    }

    private suspend fun createLocalProfile(state: NewProfileUiState): Profile {
        val context = getApplication<Application>()
        val typedProfile =
            TypedProfile().apply {
                type = TypedProfile.Type.Local
            }

        val profile =
            Profile(name = state.name, typed = typedProfile).apply {
                userOrder = ProfileManager.nextOrder()
            }

        val fileID = ProfileManager.nextFileID()
        val configDirectory = File(context.filesDir, "configs").also { it.mkdirs() }
        val configFile = File(configDirectory, "$fileID.json")
        typedProfile.path = configFile.path

        // Get config content
        val configContent =
            when (state.profileSource) {
                ProfileSource.CreateNew -> "{}"
                ProfileSource.Import -> {
                    if (state.qrsData != null) {
                        val content = Libbox.decodeProfileContent(state.qrsData)
                        content.config
                    } else {
                        state.importUri?.let { uri ->
                            val sourceURL = uri.toString()
                            when {
                                sourceURL.startsWith("content://") -> {
                                    val inputStream = context.contentResolver.openInputStream(uri) as InputStream
                                    inputStream.use { it.bufferedReader().readText() }
                                }
                                sourceURL.startsWith("file://") -> {
                                    File(Uri.parse(sourceURL).path!!).readText()
                                }
                                sourceURL.startsWith("http://") || sourceURL.startsWith("https://") -> {
                                    HTTPClient().use { it.getString(sourceURL) }
                                }
                                else -> throw Exception("Unsupported source: $sourceURL")
                            }
                        } ?: "{}"
                    }
                }
            }

        // Validate config
        Libbox.checkConfig(configContent)
        configFile.writeText(configContent)

        // Create profile in database and select it
        ProfileManager.create(profile, andSelect = true)

        return profile
    }

    private suspend fun createRemoteProfile(state: NewProfileUiState): Profile {
        val context = getApplication<Application>()
        val typedProfile =
            TypedProfile().apply {
                type = TypedProfile.Type.Remote
                remoteURL = state.remoteUrl
                autoUpdate = state.autoUpdate
                autoUpdateInterval = state.autoUpdateInterval
                lastUpdated = Date()
            }

        val profile =
            Profile(name = state.name, typed = typedProfile).apply {
                userOrder = ProfileManager.nextOrder()
            }

        val fileID = ProfileManager.nextFileID()
        val configDirectory = File(context.filesDir, "configs").also { it.mkdirs() }
        val configFile = File(configDirectory, "$fileID.json")
        typedProfile.path = configFile.path

        // Reuse the exact response that was previewed by the rewrite button.
        // Without an explicit rewrite action, preserve the provider response as-is.
        val prepared = state.rewriteReady && state.preparedRemoteUrl == state.remoteUrl
        val content = if (prepared) {
            state.preparedRemoteRaw ?: error("Rewritten subscription preview expired")
        } else {
            HTTPClient().use { it.getString(state.remoteUrl) }
        }
        val overrideMode = if (prepared) TypedProfile.OVERRIDE_BUILT_IN else TypedProfile.OVERRIDE_NONE
        SubscriptionUpdater.saveInitial(profile, content, overrideMode)

        // Create profile in database and select it
        ProfileManager.create(profile, andSelect = true)

        return profile
    }
}

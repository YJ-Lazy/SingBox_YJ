package io.nekohasekai.sfa.compose.screen.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar
import io.nekohasekai.sfa.database.Profile
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.TypedProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import io.nekohasekai.sfa.subscription.SubscriptionUpdater
import io.nekohasekai.sfa.subscription.OverrideEngine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionScriptScreen(
    profileId: Long,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<Profile?>(null) }
    var mode by remember { mutableIntStateOf(TypedProfile.OVERRIDE_NONE) }
    var script by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var executionStatus by remember { mutableStateOf<SubscriptionUpdater.ExecutionStatus?>(null) }

    LaunchedEffect(profileId) {
        try {
            val loaded = withContext(Dispatchers.IO) { ProfileManager.get(profileId) }
            profile = loaded
            if (loaded != null) {
                executionStatus = withContext(Dispatchers.IO) { SubscriptionUpdater.status(loaded) }
                mode = loaded.typed.subscriptionOverrideMode
                script = withContext(Dispatchers.IO) {
                    loaded.typed.customOverrideScriptPath
                        .takeIf { it.isNotBlank() }
                        ?.let { File(it) }
                        ?.takeIf { it.isFile }
                        ?.readText()
                        .orEmpty()
                }
            }
        } catch (e: Exception) {
            errorMessage = e.message
        } finally {
            isLoading = false
        }
    }

    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                                val buffer = CharArray(4096)
                                val result = StringBuilder()
                                while (true) {
                                    val count = reader.read(buffer)
                                    if (count < 0) break
                                    require(result.length + count <= OverrideEngine.MAX_SCRIPT) { "Script exceeds size limit" }
                                    result.append(buffer, 0, count)
                                }
                                result.toString().also { require(it.toByteArray(Charsets.UTF_8).size <= OverrideEngine.MAX_SCRIPT) }
                            }
                                ?: error(context.getString(R.string.subscription_script_file_error))
                        }
                    }.onSuccess {
                        script = it
                        mode = TypedProfile.OVERRIDE_CUSTOM
                        errorMessage = null
                    }.onFailure {
                        errorMessage = it.message
                    }
                }
            }
        }

    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri)?.use {
                                it.write(script.toByteArray(Charsets.UTF_8))
                            } ?: error(context.getString(R.string.subscription_script_file_error))
                        }
                    }.onSuccess {
                        android.widget.Toast.makeText(context, R.string.subscription_script_exported, android.widget.Toast.LENGTH_SHORT).show()
                    }.onFailure {
                        errorMessage = it.message
                    }
                }
            }
        }

    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.subscription_scripts)) },
            navigationIcon = {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.content_description_back),
                    )
                }
            },
        )
    }

    val scaffoldPadding = LocalScaffoldPadding.current
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .verticalScroll(rememberScrollState())
                .padding(
                    top = scaffoldPadding.calculateTopPadding() + 8.dp,
                    bottom = scaffoldPadding.calculateBottomPadding() + 16.dp,
                )
                .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (isLoading) {
            Text(stringResource(R.string.loading), modifier = Modifier.padding(16.dp))
            return@Column
        }

        val currentProfile = profile
        if (currentProfile == null) {
            Text(
                text = stringResource(R.string.subscription_script_profile_not_found),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
            )
            return@Column
        }

        Text(
            text = currentProfile.name,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.subscription_script_not_connected),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text(
                    text = stringResource(R.string.subscription_override_mode),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                OverrideModeOption(
                    title = stringResource(R.string.subscription_override_keep_original),
                    description = stringResource(R.string.subscription_override_keep_original_desc),
                    selected = mode == TypedProfile.OVERRIDE_NONE,
                    onClick = { mode = TypedProfile.OVERRIDE_NONE },
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                OverrideModeOption(
                    title = stringResource(R.string.subscription_override_builtin),
                    description = stringResource(R.string.subscription_override_builtin_desc),
                    selected = mode == TypedProfile.OVERRIDE_BUILT_IN,
                    onClick = { mode = TypedProfile.OVERRIDE_BUILT_IN },
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                OverrideModeOption(
                    title = stringResource(R.string.subscription_override_custom),
                    description = stringResource(R.string.subscription_override_custom_desc),
                    selected = mode == TypedProfile.OVERRIDE_CUSTOM,
                    onClick = { mode = TypedProfile.OVERRIDE_CUSTOM },
                )
            }
        }

        if (mode == TypedProfile.OVERRIDE_CUSTOM) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.subscription_script_editor), style = MaterialTheme.typography.titleSmall)
                    }
                    OutlinedTextField(
                        value = script,
                        onValueChange = { if (it.length <= OverrideEngine.MAX_SCRIPT) script = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 10,
                        maxLines = 18,
                        placeholder = { Text("{\"version\":1,\"patch\":{\"log\":{\"level\":\"warn\"}}}") },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            onClick = { importLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.subscription_script_import))
                        }
                        TextButton(
                            onClick = { exportLauncher.launch("profile-$profileId-override.json") },
                            enabled = script.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.subscription_script_export))
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.subscription_script_status),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = executionStatus?.let {
                        val label = if (it.success) R.string.subscription_script_execution_success else R.string.subscription_script_execution_failed
                        stringResource(label, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.time)))
                    } ?: stringResource(R.string.subscription_script_not_run),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (errorMessage != null) {
            Text(
                text = errorMessage.orEmpty(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Button(
            onClick = {
                val selectedMode = mode
                val scriptContent = script
                if (selectedMode == TypedProfile.OVERRIDE_CUSTOM && scriptContent.isBlank()) {
                    errorMessage = context.getString(R.string.subscription_script_empty)
                    return@Button
                }
                scope.launch {
                    isSaving = true
                    runCatching {
                        withContext(Dispatchers.IO) {
                            SubscriptionUpdater.configure(profileId, selectedMode, scriptContent)
                        }
                    }.onSuccess {
                        profile = it
                        executionStatus = withContext(Dispatchers.IO) { SubscriptionUpdater.status(it) }
                        errorMessage = null
                        android.widget.Toast.makeText(context, R.string.subscription_script_saved, android.widget.Toast.LENGTH_SHORT).show()
                    }.onFailure {
                        errorMessage = it.message
                        executionStatus = withContext(Dispatchers.IO) { SubscriptionUpdater.status(currentProfile) }
                    }
                    isSaving = false
                }
            },
            enabled = !isSaving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isSaving) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.size(8.dp))
            } else {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
            }
            Text(stringResource(R.string.subscription_script_save))
        }
    }
}

@Composable
private fun OverrideModeOption(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RadioButton(selected = selected, onClick = onClick)
    }
}

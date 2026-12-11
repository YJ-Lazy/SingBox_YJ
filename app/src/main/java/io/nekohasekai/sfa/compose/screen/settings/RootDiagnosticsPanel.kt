// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.screen.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.RootClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RootDiagnosticsPanel() {
    if (Build.VERSION.SDK_INT < 26) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val title = stringResource(R.string.yj_root_diagnostics)
    val unavailable = stringResource(R.string.yj_root_diagnostics_unavailable)

    fun load() {
        busy = true
        failed = false
        scope.launch {
            try {
                report = withContext(Dispatchers.IO) { RootClient.bindService().rootDiagnostics }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
                report = unavailable
            } finally {
                busy = false
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.yj_root_diagnostics_help), style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !busy, onClick = { load() }) {
                Text(stringResource(if (busy) R.string.yj_root_diagnostics_loading else R.string.yj_root_diagnostics_open))
            }
        }
    }
    report?.let { message ->
        AlertDialog(
            onDismissRequest = { report = null },
            title = { Text(title) },
            text = {
                SelectionContainer {
                    Text(message, modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Row {
                    TextButton(enabled = !failed, onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(title, message))
                    }) { Text(stringResource(R.string.yj_root_diagnostics_copy)) }
                    TextButton(enabled = !failed, onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, message)
                        }
                        context.startActivity(Intent.createChooser(intent, title))
                    }) { Text(stringResource(R.string.yj_root_diagnostics_share)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { report = null }) { Text(stringResource(android.R.string.ok)) }
            },
        )
    }
}

// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.screen.settings

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.core.content.ContextCompat
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.RootDaemonService
import io.nekohasekai.sfa.bg.RootExtraActions
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RootExtraSettings(mode: String, status: Status) {
    if (!ServiceMode.isRoot(mode)) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var schedule by remember { mutableStateOf(Settings.rootScheduleEnabled) }
    var start by remember { mutableStateOf(Settings.rootStartCron) }
    var stop by remember { mutableStateOf(Settings.rootStopCron) }
    var interfaces by remember { mutableStateOf(Settings.rootHotspotInterfaces) }
    var boot by remember { mutableStateOf(Settings.rootBootEnabled) }
    var enhance by remember { mutableStateOf(Settings.rootDnsEnhancement) }
    val stopped = status == Status.Stopped && !busy
    val dnsSupported = mode == ServiceMode.ROOT_TPROXY || mode == ServiceMode.ROOT_TUN2SOCKS ||
        (mode == ServiceMode.ROOT_BPF2SOCKS && Build.VERSION.SDK_INT >= 33)
    val saved = stringResource(R.string.yj_root_saved)
    val reboot = stringResource(R.string.yj_root_module_reboot)
    val scheduleValid = !schedule || (listOf(start, stop).all {
        it.trim().split(Regex("\\s+")).size == 5 && it.matches(Regex("[0-9*/,\\-\\s]+"))
    } && start.trim() != stop.trim())
    val hotspotValid = interfaces.split(Regex("[,\\s]+")).filter { it.isNotBlank() }.all {
        it.matches(Regex("[A-Za-z0-9_.-]{1,15}")) && it != "lo"
    }
    val dirty = schedule != Settings.rootScheduleEnabled || start.trim() != Settings.rootStartCron ||
        stop.trim() != Settings.rootStopCron || interfaces.trim() != Settings.rootHotspotInterfaces ||
        enhance != Settings.rootDnsEnhancement

    fun runAction(action: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { info = e.message ?: e.javaClass.simpleName }
            finally { busy = false }
        }
    }

    Text(stringResource(R.string.yj_root_extra), modifier = Modifier.padding(start = 32.dp, top = 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp)) {
            ListItem(headlineContent = { Text(stringResource(R.string.yj_schedule)) },
                trailingContent = { Switch(checked = schedule, onCheckedChange = { schedule = it }, enabled = stopped) })
            if (schedule) {
                OutlinedTextField(start, { start = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.yj_start_cron)) }, enabled = stopped, singleLine = true)
                OutlinedTextField(stop, { stop = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.yj_stop_cron)) }, enabled = stopped, singleLine = true)
                Text(stringResource(R.string.yj_schedule_help), style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(interfaces, { interfaces = it }, Modifier.fillMaxWidth().padding(top = 12.dp),
                label = { Text(stringResource(R.string.yj_hotspot)) }, enabled = stopped, singleLine = true,
                supportingText = { Text(stringResource(R.string.yj_hotspot_help)) },
                isError = !hotspotValid)
            ListItem(headlineContent = { Text(stringResource(R.string.yj_dns_enhance)) },
                supportingContent = { Text(stringResource(R.string.yj_dns_help)) },
                trailingContent = { Switch(checked = enhance && dnsSupported, onCheckedChange = { enhance = it },
                    enabled = stopped && dnsSupported) })
            Button(enabled = stopped && scheduleValid && hotspotValid && dirty, onClick = {
                runAction {
                    withContext(Dispatchers.IO) {
                        Settings.rootScheduleEnabled = schedule
                        Settings.rootStartCron = start.trim()
                        Settings.rootStopCron = stop.trim()
                        Settings.rootHotspotInterfaces = interfaces.trim()
                        Settings.rootDnsEnhancement = enhance
                        Settings.dataStore.flush()
                    }
                    info = saved
                }
            }) { Text(stringResource(R.string.yj_root_save)) }
            if (schedule) {
                TextButton(enabled = stopped && !dirty && scheduleValid && hotspotValid, onClick = {
                    try {
                        ContextCompat.startForegroundService(context, Intent(context, RootDaemonService::class.java)
                            .putExtra(RootDaemonService.EXTRA_MONITOR, true))
                    } catch (e: Exception) { info = e.message ?: e.javaClass.simpleName }
                }) { Text(stringResource(R.string.yj_schedule_monitor)) }
            }
            ListItem(headlineContent = { Text(stringResource(R.string.yj_root_boot)) },
                supportingContent = { Text(stringResource(R.string.yj_boot_help)) },
                trailingContent = { Switch(checked = boot, enabled = stopped, onCheckedChange = { value ->
                    runAction {
                        RootExtraActions.setBoot(context, value)
                        boot = value
                        info = saved
                    }
                }) })
            Row {
                TextButton(enabled = !busy, onClick = { runAction { info = RootExtraActions.inspectEnhancement(context) } }) {
                    Text(stringResource(R.string.yj_module_status))
                }
                TextButton(enabled = stopped, onClick = { confirm = true }) {
                    Text(stringResource(R.string.yj_module_install))
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.yj_module_install)) },
            text = { Text(stringResource(R.string.yj_module_confirm)) },
            confirmButton = { TextButton(onClick = {
                confirm = false
                runAction { RootExtraActions.installEnhancement(context); info = reboot }
            }) { Text(stringResource(R.string.yj_module_install)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) } })
    }
    info?.let { message ->
        AlertDialog(onDismissRequest = { info = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { info = null }) { Text(stringResource(android.R.string.ok)) } })
    }
}

package io.github.theelevatedone.boorugrabber.ui.components

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.theelevatedone.boorugrabber.App
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Some phones stop apps in the background even while their download notification shows (Xiaomi, Huawei, Oppo, Vivo,
 * Samsung…). Before downloads start, the app asks once to be left out of battery saving and, where the phone has
 * one, points to its own autostart / background setting.
 */
object BatteryPrompt {
    val visible = MutableStateFlow(false)
    @Volatile private var askedThisRun = false

    fun isUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) ?: true

    /** Called when downloads or monitors start: shows the pop-up unless allowed already or turned off */
    fun maybeAsk(context: Context) {
        if (askedThisRun || App.profile.settings.getBool("Battery/dontAsk", false) || isUnrestricted(context)) return
        askedThisRun = true
        visible.value = true
    }

    @SuppressLint("BatteryLife")
    fun requestUnrestricted(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        start(context, direct) || start(context, list) || openAppSettings(context)
    }

    fun openAppSettings(context: Context): Boolean =
        start(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))

    /** The phone maker's own autostart / background screen, if this phone has one */
    fun vendorScreen(context: Context): Pair<String, Intent>? {
        val m = Build.MANUFACTURER.lowercase()
        val candidates = when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> listOf(
                "Autostart" to ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                "Battery saver" to ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
            )
            m.contains("huawei") || m.contains("honor") -> listOf(
                "App launch" to ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                "App launch" to ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            )
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> listOf(
                "Auto launch" to ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                "Auto launch" to ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            )
            m.contains("vivo") || m.contains("iqoo") -> listOf(
                "Background apps" to ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                "Background apps" to ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            )
            m.contains("samsung") -> listOf(
                "Battery" to ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                "Battery" to ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
            )
            m.contains("asus") -> listOf(
                "Auto-start" to ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"),
            )
            else -> emptyList()
        }
        for ((label, c) in candidates) {
            val i = Intent().setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (i.resolveActivity(context.packageManager) != null) return label to i
        }
        return null
    }

    private fun start(context: Context, i: Intent): Boolean = try {
        context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }
}

@Composable
fun BatteryDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var dontAsk by remember { mutableStateOf(false) }
    val vendor = remember { BatteryPrompt.vendorScreen(context) }
    fun close() {
        if (dontAsk) App.profile.settings.set("Battery/dontAsk", true)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = ::close,
        title = { Text("Keep downloads running") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Some phones stop apps in the background to save battery, even while a download notification shows. " +
                        "Let Booru Grabber run without battery restrictions so downloads and monitors keep going.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button({ BatteryPrompt.requestUnrestricted(context); close() }, Modifier.fillMaxWidth()) { Text("Don't restrict battery") }
                if (vendor != null) {
                    OutlinedButton({ runCatching { context.startActivity(vendor.second) }; close() }, Modifier.fillMaxWidth()) {
                        Text("${vendor.first} settings")
                    }
                    Text(
                        "Also allow ${vendor.first.lowercase()} for Booru Grabber there; this phone has its own setting for it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton({ BatteryPrompt.openAppSettings(context); close() }, Modifier.fillMaxWidth()) { Text("App info (battery: Unrestricted)") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(dontAsk, { dontAsk = it })
                    Text("Don't ask again", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(::close) { Text("Not now") } },
    )
}

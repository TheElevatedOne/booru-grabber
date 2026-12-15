package io.github.theelevatedone.boorugrabber.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.core.Settings
import io.github.theelevatedone.boorugrabber.core.Site
import io.github.theelevatedone.boorugrabber.core.Source
import io.github.theelevatedone.boorugrabber.core.urlHost
import io.github.theelevatedone.boorugrabber.core.urlScheme

/** Coil request with the site's User-Agent and referer, like the desktop thumbnail requests */
fun imageRequest(context: Context, url: String, site: Site?, pageUrl: String = "", ref: String = "preview"): ImageRequest {
    val b = ImageRequest.Builder(context).data(url)
    if (site != null && url.isNotEmpty()) {
        val h = NetworkHeaders.Builder()
        site.requestHeaders().forEach { (k, v) -> if (v.isNotEmpty()) h[k] = v }
        val referer = site.settings.get("referer_$ref", if (ref == "preview") "page" else "details").ifEmpty { site.settings.get("referer", "none") }
        val r = when (referer) {
            "host" -> urlScheme(url) + "://" + urlHost(url)
            "image" -> url
            "page", "details" -> pageUrl
            else -> ""
        }
        if (r.isNotEmpty()) h["Referer"] = r
        b.httpHeaders(h.build())
    }
    return b.build()
}

private val iconCache = HashMap<String, ImageBitmap?>()

/** A site's own icon (sites/<Source>/<site>/icon.png, e.g. pawchive among the Kemono sites), else its source's */
@Composable
fun SourceIcon(site: Site, modifier: Modifier = Modifier.size(24.dp)) = SourceIcon(site.source, modifier, site.url)

@Composable
fun SourceIcon(source: Source?, modifier: Modifier = Modifier.size(24.dp), site: String? = null) {
    val context = LocalContext.current
    val bmp = remember(source?.diskName, site) {
        source?.let { s ->
            synchronized(iconCache) {
                fun load(path: String) = runCatching { context.assets.open(path).use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
                if (site != null) iconCache.getOrPut("${s.diskName}/$site") { load("sites/${s.diskName}/$site/icon.png") ?: load("sites/${s.diskName}/icon.png") }
                else iconCache.getOrPut(s.diskName) { load("sites/${s.diskName}/icon.png") }
            }
        }
    }
    if (bmp != null) Image(bmp, null, modifier.clip(RoundedCornerShape(4.dp)))
    else Icon(Icons.Outlined.Language, null, modifier)
}

fun copyText(context: Context, text: String, label: String = "Copied") {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(context, "$label to clipboard", Toast.LENGTH_SHORT).show()
}

fun shareText(context: Context, text: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
}

fun openExternal(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

// ---- preferences ------------------------------------------------------------------------------------

@Composable
fun settingsVersion(settings: Settings = App.profile.settings): Int {
    val v by settings.version.collectAsState()
    return v
}

@Composable
fun PrefHeader(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)
    )
}

@Composable
fun PrefItem(title: String, summary: String? = null, icon: ImageVector? = null, trailing: @Composable (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.takeIf { it.isNotEmpty() }?.let { { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) } },
        leadingContent = icon?.let { { Icon(it, null) } },
        trailingContent = trailing,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Composable
fun SwitchPref(title: String, key: String, def: Boolean, summary: String? = null, settings: Settings = App.profile.settings, icon: ImageVector? = null, onChange: ((Boolean) -> Unit)? = null) {
    settingsVersion(settings)
    val checked = settings.getBool(key, def)
    PrefItem(title, summary, icon, onClick = { settings.set(key, !checked); onChange?.invoke(!checked) }, trailing = {
        Switch(checked, { settings.set(key, it); onChange?.invoke(it) })
    })
}

@Composable
fun TextPref(
    title: String, key: String, def: String = "", summary: String? = null, settings: Settings = App.profile.settings, numeric: Boolean = false,
    multiline: Boolean = false, icon: ImageVector? = null, hint: String? = null, validate: ((String) -> String?)? = null, onChange: ((String) -> Unit)? = null,
) {
    settingsVersion(settings)
    var open by remember { mutableStateOf(false) }
    val value = settings.get(key, def)
    PrefItem(title, summary ?: value.ifEmpty { "—" }, icon, onClick = { open = true })
    if (open) TextInputDialog(title, value, numeric = numeric, multiline = multiline, hint = hint, validate = validate, onDismiss = { open = false }) {
        settings.set(key, it)
        onChange?.invoke(it)
        open = false
    }
}

@Composable
fun ListPref(title: String, key: String, def: String, options: List<Pair<String, String>>, settings: Settings = App.profile.settings, icon: ImageVector? = null, onChange: ((String) -> Unit)? = null) {
    settingsVersion(settings)
    var open by remember { mutableStateOf(false) }
    val value = settings.get(key, def)
    PrefItem(title, options.firstOrNull { it.first == value }?.second ?: value, icon, onClick = { open = true })
    if (open) ChoiceDialog(title, options, value, { open = false }) {
        settings.set(key, it)
        onChange?.invoke(it)
        open = false
    }
}

@Composable
fun ChoiceDialog(title: String, options: List<Pair<String, String>>, selected: String, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((k, label) in options) {
                    Row(Modifier.fillMaxWidth().clickable { onSelect(k) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(k == selected, { onSelect(k) })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun TextInputDialog(
    title: String, initial: String, numeric: Boolean = false, multiline: Boolean = false, hint: String? = null,
    validate: ((String) -> String?)? = null, confirm: String = "OK", onDismiss: () -> Unit, onConfirm: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val message = validate?.invoke(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(), singleLine = !multiline, minLines = if (multiline) 5 else 1,
                    keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
                    placeholder = hint?.let { { Text(it) } },
                )
                if (message != null) Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton({ onConfirm(text) }) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = "OK", onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton({ onConfirm(); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier.fillMaxSize(), action: @Composable (() -> Unit)? = null) {
    Box(modifier.padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action?.invoke()
        }
    }
}

@Composable
fun Badge(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp)
    )
}

@Composable
fun VSpace(h: Int) = Spacer(Modifier.height(h.dp))

@Composable
fun HSpace(w: Int) = Spacer(Modifier.width(w.dp))

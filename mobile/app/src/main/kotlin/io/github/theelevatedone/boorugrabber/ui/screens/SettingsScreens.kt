package io.github.theelevatedone.boorugrabber.ui.screens

import androidx.compose.material.icons.outlined.BatteryAlert
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import coil3.SingletonImageLoader
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.BuildConfig
import io.github.theelevatedone.boorugrabber.core.AppLog
import io.github.theelevatedone.boorugrabber.core.Filename
import io.github.theelevatedone.boorugrabber.monitor.MonitorWorker
import io.github.theelevatedone.boorugrabber.ui.components.ConfirmDialog
import io.github.theelevatedone.boorugrabber.ui.components.ListPref
import io.github.theelevatedone.boorugrabber.ui.components.PrefHeader
import io.github.theelevatedone.boorugrabber.ui.components.PrefItem
import io.github.theelevatedone.boorugrabber.ui.components.SwitchPref
import io.github.theelevatedone.boorugrabber.ui.components.TextPref
import io.github.theelevatedone.boorugrabber.ui.components.copyText
import io.github.theelevatedone.boorugrabber.ui.components.openExternal
import io.github.theelevatedone.boorugrabber.ui.components.settingsVersion
import io.github.theelevatedone.boorugrabber.ui.components.toast
import io.github.theelevatedone.boorugrabber.ui.theme.tagColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(nav: NavHostController, section: String) {
    val title = when (section) {
        "appearance" -> "Appearance"; "search" -> "Search"; "save" -> "Saving"; "filenames" -> "Filenames"; "network" -> "Network"
        "monitors" -> "Monitors"; "downloads" -> "Speed limits"; "tags" -> "Blacklist and tag rules"; "data" -> "Data"; else -> "Settings"
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            settingsVersion()
            when (section) {
                "appearance" -> AppearanceSettings()
                "search" -> SearchSettings()
                "save" -> SaveSettings(nav)
                "filenames" -> FilenameSettings()
                "network" -> NetworkSettings()
                "monitors" -> MonitorSettings()
                "downloads" -> DownloadSpeedSettings()
                "tags" -> TagSettings()
                "data" -> DataSettings()
                else -> {
                    PrefItem("Appearance", "Theme, colours, grid", Icons.Outlined.Palette) { nav.navigate("settings/appearance") }
                    PrefItem("Search", "Results per page, merging, blacklisted images", Icons.Outlined.Search) { nav.navigate("settings/search") }
                    PrefItem("Saving", "Folder, filename, duplicates, simultaneous downloads", Icons.Outlined.Folder) { nav.navigate("settings/save") }
                    PrefItem("Speed limits", "Download threads and waits between requests", Icons.Outlined.Speed) { nav.navigate("settings/downloads") }
                    PrefItem("Filenames", "Tag token rules, conditional filenames, custom tokens", Icons.Outlined.Folder) { nav.navigate("settings/filenames") }
                    PrefItem("Network", "User-Agent, timeouts, browser checks", Icons.Outlined.Public) { nav.navigate("settings/network") }
                    PrefItem("Monitors", "Background checks", Icons.Outlined.NewReleases) { nav.navigate("settings/monitors") }
                    PrefItem("Blacklist and tag rules", "Hide images by tag, and choose which tags go into filenames", Icons.Outlined.Block) { nav.navigate("settings/tags") }
                    PrefItem("Data", "MD5 list, history, caches", Icons.Outlined.Storage) { nav.navigate("settings/data") }
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettings() {
    ListPref("Theme", "Interface/theme", "system", listOf("system" to "Follow system", "light" to "Light", "dark" to "Dark"))
    if (android.os.Build.VERSION.SDK_INT >= 31) SwitchPref("Dynamic colours", "Interface/dynamicColor", true, "Colours from the wallpaper (Material You)")
    SwitchPref("Pure black dark theme", "Interface/pureBlack", false)
    TextPref("Thumbnail size (dp)", "Interface/thumbnailSize", "120", numeric = true)
    TextPref("Slideshow interval (seconds)", "Viewer/slideshow", "5", numeric = true)
    SwitchPref("Show samples in the viewer", "Viewer/viewSamples", false, "Lighter images instead of the originals")
    SwitchPref("Load image details in the viewer", "Viewer/loadDetails", true, "Full tags and the real file URL from the image page")
}

@Composable
private fun SearchSettings() {
    TextPref("Images per page", "limit", "20", numeric = true)
    SwitchPref("Merge results", "mergeresults", true, "Show an image found on several sites once")
    SwitchPref("Hide blacklisted images", "hideblacklisted", true, "Otherwise they are shown blurred")
    ListPref("On start", "start", "restore", listOf("restore" to "Restore the open tabs", "none" to "Start with an empty search"))
    ListPref("Tag order", "Viewer/tagOrder", "type", listOf("type" to "Type", "count" to "Count", "name" to "Name"))
}

@Composable
private fun SaveSettings(nav: NavHostController) {
    val context = LocalContext.current
    val storage = App.profile.storage
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            storage.setTree(uri)
        }
    }
    PrefHeader("Folder")
    PrefItem("Download folder", storage.rootLabel, Icons.Outlined.Folder) { picker.launch(null) }
    if (storage.treeUri != null) PrefItem("Use the default folder", "Pictures/Booru Grabber (videos too; other files in Download/Booru Grabber)") { storage.setTree(null) }
    SwitchPref("A folder for each search", "Save/autoFolder", true,
        "Images go to a folder named after the search's first tags, e.g. hornet_(hollow_knight)-rating_general")
    if (App.profile.settings.getBool("Save/autoFolder", true))
        TextPref("Tags in the folder name", "Save/autoFolderTags", "5", numeric = true, summary = "${App.profile.settings.getInt("Save/autoFolderTags", 5)} first tags, joined by dashes; characters like ? ' ! : / are left out")
    PrefHeader("Filename")
    val validate = { f: String -> Filename(f).isValid(App.profile.settings).second }
    TextPref("Filename", "Save/filename", "%md5%.%ext%", validate = validate, hint = "%artist%/%copyright%/%md5%.%ext%",
        summary = App.profile.settings.get("Save/filename", "%md5%.%ext%") + "\nTap \"Filename tokens\" below for what you can use")
    TokenHelp()
    TextPref("Filename for favorites", "Save/filename_favorites", "", validate = { if (it.isEmpty()) "Empty: the main filename" else validate(it) })
    TextPref("Tag separator", "Save/separator", " ")
    SwitchPref("Keep underscores", "Save/replaceblanks", false, "Tags keep their underscores instead of spaces")
    SwitchPref("Use .jpg instead of .jpeg", "Save/noJpeg", true)
    SwitchPref("Shorter copyright names", "Save/copyright_useshorter", true, "\"fate\" instead of \"fate/stay_night fate/zero\"")
    TextPref("Maximum filename length", "Save/limit", "0", numeric = true, summary = "0: 255 bytes")
    PrefHeader("Downloads")
    TextPref("Images downloaded at once", "Save/simultaneous", "4", numeric = true, summary = "${App.profile.settings.getInt("Save/simultaneous", 4)} (1–16)")
    PrefItem("Speed limits per site", "Connections and seconds between requests, so sites don't block you") { nav.navigate("settings/downloads") }
    SwitchPref("Download originals", "Save/downloadoriginals", true, "Otherwise the samples")
    SwitchPref("Fall back to the sample", "Save/samplefallback", true, "When the original is not found")
    SwitchPref("Fall back to the thumbnail", "Save/thumbnailfallback", false)
    SwitchPref("Fix extensions from the file", "Save/headerDetection", true)
    SwitchPref("Keep the image's date", "Save/keepDate", true)
    SwitchPref("Download blacklisted images", "downloadblacklist", false, "Default for batch downloads")
    TextPref("Skip extensions", "Save/skipExtensions", "", hint = "zip swf")
    TextPref("Network retries", "Save/networkRetries", "3", numeric = true)
    PrefHeader("Conversions and metadata")
    SwitchPref("Convert Pixiv animations to MP4", "Save/ConvertUgoira", true, "Ugoira zips become videos you can play")
    SwitchPref("Convert WebM to MP4", "Save/FFmpegConvertWebmToMp4", false, "For players and apps that can't play WebM")
    val conv = listOf("" to "Keep", "jpg" to "JPEG", "png" to "PNG", "webp" to "WebP")
    ListPref("Convert WebP images to", "Save/ImageConversion/WEBP/to", "", conv.filter { it.first != "webp" })
    ListPref("Convert PNG images to", "Save/ImageConversion/PNG/to", "", conv.filter { it.first != "png" })
    if (android.os.Build.VERSION.SDK_INT >= 31) ListPref("Convert AVIF images to", "Save/ImageConversion/AVIF/to", "", conv)
    TextPref("Quality of converted images", "Save/ImageConversionQuality", "92", numeric = true)
    SwitchPref("Write tags into images", "Save/Metadata", false, "Tags, artists, series and links in the EXIF data of JPEG, PNG and WebP files")
    SwitchPref("Save a tag file next to each image", "Save/tagFile", false, "name.txt with the image's tags")
    PrefHeader("Duplicates (MD5 list)")
    ListPref("Already downloaded elsewhere", "Save/md5Duplicates", "save", md5Options)
    ListPref("Already downloaded in the same folder", "Save/md5DuplicatesSameDir", "save", md5Options)
    SwitchPref("Remember deleted files", "Save/keepDeletedMd5", false, "Don't download again what you deleted")
}

private val md5Options = listOf("save" to "Save it again", "ignore" to "Skip it")

@Composable
private fun DownloadSpeedSettings() {
    val reload = { _: String -> App.profile.sites.value.values.forEach { it.applyThrottling() } }
    Text(
        "Defaults for every site. Sites known to block fast downloads (FurAffinity, Pixiv, Sankaku, E-Hentai, Nijie…) use slower " +
            "recommended values, and each site can be changed in Sites > the site > Downloads.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)
    )
    val s = App.profile.settings
    TextPref("Images downloaded at once", "Save/simultaneous", "4", numeric = true, summary = "${s.getInt("Save/simultaneous", 4)} in total (1–16)")
    for ((key, label) in listOf(
        "simultaneous" to "Connections per site", "throttle_page" to "Seconds between result pages", "throttle_image" to "Seconds between images",
        "throttle_details" to "Seconds between image pages", "throttle_thumbnail" to "Seconds between thumbnails",
        "throttle_retry" to "Seconds before retrying after a block (HTTP 429)",
    )) {
        val def = io.github.theelevatedone.boorugrabber.core.Site.GLOBAL_DEFAULTS[key] ?: 0.0
        TextPref(label, "Download/$key", fmtNum(def), numeric = true, summary = fmtNum(s.getDouble("Download/$key", def)), onChange = reload)
    }
    TextPref("Retries after a block", "Save/networkRetries", "3", numeric = true)
    val context = androidx.compose.ui.platform.LocalContext.current
    var unrestricted by remember { mutableStateOf(io.github.theelevatedone.boorugrabber.ui.components.BatteryPrompt.isUnrestricted(context)) }
    // Re-checked when coming back from the system screen
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        unrestricted = io.github.theelevatedone.boorugrabber.ui.components.BatteryPrompt.isUnrestricted(context)
        onPauseOrDispose {}
    }
    PrefItem(
        "Keep running in the background",
        if (unrestricted) "Battery: not restricted" else "Battery saving may stop downloads and monitors. Tap to change",
        androidx.compose.material.icons.Icons.Outlined.BatteryAlert,
        onClick = { io.github.theelevatedone.boorugrabber.ui.components.BatteryPrompt.visible.value = true },
    )
}

/** Every filename token, so nobody has to guess them */
@Composable
internal fun TokenHelp() {
    var open by remember { mutableStateOf(false) }
    PrefItem("Filename tokens", "What %…% you can use in filenames and folders") { open = true }
    if (open) androidx.compose.material3.AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Filename tokens") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((group, list) in TOKENS) {
                    Text(group, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    for ((t, d) in list) {
                        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            SelectionContainer { Text(t, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth(0.45f)) }
                            Text(d, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton({ open = false }) { Text("Close") } },
    )
}

private val TOKENS = listOf(
    "Image" to listOf(
        "%md5%" to "MD5 hash of the file", "%id%" to "ID on the site", "%ext%" to "Extension (jpg, png, mp4…)",
        "%filename%" to "Original filename", "%website%" to "Site address", "%websitename%" to "Site name",
        "%rating%" to "Rating (safe, questionable, explicit)", "%score%" to "Score", "%width% %height%" to "Size in pixels",
        "%filesize%" to "File size", "%author%" to "Uploader", "%source%" to "Source link", "%name%" to "Title (galleries, Pixiv…)",
        "%position%" to "Number in its gallery", "%gallery%" to "Gallery name", "%pool%" to "Pool", "%date%" to "Upload date",
    ),
    "Tags" to listOf(
        "%artist%" to "Artists", "%copyright%" to "Series / franchises", "%character%" to "Characters", "%species%" to "Species",
        "%meta%" to "Meta tags", "%model%" to "Models", "%general%" to "Other tags", "%all%" to "All tags", "%tags%" to "All tags (alias)",
        "%search%" to "The search", "%search_1%" to "The search's first tag (2, 3…)", "%general:count%" to "Number of tags",
    ),
    "Download" to listOf(
        "%num%" to "Number to keep names unique", "%count%" to "Position in a batch download", "%current_date%" to "Today's date",
    ),
    "Options" to listOf(
        "%artist:maxlength=20%" to "Cut to 20 characters", "%all:separator=,%" to "Join with commas", "%date:format=yyyy-MM-dd%" to "Date format",
        "%all:includenamespace%" to "Keep tag types", "%all:underscores%" to "Keep underscores", "%general:count=5%" to "Only 5 tags",
        "%num:length=3%" to "Pad with zeros", "%md5:lower%" to "Lower case",
    ),
    "Conditions" to listOf(
        "<%artist%/>" to "Only if there is an artist", "<\"tag\"?a:b>" to "a if the image has the tag, else b",
        "<-\"tag\"text>" to "text only without the tag", "javascript:" to "Start with it to build the name in JavaScript",
    ),
)

@Composable
private fun FilenameSettings() {
    PrefHeader("Tag tokens")
    for ((key, label) in listOf("artist" to "Artist", "copyright" to "Copyright", "character" to "Character", "model" to "Model", "species" to "Species", "meta" to "Meta", "general" to "General")) {
        ListPref("$label: when there are several", "Save/${key}_multiple", "keepAll",
            listOf("keepAll" to "Keep all", "multiple" to "One file each", "keepN" to "Keep the first N", "keepNThenAdd" to "Keep N then add a note", "replaceAll" to "Replace with a word"))
        TextPref("$label: when there are none", "Save/${key}_empty", when (key) {
            "artist" -> "anonymous"; "copyright" -> "misc"; "character", "model", "species" -> "unknown"; "meta" -> "none"; else -> ""
        })
        TextPref("$label: replacement word", "Save/${key}_value", when (key) {
            "artist" -> "multiple artists"; "copyright" -> "crossover"; "character" -> "group"; else -> "multiple"
        })
        TextPref("$label: N", "Save/${key}_multiple_keepN", "1", numeric = true)
    }
    PrefHeader("Conditional filenames")
    val s = App.profile.settings
    val count = s.childKeys("Filenames").size / 3
    for (i in 0 until count + 1) {
        val k = "Filenames/$i"
        TextPref(if (i < count) "Rule ${i + 1}: condition" else "New rule: condition", "${k}_cond", "", hint = "\"tag\" or %token%", onChange = {
            if (!s.containsOwn("${k}_fn")) s.set("${k}_fn", "")
            if (!s.containsOwn("${k}_dir")) s.set("${k}_dir", "")
        })
        if (i < count) {
            TextPref("Rule ${i + 1}: filename", "${k}_fn", "")
            TextPref("Rule ${i + 1}: subfolder", "${k}_dir", "")
        }
    }
    PrefHeader("Custom tokens")
    val customs = s.childKeys("Save/Customs")
    for (c in customs) TextPref("%$c%", "Save/Customs/$c", "", summary = s.get("Save/Customs/$c"))
    var adding by remember { mutableStateOf(false) }
    PrefItem("Add a custom token", "A token listing the image's tags that are in a list you give") { adding = true }
    if (adding) io.github.theelevatedone.boorugrabber.ui.components.TextInputDialog("Token name", "", onDismiss = { adding = false }) {
        if (it.isNotBlank()) s.set("Save/Customs/${it.trim()}", "")
        adding = false
    }
}

@Composable
private fun NetworkSettings() {
    TextPref("Default User-Agent", "userAgent", "", summary = App.profile.settings.get("userAgent").ifEmpty { "The in-app browser's" }, onChange = { App.profile.sites.value.values.forEach { it.loadConfig() } })
    TextPref("Timeout (seconds)", "Network/timeout", "60", numeric = true)
    SwitchPref("Pass browser checks automatically", "Network/solveChallenges", true,
        "Cloudflare and DDoS-Guard checks run in a hidden browser; only a check that wants a click shows a small pop-up, which closes by itself")
    TextPref("Seconds before showing a check", "Network/challengeBackgroundSeconds", "15", numeric = true)
}

@Composable
private fun MonitorSettings() {
    val context = LocalContext.current
    TextPref("Background check every (minutes)", "Monitoring/workerInterval", "60", numeric = true, onChange = { MonitorWorker.schedule(context) })
    TextPref("Default interval (seconds)", "Monitoring/defaultInterval", "86400", numeric = true)
    SwitchPref("Notify by default", "Monitoring/defaultNotificationEnabled", true)
    SwitchPref("Download by default", "Monitoring/defaultDownloadEnabled", false)
}

@Composable
private fun TagSettings() {
    val profile = App.profile
    TextPref("Blacklist", "blacklistedtags", "",
        summary = profile.blacklist.collectAsState().value.lines().size.let {
            "$it tags. Images with any of them are hidden. Write one tag per line; several tags on one line hide only " +
                "images that have all of them"
        },
        multiline = true, hint = "One tag per line, e.g. comic", onChange = { profile.setBlacklist(it) })
    SwitchPref("Leave blacklisted tags out of searches", "Search/blacklistInSearch", true,
        "Adds -tag to searches on sites that support it, as many as the site's tag limit allows. Not used on sites without tags (Kemono, coomer, pawchive, cum.st)")
    TextPref("Ignored tags", "ignoredtags", "",
        summary = "Tags that filenames treat as ordinary tags, not as an artist, character or series. Separate them with spaces or lines",
        multiline = true, onChange = { profile.setIgnored(it.split(' ', '\n').filter(String::isNotBlank)) })
    TextPref("Removed tags", "removed_tags", "",
        summary = "Tags never written into filenames or tag files. * matches anything, e.g. *_request",
        multiline = true, onChange = { profile.reloadRemovedTags() })
}

@Composable
private fun DataSettings() {
    val context = LocalContext.current
    val profile = App.profile
    var confirm by remember { mutableStateOf("") }
    var md5Count by remember { mutableStateOf(-1) }
    LaunchedEffect(confirm) { md5Count = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { profile.md5.count() } }
    PrefItem("Clear the MD5 list", "$md5Count files known", Icons.Default.Delete) { confirm = "md5" }
    PrefItem("Clear the search history", "${profile.history.collectAsState().value.size} searches", Icons.Default.Delete) { confirm = "history" }
    PrefItem("Clear the image cache", null, Icons.Default.Delete) {
        SingletonImageLoader.get(context).let { it.memoryCache?.clear(); it.diskCache?.clear() }
        toast(context, "Cache cleared")
    }
    if (confirm == "md5") ConfirmDialog("Clear the MD5 list", "Already downloaded images will be downloaded again.", "Clear", { confirm = "" }) { profile.md5.clear() }
    if (confirm == "history") ConfirmDialog("Clear the history", "Forget all searches?", "Clear", { confirm = "" }) { profile.clearHistory() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(nav: NavHostController) {
    val entries by AppLog.entries.collectAsState()
    val context = LocalContext.current
    val state = rememberLazyListState()
    LaunchedEffect(entries.size) { if (entries.isNotEmpty()) state.scrollToItem(entries.size - 1) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Log") },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                IconButton({ copyText(context, entries.joinToString("\n") { AppLog.format(it) }, "Log") }) { Icon(Icons.Default.ContentCopy, "Copy") }
                IconButton({ AppLog.clear() }) { Icon(Icons.Default.Delete, "Clear") }
            },
        )
    }) { pad ->
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize().padding(pad), state = state) {
                items(entries) { e ->
                    Text(
                        AppLog.format(e), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                        color = when (e.level) {
                            AppLog.Level.Error -> MaterialTheme.colorScheme.error
                            AppLog.Level.Warning -> tagColor("species")
                            AppLog.Level.Debug -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(nav: NavHostController) {
    val context = LocalContext.current
    Scaffold(topBar = {
        TopAppBar(title = { Text("About") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            PrefItem("Booru Grabber for Android", "Version ${BuildConfig.VERSION_NAME}")
            PrefItem("Sources", "${App.profile.sources.size} engines, ${App.profile.sites.value.size} sites. Site scripts from the desktop Booru Grabber run in QuickJS.")
            PrefItem("Desktop version", "github.com/TheElevatedOne/booru-grabber") { openExternal(context, "https://github.com/TheElevatedOne/booru-grabber") }
            // The full list in a pop-up that scrolls (the same as in Settings → Saving)
            TokenHelp()
            PrefItem("Licenses", "Booru Grabber: Apache-2.0. QuickJS-ng: MIT. Jsoup: MIT. OkHttp, Coil, AndroidX, Media3: Apache-2.0.")
        }
    }
}

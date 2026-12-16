package io.github.theelevatedone.boorugrabber.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.WindowInsets
import androidx.navigation.NavHostController
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.download.ItemStatus

private data class MainTab(val key: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val mainTabs = listOf(
    MainTab("browse", "Browse", Icons.Outlined.Search, Icons.Filled.Search),
    MainTab("favorites", "Favorites", Icons.Outlined.FavoriteBorder, Icons.Filled.Favorite),
    MainTab("updates", "Monitors", Icons.Outlined.NewReleases, Icons.Filled.NewReleases),
    MainTab("downloads", "Downloads", Icons.Outlined.Download, Icons.Filled.Download),
    MainTab("more", "More", Icons.Outlined.MoreHoriz, Icons.Filled.MoreHoriz),
)

@Composable
fun MainScreen(nav: NavHostController, search: SearchViewModel, tab: MutableState<String>) {
    val singles by App.queue.singles.collectAsState()
    val groups by App.queue.groups.collectAsState()
    val pending = singles.count { it.status == ItemStatus.Pending || it.status == ItemStatus.Running } +
        groups.count { it.status == ItemStatus.Pending || it.status == ItemStatus.Running }
    // Back: other tabs go to Browse first; on Browse a first Back only warns, a second one within 2 s closes the app.
    // Declared before the screens, so their own Back handlers (search box, selection, …) still come first.
    val context = androidx.compose.ui.platform.LocalContext.current
    val lastBack = androidx.compose.runtime.remember { longArrayOf(0L) }
    androidx.activity.compose.BackHandler {
        if (tab.value != "browse") {
            tab.value = "browse"
            return@BackHandler
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastBack[0] < 2000) (context as? android.app.Activity)?.finish()
        else {
            lastBack[0] = now
            android.widget.Toast.makeText(context, "Press back again to exit", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar {
                for (t in mainTabs) {
                    val selected = tab.value == t.key
                    NavigationBarItem(
                        selected = selected,
                        onClick = { tab.value = t.key },
                        icon = {
                            if (t.key == "downloads" && pending > 0) BadgedBox({ androidx.compose.material3.Badge { Text("$pending") } }) {
                                Icon(if (selected) t.selectedIcon else t.icon, null)
                            } else Icon(if (selected) t.selectedIcon else t.icon, null)
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        val m = Modifier.fillMaxSize().padding(pad)
        when (tab.value) {
            "browse" -> BrowseScreen(nav, search, m)
            "favorites" -> FavoritesScreen(nav, search, m) { tab.value = "browse" }
            "updates" -> MonitorsScreen(nav, search, m) { tab.value = "browse" }
            "downloads" -> DownloadsScreen(nav, m)
            else -> MoreScreen(nav, m)
        }
    }
}

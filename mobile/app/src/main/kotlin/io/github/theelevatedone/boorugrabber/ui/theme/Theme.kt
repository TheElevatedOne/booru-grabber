package io.github.theelevatedone.boorugrabber.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import io.github.theelevatedone.boorugrabber.App

private val fallbackLight = lightColorScheme(
    primary = Color(0xFF4A5BC4), onPrimary = Color.White, primaryContainer = Color(0xFFDEE0FF), onPrimaryContainer = Color(0xFF00105C),
    secondary = Color(0xFF5B5D72), secondaryContainer = Color(0xFFE0E1F9), tertiary = Color(0xFF77536D), tertiaryContainer = Color(0xFFFFD7F1),
)
private val fallbackDark = darkColorScheme(
    primary = Color(0xFFBAC3FF), onPrimary = Color(0xFF0F2391), primaryContainer = Color(0xFF2F41AB), onPrimaryContainer = Color(0xFFDEE0FF),
    secondary = Color(0xFFC4C5DD), secondaryContainer = Color(0xFF434659), tertiary = Color(0xFFE6BAD7), tertiaryContainer = Color(0xFF5D3C55),
)

/** "system" | "light" | "dark" */
fun themeMode(): String = App.profile.settings.get("Interface/theme", "system")

@Composable
fun isDarkTheme(): Boolean {
    val v by App.profile.settings.version.collectAsState()
    v.hashCode()
    return when (themeMode()) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
}

@Composable
fun BooruTheme(content: @Composable () -> Unit) {
    val settings = App.profile.settings
    val v by settings.version.collectAsState()
    v.hashCode()
    val dark = isDarkTheme()
    val dynamic = settings.getBool("Interface/dynamicColor", true) && Build.VERSION.SDK_INT >= 31
    val context = LocalContext.current
    var scheme: ColorScheme = when {
        dynamic && dark -> dynamicDarkColorScheme(context)
        dynamic -> dynamicLightColorScheme(context)
        dark -> fallbackDark
        else -> fallbackLight
    }
    if (dark && settings.getBool("Interface/pureBlack", false)) {
        scheme = scheme.copy(
            background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0B0B0B), surfaceContainer = Color(0xFF121212), surfaceContainerHigh = Color(0xFF1A1A1A),
            surfaceContainerHighest = Color(0xFF222222),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Tag colours by type, readable on the current surface */
@Composable
fun tagColor(type: String): Color {
    val dark = isDarkTheme()
    return when (type) {
        "artist" -> if (dark) Color(0xFFFF8A80) else Color(0xFFC62828)
        "copyright" -> if (dark) Color(0xFFE1A0FF) else Color(0xFF8E24AA)
        "character" -> if (dark) Color(0xFF8EE58E) else Color(0xFF2E7D32)
        "species" -> if (dark) Color(0xFFFFB74D) else Color(0xFFE65100)
        "meta" -> if (dark) Color(0xFFFFD54F) else Color(0xFF8D6E00)
        "model", "photo_set" -> if (dark) Color(0xFF80DEEA) else Color(0xFF00838F)
        "lore" -> if (dark) Color(0xFFB0BEC5) else Color(0xFF546E7A)
        "general" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

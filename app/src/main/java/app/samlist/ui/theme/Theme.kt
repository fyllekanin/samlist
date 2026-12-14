package app.samlist.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val LocalSamlistDarkTheme = staticCompositionLocalOf { false }

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF5A27D6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE9E0FF),
    onPrimaryContainer = Color(0xFF1F0063),
    secondary = Color(0xFF3B66E8),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDBE4FF),
    onSecondaryContainer = Color(0xFF0A205C),
    tertiary = Color(0xFF0E9AA7),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC5F3F7),
    onTertiaryContainer = Color(0xFF002024),
    background = Color(0xFFF7F8FC),
    onBackground = Color(0xFF191847),
    surface = Color(0xFFF7F8FC),
    onSurface = Color(0xFF191847),
    surfaceVariant = Color(0xFFE5E7F2),
    onSurfaceVariant = Color(0xFF474966),
    outline = Color(0xFF777996),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFC3B1FF),
    onPrimary = Color(0xFF2E008A),
    primaryContainer = Color(0xFF4218AC),
    onPrimaryContainer = Color(0xFFE9E0FF),
    secondary = Color(0xFFACC2FF),
    onSecondary = Color(0xFF0F2B73),
    secondaryContainer = Color(0xFF2342A3),
    onSecondaryContainer = Color(0xFFDBE4FF),
    tertiary = Color(0xFF6AE3EB),
    onTertiary = Color(0xFF00363C),
    tertiaryContainer = Color(0xFF004F58),
    onTertiaryContainer = Color(0xFFC5F3F7),
    background = Color(0xFF0F111A),
    onBackground = Color(0xFFE6E7F2),
    surface = Color(0xFF0F111A),
    onSurface = Color(0xFFE6E7F2),
    surfaceVariant = Color(0xFF262A3E),
    onSurfaceVariant = Color(0xFFC3C6DB),
    outline = Color(0xFF8C8FA8)
)

@Composable
fun SamlistTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    CompositionLocalProvider(LocalSamlistDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SamlistTypography,
            content = content
        )
    }
}

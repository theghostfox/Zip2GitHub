package com.zip2github.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val GitHubDarkColors = darkColorScheme(
    primary = Color(0xFF58A6FF),
    onPrimary = Color(0xFF002044),
    primaryContainer = Color(0xFF163354),
    onPrimaryContainer = Color(0xFFD6E7FF),
    secondary = Color(0xFF3FB950),
    onSecondary = Color(0xFF00210A),
    secondaryContainer = Color(0xFF133A1D),
    onSecondaryContainer = Color(0xFFBDF5C4),
    tertiary = Color(0xFFD2A8FF),
    background = Color(0xFF0D1117),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF161B22),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF21262D),
    onSurfaceVariant = Color(0xFF9EA7B3),
    outline = Color(0xFF30363D),
    error = Color(0xFFF85149),
    errorContainer = Color(0xFF4C1414),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val GitHubLightColors = lightColorScheme(
    primary = Color(0xFF0969DA),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDF4FF),
    onPrimaryContainer = Color(0xFF053B7A),
    secondary = Color(0xFF1A7F37),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDAFBE1),
    onSecondaryContainer = Color(0xFF0D441D),
    tertiary = Color(0xFF8250DF),
    background = Color(0xFFF6F8FA),
    onBackground = Color(0xFF1F2328),
    surface = Color.White,
    onSurface = Color(0xFF1F2328),
    surfaceVariant = Color(0xFFEAEEF2),
    onSurfaceVariant = Color(0xFF57606A),
    outline = Color(0xFFD0D7DE),
    error = Color(0xFFCF222E),
    errorContainer = Color(0xFFFFEBE9),
    onErrorContainer = Color(0xFF82071E)
)

@Composable
fun Zip2GitHubTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> GitHubDarkColors
        else -> GitHubLightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

package com.meshchat.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary          = Color(0xFF82B4FF),
    onPrimary        = Color(0xFF003063),
    primaryContainer = Color(0xFF1A4A8A),
    secondary        = Color(0xFF72D0B3),
    tertiary         = Color(0xFFFFB870),
    background       = Color(0xFF0F1923),
    surface          = Color(0xFF1A2533),
    surfaceVariant   = Color(0xFF243040)
)

private val LightColorScheme = lightColorScheme(
    primary          = Color(0xFF1A5DB2),
    onPrimary        = Color.White,
    primaryContainer = Color(0xFFD6E4FF),
    secondary        = Color(0xFF00785C),
    tertiary         = Color(0xFF7B5800),
    background       = Color(0xFFF6F8FC),
    surface          = Color.White,
    surfaceVariant   = Color(0xFFEAEFF8)
)

@Composable
fun MeshChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography  = Typography(),
        content     = content
    )
}

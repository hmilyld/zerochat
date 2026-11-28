package com.hmilyld.zchat.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 品牌色取自 Web 端 `index.html` 的 theme-color（#2563eb），其余按 Material 3
 * 角色补齐。深色是独立方案，不是反色：表面分层靠明度，品牌色提亮到 #7EA6FF。
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBE4FF),
    onPrimaryContainer = Color(0xFF001945),
    secondary = Color(0xFF565E71),
    onSecondary = Color.White,
    background = Color(0xFFF8F9FC),
    onBackground = Color(0xFF1A1C1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1C1E),
    surfaceVariant = Color(0xFFE2E5EC),
    onSurfaceVariant = Color(0xFF45464F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F9FC),
    surfaceContainer = Color(0xFFF2F4F8),
    surfaceContainerHigh = Color(0xFFEBEEF4),
    surfaceContainerHighest = Color(0xFFE3E7EE),
    outline = Color(0xFFC7CCD6),
    outlineVariant = Color(0xFFE2E5EC),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7EA6FF),
    onPrimary = Color(0xFF002E6A),
    primaryContainer = Color(0xFF004494),
    onPrimaryContainer = Color(0xFFDBE4FF),
    secondary = Color(0xFFBEC6DC),
    onSecondary = Color(0xFF283141),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE2E2E6),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE2E2E6),
    surfaceVariant = Color(0xFF3A3D44),
    onSurfaceVariant = Color(0xFFC5C6D0),
    surfaceContainerLowest = Color(0xFF0C0E12),
    surfaceContainerLow = Color(0xFF15181D),
    surfaceContainer = Color(0xFF191C20),
    surfaceContainerHigh = Color(0xFF1F2329),
    surfaceContainerHighest = Color(0xFF262A31),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF3A3D44),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** Material 3 没有 success / banner 这两个角色，但状态确实需要它们。 */
@Immutable
data class ZeroChatExtraColors(
    val success: Color,
    val bannerContainer: Color,
    val onBanner: Color,
    val warning: Color,
    /** 聊天页底色：微信式浅灰，浅色下与白色气泡拉开层次。 */
    val chatBackground: Color,
    /** 对方气泡底色。 */
    val bubbleIncoming: Color,
)

private val LightExtras = ZeroChatExtraColors(
    success = Color(0xFF0F7B4F),
    bannerContainer = Color(0xFFEAF0FE),
    onBanner = Color(0xFF1D4ED8),
    warning = Color(0xFF9A5B00),
    chatBackground = Color(0xFFEDEDED),
    bubbleIncoming = Color(0xFFFFFFFF),
)

private val DarkExtras = ZeroChatExtraColors(
    success = Color(0xFF6FD79B),
    bannerContainer = Color(0xFF1B2740),
    onBanner = Color(0xFFA8C3FF),
    warning = Color(0xFFFFB95C),
    chatBackground = Color(0xFF0E1014),
    bubbleIncoming = Color(0xFF1F2329),
)

val LocalZeroChatColors = staticCompositionLocalOf { LightExtras }

@Composable
fun ZeroChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalZeroChatColors provides if (darkTheme) DarkExtras else LightExtras,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = ZeroChatTypography,
            shapes = ZeroChatShapes,
            content = content,
        )
    }
}

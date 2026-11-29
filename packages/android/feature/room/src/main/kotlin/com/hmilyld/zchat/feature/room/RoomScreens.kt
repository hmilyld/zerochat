package com.hmilyld.zchat.feature.room

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hmilyld.zchat.core.data.FailureReason
import com.hmilyld.zchat.core.data.SessionState
import com.hmilyld.zchat.core.data.ThemeMode
import com.hmilyld.zchat.core.designsystem.CodeText
import com.hmilyld.zchat.core.designsystem.SegmentedCodeInput
import com.hmilyld.zchat.core.designsystem.Spacing
import com.hmilyld.zchat.core.designsystem.Touch
import com.hmilyld.zchat.core.designsystem.formatRoomCode
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    themeMode: ThemeMode,
    onThemeSelect: (ThemeMode) -> Unit,
    localeTag: String?,
    onLocaleSelect: (String?) -> Unit,
    onAbout: () -> Unit,
    modifier: Modifier = Modifier,
    debugInfo: String? = null,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(horizontal = Spacing.xl),
        ) {
            Spacer(Modifier.height(Spacing.sm))
            Wordmark(
                themeMode = themeMode,
                onThemeSelect = onThemeSelect,
                localeTag = localeTag,
                onLocaleSelect = onLocaleSelect,
            )

            Spacer(Modifier.weight(1f))

            Text(
                text = stringResource(R.string.home_headline),
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(Spacing.xs + 2.dp))
            Text(
                text = stringResource(R.string.home_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.xl))

            Button(
                onClick = onCreate,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Touch.min),
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = stringResource(R.string.action_create_room),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Spacer(Modifier.height(Spacing.xs))
            TextButton(
                onClick = onJoin,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.action_join_room),
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            Spacer(Modifier.weight(1f))

            TextButton(onClick = onAbout, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.home_about),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = stringResource(R.string.home_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            if (debugInfo != null) {
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = debugInfo,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(Spacing.md))
        }
    }
}

@Composable
private fun Wordmark(
    themeMode: ThemeMode,
    onThemeSelect: (ThemeMode) -> Unit,
    localeTag: String?,
    onLocaleSelect: (String?) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Z",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = "ZeroChat",
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.weight(1f))
        LanguageToggle(current = localeTag, onSelect = onLocaleSelect)
        ThemeToggle(current = themeMode, onSelect = onThemeSelect)
    }
}

/** 语言切换：地球图标 + 六个选项（跟随系统 + 五种语言）。 */
@Composable
private fun LanguageToggle(current: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val title = stringResource(R.string.language_title)

    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(Touch.min)) {
            Canvas(
                modifier = Modifier
                    .size(18.dp)
                    .clearAndSetSemantics { contentDescription = title },
            ) {
                val stroke = 1.4.dp.toPx()
                val radius = size.minDimension / 2f - stroke / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(colors.onSurfaceVariant, radius, style = Stroke(stroke))
                drawOval(
                    color = colors.onSurfaceVariant,
                    topLeft = Offset(center.x - radius * 0.45f, center.y - radius),
                    size = Size(radius * 0.9f, radius * 2f),
                    style = Stroke(stroke),
                )
                drawLine(
                    color = colors.onSurfaceVariant,
                    start = Offset(center.x - radius, center.y),
                    end = Offset(center.x + radius, center.y),
                    strokeWidth = stroke,
                )
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            LANGUAGE_OPTIONS.forEach { (tag, nativeName) ->
                DropdownMenuItem(
                    text = { Text(if (tag == null) stringResource(R.string.language_system) else nativeName) },
                    leadingIcon = {
                        Text(
                            text = if (tag == current) "✓" else "",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.primary,
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(tag)
                    },
                )
            }
        }
    }
}

/** 语言名称用各自的语言书写，不随界面语言变化。 */
private val LANGUAGE_OPTIONS = listOf(
    null to "",
    "en" to "English",
    "zh" to "中文",
    "ja" to "日本語",
    "ko" to "한국어",
    "ru" to "Русский",
)

@Composable
fun AboutScreen(
    versionName: String,
    onBack: () -> Unit,
    onCheckUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScrollCompat()
                .padding(horizontal = Spacing.lg),
        ) {
            ScreenBar(
                title = stringResource(R.string.about_title),
                onBack = onBack,
                backIcon = Icons.AutoMirrored.Filled.ArrowBack,
                backDescription = stringResource(R.string.action_back),
            )

            Spacer(Modifier.height(Spacing.sm))
            Text(text = "ZeroChat", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = stringResource(R.string.about_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )

            Spacer(Modifier.height(Spacing.xl))
            AboutPoint(stringResource(R.string.about_point_e2e))
            AboutPoint(stringResource(R.string.about_point_account))
            AboutPoint(stringResource(R.string.about_point_nostore))

            Spacer(Modifier.height(Spacing.xl))
            Text(
                text = stringResource(R.string.about_source),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = GITHUB_URL,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.primary,
                modifier = Modifier.clickable {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(GITHUB_URL)),
                        )
                    }
                },
            )

            Spacer(Modifier.height(Spacing.xxl))
            Text(
                text = stringResource(R.string.about_check_update),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.primary,
                modifier = Modifier.clickable(onClick = onCheckUpdate),
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = stringResource(R.string.about_version, versionName),
                style = MaterialTheme.typography.labelSmall,
                color = colors.outline,
            )
            Spacer(Modifier.height(Spacing.xs))
            Text(
                text = stringResource(R.string.about_licenses),
                style = MaterialTheme.typography.labelSmall,
                color = colors.outline,
            )
            Spacer(Modifier.height(Spacing.xl))
        }
    }
}

@Composable
private fun AboutPoint(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.outline),
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 设置项少，直接滚动；这里只做一个小包装，避免额外依赖。 */
@Composable
private fun Modifier.verticalScrollCompat(): Modifier =
    this.verticalScroll(rememberScrollState())

private const val GITHUB_URL = "https://github.com/hmilyld/zerochat"

/** 明暗选择：一个对比度图标 + 三项菜单，默认跟随系统。 */
@Composable
private fun ThemeToggle(current: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val appearance = stringResource(R.string.theme_appearance)

    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(Touch.min)) {
            Canvas(
                modifier = Modifier
                    .size(18.dp)
                    .clearAndSetSemantics { contentDescription = appearance },
            ) {
                val strokeWidth = 1.4.dp.toPx()
                val radius = size.minDimension / 2f - strokeWidth / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    color = colors.onSurfaceVariant,
                    radius = radius,
                    style = Stroke(width = strokeWidth),
                )
                drawArc(
                    color = colors.onSurfaceVariant,
                    startAngle = 90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                )
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ThemeMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(themeLabel(option))) },
                    leadingIcon = {
                        Text(
                            text = if (option == current) "✓" else "",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.primary,
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

private fun themeLabel(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

@Composable
fun CreateRoomScreen(
    state: SessionState,
    code: String?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    debugDetail: String? = null,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(horizontal = Spacing.xl),
        ) {
            ScreenBar(
                title = stringResource(R.string.create_title),
                onBack = onCancel,
                backIcon = Icons.Filled.Close,
                backDescription = stringResource(R.string.action_cancel),
            )

            when (state) {
                is SessionState.Failed -> {
                    Spacer(Modifier.weight(1f))
                    FailureBlock(state.reason, debugDetail)
                    Spacer(Modifier.weight(1f))
                }

                SessionState.Creating -> {
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = stringResource(R.string.create_creating),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.weight(1f))
                }

                else -> {
                    val expiresAt = (state as? SessionState.WaitingForPeer)?.expiresAtEpochMillis ?: 0L
                    val remaining = rememberRemainingSeconds(expiresAt)
                    val total = remember(expiresAt) {
                        secondsUntil(expiresAt).coerceAtLeast(1L)
                    }
                    val fraction = (remaining.toFloat() / total).coerceIn(0f, 1f)

                    Spacer(Modifier.weight(1f))

                    Text(
                        text = stringResource(R.string.create_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(Spacing.md))
                    CodeText(text = formatRoomCode(code))
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        text = stringResource(R.string.create_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.height(Spacing.lg))
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    Text(
                        text = stringResource(R.string.create_remaining, remaining),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )

                    Spacer(Modifier.weight(1f))

                    TextButton(
                        onClick = {
                            val digits = code.orEmpty().filter(Char::isDigit)
                            if (digits.isNotEmpty()) {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("room code", digits))
                                copied = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(if (copied) R.string.create_copied else R.string.create_copy),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            Spacer(Modifier.height(Spacing.md))
        }
    }
}

@Composable
fun JoinRoomScreen(
    state: SessionState,
    onSubmit: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    debugDetail: String? = null,
) {
    var input by remember { mutableStateOf("") }
    val joining = state is SessionState.Joining
    val canSubmit = input.length == CODE_LENGTH && !joining

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .fillMaxSize()
                .padding(horizontal = Spacing.lg),
        ) {
            ScreenBar(
                title = stringResource(R.string.join_title),
                onBack = onBack,
                backIcon = Icons.AutoMirrored.Filled.ArrowBack,
                backDescription = stringResource(R.string.action_back),
            )

            // 进页面会自动唤起键盘；内容略偏上，避免在缩短的可视区域里显得太靠下。
            Spacer(Modifier.weight(0.6f))

            Text(
                text = stringResource(R.string.join_label),
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(Spacing.lg))
            SegmentedCodeInput(
                value = input,
                onValueChange = { value ->
                    input = value
                    // 输满 8 位直接加入；保留按钮用于失败后重试。
                    if (value.length == CODE_LENGTH && !joining) {
                        onSubmit(value)
                    }
                },
                enabled = !joining,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = stringResource(R.string.join_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )

            if (state is SessionState.Failed) {
                Spacer(Modifier.height(Spacing.sm))
                Text(
                    text = stringResource(failureText(state.reason)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                if (debugDetail != null) {
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = debugDetail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }

            Spacer(Modifier.height(Spacing.xl))
            Button(
                onClick = { onSubmit(input) },
                enabled = canSubmit,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Touch.min),
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = stringResource(if (joining) R.string.join_joining else R.string.join_submit),
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ScreenBar(
    title: String,
    onBack: (() -> Unit)?,
    backIcon: androidx.compose.ui.graphics.vector.ImageVector,
    backDescription: String,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Touch.min),
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(Touch.min),
            ) {
                Icon(
                    imageVector = backIcon,
                    contentDescription = backDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

@Composable
private fun FailureBlock(reason: FailureReason, debugDetail: String?) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            text = stringResource(failureText(reason)),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
        if (debugDetail != null) {
            Text(
                text = debugDetail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                textAlign = TextAlign.Center,
            )
        }
    }
}

internal fun failureText(reason: FailureReason): Int = when (reason) {
    FailureReason.ROOM_NOT_FOUND -> R.string.error_room_not_found
    FailureReason.ROOM_FULL -> R.string.error_room_full
    FailureReason.ROOM_EXPIRED -> R.string.error_room_expired
    FailureReason.RATE_LIMITED -> R.string.error_rate_limited
    FailureReason.NETWORK -> R.string.error_network
    FailureReason.HANDSHAKE_FAILED -> R.string.error_handshake
    FailureReason.UNKNOWN -> R.string.error_unknown
}

@Composable
private fun rememberRemainingSeconds(expiresAt: Long): Long {
    var remaining by remember(expiresAt) { mutableLongStateOf(secondsUntil(expiresAt)) }
    LaunchedEffect(expiresAt) {
        while (remaining > 0) {
            delay(1_000)
            remaining = secondsUntil(expiresAt)
        }
    }
    return remaining
}

private fun secondsUntil(expiresAt: Long): Long =
    ((expiresAt - System.currentTimeMillis()) / 1_000).coerceAtLeast(0)

internal const val CODE_LENGTH = 8

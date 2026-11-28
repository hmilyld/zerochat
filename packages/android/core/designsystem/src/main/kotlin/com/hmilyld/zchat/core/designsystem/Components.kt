package com.hmilyld.zchat.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 等宽码点文本：房间码与安全码都用它，避免两处样式漂移。 */
@Composable
fun CodeText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = ZeroChatType.codeLarge,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Text(text = text, modifier = modifier, style = style, color = color)
}

/**
 * 8 格分段输入。视觉上是 8 个格子，实际由一个隐藏的 BasicTextField 接收输入，
 * 粘贴、删除、输入法行为都交给系统，我们只负责画格子。
 *
 * 格子宽度按可用宽度计算（8 格在 320dp 屏上也不溢出），高度随之等比。
 */
@Composable
fun SegmentedCodeInput(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    length: Int = 8,
    enabled: Boolean = true,
    autoFocus: Boolean = true,
) {
    val focusRequester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }

    BoxWithConstraints(modifier) {
        val gap = Spacing.xs + 2.dp
        val cellWidth = ((maxWidth - gap * (length - 1)) / length).coerceIn(22.dp, 34.dp)
        val cellHeight = cellWidth * 1.34f

        Box {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                repeat(length) { index ->
                    CodeCell(
                        char = value.getOrNull(index),
                        active = focused && index == value.length.coerceAtMost(length - 1),
                        enabled = enabled,
                        width = cellWidth,
                        height = cellHeight,
                    )
                }
            }

            BasicTextField(
                value = value,
                onValueChange = { raw -> onValueChange(raw.filter(Char::isDigit).take(length)) },
                enabled = enabled,
                singleLine = true,
                textStyle = TextStyle(color = Color.Transparent),
                cursorBrush = SolidColor(Color.Transparent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier
                    .matchParentSize()
                    .focusRequester(focusRequester)
                    .onFocusChanged { focused = it.isFocused }
                    .semantics {
                        contentDescription = "房间码，已输入 ${value.length} 位，共 $length 位"
                    },
            )
        }
    }
}

@Composable
private fun CodeCell(
    char: Char?,
    active: Boolean,
    enabled: Boolean,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(9.dp))
            .background(if (enabled) colors.surface else colors.surfaceContainerHigh)
            .border(
                width = if (active) 2.dp else 1.dp,
                color = if (active) colors.primary else colors.outlineVariant,
                shape = RoundedCornerShape(9.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = char?.toString().orEmpty(),
            style = ZeroChatType.codeSmall.copy(
                fontSize = 15.sp,
                letterSpacing = 0.sp,
                fontFamily = FontFamily.Monospace,
            ),
            color = colors.onSurface,
        )
    }
}

/** 连接状态点，5dp；必须带 contentDescription，颜色不能是唯一信息。 */
@Composable
fun StatusDot(
    color: Color,
    description: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(5.dp)
            .clip(CircleShape)
            .background(color)
            .semantics { contentDescription = description },
    )
}

/**
 * 一条内联提示（安全码、对方掉线等）。高度至少 32dp，不占整行视觉；
 * 点整条触发 [onClick]，右侧可选关闭。
 */
@Composable
fun InlineBanner(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    dismissDescription: String? = null,
) {
    val extras = LocalZeroChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraSmall)
            .background(extras.bannerContainer)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 32.dp)
            .padding(
                start = Spacing.md,
                end = if (onDismiss != null) Spacing.xs else Spacing.md,
                top = Spacing.xs,
                bottom = Spacing.xs,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = extras.onBanner,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Start,
        )
        if (onDismiss != null && dismissDescription != null) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss)
                    .semantics { contentDescription = dismissDescription },
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "✕", style = MaterialTheme.typography.labelSmall, color = extras.onBanner)
            }
        } else if (onClick != null) {
            Text(
                text = "›",
                style = MaterialTheme.typography.labelLarge,
                color = extras.onBanner,
                modifier = Modifier.padding(horizontal = Spacing.xs),
            )
        }
    }
}

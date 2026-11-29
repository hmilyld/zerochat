package com.hmilyld.zchat.feature.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.hmilyld.zchat.core.data.ChatMessage
import com.hmilyld.zchat.core.data.FailureReason
import com.hmilyld.zchat.core.data.RoomDeadline
import com.hmilyld.zchat.core.data.RoomDeadlineKind
import com.hmilyld.zchat.core.data.SessionState
import com.hmilyld.zchat.core.designsystem.LocalZeroChatColors
import com.hmilyld.zchat.core.designsystem.Spacing
import com.hmilyld.zchat.core.designsystem.StatusDot
import com.hmilyld.zchat.core.designsystem.Touch
import com.hmilyld.zchat.core.designsystem.ZeroChatType
import com.hmilyld.zchat.core.designsystem.formatRoomCode
import com.hmilyld.zchat.core.designsystem.formatSafetyCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BubbleShapeIn = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 6.dp, bottomStart = 2.dp)
private val BubbleShapeOut = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 2.dp, bottomStart = 6.dp)

@Composable
fun ChatScreen(
    state: SessionState,
    code: String?,
    messages: List<ChatMessage>,
    deadline: RoomDeadline?,
    onSend: (String) -> Unit,
    onSendImage: (ByteArray, String, Int, Int) -> Unit,
    onSendFile: (String, String, ByteArray) -> Unit,
    maxFileBytes: Int,
    maxTextBytes: Int,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ready = state is SessionState.Ready
    val colors = MaterialTheme.colorScheme
    val extras = LocalZeroChatColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var busy by remember { mutableStateOf(false) }
    var attachmentError by remember { mutableStateOf<Int?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var viewerImage by remember { mutableStateOf<ByteArray?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var attachMenuOpen by remember { mutableStateOf(false) }
    var showSafety by remember { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }

    val sas = (state as? SessionState.Ready)?.sas
    val graceSeconds = rememberCountdownSeconds(
        deadline?.takeIf { it.kind == RoomDeadlineKind.PEER_GRACE },
    )
    val idleSeconds = rememberCountdownSeconds(
        deadline?.takeIf { it.kind == RoomDeadlineKind.IDLE },
    )

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    val deliverImage: (Uri) -> Unit = { uri ->
        busy = true
        attachmentError = null
        scope.launch {
            when (val result = ImageCompressor.compress(context, uri)) {
                is ImageResult.Success -> {
                    val image = result.image
                    onSendImage(image.bytes, image.mime, image.width, image.height)
                }
                is ImageResult.Failure -> attachmentError =
                    if (result.reason == ImageFailure.TOO_LARGE) R.string.chat_image_too_large else R.string.chat_image_failed
            }
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) deliverImage(uri)
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) deliverImage(uri)
    }

    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        attachmentError = null
        scope.launch {
            when (val result = DocumentReader.read(context, uri, maxFileBytes)) {
                is DocumentResult.Success -> onSendFile(result.name, result.mime, result.bytes)
                is DocumentResult.Failure -> attachmentError =
                    if (result.tooLarge) R.string.chat_file_too_large else R.string.chat_file_failed
            }
            busy = false
        }
    }

    val launchCamera: () -> Unit = {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File.createTempFile("shot-", ".jpg", dir)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingCameraUri = uri
        camera.launch(uri)
    }

    val openFile: (ChatMessage) -> Unit = { message ->
        val bytes = message.file
        if (bytes != null) {
            runCatching {
                val dir = File(context.cacheDir, "received").apply { mkdirs() }
                val file = File(dir, (message.fileName ?: "file").replace('/', '_'))
                file.writeBytes(bytes)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, message.fileMime ?: "*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(intent)
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = extras.chatBackground,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .fillMaxSize(),
        ) {
            ChatTopBar(
                code = code,
                state = state,
                menuOpen = menuOpen,
                onMenuOpenChange = { menuOpen = it },
                onBack = { showLeaveConfirm = true },
                onShowSafety = { showSafety = true },
                onCopyCode = {
                    val digits = code.orEmpty().filter(Char::isDigit)
                    if (digits.isNotEmpty()) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("room code", digits))
                    }
                },
                onLeave = { showLeaveConfirm = true },
            )

            if (state is SessionState.Closed) {
                ClosedBlock(onLeave = onLeave, modifier = Modifier.weight(1f))
            } else {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    val bubbleMax = maxWidth * 0.66f
                    MessageList(
                        messages = messages,
                        listState = listState,
                        bubbleMaxWidth = bubbleMax,
                        sas = sas,
                        ready = ready,
                        peerLeft = state is SessionState.WaitingForPeer,
                        onShowSafety = { showSafety = true },
                        onOpenFile = openFile,
                        onOpenImage = { viewerImage = it },
                    )
                }

                // 最后 30 秒才出现：宽限和空闲不会同时生效，先到者优先。
                when {
                    graceSeconds != null -> TimerBanner(
                        text = stringResource(R.string.chat_grace_countdown, graceSeconds),
                    )
                    idleSeconds != null -> TimerBanner(
                        text = stringResource(R.string.chat_idle_countdown, idleSeconds),
                    )
                }

                attachmentError?.let { errorRes ->
                    Text(
                        text = stringResource(errorRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.error,
                        modifier = Modifier.padding(horizontal = Spacing.md),
                    )
                }

                Composer(
                    ready = ready,
                    busy = busy,
                    attachMenuOpen = attachMenuOpen,
                    onAttachMenuChange = { attachMenuOpen = it },
                    onPickGallery = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onTakePhoto = launchCamera,
                    onPickFile = { document.launch(arrayOf("*/*")) },
                    onSend = { text ->
                        if (text.encodeToByteArray().size > maxTextBytes) {
                            attachmentError = R.string.chat_text_too_long
                            false
                        } else {
                            attachmentError = null
                            onSend(text)
                            true
                        }
                    },
                )
            }
        }
    }

    if (showSafety && sas != null) {
        SafetyCodeSheet(sas = sas, onDismiss = { showSafety = false })
    }

    if (showLeaveConfirm) {
        LeaveRoomDialog(
            onConfirm = {
                showLeaveConfirm = false
                onLeave()
            },
            onDismiss = { showLeaveConfirm = false },
        )
    }

    viewerImage?.let { bytes ->
        ImageViewerDialog(bytes = bytes, onDismiss = { viewerImage = null })
    }
}

private const val WARNING_SECONDS = 30

/**
 * 只在剩余时间进入 30 秒后返回秒数，避免为 10 分钟的空闲窗口每秒重组。
 * 服务端计时器一变，[deadline] 就换新对象，协程随之重启。
 */
@Composable
private fun rememberCountdownSeconds(deadline: RoomDeadline?): Int? {
    var seconds by remember(deadline) { mutableStateOf<Int?>(null) }
    LaunchedEffect(deadline) {
        seconds = null
        if (deadline == null) return@LaunchedEffect
        val warnAtNanos = deadline.atNanos - WARNING_SECONDS * 1_000_000_000L
        val waitMs = (warnAtNanos - System.nanoTime()) / 1_000_000L
        if (waitMs > 0) delay(waitMs)
        while (true) {
            val remainingMs = (deadline.atNanos - System.nanoTime()) / 1_000_000L
            if (remainingMs <= 0L) {
                seconds = null
                break
            }
            seconds = ((remainingMs + 999L) / 1000L).toInt()
            delay(250)
        }
    }
    return seconds
}

@Composable
private fun TimerBanner(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.08f))
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
    )
}

@Composable
private fun ChatTopBar(
    code: String?,
    state: SessionState,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onShowSafety: () -> Unit,
    onCopyCode: () -> Unit,
    onLeave: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val extras = LocalZeroChatColors.current
    val statusColor = when (state) {
        is SessionState.Ready -> extras.success
        is SessionState.Failed -> colors.error
        else -> colors.outline
    }
    val statusLabel = when (state) {
        is SessionState.Ready -> R.string.chat_ready
        is SessionState.Failed -> R.string.chat_status_failed
        SessionState.Closed -> R.string.chat_closed
        else -> R.string.chat_handshaking
    }

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .height(48.dp)
                .padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(Touch.min)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.chat_back_home),
                    tint = colors.onSurface,
                )
            }

            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(color = statusColor, description = stringResource(statusLabel))
                Spacer(Modifier.width(Spacing.xs + 2.dp))
                Text(
                    text = formatRoomCode(code),
                    style = ZeroChatType.codeSmall.copy(fontSize = 15.sp, letterSpacing = 1.sp),
                    color = colors.onSurface,
                    maxLines = 1,
                )
            }

            Box {
                IconButton(
                    onClick = { onMenuOpenChange(true) },
                    modifier = Modifier.size(Touch.min),
                ) {
                    Text(
                        text = "···",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenuOpenChange(false) }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_menu_safety)) },
                        onClick = {
                            onMenuOpenChange(false)
                            onShowSafety()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_menu_copy)) },
                        onClick = {
                            onMenuOpenChange(false)
                            onCopyCode()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_menu_leave), color = colors.error) },
                        onClick = {
                            onMenuOpenChange(false)
                            onLeave()
                        },
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
    }
}

@Composable
private fun MessageList(
    messages: List<ChatMessage>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    bubbleMaxWidth: Dp,
    sas: String?,
    ready: Boolean,
    peerLeft: Boolean,
    onShowSafety: () -> Unit,
    onOpenFile: (ChatMessage) -> Unit,
    onOpenImage: (ByteArray) -> Unit,
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val lastFromMeId = remember(messages) { messages.lastOrNull { it.fromMe }?.id }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = Spacing.sm),
    ) {
        if (sas != null) {
            item {
                SystemNotice(
                    text = stringResource(R.string.chat_system_safety, formatSafetyCode(sas)),
                    onClick = onShowSafety,
                )
            }
        } else if (!ready) {
            item {
                SystemNotice(text = stringResource(R.string.chat_handshaking))
            }
        }

        itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
            val previous = messages.getOrNull(index - 1)
            val sameSender = previous != null &&
                previous.fromMe == message.fromMe &&
                message.timestamp - previous.timestamp <= 10 * 60_000
            val newTimeGroup = previous == null || message.timestamp - previous.timestamp > 10 * 60_000

            Column {
                if (newTimeGroup) {
                    Text(
                        text = timeFormat.format(Date(message.timestamp)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Spacing.lg, bottom = Spacing.sm),
                    )
                }
                MessageRow(
                    message = message,
                    showRead = message.fromMe && message.read && message.id == lastFromMeId,
                    bubbleMaxWidth = bubbleMaxWidth,
                    onOpenFile = { onOpenFile(message) },
                    onOpenImage = onOpenImage,
                )
                Spacer(Modifier.height(if (sameSender) Spacing.sm else Spacing.lg))
            }
        }

        if (peerLeft) {
            item {
                SystemNotice(text = stringResource(R.string.chat_peer_left))
            }
        }
    }
}

@Composable
private fun MessageRow(
    message: ChatMessage,
    showRead: Boolean,
    bubbleMaxWidth: Dp,
    onOpenFile: () -> Unit,
    onOpenImage: (ByteArray) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fromMe = message.fromMe

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md),
        horizontalArrangement = if (fromMe) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!fromMe) {
            PrivacyAvatar(isMe = false)
            Spacer(Modifier.width(Spacing.sm))
        }

        Column(horizontalAlignment = if (fromMe) Alignment.End else Alignment.Start) {
            val file = message.file
            val image = message.image
            when {
                file != null -> FileBubble(message, bubbleMaxWidth, onOpenFile)
                image != null -> ImageBubble(image, bubbleMaxWidth, onClick = { onOpenImage(image) })
                else -> TextBubble(text = message.text, fromMe = fromMe, maxWidth = bubbleMaxWidth)
            }
            if (showRead) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.chat_read),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.outline,
                )
            }
        }

        if (fromMe) {
            Spacer(Modifier.width(Spacing.sm))
            PrivacyAvatar(isMe = true)
        }
    }
}

/** 40dp 的匿名头像：两侧都用盾牌，只靠底色区分自己与对方。 */
@Composable
private fun PrivacyAvatar(isMe: Boolean) {
    val colors = MaterialTheme.colorScheme
    val background = if (isMe) colors.primary else colors.surface
    val foreground = if (isMe) colors.onPrimary else colors.outline

    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(20.dp)) {
            val w = size.width
            val h = size.height
            val shield = Path().apply {
                moveTo(w / 2f, 0f)
                lineTo(w, h * 0.2f)
                lineTo(w, h * 0.55f)
                quadraticBezierTo(w, h * 0.85f, w / 2f, h)
                quadraticBezierTo(0f, h * 0.85f, 0f, h * 0.55f)
                lineTo(0f, h * 0.2f)
                close()
            }
            drawPath(shield, foreground)
        }
    }
}

@Composable
private fun TextBubble(text: String, fromMe: Boolean, maxWidth: Dp) {
    val colors = MaterialTheme.colorScheme
    val extras = LocalZeroChatColors.current
    Surface(
        color = if (fromMe) colors.primary else extras.bubbleIncoming,
        shape = if (fromMe) BubbleShapeOut else BubbleShapeIn,
        modifier = Modifier.widthIn(max = maxWidth),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (fromMe) colors.onPrimary else colors.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun FileBubble(message: ChatMessage, maxWidth: Dp, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val extras = LocalZeroChatColors.current
    val sizeKb = ((message.file?.size ?: 0) / 1024).coerceAtLeast(1)
    Surface(
        color = extras.bubbleIncoming,
        shape = if (message.fromMe) BubbleShapeOut else BubbleShapeIn,
        modifier = Modifier
            .widthIn(max = maxWidth)
            .clickable(onClick = onOpen),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(
                text = message.fileName ?: stringResource(R.string.chat_file_fallback_name),
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.chat_file_size, sizeKb),
                style = MaterialTheme.typography.labelSmall,
                color = colors.outline,
            )
        }
    }
}

@Composable
private fun ImageBubble(bytes: ByteArray, maxWidth: Dp, onClick: () -> Unit) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, bytes) {
        value = withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }

    val image = bitmap
    if (image == null) {
        Box(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .height(120.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        return
    }

    Image(
        bitmap = image,
        contentDescription = stringResource(R.string.chat_image_description),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .widthIn(max = maxWidth)
            .heightIn(max = 220.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
    )
}

@Composable
private fun SystemNotice(text: String, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.xl, vertical = Spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = colors.outline,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceContainerHigh)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun Composer(
    ready: Boolean,
    busy: Boolean,
    attachMenuOpen: Boolean,
    onAttachMenuChange: (Boolean) -> Unit,
    onPickGallery: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickFile: () -> Unit,
    /** 返回 true 表示已接受，输入框才清空。 */
    onSend: (String) -> Boolean,
) {
    val colors = MaterialTheme.colorScheme
    var draft by rememberSaveable { mutableStateOf("") }

    Column {
        HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainerLow)
                .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box {
                IconButton(
                    onClick = { onAttachMenuChange(true) },
                    enabled = ready && !busy,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = stringResource(R.string.chat_attach),
                        tint = if (ready) colors.onSurfaceVariant else colors.outline,
                    )
                }
                DropdownMenu(expanded = attachMenuOpen, onDismissRequest = { onAttachMenuChange(false) }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_image_pick)) },
                        onClick = {
                            onAttachMenuChange(false)
                            onPickGallery()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_take_photo)) },
                        onClick = {
                            onAttachMenuChange(false)
                            onTakePhoto()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_file_pick)) },
                        onClick = {
                            onAttachMenuChange(false)
                            onPickFile()
                        },
                    )
                }
            }

            Spacer(Modifier.width(Spacing.xs))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp, max = 120.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surface)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    enabled = ready,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = if (ready) colors.onSurface else colors.outline,
                    ),
                    cursorBrush = SolidColor(colors.primary),
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { innerTextField ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(
                                    text = stringResource(
                                        if (ready) R.string.chat_input_hint else R.string.chat_locked,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.outline,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
            }

            if (draft.isNotBlank()) {
                Spacer(Modifier.width(Spacing.sm))
                Button(
                    onClick = {
                        if (onSend(draft)) draft = ""
                    },
                    enabled = ready,
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text(
                        text = stringResource(R.string.chat_send),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun ClosedBlock(onLeave: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.chat_closed_title),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
        )
        Spacer(Modifier.height(Spacing.sm))
        Text(
            text = stringResource(R.string.chat_closed_body),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Spacing.lg))
        TextButton(onClick = onLeave) {
            Text(stringResource(R.string.chat_back_home))
        }
    }
}

@Composable
fun LeaveRoomDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_leave_title)) },
        text = { Text(stringResource(R.string.chat_leave_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.chat_leave_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_leave_cancel))
            }
        },
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SafetyCodeSheet(sas: String, onDismiss: () -> Unit) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.xl)
                .padding(bottom = Spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.chat_safety_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(Spacing.lg))
            Text(
                text = formatSafetyCode(sas),
                style = ZeroChatType.codeMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(Spacing.md))
            Text(
                text = stringResource(R.string.chat_safety_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(Spacing.lg))
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_safety_ok))
            }
        }
    }
}

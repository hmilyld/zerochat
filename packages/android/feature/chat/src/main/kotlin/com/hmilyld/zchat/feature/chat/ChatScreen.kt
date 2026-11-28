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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hmilyld.zchat.core.data.ChatMessage
import com.hmilyld.zchat.core.data.FailureReason
import com.hmilyld.zchat.core.data.SessionState
import com.hmilyld.zchat.core.designsystem.InlineBanner
import com.hmilyld.zchat.core.designsystem.LocalZeroChatColors
import com.hmilyld.zchat.core.designsystem.Spacing
import com.hmilyld.zchat.core.designsystem.StatusDot
import com.hmilyld.zchat.core.designsystem.Touch
import com.hmilyld.zchat.core.designsystem.ZeroChatType
import com.hmilyld.zchat.core.designsystem.formatRoomCode
import com.hmilyld.zchat.core.designsystem.formatSafetyCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatScreen(
    state: SessionState,
    code: String?,
    messages: List<ChatMessage>,
    onSend: (String) -> Unit,
    onSendImage: (ByteArray, String, Int, Int) -> Unit,
    onSendFile: (String, String, ByteArray) -> Unit,
    maxFileBytes: Int,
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
    var safetyBannerVisible by rememberSaveable { mutableStateOf(true) }

    val sas = (state as? SessionState.Ready)?.sas

    // 安全码横幅只在"还没有真正开始聊"时占位，收到对方第一条消息就收起。
    LaunchedEffect(messages.size) {
        if (messages.any { !it.fromMe }) safetyBannerVisible = false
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
        containerColor = colors.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .fillMaxSize(),
        ) {
            ChatHeader(
                code = code,
                state = state,
                menuOpen = menuOpen,
                onMenuOpenChange = { menuOpen = it },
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
                ClosedBlock(onLeave = onLeave)
                return@Column
            }

            if (safetyBannerVisible && sas != null) {
                InlineBanner(
                    text = stringResource(R.string.chat_banner_safety, formatSafetyCode(sas)),
                    onClick = { showSafety = true },
                    onDismiss = { safetyBannerVisible = false },
                    dismissDescription = stringResource(R.string.chat_banner_dismiss),
                    modifier = Modifier.padding(horizontal = Spacing.md),
                )
                Spacer(Modifier.height(Spacing.xs))
            }

            if (state is SessionState.WaitingForPeer) {
                InlineBanner(
                    text = stringResource(R.string.chat_peer_left),
                    modifier = Modifier.padding(horizontal = Spacing.md),
                )
                Spacer(Modifier.height(Spacing.xs))
            }

            if (!ready && state !is SessionState.WaitingForPeer) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.chat_handshaking),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            } else if (messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.chat_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.outline,
                    )
                }
            } else {
                MessageList(
                    messages = messages,
                    modifier = Modifier.weight(1f),
                    listState = listState,
                    onOpenFile = openFile,
                    onOpenImage = { viewerImage = it },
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
                onSend = onSend,
            )
        }
    }

    if (showSafety && sas != null) {
        SafetyCodeSheet(
            sas = sas,
            onDismiss = { showSafety = false },
        )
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

@Composable
private fun ChatHeader(
    code: String?,
    state: SessionState,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, end = Spacing.xs, top = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = formatRoomCode(code),
                style = ZeroChatType.codeSmall,
                color = colors.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(color = statusColor, description = stringResource(statusLabel))
                Spacer(Modifier.width(Spacing.xs))
                Text(
                    text = stringResource(statusLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        Box {
            IconButton(
                onClick = { onMenuOpenChange(true) },
                modifier = Modifier.size(Touch.min),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.chat_menu_more),
                    tint = colors.onSurfaceVariant,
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
                    text = {
                        Text(
                            text = stringResource(R.string.chat_menu_leave),
                            color = colors.error,
                        )
                    },
                    onClick = {
                        onMenuOpenChange(false)
                        onLeave()
                    },
                )
            }
        }
    }
}

@Composable
private fun MessageList(
    messages: List<ChatMessage>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenFile: (ChatMessage) -> Unit,
    onOpenImage: (ByteArray) -> Unit,
    modifier: Modifier = Modifier,
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val lastFromMeId = remember(messages) { messages.lastOrNull { it.fromMe }?.id }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.md),
    ) {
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
                            .padding(top = Spacing.md, bottom = Spacing.md),
                    )
                }
                MessageRow(
                    message = message,
                    showRead = message.fromMe && message.read && message.id == lastFromMeId,
                    onOpenFile = { onOpenFile(message) },
                    onOpenImage = onOpenImage,
                )
                // 同人连发紧凑、换人拉开，节奏对齐微信。
                Spacer(Modifier.height(if (sameSender) 6.dp else 16.dp))
            }
        }
    }
}

@Composable
private fun MessageRow(
    message: ChatMessage,
    showRead: Boolean,
    onOpenFile: () -> Unit,
    onOpenImage: (ByteArray) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.fromMe) Alignment.End else Alignment.Start,
    ) {
        val file = message.file
        val image = message.image
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val maxBubbleWidth = maxWidth * 0.74f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (message.fromMe) Arrangement.End else Arrangement.Start,
            ) {
                when {
                    file != null -> FileBubble(message, maxBubbleWidth, onOpenFile)
                    image != null -> ImageBubble(image, maxBubbleWidth, onClick = { onOpenImage(image) })
                    else -> TextBubble(text = message.text, fromMe = message.fromMe, maxWidth = maxBubbleWidth)
                }
            }
        }
        if (showRead) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.chat_read),
                style = MaterialTheme.typography.labelSmall,
                color = colors.outline,
                modifier = Modifier.padding(end = Spacing.xs),
            )
        }
    }
}

@Composable
private fun TextBubble(text: String, fromMe: Boolean, maxWidth: androidx.compose.ui.unit.Dp) {
    val colors = MaterialTheme.colorScheme
    val shape = if (fromMe) {
        RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp)
    } else {
        RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 4.dp, bottomEnd = 14.dp)
    }
    Surface(
        color = if (fromMe) colors.primary else colors.surface,
        shape = shape,
        border = if (fromMe) null else androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.widthIn(max = maxWidth),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (fromMe) colors.onPrimary else colors.onSurface,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = 10.dp),
        )
    }
}

@Composable
private fun FileBubble(message: ChatMessage, maxWidth: androidx.compose.ui.unit.Dp, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val sizeKb = ((message.file?.size ?: 0) / 1024).coerceAtLeast(1)
    Surface(
        color = colors.surface,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier
            .widthIn(max = maxWidth)
            .clickable(onClick = onOpen),
    ) {
        Column(modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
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
private fun ImageBubble(bytes: ByteArray, maxWidth: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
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
                .clip(RoundedCornerShape(14.dp))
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
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    )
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
    onSend: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var draft by rememberSaveable { mutableStateOf("") }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            IconButton(
                onClick = { onAttachMenuChange(true) },
                enabled = ready && !busy,
                modifier = Modifier.size(Touch.min),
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

        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            enabled = ready,
            maxLines = 4,
            shape = RoundedCornerShape(999.dp),
            placeholder = {
                Text(
                    text = stringResource(if (ready) R.string.chat_input_hint else R.string.chat_locked),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )

        Spacer(Modifier.width(Spacing.sm))

        FilledIconButton(
            onClick = {
                onSend(draft)
                draft = ""
            },
            enabled = ready && draft.isNotBlank(),
            modifier = Modifier.size(Touch.min),
        ) {
            Text(text = "↑", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun ClosedBlock(onLeave: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(Spacing.xxl))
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

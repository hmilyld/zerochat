package com.hmilyld.zchat.feature.chat

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.hmilyld.zchat.core.data.ChatMessage
import com.hmilyld.zchat.core.data.FailureReason
import com.hmilyld.zchat.core.data.SessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ChatScreen(
    state: SessionState,
    code: String?,
    messages: List<ChatMessage>,
    onSend: (String) -> Unit,
    onSendImage: (ByteArray, String, Int, Int) -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ready = state is SessionState.Ready
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var compressing by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    val deliver: (Uri) -> Unit = { uri ->
        compressing = true
        scope.launch {
            val image = ImageCompressor.compress(context, uri)
            compressing = false
            if (image != null) {
                onSendImage(image.bytes, image.mime, image.width, image.height)
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) deliver(uri)
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) deliver(uri)
    }

    val launchCamera: () -> Unit = {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File.createTempFile("shot-", ".jpg", dir)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingCameraUri = uri
        camera.launch(uri)
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            Header(state = state, code = code, onLeave = onLeave)

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages, key = { it.id }) { message ->
                    MessageBubble(message)
                }
            }

            InputBar(
                ready = ready,
                compressing = compressing,
                onPickGallery = {
                    picker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                onTakePhoto = launchCamera,
                onSend = onSend,
            )
        }
    }
}

@Composable
private fun Header(state: SessionState, code: String?, onLeave: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.chat_title, code?.ifEmpty { null } ?: "--------"),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = stringResource(statusText(state)),
            style = MaterialTheme.typography.bodySmall,
            color = if (state is SessionState.Failed) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            textAlign = TextAlign.Center,
        )
        val sas = (state as? SessionState.Ready)?.sas
        if (sas != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.chat_sas_label, sas),
                fontFamily = FontFamily.Monospace,
                fontSize = 22.sp,
                letterSpacing = 4.sp,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onLeave) {
            Text(stringResource(R.string.chat_leave))
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.fromMe) Arrangement.End else Arrangement.Start,
    ) {
        val imageBytes = message.image
        if (imageBytes != null) {
            ImageBubble(imageBytes)
        } else {
            TextBubble(text = message.text, fromMe = message.fromMe)
        }
    }
}

@Composable
private fun TextBubble(text: String, fromMe: Boolean) {
    Surface(
        color = if (fromMe) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(0.82f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (fromMe) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun ImageBubble(bytes: ByteArray) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, bytes) {
        value = withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }

    val image = bitmap
    if (image == null) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .height(140.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        return
    }

    Image(
        bitmap = image,
        contentDescription = stringResource(R.string.chat_image_description),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxWidth(0.82f)
            .clip(RoundedCornerShape(16.dp)),
    )
}

@Composable
private fun InputBar(
    ready: Boolean,
    compressing: Boolean,
    onPickGallery: () -> Unit,
    onTakePhoto: () -> Unit,
    onSend: (String) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            TextButton(onClick = { menuOpen = true }, enabled = ready && !compressing) {
                Text(
                    stringResource(
                        if (compressing) R.string.chat_image_compressing else R.string.chat_attach,
                    ),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_image_pick)) },
                    onClick = {
                        menuOpen = false
                        onPickGallery()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_take_photo)) },
                    onClick = {
                        menuOpen = false
                        onTakePhoto()
                    },
                )
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            enabled = ready,
            maxLines = 4,
            placeholder = {
                Text(stringResource(if (ready) R.string.chat_input_hint else R.string.chat_locked))
            },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = {
                onSend(draft)
                draft = ""
            },
            enabled = ready && draft.isNotBlank(),
        ) {
            Text(stringResource(R.string.chat_send))
        }
    }
}

private fun statusText(state: SessionState): Int = when (state) {
    SessionState.Idle -> R.string.chat_idle
    SessionState.Creating, SessionState.Joining -> R.string.chat_connecting
    is SessionState.WaitingForPeer -> R.string.chat_waiting_peer
    SessionState.Handshaking -> R.string.chat_handshaking
    is SessionState.Ready -> R.string.chat_ready
    is SessionState.Failed -> when (state.reason) {
        FailureReason.ROOM_NOT_FOUND -> R.string.chat_error_room_not_found
        FailureReason.ROOM_FULL -> R.string.chat_error_room_full
        FailureReason.ROOM_EXPIRED -> R.string.chat_error_room_expired
        FailureReason.RATE_LIMITED -> R.string.chat_error_rate_limited
        FailureReason.NETWORK -> R.string.chat_error_network
        FailureReason.HANDSHAKE_FAILED -> R.string.chat_error_handshake
        FailureReason.UNKNOWN -> R.string.chat_error_unknown
    }
    SessionState.Closed -> R.string.chat_closed
}

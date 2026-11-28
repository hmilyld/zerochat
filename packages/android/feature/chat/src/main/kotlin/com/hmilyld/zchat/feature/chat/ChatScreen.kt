package com.hmilyld.zchat.feature.chat

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmilyld.zchat.core.data.ChatMessage
import com.hmilyld.zchat.core.data.FailureReason
import com.hmilyld.zchat.core.data.SessionState

@Composable
fun ChatScreen(
    state: SessionState,
    code: String?,
    messages: List<ChatMessage>,
    onSend: (String) -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ready = state is SessionState.Ready
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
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

            InputBar(ready = ready, onSend = onSend)
        }
    }
}

@Composable
private fun Header(
    state: SessionState,
    code: String?,
    onLeave: () -> Unit,
) {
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
        Surface(
            color = if (message.fromMe) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(0.82f),
        ) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (message.fromMe) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun InputBar(ready: Boolean, onSend: (String) -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            enabled = ready,
            singleLine = false,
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

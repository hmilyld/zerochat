package com.hmilyld.zchat.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmilyld.zchat.core.data.FailureReason
import com.hmilyld.zchat.core.data.SessionState

/**
 * 房间页。M2 阶段只呈现会话状态：握手（M3 接真加密）、已连接、已关闭、失败。
 * 消息列表与输入框在 M3 加入。
 */
@Composable
fun ChatScreen(
    state: SessionState,
    code: String?,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.chat_title, code?.ifEmpty { null } ?: "--------"),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(statusText(state)),
                style = MaterialTheme.typography.bodyLarge,
                color = when (state) {
                    is SessionState.Failed -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
            )

            val sas = (state as? SessionState.Ready)?.sas
            if (sas != null) {
                Spacer(Modifier.height(20.dp))
                Text(
                    text = stringResource(R.string.chat_sas_label, sas),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 28.sp,
                    letterSpacing = 4.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Spacer(Modifier.height(32.dp))
            OutlinedButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.chat_leave))
            }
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

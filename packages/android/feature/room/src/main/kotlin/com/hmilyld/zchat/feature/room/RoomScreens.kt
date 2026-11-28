package com.hmilyld.zchat.feature.room

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmilyld.zchat.core.data.FailureReason
import com.hmilyld.zchat.core.data.SessionState
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    onCreate: () -> Unit,
    onJoin: () -> Unit,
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
                text = stringResource(R.string.home_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.home_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(40.dp))
            Button(onClick = onCreate, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_create_room))
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onJoin, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_join_room))
            }
        }
    }
}

/**
 * 等待页。倒计时只用于展示，房间何时销毁由服务端的 `ROOM_CLOSED` 决定。
 */
@Composable
fun CreateRoomScreen(
    state: SessionState,
    code: String?,
    onCancel: () -> Unit,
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
            when (state) {
                is SessionState.Failed -> ErrorBlock(state.reason)
                SessionState.Creating -> {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.create_creating))
                }
                else -> {
                    val expiresAt = (state as? SessionState.WaitingForPeer)?.expiresAtEpochMillis ?: 0L
                    val remaining = rememberRemainingSeconds(expiresAt)

                    Text(
                        text = stringResource(R.string.create_title),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                    // 屏幕阅读器按位朗读，避免把 "48213907" 读成一个整数。
                    val spokenCode = stringResource(
                        R.string.create_code_a11y,
                        code?.toCharArray()?.joinToString(" ") ?: "",
                    )
                    Text(
                        text = code ?: stringResource(R.string.create_code_placeholder),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 40.sp,
                        letterSpacing = 6.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clearAndSetSemantics {
                            contentDescription = spokenCode
                        },
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.create_remaining, remaining),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.create_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.height(32.dp))
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    }
}

@Composable
fun JoinRoomScreen(
    state: SessionState,
    onSubmit: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val joining = state is SessionState.Joining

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
                text = stringResource(R.string.join_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.join_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))

            OutlinedTextField(
                value = input,
                onValueChange = { value ->
                    input = value.filter { it.isDigit() }.take(CODE_LENGTH)
                },
                label = { Text(stringResource(R.string.join_code_label)) },
                singleLine = true,
                enabled = !joining,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )

            if (state is SessionState.Failed) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(failureText(state.reason)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { onSubmit(input) },
                enabled = input.length == CODE_LENGTH && !joining,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (joining) {
                    CircularProgressIndicator(
                        modifier = Modifier.height(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(stringResource(R.string.join_submit))
                }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.action_back))
            }
        }
    }
}

@Composable
private fun ErrorBlock(reason: FailureReason) {
    Text(
        text = stringResource(failureText(reason)),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
    )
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

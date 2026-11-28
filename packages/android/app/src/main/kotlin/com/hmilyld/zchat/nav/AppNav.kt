package com.hmilyld.zchat.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.hmilyld.zchat.BuildConfig
import com.hmilyld.zchat.core.crypto.Zc1
import com.hmilyld.zchat.core.data.RoomRepository
import com.hmilyld.zchat.core.data.SessionState
import com.hmilyld.zchat.feature.chat.ChatScreen
import com.hmilyld.zchat.feature.chat.LeaveRoomDialog
import com.hmilyld.zchat.feature.room.CreateRoomScreen
import com.hmilyld.zchat.feature.room.HomeScreen
import com.hmilyld.zchat.feature.room.JoinRoomScreen
import com.hmilyld.zchat.feature.room.RoomViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute : NavKey

@Serializable
data object CreateRoomRoute : NavKey

@Serializable
data object JoinRoomRoute : NavKey

@Serializable
data class ChatRoute(val code: String) : NavKey

@Composable
fun ZeroChatNav(repository: RoomRepository) {
    val viewModel: RoomViewModel = viewModel(factory = RoomViewModel.factory(repository))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val code by viewModel.code.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()

    val failureDetail = if (BuildConfig.DEBUG) {
        (state as? SessionState.Failed)?.detail
    } else {
        null
    }

    val backStack = rememberNavBackStack(HomeRoute)
    var showLeaveConfirm by remember { mutableStateOf(false) }

    // 握手开始时进入房间页；这是状态驱动的导航，不是一次性事件。
    //
    // 用"替换"而不是"压栈"：输码页 / 等待页在进房后不该再出现在返回栈里，
    // 否则退出时会把中间那一页闪出来，而且系统返回也会回到一个已经无效的表单。
    LaunchedEffect(state) {
        if (state is SessionState.Handshaking && backStack.lastOrNull() !is ChatRoute) {
            val target = ChatRoute(code = code.orEmpty())
            when (backStack.lastOrNull()) {
                is JoinRoomRoute, is CreateRoomRoute -> backStack[backStack.lastIndex] = target
                else -> backStack.add(target)
            }
        }
    }

    if (showLeaveConfirm) {
        LeaveRoomDialog(
            onConfirm = {
                showLeaveConfirm = false
                viewModel.leave()
                while (backStack.size > 1) backStack.removeLastOrNull()
            },
            onDismiss = { showLeaveConfirm = false },
        )
    }

    // 聊天页的返回是"退出并销毁"，不是回上一页。接管整个手势后，
    // 系统不会再半划预演栈里的上一页（小米等机型上会露馅）。
    PredictiveBackHandler(enabled = backStack.lastOrNull() is ChatRoute) { progress ->
        try {
            progress.collect { }
            showLeaveConfirm = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        }
    }

    NavDisplay(
        backStack = backStack,
        onBack = {
            // 在房间页按返回 = 想离开：先确认，避免误触把房间销毁；
            // 绝不能只弹页面而不发 BYE——那样旧连接还占着座位，人就再也进不来了。
            if (backStack.lastOrNull() is ChatRoute) {
                showLeaveConfirm = true
            } else if (backStack.size > 1) {
                backStack.removeLastOrNull()
            }
        },
        entryProvider = entryProvider {
            entry<HomeRoute> {
                HomeScreen(
                    onCreate = {
                        viewModel.createRoom()
                        backStack.add(CreateRoomRoute)
                    },
                    onJoin = { backStack.add(JoinRoomRoute) },
                    debugInfo = if (BuildConfig.DEBUG) {
                        buildString {
                            append("debug ${BuildConfig.VERSION_NAME} · ${BuildConfig.RELAY_BASE_URL}")
                            (state as? SessionState.Failed)?.detail?.let { append("\n").append(it) }
                        }
                    } else {
                        null
                    },
                )
            }
            entry<CreateRoomRoute> {
                CreateRoomScreen(
                    state = state,
                    code = code,
                    debugDetail = failureDetail,
                    onCancel = {
                        viewModel.leave()
                        backStack.removeLastOrNull()
                    },
                )
            }
            entry<JoinRoomRoute> {
                JoinRoomScreen(
                    state = state,
                    debugDetail = failureDetail,
                    onSubmit = viewModel::joinRoom,
                    onBack = {
                        viewModel.leave()
                        backStack.removeLastOrNull()
                    },
                )
            }
            entry<ChatRoute> { route ->
                ChatScreen(
                    state = state,
                    code = route.code,
                    messages = messages,
                    onSend = viewModel::sendText,
                    onSendImage = viewModel::sendImage,
                    onSendFile = viewModel::sendFile,
                    maxFileBytes = Zc1.MAX_FILE_BYTES - 4096,
                    onLeave = {
                        viewModel.leave()
                        while (backStack.size > 1) backStack.removeLastOrNull()
                    },
                )
            }
        },
    )
}

package com.hmilyld.zchat.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.hmilyld.zchat.core.data.RoomRepository
import com.hmilyld.zchat.core.data.SessionState
import com.hmilyld.zchat.feature.chat.ChatScreen
import com.hmilyld.zchat.feature.room.CreateRoomScreen
import com.hmilyld.zchat.feature.room.HomeScreen
import com.hmilyld.zchat.feature.room.JoinRoomScreen
import com.hmilyld.zchat.feature.room.RoomViewModel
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

    val backStack = rememberNavBackStack(HomeRoute)

    // 握手开始时进入房间页；这是状态驱动的导航，不是一次性事件。
    LaunchedEffect(state) {
        if (state is SessionState.Handshaking && backStack.lastOrNull() !is ChatRoute) {
            backStack.add(ChatRoute(code = code.orEmpty()))
        }
    }

    NavDisplay(
        backStack = backStack,
        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
        entryProvider = entryProvider {
            entry<HomeRoute> {
                HomeScreen(
                    onCreate = {
                        viewModel.createRoom()
                        backStack.add(CreateRoomRoute)
                    },
                    onJoin = { backStack.add(JoinRoomRoute) },
                )
            }
            entry<CreateRoomRoute> {
                CreateRoomScreen(
                    state = state,
                    code = code,
                    onCancel = {
                        viewModel.leave()
                        backStack.removeLastOrNull()
                    },
                )
            }
            entry<JoinRoomRoute> {
                JoinRoomScreen(
                    state = state,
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
                    onLeave = {
                        viewModel.leave()
                        while (backStack.size > 1) backStack.removeLastOrNull()
                    },
                )
            }
        },
    )
}

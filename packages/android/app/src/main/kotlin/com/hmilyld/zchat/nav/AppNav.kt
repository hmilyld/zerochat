package com.hmilyld.zchat.nav

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.hmilyld.zchat.core.data.ThemeMode
import com.hmilyld.zchat.feature.chat.ChatScreen
import com.hmilyld.zchat.feature.chat.LeaveRoomDialog
import com.hmilyld.zchat.feature.room.AboutScreen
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

@Serializable
data object AboutRoute : NavKey

@Composable
fun ZeroChatNav(
    repository: RoomRepository,
    themeMode: ThemeMode,
    onThemeSelect: (ThemeMode) -> Unit,
    localeTag: String?,
    onLocaleSelect: (String?) -> Unit,
    onCheckUpdate: () -> Unit,
) {
    val viewModel: RoomViewModel = viewModel(factory = RoomViewModel.factory(repository))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val code by viewModel.code.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val deadline by viewModel.deadline.collectAsStateWithLifecycle()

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

    NavDisplay(
        backStack = backStack,
        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
        entryProvider = entryProvider {
            entry<HomeRoute> {
                // 首页不拦截返回：交给系统退出 App，保留系统自己的退场动画。
                HomeScreen(
                    onCreate = {
                        viewModel.createRoom()
                        backStack.add(CreateRoomRoute)
                    },
                    onJoin = { backStack.add(JoinRoomRoute) },
                    themeMode = themeMode,
                    onThemeSelect = onThemeSelect,
                    localeTag = localeTag,
                    onLocaleSelect = onLocaleSelect,
                    onAbout = { backStack.add(AboutRoute) },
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
                BackInterceptor {
                    viewModel.leave()
                    backStack.removeLastOrNull()
                }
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
                BackInterceptor {
                    viewModel.leave()
                    backStack.removeLastOrNull()
                }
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

            entry<AboutRoute> {
                BackInterceptor { backStack.removeLastOrNull() }
                AboutScreen(
                    versionName = BuildConfig.VERSION_NAME,
                    onBack = { backStack.removeLastOrNull() },
                    onCheckUpdate = onCheckUpdate,
                )
            }

            entry<ChatRoute> { route ->
                BackInterceptor { showLeaveConfirm = true }
                ChatScreen(
                    state = state,
                    code = route.code,
                    messages = messages,
                    deadline = deadline,
                    onSend = viewModel::sendText,
                    onSendImage = viewModel::sendImage,
                    onSendFile = viewModel::sendFile,
                    maxFileBytes = Zc1.MAX_FILE_BYTES - 4096,
                    maxTextBytes = Zc1.MAX_TEXT_BYTES,
                    onLeave = {
                        viewModel.leave()
                        while (backStack.size > 1) backStack.removeLastOrNull()
                    },
                )
            }
        },
    )
}

/**
 * 页面内接管返回手势。
 *
 * 必须放在 NavDisplay 的每个 entry 里面：OnBackPressedDispatcher 只会调用
 * "最后注册且启用"的回调，而 entry 内容比 NavDisplay 自身注册得更晚，
 * 所以这里能压过它的返回处理。效果是半划时不预演目标页，松手后才执行动作。
 */
@Composable
private fun BackInterceptor(onBack: () -> Unit) {
    PredictiveBackHandler(enabled = true) { progress ->
        try {
            progress.collect { }
            onBack()
        } catch (cancelled: CancellationException) {
            throw cancelled
        }
    }
}

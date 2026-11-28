package com.hmilyld.zchat.nav

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.hmilyld.zchat.feature.chat.ChatScreen
import com.hmilyld.zchat.feature.room.CreateRoomScreen
import com.hmilyld.zchat.feature.room.HomeScreen
import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute : NavKey

@Serializable
data object CreateRoomRoute : NavKey

@Serializable
data class ChatRoute(val code: String) : NavKey

@Composable
fun ZeroChatNav() {
    val backStack = rememberNavBackStack(HomeRoute)

    NavDisplay(
        backStack = backStack,
        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
        entryProvider = entryProvider {
            entry<HomeRoute> {
                HomeScreen(
                    onCreate = { backStack.add(CreateRoomRoute) },
                    onJoin = { backStack.add(ChatRoute(code = "")) },
                )
            }
            entry<CreateRoomRoute> {
                CreateRoomScreen(
                    code = "--------",
                    onBack = { backStack.removeLastOrNull() },
                )
            }
            entry<ChatRoute> { route ->
                ChatScreen(
                    code = route.code,
                    onBack = { backStack.removeLastOrNull() },
                )
            }
        },
    )
}

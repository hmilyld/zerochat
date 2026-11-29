package com.hmilyld.zchat.feature.room

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hmilyld.zchat.core.data.ChatMessage
import com.hmilyld.zchat.core.data.RoomDeadline
import com.hmilyld.zchat.core.data.RoomRepository
import com.hmilyld.zchat.core.data.SessionState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * 只做转发与暴露状态；业务规则全在 `RoomRepository`。
 * 不持有 Context，不向 UI 推一次性事件。
 */
class RoomViewModel(
    private val repository: RoomRepository,
) : ViewModel() {

    val state: StateFlow<SessionState> = repository.state.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SessionState.Idle,
    )

    val code: StateFlow<String?> = repository.code.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    val messages: StateFlow<List<ChatMessage>> = repository.messages.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val deadline: StateFlow<RoomDeadline?> = repository.deadline.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    fun createRoom() = repository.createRoom()

    fun joinRoom(code: String) = repository.joinRoom(code.trim())

    fun sendText(text: String) = repository.sendText(text)

    fun sendImage(bytes: ByteArray, mime: String, width: Int, height: Int) =
        repository.sendImage(bytes, mime, width, height)

    fun sendFile(name: String, mime: String, bytes: ByteArray) =
        repository.sendFile(name, mime, bytes)

    fun leave() = repository.leave()

    companion object {
        fun factory(repository: RoomRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    RoomViewModel(repository) as T
            }
    }
}

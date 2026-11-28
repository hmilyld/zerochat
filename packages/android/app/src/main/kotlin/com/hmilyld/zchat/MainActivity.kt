package com.hmilyld.zchat

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.hmilyld.zchat.core.data.RoomRepository
import com.hmilyld.zchat.core.designsystem.ZeroChatTheme
import com.hmilyld.zchat.nav.ZeroChatNav

class MainActivity : ComponentActivity() {

    private val repository: RoomRepository
        get() = (application as ZcApp).container.roomRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 聊天内容不进入截屏与最近任务预览。
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge()
        setContent {
            ZeroChatTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ZeroChatNav(repository)
                }
            }
        }
    }
}

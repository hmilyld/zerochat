package com.hmilyld.zchat

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hmilyld.zchat.core.data.LocaleRepository
import com.hmilyld.zchat.core.data.ThemeMode
import com.hmilyld.zchat.core.designsystem.ZeroChatTheme
import com.hmilyld.zchat.feature.update.ui.UpdateDialogs
import com.hmilyld.zchat.nav.ZeroChatNav
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val container get() = (application as ZcApp).container

    /**
     * 语言必须在资源解析之前应用，所以放在这里而不是 Compose 里。
     * 选择项存在 SharedPreferences 中，可以同步读取。
     */
    override fun attachBaseContext(newBase: Context) {
        val tag = LocaleRepository(newBase).current()
        if (tag.isNullOrBlank()) {
            // 切回"跟随系统"时把默认 Locale 也恢复，避免格式化仍用旧语言。
            Locale.setDefault(newBase.resources.configuration.locales[0])
            super.attachBaseContext(newBase)
            return
        }
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val configuration = Configuration(newBase.resources.configuration).apply {
            setLocale(locale)
        }
        super.attachBaseContext(newBase.createConfigurationContext(configuration))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 聊天内容不进入截屏与最近任务预览。
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge()

        setContent {
            val scope = rememberCoroutineScope()
            val themeMode by container.themeRepository.themeMode
                .collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)

            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            // 系统栏图标跟随应用内主题，而不是系统主题。
            LaunchedEffect(darkTheme) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }

            ZeroChatTheme(darkTheme = darkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    // 启动时静默检查一次；只有发现新版本才会弹窗。
                    LaunchedEffect(Unit) { container.updateCoordinator.autoCheck() }

                    Box(Modifier.fillMaxSize()) {
                        ZeroChatNav(
                            repository = container.roomRepository,
                            themeMode = themeMode,
                            onThemeSelect = { selected ->
                                scope.launch { container.themeRepository.setThemeMode(selected) }
                            },
                            localeTag = container.localeRepository.current(),
                            onLocaleSelect = { tag ->
                                container.localeRepository.set(tag)
                                recreate()
                            },
                            onCheckUpdate = {
                                container.updateCoordinator.check(force = true)
                            },
                        )
                        UpdateDialogs(container.updateCoordinator)
                    }
                }
            }
        }
    }
}

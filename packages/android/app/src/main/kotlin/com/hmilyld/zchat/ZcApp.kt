package com.hmilyld.zchat

import android.app.Application
import android.content.Context
import com.hmilyld.zchat.core.data.LocaleRepository
import com.hmilyld.zchat.core.data.RoomRepository
import com.hmilyld.zchat.core.data.ThemeRepository
import com.hmilyld.zchat.core.network.OkHttpRoomTransport
import com.hmilyld.zchat.core.network.RelayApi
import com.hmilyld.zchat.core.network.RoomGateway
import com.hmilyld.zchat.core.network.RoomTransport
import com.hmilyld.zchat.feature.update.data.UpdateChecker
import com.hmilyld.zchat.feature.update.data.UpdatePreferences
import com.hmilyld.zchat.feature.update.ui.UpdateCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 手写依赖容器（见 `docs/ANDROID.md` §7 已知偏离 D5）。
 *
 * 状态全部是应用级的：房间生命周期长于单个页面，放到 ViewModel 里会在
 * 导航时被销毁。
 */
class AppContainer(context: Context) {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val baseUrl: String = BuildConfig.RELAY_BASE_URL

    private val gateway: RoomGateway = RelayApi(httpClient, baseUrl)

    private val transport: RoomTransport = OkHttpRoomTransport(httpClient, baseUrl)

    val roomRepository: RoomRepository = RoomRepository(gateway, transport, appScope)

    private val appContext = context.applicationContext

    // 下载 APK 是长读：默认 10 秒的 read timeout 在慢网下会被误判成断线。
    // 禁止协议降级跳转：清单和安装包都只接受 https。
    private val updateHttpClient: OkHttpClient = httpClient.newBuilder()
        .readTimeout(60, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()

    private val updateChecker = UpdateChecker(
        feedUrl = BuildConfig.UPDATE_FEED_URL,
        installedVersionName = BuildConfig.VERSION_NAME,
        installedVersionCode = BuildConfig.VERSION_CODE,
        preferences = UpdatePreferences(appContext),
        client = updateHttpClient,
    )

    val updateCoordinator = UpdateCoordinator(
        context = appContext,
        checker = updateChecker,
        client = updateHttpClient,
        scope = appScope,
    )

    val themeRepository: ThemeRepository = ThemeRepository(appContext)

    val localeRepository: LocaleRepository = LocaleRepository(appContext)
}

class ZcApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

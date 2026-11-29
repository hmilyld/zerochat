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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 手写依赖容器（见 `docs/ANDROID-PLAN.md` §11.2 偏离项 D5）。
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

    val themeRepository: ThemeRepository = ThemeRepository(context.applicationContext)

    val localeRepository: LocaleRepository = LocaleRepository(context.applicationContext)
}

class ZcApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

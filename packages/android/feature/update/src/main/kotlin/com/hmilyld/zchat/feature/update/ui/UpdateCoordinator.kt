package com.hmilyld.zchat.feature.update.ui

import android.content.Context
import com.hmilyld.zchat.feature.update.R
import com.hmilyld.zchat.feature.update.data.UpdateCheckResult
import com.hmilyld.zchat.feature.update.data.UpdateChecker
import com.hmilyld.zchat.feature.update.data.UpdateFailure
import com.hmilyld.zchat.feature.update.data.UpdateInstaller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException

/**
 * 更新流程的唯一驱动者。
 *
 * 状态放在应用容器里而不是某个页面：自动检查发生在启动时（没有页面），
 * 手动检查发生在关于页，两者必须共享同一份状态，否则会出现
 * 「启动时弹了弹窗，进关于页又看到在检查」这种两份进度。
 */
class UpdateCoordinator(
    private val context: Context,
    private val checker: UpdateChecker,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    /** 没有配置更新源时，入口仍然显示但点了只会解释原因。 */
    val configured: Boolean get() = checker.configured

    val installPermissionRequired: Boolean get() = !UpdateInstaller.canInstall(context)

    private var job: Job? = null

    /**
     * 启动时的静默检查：只有「发现新版本」才弹窗。已是最新、被跳过、
     * 网络失败都不打扰用户。
     */
    fun autoCheck() {
        if (!checker.configured) return
        if (_state.value !is UpdateUiState.Idle) return
        check(force = false)
    }

    fun check(force: Boolean = true) {
        if (!checker.configured) {
            _state.value = UpdateUiState.NotConfigured
            return
        }
        // 已经在检查或下载时忽略重复点击。
        if (job?.isActive == true) return

        _state.value = UpdateUiState.Checking
        job =
            scope.launch {
                val next =
                    try {
                        when (val result = checker.check(force)) {
                            // 自动检查在「已是最新」或「被跳过」时必须保持安静。
                            UpdateCheckResult.UpToDate,
                            UpdateCheckResult.Skipped,
                            ->
                                if (force) UpdateUiState.UpToDate else UpdateUiState.Idle

                            UpdateCheckResult.NotConfigured -> UpdateUiState.NotConfigured
                            is UpdateCheckResult.Available -> UpdateUiState.Available(result.info)
                            is UpdateCheckResult.Failed ->
                                // 自动检查失败同样静默，只有手动检查才提示原因。
                                if (force) {
                                    UpdateUiState.Failed(failureMessage(result.reason))
                                } else {
                                    UpdateUiState.Idle
                                }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // 兜底：检查链路再出什么意外也不能让应用崩溃。
                        if (force) {
                            UpdateUiState.Failed(context.getString(R.string.update_err_generic))
                        } else {
                            UpdateUiState.Idle
                        }
                    }
                _state.value = next
            }
    }

    fun download() {
        val available = _state.value as? UpdateUiState.Available ?: return
        if (job?.isActive == true) return

        _state.value = UpdateUiState.Downloading(available.info, 0f)
        job =
            scope.launch {
                try {
                    val (apk, rejection) =
                        withContext(Dispatchers.IO) {
                            // 只留本次要用的包，历史包先清掉。
                            UpdateInstaller.clearCacheExcept(context, null)
                            val file =
                                UpdateInstaller.download(context, available.info, client) { progress ->
                                    if (progress >= 0f) {
                                        _state.value = UpdateUiState.Downloading(available.info, progress)
                                    }
                                }
                            // 解析 APK 的包信息与签名是磁盘 IO，不能放在主线程。
                            file to UpdateInstaller.verify(context, file)
                        }
                    if (rejection != null) {
                        apk.delete()
                        _state.value = UpdateUiState.Failed(rejectionMessage(rejection))
                    } else {
                        _state.value = UpdateUiState.Ready(available.info, apk)
                    }
                } catch (error: UpdateInstaller.ChecksumMismatchException) {
                    _state.value = UpdateUiState.Failed(context.getString(R.string.update_err_checksum))
                } catch (error: UpdateInstaller.DownloadException) {
                    _state.value = UpdateUiState.Failed(downloadMessage(error.reason))
                } catch (error: CancellationException) {
                    throw error
                } catch (_: IOException) {
                    _state.value = UpdateUiState.Failed(context.getString(R.string.update_err_download))
                } catch (_: Exception) {
                    _state.value = UpdateUiState.Failed(context.getString(R.string.update_err_generic))
                }
            }
    }

    /**
     * 拉起系统安装器。
     *
     * 没有「安装未知应用」授权时先跳授权页，并保持 [UpdateUiState.Ready]：
     * 用户授权回来还能直接再点一次安装，不用重新下载。
     */
    fun install(): Boolean {
        val ready = _state.value as? UpdateUiState.Ready ?: return false
        if (!UpdateInstaller.canInstall(context)) {
            UpdateInstaller.openInstallPermissionSettings(context)
            return false
        }
        return UpdateInstaller.install(context, ready.apk)
    }

    /** 用户点「稍后」：记住这个版本，之后不再自动提示。 */
    fun postpone() {
        val info =
            when (val current = _state.value) {
                is UpdateUiState.Available -> current.info
                is UpdateUiState.Ready -> current.info
                is UpdateUiState.Downloading -> current.info
                else -> null
            }
        if (info != null) checker.markSkipped(info.versionName)
        dismiss()
    }

    /** 关闭提示。 */
    fun dismiss() {
        job?.cancel()
        job = null
        _state.value = UpdateUiState.Idle
    }

    private fun failureMessage(reason: UpdateFailure): String =
        context.getString(
            when (reason) {
                UpdateFailure.NETWORK -> R.string.update_err_network
                UpdateFailure.HTTP -> R.string.update_err_server
                UpdateFailure.BAD_MANIFEST -> R.string.update_err_manifest
                UpdateFailure.UNKNOWN -> R.string.update_err_generic
            },
        )

    private fun downloadMessage(reason: UpdateInstaller.DownloadReason): String =
        context.getString(
            when (reason) {
                UpdateInstaller.DownloadReason.NO_APK,
                UpdateInstaller.DownloadReason.EMPTY,
                -> R.string.update_err_download

                UpdateInstaller.DownloadReason.NETWORK -> R.string.update_err_network
                UpdateInstaller.DownloadReason.HTTP -> R.string.update_err_server
                UpdateInstaller.DownloadReason.SAVE -> R.string.update_err_save
            },
        )

    private fun rejectionMessage(rejection: UpdateInstaller.Rejection): String =
        context.getString(
            when (rejection) {
                UpdateInstaller.Rejection.UNREADABLE -> R.string.update_err_unreadable
                UpdateInstaller.Rejection.WRONG_PACKAGE -> R.string.update_err_package
                UpdateInstaller.Rejection.WRONG_SIGNER -> R.string.update_err_signer
            },
        )
}

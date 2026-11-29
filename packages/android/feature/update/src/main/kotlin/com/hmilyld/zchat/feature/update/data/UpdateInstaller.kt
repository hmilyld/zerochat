package com.hmilyld.zchat.feature.update.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * 下载 APK、校验、交给系统安装器。
 *
 * 三道闸（缺一不可）：
 * 1. **SHA-256**：清单里公布的哈希与下载字节比对，截断或串包立即失败；
 * 2. **包名 + 签名一致性**：包名必须相同，签名证书必须与本机一致；
 * 3. **版本不降级**：由 [UpdateGate] 在检查阶段保证，安装前不再重复判断。
 *
 * 系统安装器也会拒绝异签名 APK，但那时用户看到的是系统级报错；自己先查
 * 才能给出「这个包不是官方发布的」这种可解释的信息。
 */
object UpdateInstaller {
    private const val APK_MIME = "application/vnd.android.package-archive"

    /** 与 `AndroidManifest.xml` 里现有的 FileProvider authority 保持一致。 */
    private const val AUTHORITY_SUFFIX = ".fileprovider"

    fun authority(context: Context): String = context.packageName + AUTHORITY_SUFFIX

    /** 系统是否允许本应用拉起安装器。 */
    fun canInstall(context: Context): Boolean =
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    /** 跳「安装未知应用」授权页。没有 Activity 响应时返回 false，由界面解释。 */
    fun openInstallPermissionSettings(context: Context): Boolean =
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData("package:${context.packageName}".toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)

    /**
     * 下载到应用缓存。进度回调在 IO 线程上，取值 0..1。
     *
     * 安装包留在缓存里直到系统安装器读完；下次下载前才清理旧包。
     */
    suspend fun download(
        context: Context,
        info: UpdateInfo,
        client: OkHttpClient,
        onProgress: (Float) -> Unit,
    ): File =
        withContext(Dispatchers.IO) {
            val url = info.apkUrl?.takeIf { it.startsWith("https://") }
                ?: throw DownloadException(DownloadReason.NO_APK)
            val directory = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(directory, "zchat-${info.versionName}.apk")
            val partial = File(directory, target.name + ".part")

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "ZeroChat-Android")
                .build()
            val digest = MessageDigest.getInstance("SHA-256")

            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw DownloadException(DownloadReason.HTTP)
                    val total = response.body.contentLength().takeIf { it > 0 } ?: info.apkSize
                    val output = try {
                        partial.outputStream()
                    } catch (error: IOException) {
                        throw DownloadException(DownloadReason.SAVE, error)
                    }
                    output.use { sink ->
                        response.body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var written = 0L
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                try {
                                    sink.write(buffer, 0, read)
                                } catch (error: IOException) {
                                    throw DownloadException(DownloadReason.SAVE, error)
                                }
                                digest.update(buffer, 0, read)
                                written += read
                                if (total > 0) {
                                    onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                                }
                            }
                            sink.flush()
                        }
                    }
                }
            } catch (error: DownloadException) {
                partial.delete()
                throw error
            } catch (error: IOException) {
                partial.delete()
                throw DownloadException(DownloadReason.NETWORK, error)
            } catch (error: Throwable) {
                partial.delete()
                throw error
            }

            if (partial.length() <= 0L) {
                partial.delete()
                throw DownloadException(DownloadReason.EMPTY)
            }

            val expected = info.apkSha256
            if (!expected.isNullOrBlank()) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!checksumMatches(expected, actual)) {
                    partial.delete()
                    throw ChecksumMismatchException()
                }
            }

            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.delete()
                throw DownloadException(DownloadReason.SAVE)
            }
            target
        }

    /** 下载字节与公布哈希不符。 */
    class ChecksumMismatchException : IOException("安装包校验失败")

    enum class DownloadReason {
        /** 清单没有给出可用的 https 安装包地址。 */
        NO_APK,

        /** 网络不可用、连接中断或读取失败。 */
        NETWORK,

        /** 服务端返回非 2xx。 */
        HTTP,

        /** 下载完成但内容为空。 */
        EMPTY,

        /** 写缓存失败，通常是空间不足。 */
        SAVE,
    }

    class DownloadException(
        val reason: DownloadReason,
        cause: Throwable? = null,
    ) : IOException(reason.name, cause)

    enum class Rejection {
        /** 读不到 APK 的包信息（文件损坏、不是 APK）。 */
        UNREADABLE,

        /** 包名不同：装上去就是另一个应用，覆盖不到自己。 */
        WRONG_PACKAGE,

        /** 签名不同：不是同一个发布者，必须拒绝。 */
        WRONG_SIGNER,
    }

    /**
     * 校验下载到的 APK 是否就是本应用的下一个版本。
     *
     * 用签名证书的 SHA-256 比较，而不是版本号——版本号可以随便填，签名不能。
     * minSdk 26：API 26–27 走旧的 `signatures`，28+ 走 `signingInfo`。
     */
    fun verify(
        context: Context,
        apk: File,
    ): Rejection? {
        val manager = context.packageManager
        val archive =
            runCatching {
                manager.getPackageArchiveInfo(apk.absolutePath, archiveFlags())
            }.getOrNull() ?: return Rejection.UNREADABLE

        if (archive.packageName != context.packageName) return Rejection.WRONG_PACKAGE

        val ours =
            runCatching { PackageInfoCompat.getSignatures(manager, context.packageName) }
                .getOrNull().orEmpty()
        val theirs = archiveSignatures(archive)
        if (ours.isEmpty() || theirs.isEmpty()) return Rejection.UNREADABLE

        return if (signerHashesMatch(ours.map(::certHash).toSet(), theirs.map(::certHash).toSet())) {
            null
        } else {
            Rejection.WRONG_SIGNER
        }
    }

    /**
     * 交给系统安装器。
     *
     * 文件必须保留：`ACTION_VIEW` 只是把 URI 递过去，真正的读取发生在用户
     * 点确认之后。这里删文件会让那次确认失败。
     */
    fun install(
        context: Context,
        apk: File,
    ): Boolean =
        runCatching {
            val uri = FileProvider.getUriForFile(context, authority(context), apk)
            val intent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, APK_MIME)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(intent)
            true
        }.getOrDefault(false)

    /** 清掉除 [keep] 之外的历史安装包。下载前调用，安装后不要调用。 */
    fun clearCacheExcept(
        context: Context,
        keep: File?,
    ) {
        File(context.cacheDir, "updates")
            .listFiles()
            ?.filter { it != keep }
            ?.forEach { it.delete() }
    }

    private fun archiveFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            legacySignatureFlag()
        }

    @Suppress("DEPRECATION")
    private fun legacySignatureFlag(): Int = PackageManager.GET_SIGNATURES

    private fun archiveSignatures(archive: PackageInfo): List<Signature> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            legacySignatures(archive)
        }

    @Suppress("DEPRECATION")
    private fun legacySignatures(archive: PackageInfo): List<Signature> =
        archive.signatures?.toList().orEmpty()

    private fun certHash(signature: Signature): String =
        MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

/**
 * 清单哈希与下载字节的 SHA-256 是否一致。
 * 没有声明哈希时视为通过：此时仍有包名与签名两道校验。
 */
internal fun checksumMatches(
    expected: String?,
    actual: String,
): Boolean = expected.isNullOrBlank() || expected.equals(actual, ignoreCase = true)

/**
 * 两边的签名证书集合是否一致。空集合代表读不到签名，必须拒绝。
 */
internal fun signerHashesMatch(
    ours: Set<String>,
    theirs: Set<String>,
): Boolean = ours.isNotEmpty() && theirs.isNotEmpty() && ours == theirs

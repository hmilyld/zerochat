package com.hmilyld.zchat.feature.update.data

import android.content.Context
import androidx.core.content.edit

/**
 * 更新检查的少量状态：上次检查时间与「稍后提醒」的版本。
 *
 * 用 SharedPreferences 而不是 DataStore：只有两个标量、在更新检查发起前
 * 同步读取，没必要为它引入一条 Flow。这里不存任何敏感信息。
 */
class UpdatePreferences(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun lastCheckAt(): Long = prefs.getLong(KEY_LAST_CHECK_AT, 0L)

    fun setLastCheckAt(value: Long) {
        prefs.edit { putLong(KEY_LAST_CHECK_AT, value) }
    }

    fun skippedVersion(): String? = prefs.getString(KEY_SKIPPED_VERSION, null)

    fun setSkippedVersion(version: String) {
        prefs.edit { putString(KEY_SKIPPED_VERSION, version) }
    }

    private companion object {
        const val KEY_LAST_CHECK_AT = "last_check_at"
        const val KEY_SKIPPED_VERSION = "skipped_version"
    }
}

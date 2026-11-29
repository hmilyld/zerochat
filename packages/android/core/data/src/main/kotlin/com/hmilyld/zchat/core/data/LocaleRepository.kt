package com.hmilyld.zchat.core.data

import android.content.Context

/**
 * 语言偏好。
 *
 * 用 SharedPreferences 而不是 DataStore：语言必须在 `attachBaseContext` 里同步读到，
 * 那是任何异步存储都还没就绪的时刻。这里存的不是敏感信息。
 */
class LocaleRepository(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("locale", Context.MODE_PRIVATE)

    /** null 表示跟随系统。 */
    fun current(): String? = prefs.getString(KEY, null)

    fun set(languageTag: String?) {
        prefs.edit().apply {
            if (languageTag.isNullOrBlank()) remove(KEY) else putString(KEY, languageTag)
        }.apply()
    }

    private companion object {
        const val KEY = "language_tag"
    }
}

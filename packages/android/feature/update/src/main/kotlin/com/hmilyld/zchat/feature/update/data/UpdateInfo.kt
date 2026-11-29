package com.hmilyld.zchat.feature.update.data

/** 一个已发布的版本，裁到更新提示需要的字段。 */
data class UpdateInfo(
    val versionName: String,
    val versionCode: Int = 0,
    val tag: String,
    val title: String,
    val notes: String,
    /** 无法自动下载时给用户打开 Release 页面用；可以为空。 */
    val pageUrl: String,
    /** 必须钉到当前版本；为空表示这个版本没有附带安装包。 */
    val apkUrl: String?,
    val apkSize: Long,
    val apkSha256: String?,
)

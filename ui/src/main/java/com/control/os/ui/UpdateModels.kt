package com.control.os.ui

data class UpdateBannerState(
    val updateAvailable: Boolean = false,
    val versionCode: Int = 1,
    val versionName: String = "1.0.0",
    val changelog: String = "",
    val apkUrl: String = "",
    val apkSha256: String = "",
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val statusMessage: String = "",
    val serverUrl: String = ""
)

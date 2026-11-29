package com.control.os.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.control.os.BuildConfig
import com.control.os.ui.UpdateBannerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * In-App Over-The-Air (OTA) Self-Updater for CONTROL.
 * Checks a version.json manifest (Local Wi-Fi PC server or any HTTPS/GitHub Releases URL),
 * displays a frosted-glass Update Banner in-app, streams the new APK with progress,
 * and launches Android's native Package Installer via FileProvider.
 */
class ControlUpdateManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("control_ota_prefs", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(
        UpdateBannerState(
            versionCode = BuildConfig.VERSION_CODE,
            versionName = BuildConfig.VERSION_NAME,
            serverUrl = getSavedServerUrl()
        )
    )
    val state: StateFlow<UpdateBannerState> = _state.asStateFlow()

    fun getSavedServerUrl(): String =
        prefs.getString("ota_manifest_url", DEFAULT_OTA_URL).orEmpty().ifBlank { DEFAULT_OTA_URL }

    fun setServerUrl(url: String) {
        val cleaned = url.trim().let {
            if (it.isNotEmpty() && !it.endsWith(".json") && !it.contains("version.json")) {
                it.trimEnd('/') + "/version.json"
            } else it
        }
        prefs.edit().putString("ota_manifest_url", cleaned).apply()
        _state.update { it.copy(serverUrl = cleaned, statusMessage = "Update URL saved.") }
    }

    fun checkForUpdate(silent: Boolean = false) {
        val url = getSavedServerUrl()
        if (url.isBlank()) return
        scope.launch {
            _state.update { it.copy(isChecking = true, statusMessage = if (silent) "" else "Checking for updates…") }
            runCatching {
                val req = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val body = resp.body?.string().orEmpty().trimStart('\uFEFF').trim()
                    val json = JSONObject(body)
                    val remoteCode = json.optInt("versionCode", BuildConfig.VERSION_CODE)
                    val remoteName = json.optString("versionName", BuildConfig.VERSION_NAME)
                    val remoteSha = json.optString("sha256", "")
                    val apkUrl = json.optString("apkUrl", "")
                    val changelog = json.optString("changelog", "New CONTROL build ready to install.")

                    val hasNewerCode = remoteCode > BuildConfig.VERSION_CODE

                    if (hasNewerCode && apkUrl.isNotBlank()) {
                        _state.update {
                            it.copy(
                                updateAvailable = true,
                                versionCode = remoteCode,
                                versionName = remoteName,
                                changelog = changelog,
                                apkUrl = apkUrl,
                                apkSha256 = remoteSha,
                                isChecking = false,
                                statusMessage = "Update v$remoteName ready!"
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                updateAvailable = false,
                                isChecking = false,
                                statusMessage = if (silent) "" else "CONTROL is up to date (v${BuildConfig.VERSION_NAME})."
                            )
                        }
                    }
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isChecking = false,
                        statusMessage = if (silent) "" else "Update server unreachable (${err.message})."
                    )
                }
            }
        }
    }

    fun downloadAndInstall() {
        val current = _state.value
        if (current.isDownloading || current.apkUrl.isBlank()) return

        // Check Android "Install unknown apps" permission first
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            _state.update {
                it.copy(statusMessage = "Allow 'Install unknown apps' for CONTROL, then tap Update again.")
            }
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(permIntent) }
            return
        }

        scope.launch {
            _state.update { it.copy(isDownloading = true, downloadProgress = 0f, statusMessage = "Downloading update…") }
            runCatching {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "control-update.apk")
                val req = Request.Builder().url(current.apkUrl).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Download failed: HTTP ${resp.code}")
                    val body = resp.body ?: error("Empty APK response")
                    val total = body.contentLength().coerceAtLeast(1L)
                    var readTotal = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(apkFile).use { out ->
                            val buf = ByteArray(16 * 1024)
                            var n = input.read(buf)
                            while (n >= 0) {
                                out.write(buf, 0, n)
                                readTotal += n
                                _state.update { st ->
                                    st.copy(
                                        downloadProgress = (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                                        statusMessage = "Downloading ${((readTotal * 100) / total).toInt()}%…"
                                    )
                                }
                                n = input.read(buf)
                            }
                        }
                    }
                }

                if (current.apkSha256.isNotBlank()) {
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    apkFile.inputStream().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                        }
                    }
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    check(actualSha.equals(current.apkSha256, ignoreCase = true)) {
                        "Downloaded APK did not match the published SHA-256 checksum."
                    }
                }

                _state.update { it.copy(isDownloading = false, downloadProgress = 1f, statusMessage = "Launching Android installer…") }
                launchApkInstaller(apkFile)
            }.onFailure { err ->
                _state.update {
                    it.copy(isDownloading = false, statusMessage = "Update failed: ${err.message}")
                }
            }
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    companion object {
        // Global HTTPS OTA manifest hosted on GitHub Releases (works on Wi-Fi & 4G/5G without firewall!)
        const val DEFAULT_OTA_URL = "https://raw.githubusercontent.com/kabirprokk/OSIEN-Control/main/version.json"
    }
}

package com.watchai.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class OtaReleaseInfo(
    val tagName: String,
    val versionCode: Int,
    val watchVersion: String,
    val releaseNotes: String,
    val apkDownloadUrl: String?,
    val zpkDownloadUrl: String?,
    val zabDownloadUrl: String?
)

data class OtaState(
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val downloadProgress: Int = 0,
    val updateAvailable: Boolean = false,
    val watchUpdateAvailable: Boolean = false,
    val latestRelease: OtaReleaseInfo? = null,
    val statusMessage: String = "自動 OTA 已就緒",
    val downloadedApkPath: String? = null
)

object OtaUpdateManager {
    const val DEFAULT_REPO = "Stvvyj/watch-ai-suite"
    const val CURRENT_WATCH_VERSION = "1.1.0"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow(OtaState())
    val state: StateFlow<OtaState> = _state.asStateFlow()

    suspend fun checkForUpdates(
        context: Context,
        repo: String = DEFAULT_REPO,
        autoDownload: Boolean = true
    ) {
        _state.value = _state.value.copy(checking = true, statusMessage = "正在檢查最新 OTA 版本...")
        val currentVersionCode = getCurrentVersionCode(context)

        val release = withContext(Dispatchers.IO) {
            fetchLatestRelease(repo)
        }

        if (release == null) {
            _state.value = _state.value.copy(
                checking = false,
                statusMessage = "目前無法取得 OTA 資訊（或尚未發佈新版本）"
            )
            return
        }

        val apkNeedsUpdate = release.versionCode > currentVersionCode && !release.apkDownloadUrl.isNullOrBlank()
        val watchNeedsUpdate = isNewerSemver(release.watchVersion, CURRENT_WATCH_VERSION)

        _state.value = _state.value.copy(
            checking = false,
            updateAvailable = apkNeedsUpdate,
            watchUpdateAvailable = watchNeedsUpdate,
            latestRelease = release,
            statusMessage = when {
                apkNeedsUpdate -> "發現新版本 ${release.tagName}！"
                watchNeedsUpdate -> "手錶端有新版本 v${release.watchVersion}"
                else -> "目前已是最新版本 (${release.tagName})"
            }
        )

        if (apkNeedsUpdate && autoDownload) {
            downloadAndInstallApk(context, release)
        }
    }

    suspend fun downloadAndInstallApk(context: Context, release: OtaReleaseInfo) {
        val url = release.apkDownloadUrl ?: return
        _state.value = _state.value.copy(
            downloading = true,
            downloadProgress = 0,
            statusMessage = "正在背景下載 ${release.tagName}..."
        )

        val apkFile = withContext(Dispatchers.IO) {
            try {
                val dir = File(context.externalCacheDir ?: context.cacheDir, "ota").apply { mkdirs() }
                val target = File(dir, "WatchAI-${release.tagName}.apk")
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "WatchAI-OTA/1.1")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body ?: return@withContext null
                    val total = body.contentLength().coerceAtLeast(1L)
                    body.byteStream().use { input ->
                        target.outputStream().use { output ->
                            val buf = ByteArray(16384)
                            var copied = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                copied += read
                                val pct = ((copied * 100) / total).toInt().coerceIn(0, 100)
                                if (pct != _state.value.downloadProgress) {
                                    _state.value = _state.value.copy(downloadProgress = pct)
                                }
                            }
                        }
                    }
                }
                target
            } catch (_: Exception) {
                null
            }
        }

        if (apkFile == null || !apkFile.exists()) {
            _state.value = _state.value.copy(
                downloading = false,
                statusMessage = "APK 下載失敗，請稍後重試"
            )
            return
        }

        _state.value = _state.value.copy(
            downloading = false,
            downloadProgress = 100,
            downloadedApkPath = apkFile.absolutePath,
            statusMessage = "新版本已下載完成，準備安裝！"
        )

        withContext(Dispatchers.Main) {
            launchApkInstaller(context, apkFile)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            _state.value = _state.value.copy(
                statusMessage = "請允許「安裝未知應用程式」，返回後點「立即安裝更新」"
            )
            return
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun fetchLatestRelease(repo: String): OtaReleaseInfo? {
        return try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "WatchAI-OTA/1.1")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string() ?: return null)
                val tag = json.optString("tag_name", "v1.0.0")
                val notes = json.optString("body", "")
                val assets = json.optJSONArray("assets")

                var apkUrl: String? = null
                var zpkUrl: String? = null
                var zabUrl: String? = null
                var versionJsonUrl: String? = null

                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "")
                        val dl = a.optString("browser_download_url", "")
                        when {
                            name.endsWith(".apk", ignoreCase = true) -> apkUrl = dl
                            name.endsWith(".zpk", ignoreCase = true) -> zpkUrl = dl
                            name.endsWith(".zab", ignoreCase = true) -> zabUrl = dl
                            name.equals("version.json", ignoreCase = true) -> versionJsonUrl = dl
                        }
                    }
                }

                var versionCode = parseVersionCodeFromTag(tag)
                var watchVersion = tag.removePrefix("v")

                if (!versionJsonUrl.isNullOrBlank()) {
                    try {
                        val vReq = Request.Builder().url(versionJsonUrl).build()
                        client.newCall(vReq).execute().use { vResp ->
                            if (vResp.isSuccessful) {
                                val vJson = JSONObject(vResp.body?.string() ?: "{}")
                                versionCode = vJson.optInt("androidVersionCode", versionCode)
                                watchVersion = vJson.optString("watchVersion", watchVersion)
                            }
                        }
                    } catch (_: Exception) {}
                }

                OtaReleaseInfo(
                    tagName = tag,
                    versionCode = versionCode,
                    watchVersion = watchVersion,
                    releaseNotes = notes,
                    apkDownloadUrl = apkUrl,
                    zpkDownloadUrl = zpkUrl,
                    zabDownloadUrl = zabUrl
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    fun getCurrentVersionCode(context: Context): Int {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
    }

    private fun parseVersionCodeFromTag(tag: String): Int {
        val nums = tag.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val major = nums.getOrElse(0) { 1 }
        val minor = nums.getOrElse(1) { 0 }
        val patch = nums.getOrElse(2) { 0 }
        return major * 10000 + minor * 100 + patch
    }

    private fun isNewerSemver(remote: String, local: String): Boolean {
        return parseVersionCodeFromTag(remote) > parseVersionCodeFromTag(local)
    }
}

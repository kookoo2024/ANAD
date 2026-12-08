package com.pureskip.adblocker.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GitHub Releases 在线版本信息。
 */
data class ReleaseInfo(
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val htmlUrl: String
)

/**
 * 客户端自动在线更新器：对接 GitHub Releases（支持可选下载加速镜像前缀）。
 */
object AppUpdater {

    private const val GITHUB_LATEST_API =
        "https://api.github.com/repos/kookoo2024/ANAD/releases/latest"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 20_000

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun checkLatestRelease(
        currentVersion: String,
        onResult: (ReleaseInfo?) -> Unit,
        onError: (String) -> Unit
    ) {
        executor.execute {
            runCatching {
                val conn = (URL(GITHUB_LATEST_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "PureSkip-Android/$currentVersion")
                }

                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("服务器返回 HTTP $code")
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    parseReleaseJson(body, currentVersion)
                } finally {
                    conn.disconnect()
                }
            }.onSuccess { info ->
                mainHandler.post { onResult(info) }
            }.onFailure { err ->
                mainHandler.post {
                    onError(err.message ?: "无法连接到 GitHub，请检查网络或设置加速镜像")
                }
            }
        }
    }

    /**
     * 解析 GitHub Release JSON，仅当远程版本严格高于当前版本且存在 APK 附件时返回 ReleaseInfo。
     */
    internal fun parseReleaseJson(jsonText: String, currentVersion: String): ReleaseInfo? {
        val obj = JSONObject(jsonText)
        if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) {
            return null
        }
        val tagName = obj.optString("tag_name", "").trim()
        if (tagName.isEmpty() || !isNewerVersion(tagName, currentVersion)) {
            return null
        }

        val assets = obj.optJSONArray("assets") ?: return null
        var apkUrl = ""
        var apkSize = 0L
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name", "")
            if (name.endsWith(".apk", ignoreCase = true)) {
                apkUrl = asset.optString("browser_download_url", "")
                apkSize = asset.optLong("size", 0L)
                break
            }
        }
        if (apkUrl.isEmpty()) return null

        return ReleaseInfo(
            tagName = tagName,
            title = obj.optString("name", tagName).ifBlank { tagName },
            releaseNotes = obj.optString("body", "").ifBlank { "常规优化与修复" },
            apkUrl = apkUrl,
            apkSizeBytes = apkSize,
            htmlUrl = obj.optString("html_url", "https://github.com/kookoo2024/ANAD/releases")
        )
    }

    /**
     * 下载 APK 到应用缓存目录，返回取消句柄。
     */
    fun downloadApk(
        context: Context,
        rawUrl: String,
        mirrorPrefix: String,
        onProgress: (percent: Int) -> Unit,
        onCompleted: (File) -> Unit,
        onError: (String) -> Unit
    ): () -> Unit {
        val cancelled = AtomicBoolean(false)
        val appContext = context.applicationContext
        val downloadUrl = buildDownloadUrl(rawUrl, mirrorPrefix)

        executor.execute {
            runCatching {
                val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                updatesDir.listFiles()?.forEach { runCatching { it.delete() } }

                val tempFile = File(updatesDir, "PureSkip-update.apk.tmp")
                val finalFile = File(updatesDir, "PureSkip-update.apk")

                val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("User-Agent", "PureSkip-Android")
                }

                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("下载失败（HTTP $code）")
                    }
                    val totalBytes = conn.contentLengthLong
                    var downloaded = 0L
                    var lastPercent = -1

                    conn.inputStream.use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                if (cancelled.get()) {
                                    throw IllegalStateException("已取消下载")
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (totalBytes > 0) {
                                    val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    if (pct != lastPercent) {
                                        lastPercent = pct
                                        mainHandler.post { onProgress(pct) }
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (tempFile.length() < 100 * 1024) {
                        throw IllegalStateException("下载的安装包异常或不完整，请重试或更换加速镜像")
                    }
                    if (!tempFile.renameTo(finalFile)) {
                        tempFile.copyTo(finalFile, overwrite = true)
                        tempFile.delete()
                    }
                    finalFile
                } finally {
                    conn.disconnect()
                }
            }.onSuccess { file ->
                if (!cancelled.get()) {
                    mainHandler.post { onCompleted(file) }
                }
            }.onFailure { err ->
                if (!cancelled.get()) {
                    mainHandler.post { onError(err.message ?: "安装包下载失败") }
                }
            }
        }

        return { cancelled.set(true) }
    }

    /**
     * 检查未知来源安装权限并拉起系统 APK 安装器。
     */
    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun installApk(context: Context, apkFile: File) {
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

    fun getCurrentVersionName(context: Context): String {
        return runCatching {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            pInfo.versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
    }

    /**
     * 比较语义化版本号（如 "v1.0.2" vs "1.0.1"）。
     */
    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = parseVersionParts(remoteTag)
        val currentParts = parseVersionParts(currentVersion)
        if (remoteParts.isEmpty() || currentParts.isEmpty()) return false

        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    fun buildDownloadUrl(rawUrl: String, mirrorPrefix: String): String {
        val prefix = mirrorPrefix.trim()
        if (prefix.isEmpty()) return rawUrl
        val normalized = if (prefix.endsWith('/')) prefix else "$prefix/"
        return if (rawUrl.startsWith(normalized)) rawUrl else "$normalized$rawUrl"
    }

    private fun parseVersionParts(version: String): List<Int> {
        val core = version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (core.isEmpty()) return emptyList()
        return core.split('.').mapNotNull { it.trim().toIntOrNull() }
    }
}

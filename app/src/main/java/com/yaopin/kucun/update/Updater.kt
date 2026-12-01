package com.yaopin.kucun.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.yaopin.kucun.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

@Serializable
data class GhAsset(val name: String, val url: String, val browser_download_url: String, val size: Long = 0)

@Serializable
data class GhRelease(val tag_name: String, val name: String? = null, val body: String? = null, val assets: List<GhAsset> = emptyList())

data class UpdateInfo(val version: String, val notes: String, val asset: GhAsset)

class Updater(private val context: Context, private val token: String) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun Request.Builder.auth(): Request.Builder =
        if (token.isNotBlank()) header("Authorization", "Bearer $token") else this

    /** Returns the newer release, or null when this build is already the latest. */
    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .auth()
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 404) throw Exception("找不到发布版本（仓库为私有时需要在设置中填写 GitHub 令牌）")
            if (!resp.isSuccessful) throw Exception("检查更新失败（HTTP ${resp.code}）")
            val rel = json.decodeFromString(GhRelease.serializer(), resp.body!!.string())
            val apk = rel.assets.firstOrNull { it.name.endsWith(".apk") } ?: return@withContext null
            val latest = rel.tag_name.removePrefix("v")
            if (compareVersions(latest, BuildConfig.VERSION_NAME) > 0) UpdateInfo(latest, rel.body.orEmpty(), apk) else null
        }
    }

    suspend fun download(asset: GhAsset, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "update.apk")
        val req = if (token.isNotBlank()) {
            Request.Builder().url(asset.url).header("Accept", "application/octet-stream").auth().build()
        } else {
            Request.Builder().url(asset.browser_download_url).build()
        }
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("下载失败（HTTP ${resp.code}）")
            val body = resp.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: asset.size
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int
                    var done = 0L
                    while (input.read(buf).also { read = it } >= 0) {
                        output.write(buf, 0, read)
                        done += read
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
        }
        out
    }

    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    companion object {
        fun compareVersions(a: String, b: String): Int {
            val pa = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
            val pb = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(pa.size, pb.size)) {
                val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
                if (d != 0) return d
            }
            return 0
        }
    }
}

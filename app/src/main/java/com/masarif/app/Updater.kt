package com.masarif.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks the public "latest" GitHub release and installs its APK over the current app (same signing key). */
object Updater {
    private const val API = "https://api.github.com/repos/ahcrazy20-tech/masarif/releases/tags/latest"

    data class Info(val build: Int, val url: String)

    fun currentBuild(ctx: Context): Int =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { @Suppress("DEPRECATION") it.versionCode }

    /** Returns the newest build if it is newer than the installed one, else null. */
    fun check(ctx: Context): Info? {
        val c = URL(API).openConnection() as HttpURLConnection
        try {
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) throw Exception("GitHub ${c.responseCode}")
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val build = Regex("build=(\\d+)").find(j.optString("body"))?.groupValues?.get(1)?.toIntOrNull() ?: return null
            val assets = j.getJSONArray("assets")
            val url = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") }?.getString("browser_download_url") ?: return null
            return if (build > currentBuild(ctx)) Info(build, url) else null
        } finally { c.disconnect() }
    }

    fun downloadAndInstall(ctx: Context, info: Info) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val f = File(dir, "masarif-${info.build}.apk")
        val c = URL(info.url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = true
            c.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        } finally { c.disconnect() }
        val intent = if (!ctx.packageManager.canRequestPackageInstalls())
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
        else Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileProvider.getUriForFile(ctx, "com.masarif.app.files", f), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

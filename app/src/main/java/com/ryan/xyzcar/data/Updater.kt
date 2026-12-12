package com.ryan.xyzcar.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * 只认我们自己的渠道：仓库 chenze2011599146-dotcom/xyzcar 里 qiyuan-A07 分支发出来的发行版
 * （tag 形如 `a07-v0.0.37`）。安装包必须和 Release 上的 SHA-256 一致才允许安装。
 */
class Updater(
    private val http: OkHttpClient,
    private val dir: File,
    private val sources: List<Source> = DEFAULT_SOURCES,
) {
    /** [releasesApi] 返回发行版列表；[tagPrefix] 用来只挑本分支的包，上游或别的分支的包一律不认 */
    data class Source(val name: String, val releasesApi: String, val tagPrefix: String)

    data class Release(
        val tag: String,
        val version: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val sha256: String? = null,
    ) {
        /** 界面上只显示版本号，不暴露分支前缀 */
        val display get() = "v$version"
    }

    /** 各渠道上次的 ETag 和内容，用于 If-None-Match / 304 */
    private val metaDir = File(dir, "meta")

    fun latest(): Release {
        val errors = mutableListOf<String>()
        for (s in sources) {
            try {
                return pick(getLatest(s), s.tagPrefix) ?: throw IOException("没有 ${s.tagPrefix}* 的发行版")
            } catch (e: Exception) {
                errors += "${s.name}：${e.message ?: e.javaClass.simpleName}"
            }
        }
        throw IOException(errors.joinToString("；"))
    }

    fun download(r: Release, onProgress: (Float) -> Unit): File {
        dir.mkdirs()
        val out = File(dir, r.apkName)
        dir.listFiles()?.filter { it.isFile && it.name != out.name }?.forEach { it.delete() }
        val expected = r.sha256 ?: runCatching { parseSha(get("${r.apkUrl}.sha256")) }.getOrNull()
            ?: throw IOException("发行版缺少 SHA-256")
        if (out.exists() && sha256(out) == expected) return out.also { onProgress(1f) }
        val part = File(dir, r.apkName + ".part")
        val actual = fetchTo(r.apkUrl, part, onProgress)
        if (actual != expected) {
            part.delete()
            throw IOException("文件校验不一致")
        }
        out.delete()
        if (!part.renameTo(out)) throw IOException("保存失败")
        return out
    }

    private fun getLatest(s: Source): String {
        val key = s.name.lowercase().filter { it.isLetterOrDigit() }
        val bodyFile = File(metaDir, "$key.json")
        val tagFile = File(metaDir, "$key.etag")
        val etag = if (bodyFile.exists() && tagFile.exists()) runCatching { tagFile.readText() }.getOrNull() else null
        val req = Request.Builder().url(s.releasesApi).header("Accept", "application/json")
            .apply { if (!etag.isNullOrEmpty()) header("If-None-Match", etag) }.build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 304 && etag != null) return bodyFile.readText()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val text = resp.body?.string() ?: throw IOException("空响应")
            val newTag = resp.header("ETag")
            runCatching {
                metaDir.mkdirs()
                if (newTag.isNullOrEmpty()) { tagFile.delete(); bodyFile.delete() }
                else { bodyFile.writeText(text); tagFile.writeText(newTag) }
            }
            return text
        }
    }

    private fun get(url: String): String =
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            resp.body?.string() ?: throw IOException("空响应")
        }

    private fun fetchTo(url: String, file: File, onProgress: (Float) -> Unit): String =
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("空响应")
            val total = body.contentLength()
            val md = MessageDigest.getInstance("SHA-256")
            var read = 0L
            var lastPct = -1
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        md.update(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = (read * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; onProgress(pct / 100f) }
                        }
                    }
                }
            }
            md.digest().toHex()
        }

    companion object {
        /** 我们自己的 GitHub 分支渠道：chenze2011599146-dotcom/xyzcar · qiyuan-A07 */
        val DEFAULT_SOURCES = listOf(
            Source(
                "GitHub·qiyuan-A07",
                "https://api.github.com/repos/chenze2011599146-dotcom/xyzcar/releases?per_page=30",
                "a07-v",
            ),
        )

        private val json = Json { ignoreUnknownKeys = true }

        /** 从发行版列表里挑本分支版本号最大的一条；草稿和预发布都不算 */
        fun pick(text: String, prefix: String): Release? = runCatching {
            json.parseToJsonElement(text).jsonArray
                .mapNotNull { parseRelease(it.jsonObject) }
                .filter { it.tag.startsWith(prefix) }
                .maxWithOrNull { a, b -> compareVersions(a.version, b.version) }
        }.getOrNull()

        private fun parseRelease(o: JsonObject): Release? = runCatching {
            if (o["draft"]?.jsonPrimitive?.booleanOrNull == true) return null
            if (o["prerelease"]?.jsonPrimitive?.booleanOrNull == true) return null
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
            val version = tag.substringAfterLast('v').takeIf { it.isNotEmpty() && it.first().isDigit() } ?: return null
            val assets = o["assets"]?.jsonArray ?: return null
            val apk = assets.map { it.jsonObject }
                .firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true } ?: return null
            val apkName = apk["name"]?.jsonPrimitive?.contentOrNull ?: return null
            val apkUrl = apk["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return null
            // GitHub 会给附件算 sha256 digest；老发行版没有的话，下载时再读同名 .sha256
            val digest = apk["digest"]?.jsonPrimitive?.contentOrNull
                ?.removePrefix("sha256:")
                ?.takeIf { parseSha(it) != null }
            Release(tag, version, cleanNotes(o["body"]?.jsonPrimitive?.contentOrNull.orEmpty()), apkUrl, apkName, digest)
        }.getOrNull()

        private fun versionParts(v: String): List<Int> =
            v.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }

        /** 按数字逐段比较：0.0.10 > 0.0.9 */
        fun isNewer(remote: String, current: String): Boolean = compareVersions(remote, current) > 0

        private fun compareVersions(a: String, b: String): Int {
            val x = versionParts(a)
            val y = versionParts(b)
            for (i in 0 until maxOf(x.size, y.size)) {
                val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
                if (d != 0) return d
            }
            return 0
        }

        fun parseSha(text: String): String? = Regex("^[0-9a-fA-F]{64}").find(text.trim())?.value?.lowercase()

        /** 去掉标题、作者链接和 Full Changelog 行，列表改成圆点 */
        fun cleanNotes(body: String): String = body.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("**Full Changelog") }
            .map { it.replace(Regex(" by @\\S+ in \\S+$"), "").replace(Regex("^[*-] "), "• ") }
            .joinToString("\n")

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().toHex()
        }

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

        fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

        /** 侧载时通常是车机的文件管理 */
        fun selfInstaller(ctx: Context): String? = runCatching {
            val pm = ctx.packageManager
            if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(ctx.packageName).let { it.initiatingPackageName ?: it.installingPackageName }
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(ctx.packageName)
        }.getOrNull()

        private val SYSTEM_INSTALLERS = Regex("packageinstaller|^android$|^com\\.android\\.shell$")
        private val FILE_MANAGER_PKG = Regex("file(manager|explorer|browser)|documentsui", RegexOption.IGNORE_CASE)

        /** 比亚迪车机只给自带的文件管理开了安装权限，本应用自己装不了（设置里也没有开关） */
        fun fileManagerIntent(ctx: Context): Intent? = runCatching {
            val pm = ctx.packageManager
            selfInstaller(ctx)?.takeUnless { SYSTEM_INSTALLERS.containsMatchIn(it) }?.let { pm.getLaunchIntentForPackage(it) }
                ?.let { return@runCatching it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .firstOrNull { it.loadLabel(pm).contains("文件") || FILE_MANAGER_PKG.containsMatchIn(it.activityInfo.packageName) }
                ?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(it.activityInfo.packageName, it.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        }.getOrNull()

        fun installIntent(ctx: Context, apk: File): Intent =
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", apk), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
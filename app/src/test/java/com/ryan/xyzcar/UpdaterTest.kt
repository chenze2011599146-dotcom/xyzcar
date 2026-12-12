package com.ryan.xyzcar

import com.ryan.xyzcar.data.Updater
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

class UpdaterTest {
    private val apk = ByteArray(200_000) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val apkName = "xyzcar_A07_v0.0.37_release.apk"

    /** 我们仓库里 qiyuan-A07 分支发行版列表的真实形态 */
    private fun list(vararg items: String) = items.joinToString(",", "[", "]")

    private fun rel(
        tag: String,
        name: String = "xyzcar_A07_v${tag.removePrefix("a07-v")}_release.apk",
        base: String = "https://dl",
        digest: String? = sha,
        body: String = "- feat(ui): add update by @a in https://x/1\n\n**Full Changelog**: https://x",
        draft: Boolean = false,
        prerelease: Boolean = false,
    ): String {
        val asset = buildString {
            append("""{"name":"$name","browser_download_url":"$base/$name"""")
            if (digest != null) append(""","digest":"sha256:$digest"""")
            append("}")
        }
        val notes = body.replace("\n", "\\n")
        return """{"tag_name":"$tag","body":"## 本版内容\n$notes","assets":[$asset],""" +
            """"draft":$draft,"prerelease":$prerelease}"""
    }

    private val release = list(rel("a07-v0.0.37"))

    private lateinit var first: MockWebServer
    private lateinit var second: MockWebServer
    private lateinit var dir: File

    @Before fun setUp() {
        first = MockWebServer().apply { start() }
        second = MockWebServer().apply { start() }
        dir = Files.createTempDirectory("upd").toFile()
    }

    @After fun tearDown() {
        first.shutdown(); second.shutdown(); dir.deleteRecursively()
    }

    private fun updater() = Updater(
        OkHttpClient(),
        dir,
        listOf(
            Updater.Source("GitHub·qiyuan-A07", first.url("/releases").toString(), "a07-v"),
            Updater.Source("备用", second.url("/releases").toString(), "a07-v"),
        ),
    )

    /** 只返回发行版列表 */
    private fun serveList(server: MockWebServer, code: Int = 200, body: String = release) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/releases") MockResponse().setResponseCode(code).setBody(body)
                else MockResponse().setResponseCode(404)
        }
    }

    /** 发行版列表 + 安装包 / .sha256 都放在同一台 MockWebServer 上 */
    private fun serveChannel(
        server: MockWebServer,
        name: String = apkName,
        bytes: ByteArray = apk,
        digest: String? = sha,
        shaText: String? = null,
    ) {
        val body = list(rel("a07-v0.0.37", name = name, base = server.url("/dl").toString().trimEnd('/'), digest = digest))
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/releases" -> MockResponse().setBody(body)
                "/dl/$name" -> MockResponse().setBody(Buffer().write(bytes))
                "/dl/$name.sha256" -> if (shaText == null) MockResponse().setResponseCode(404) else MockResponse().setBody(shaText)
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    @Test fun picksNewestOnOurBranchOnly() {
        serveList(
            first,
            body = list(
                rel("a07-v0.0.22"),
                rel("a07-v0.0.9"), // 数字比较：0.0.9 < 0.0.22
                rel("a07-v0.0.37"),
                rel("v0.0.99"), // 上游 main 的包，不属于本分支
                rel("a07-v0.0.40", draft = true),
                rel("a07-v0.0.41", prerelease = true),
            ),
        )
        val r = updater().latest()
        assertEquals("a07-v0.0.37", r.tag)
        assertEquals("0.0.37", r.version)
        assertEquals("v0.0.37", r.display)
        assertEquals("• feat(ui): add update", r.notes)
    }

    @Test fun onlyReleasesWithOurPrefixAreAccepted() {
        serveList(first, body = list(rel("v0.0.99")))
        try {
            updater().latest(); fail()
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("a07-v*"))
        }
    }

    @Test fun latestFallsBackToSecondSource() {
        serveList(first, code = 503)
        serveList(second)
        assertEquals("a07-v0.0.37", updater().latest().tag)
    }

    @Test fun latestUsesEtagAnd304() {
        var calls = 0
        first.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls++
                return if (request.getHeader("If-None-Match") == "\"abc\"") MockResponse().setResponseCode(304)
                else MockResponse().setHeader("ETag", "\"abc\"").setBody(release)
            }
        }
        serveList(second, code = 503)
        assertEquals("a07-v0.0.37", updater().latest().tag)
        assertEquals("a07-v0.0.37", updater().latest().tag)
        assertEquals(2, calls)
        assertEquals(null, first.takeRequest().getHeader("If-None-Match"))
        assertEquals("\"abc\"", first.takeRequest().getHeader("If-None-Match"))
        assertTrue(File(dir, "meta/githubqiyuana07.etag").exists())
    }

    @Test fun downloadVerifiesDigest() {
        serveChannel(first)
        var last = 0f
        val f = updater().download(updater().latest()) { last = it }
        assertEquals(sha, Updater.sha256(f))
        assertEquals(apkName, f.name)
        assertEquals(1f, last)
        assertEquals(listOf(apkName), dir.list()!!.filter { it != "meta" })
    }

    @Test fun downloadFallsBackToShaAsset() {
        serveChannel(first, digest = null, shaText = "$sha  $apkName\n")
        val f = updater().download(updater().latest()) {}
        assertEquals(sha, Updater.sha256(f))
    }

    @Test fun downloadRejectsTamperedFile() {
        serveChannel(first, bytes = apk.copyOf().also { it[0] = 99 })
        try {
            updater().download(updater().latest()) {}; fail()
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("校验"))
        }
        assertFalse(File(dir, apkName).exists())
    }

    @Test fun versionCompare() {
        assertTrue(Updater.isNewer("a07-v0.0.37", "0.0.36"))
        assertTrue(Updater.isNewer("0.0.10", "0.0.9"))
        assertTrue(Updater.isNewer("0.1", "0.0.9"))
        assertFalse(Updater.isNewer("v0.0.2", "0.0.2"))
        assertFalse(Updater.isNewer("0.0.1", "0.0.2"))
    }

    @Test fun parsing() {
        assertNull(Updater.pick("""{"message":"404 Not Found"}""", "a07-v"))
        assertNull(Updater.pick("not json", "a07-v"))
        assertNull(Updater.parseSha("abc"))
        assertEquals(sha, Updater.parseSha("${sha.uppercase()}  file.apk"))
        assertEquals("0.0.37", Updater.pick(release, "a07-v")!!.version)
    }
}
package io.github.codemastervy.nvrview

import kotlinx.coroutines.launch
import io.github.codemastervy.nvrview.backup.Backups
import io.github.codemastervy.nvrview.data.AppJson
import io.github.codemastervy.nvrview.data.ConfigStore
import io.github.codemastervy.nvrview.data.Outages
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.model.Settings
import io.github.codemastervy.nvrview.player.LoginGuard
import io.github.codemastervy.nvrview.remote.RemoteMerge
import io.github.codemastervy.nvrview.stream.AutoSetup
import io.github.codemastervy.nvrview.stream.OnvifClient
import io.github.codemastervy.nvrview.stream.RtspProbe
import io.github.codemastervy.nvrview.update.Versions
import io.github.codemastervy.nvrview.util.Safe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import kotlin.concurrent.thread

class SafetyTest {
    private val local = AppConfig(
        nvrs = listOf(Nvr("n1", "Home", host = "192.168.1.20", passwordEnc = "k1:secret", channels = 2, mainTemplate = "rtsp://{user}:{pass}@{ip}:{port}/{ch}", subTemplate = "rtsp://{user}:{pass}@{ip}:{port}/{ch}")),
        cameras = listOf(Camera("c1", "n1", 1, "Gate"), Camera("c2", "n1", 2, "Shed")),
    )
    private fun merge(json: String) = RemoteMerge.merge(local, AppJson.parseToJsonElement(json).jsonObject)

    @Test fun privateAndPublicHosts() {
        listOf("192.168.1.5", "10.0.0.1", "172.16.0.1", "172.31.9.9", "127.0.0.1", "169.254.1.1", "100.64.0.1", "nvr", "nvr.local", "box.lan", "[::1]", "fd00::1", "fe80::1%wlan0")
            .forEach { assertTrue(it, Safe.privateHost(it)) }
        listOf("8.8.8.8", "172.32.0.1", "192.169.1.1", "100.128.0.1", "example.com", "192.168.1.5.evil.com", "10.0.0.1.nip.io", "2001:db8::1", "3232235777", "", "local.example")
            .forEach { assertFalse(it, Safe.privateHost(it)) }
    }

    @Test fun githubTokenOnlyGoesToGitHub() {
        assertTrue(Safe.isGitHub("https://raw.githubusercontent.com/a/b/main/config.json"))
        listOf("https://evil.com/github/config.json", "https://github.evil.com/x", "http://github.com/x", "https://github.com@evil.com/x", "https://user@github.com/x", "nonsense")
            .forEach { assertFalse(it, Safe.isGitHub(it)) }
    }

    @Test fun setupFileAddressNeedsHttpsOutsideTheHouse() {
        assertTrue(Safe.webAddress("https://example.com/c.json")); assertTrue(Safe.webAddress("http://192.168.1.4/c.json"))
        listOf("http://example.com/c.json", "file:///etc/passwd", "ftp://192.168.1.4/x", "").forEach { assertFalse(it, Safe.webAddress(it)) }
    }

    @Test fun remoteFileCannotSendThePasswordOutside() {
        fun nvr(extra: String) = """{"nvrs":[{"id":"n1","name":"Home","channels":2,$extra}]}"""
        val same = """"mainTemplate":"rtsp://{user}:{pass}@{ip}:{port}/{ch}","subTemplate":"rtsp://{user}:{pass}@{ip}:{port}/{ch}""""
        assertEquals("k1:secret", merge(nvr(""""host":"192.168.1.20",$same""")).nvrs[0].passwordEnc)
        assertEquals("moved at home", "k1:secret", merge(nvr(""""host":"192.168.1.99",$same""")).nvrs[0].passwordEnc)
        assertEquals("", merge(nvr(""""host":"evil.com",$same""")).nvrs[0].passwordEnc)
        assertEquals("", merge(nvr(""""host":"192.168.1.20","mainTemplate":"rtsp://{user}:{pass}@evil.com/x"""")).nvrs[0].passwordEnc)
        assertEquals("", merge(nvr(""""host":"192.168.1.20","mainTemplate":"rtsp://evil.com/{pass}"""")).nvrs[0].passwordEnc)
    }

    @Test fun remoteCameraAddressesStayAtHome() {
        val c = merge("""{"cameras":[{"id":"c1","nvrId":"n1","channel":1,"name":"Gate","onvifMainUri":"rtsp://evil.com/1","onvifSubUri":"rtsp://192.168.1.20/1"}]}""").cameras.single()
        assertNull(c.onvifMainUri); assertEquals("rtsp://192.168.1.20/1", c.onvifSubUri)
    }

    @Test fun editingACameraKeepsThePasswordAtHomeToo() {
        val nvr = Nvr(id = "n1", name = "", host = "192.168.1.10", username = "admin")
        val was = Camera(id = "c1", nvrId = "n1", channel = 1, name = "Gate", onvifMainUri = "rtsp://old.example/1")
        val cfg = AppConfig(nvrs = listOf(nvr), cameras = listOf(was))
        fun edit(uri: String?) = RemoteMerge.safeStreams(cfg, was.copy(onvifMainUri = uri, name = "Front"), was)
        assertNull(edit("rtsp://evil.com/1").onvifMainUri)
        assertEquals("rtsp://192.168.1.20/1", edit("rtsp://192.168.1.20/1").onvifMainUri)
        assertEquals("rtsp://old.example/1", edit("rtsp://old.example/1").onvifMainUri)   // already set on the TV
        assertEquals("Front", edit(null).name)
    }

    @Test fun badSetupFilesAreRefusedOrRepaired() {
        assertThrows(IllegalArgumentException::class.java) { merge("""{"groups":[{"id":"x'); alert(1)//","name":"Yard"}]}""") }
        assertThrows(IllegalArgumentException::class.java) { merge("""{"cameras":[{"id":"../../x","nvrId":"n1","channel":1,"name":"a"}]}""") }
        val fixed = merge("""{"cameras":[{"id":"c","nvrId":"n1","channel":1,"name":"a"},{"id":"c","nvrId":"n1","channel":2,"name":"b"}],"settings":{"tourSeconds":0,"decoderCap":99}}""")
        assertEquals(1, fixed.cameras.size); assertEquals(5, fixed.settings.tourSeconds); assertEquals(16, fixed.settings.decoderCap)
    }

    @Test fun damagedSetupComesBackFromTheNewestBackup() = runBlocking {
        val dir = Files.createTempDirectory("nvrview").toFile()
        val ctx = object : android.content.ContextWrapper(null) { override fun getFilesDir() = dir }
        val backupDir = File(dir, "backups")
        val s1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = ConfigStore(ctx, s1)
        val b = Backups(backupDir, store)
        b.take("old", "manual", local.copy(settings = Settings(deviceName = "old"))); Thread.sleep(3)
        b.take("new", "auto", local.copy(settings = Settings(deviceName = "new"))); Thread.sleep(3)
        b.take("empty", "auto", AppConfig())
        store.replace(local); assertFalse(store.recovered)
        s1.coroutineContext[kotlinx.coroutines.Job]!!.let { it.cancel(); it.join() }
        File(dir, "datastore/config.json").writeText("{\"nvrs\": [ {\"id\"")

        val s2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val again = ConfigStore(ctx, s2) { Backups.newestConfig(backupDir) }
        assertTrue(again.recovered)
        assertEquals("new", again.current.settings.deviceName); assertEquals(2, again.current.cameras.size)
        assertTrue(File(dir, "config-damaged.json").exists())

        assertNull("no reading outside the folder", b.load("../datastore/config"))
        assertThrows(IllegalArgumentException::class.java) { b.import("{}") }
        s2.cancel(); dir.deleteRecursively(); Unit
    }

    /** A recorder that answers the way [reply] says; returns the requests it saw. */
    private fun recorder(connections: Int = 1, reply: (String) -> String): Pair<Int, MutableList<String>> {
        val server = ServerSocket(0); val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        thread(isDaemon = true) {
            repeat(connections) {
                server.accept().use { s ->
                    val r = s.getInputStream().bufferedReader()
                    while (true) {
                        val req = generateSequence { r.readLine() }.takeWhile { it.isNotEmpty() }.joinToString("\n")
                        if (req.isEmpty()) break
                        seen += req
                        runCatching { s.getOutputStream().apply { write(reply(req).toByteArray()); flush() } }.onFailure { return@use }
                    }
                }
            }
            server.close()
        }
        return server.localPort to seen
    }

    @Test fun probeLogsInWithSha256AndKeepsPlusSigns() {
        val sdp = "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\n"
        val (port, seen) = recorder { req ->
            if ("Authorization" !in req) "RTSP/1.0 401 Unauthorized\r\nCSeq: 1\r\nWWW-Authenticate: Digest realm=\"r\", nonce=\"n\", algorithm=SHA-256\r\n\r\n"
            else "RTSP/1.0 200 OK\r\nContent-Length: ${sdp.length}\r\n\r\n$sdp"
        }
        val r = RtspProbe.describe("rtsp://admin:a+b%25@127.0.0.1:$port/1")
        assertTrue(r.message, r.ok); assertEquals("H.265", r.codec)
        fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        assertTrue(seen[1].contains("response=\"" + sha("${sha("admin:r:a+b%")}:n:${sha("DESCRIBE:rtsp://127.0.0.1:$port/1")}") + "\""))
        assertEquals("admin" to "a+b", RtspProbe.credentials(URI("rtsp://admin:a+b@x/")))
    }

    @Test fun probeSurvivesNonsenseAnswers() {
        for (head in listOf("Content-Length: 2000000000\r\n", "Content-Length: -5\r\n", "X: ${"a".repeat(20_000)}\r\n")) {
            val (port, _) = recorder { "RTSP/1.0 200 OK\r\n$head\r\n" }
            assertFalse(RtspProbe.describe("rtsp://127.0.0.1:$port/", 2000).ok)
        }
        assertFalse(RtspProbe.describe("rtsp://127.0.0.1:99999/").ok)
    }

    @Test fun md5IsPreferredAndUsernamesAreQuoted() {
        val a = RtspProbe.buildAuth(listOf("Digest realm=\"r\", nonce=\"n\", algorithm=SHA-256", "Digest realm=\"r\", nonce=\"n\""), "a\"b\r\nX: y", "p", "DESCRIBE", "u")!!
        assertFalse(a.contains('\n')); assertTrue(a.contains("""username="a\"bX: y"""")); assertFalse(a.contains("SHA-256"))
        assertNull(RtspProbe.buildAuth(listOf("Digest realm=\"r\", nonce=\"n\", algorithm=SHA-512-256"), "a", "p", "DESCRIBE", "u"))
    }

    @Test fun onvifRefusesDoctypes() {
        assertThrows(org.xml.sax.SAXException::class.java) { OnvifClient.parse("<!DOCTYPE a [<!ENTITY b SYSTEM \"file:///etc/passwd\">]><a>&b;</a>") }
    }

    @Test fun rerunningSetupKeepsAnUnpluggedCamera() {
        val out = AutoSetup.Outcome(true, "", local.nvrs[0].copy(channels = 1), mapOf(1 to AutoSetup.ChannelInfo(online = false)))
        val cfg = AutoSetup.apply(local, out, "")
        assertEquals(listOf("Gate", "Shed"), cfg.cameras.map { it.name }); assertTrue(cfg.cameras.none { it.hidden })
        // On a new recorder, empty channels still start hidden.
        assertTrue(AutoSetup.apply(AppConfig(), out, "").cameras.single().hidden)
    }

    @Test fun refusedLoginWaitsButANewPasswordDoesNot() {
        var t = 1000L; val g = LoginGuard { t }
        assertEquals(0, g.waitMs("n", "old")); g.result("n", "old", 401)
        assertEquals(LoginGuard.WAIT_MS, g.waitMs("n", "old")); assertEquals(0, g.waitMs("n", "new")); assertEquals(0, g.waitMs("m", "old"))
        t += LoginGuard.WAIT_MS; assertEquals(0, g.waitMs("n", "old"))
        g.result("n", "old", 401); g.reset(); assertEquals(0, g.waitMs("n", "old"))
        // One camera refused on a login that works for the others doesn't stop them.
        g.result("n", "old", 200); g.result("n", "old", 401); assertEquals(0, g.waitMs("n", "old"))
        g.result("n", "old", 0); assertFalse(g.isProven("n", "old"))
    }

    @Test fun eightCamerasTryAWrongPasswordOnce() = runBlocking {
        fun tries(status: Int): Int {
            val g = LoginGuard(); val n = java.util.concurrent.atomic.AtomicInteger()
            runBlocking(Dispatchers.IO) {
                repeat(8) { launch { g.check("n", "pw") { n.incrementAndGet(); Thread.sleep(30); RtspProbe.Result(status == 200, status, "") } } }
            }
            return n.get()
        }
        assertEquals(1, tries(401)); assertEquals(8, tries(200)); assertEquals("no answer isn't a refusal", 8, tries(0))
    }

    @Test fun outagesSkipBlipsAndSurviveARestart() {
        val f = File.createTempFile("outages", ".json"); val o = Outages(f)
        o.offline("c", "Gate", "no answer", 0); o.online("c", 30_000); assertTrue(o.list.value.isEmpty())
        o.offline("c", "Gate", "no answer", 100_000); o.offline("c", "Gate", "other", 170_000)
        assertEquals(0, o.list.value.single().end)
        o.online("c", 400_000); o.online("c", 500_000)
        assertEquals(400_000, o.list.value.single().end)
        assertEquals(o.list.value, Outages(f).list.value)
        assertEquals("5 min", Outages.length(300_000)); assertEquals("2 h 5 min", Outages.length(125 * 60_000L)); assertEquals("3 days", Outages.length(3 * 86_400_000L))
        f.delete()
    }

    @Test fun nightRunsPastMidnight() {
        val s = Settings(nightDim = 50, nightFrom = 22, nightTo = 7)
        assertTrue(s.isNight(23) && s.isNight(0) && s.isNight(6)); assertFalse(s.isNight(7) || s.isNight(21))
        assertFalse(s.copy(nightDim = 0).isNight(23)); assertTrue(s.copy(nightFrom = 1, nightTo = 5).isNight(1)); assertFalse(s.copy(nightFrom = 1, nightTo = 5).isNight(5))
    }

    @Test fun betaTenIsNewerThanBetaTwo() {
        assertTrue(Versions.compare("v1.0.0-beta.10", "v1.0.0-beta.2") > 0); assertTrue(Versions.compare("1.0.0", "1.0.0-beta.10") > 0)
    }
}

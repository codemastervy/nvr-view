package io.github.codemastervy.nvrview

import io.github.codemastervy.nvrview.data.Mask
import io.github.codemastervy.nvrview.model.Brand
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.stream.Presets
import io.github.codemastervy.nvrview.stream.RtspProbe
import io.github.codemastervy.nvrview.stream.UrlBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplatesTest {
    private val reolink = Presets.byId("reolink-preview")!!
    private val nvr = Nvr("n1", "Home", Brand.REOLINK, "192.168.1.50", 554, 8000, "admin", channels = 8,
        presetId = reolink.id, mainTemplate = reolink.main, subTemplate = reolink.sub)

    @Test fun reolinkMatchesOfficialFormat() {
        assertEquals("rtsp://admin:pw@192.168.1.50:554/Preview_02_main", UrlBuilder.render(nvr.mainTemplate, nvr, "pw", 2, StreamKind.MAIN))
        assertEquals("rtsp://admin:pw@192.168.1.50:554/Preview_12_sub", UrlBuilder.render(nvr.subTemplate, nvr, "pw", 12, StreamKind.SUB))
    }

    @Test fun credentialsAreUrlEncoded() {
        val u = UrlBuilder.render(nvr.mainTemplate, nvr.copy(username = "a b"), "p@ss:w/rd#1", 1, StreamKind.MAIN)
        assertEquals("rtsp://a%20b:p%40ss%3Aw%2Frd%231@192.168.1.50:554/Preview_01_main", u)
    }

    @Test fun provisionPlaceholders() {
        val p = Presets.byId("provision-chid-tcp")!!
        assertEquals("rtsp://admin:x@10.0.0.9:554/chID=3&streamType=sub&linkType=tcp",
            UrlBuilder.render(p.sub, nvr.copy(host = "10.0.0.9"), "x", 3, StreamKind.SUB))
        val h = Presets.byId("provision-streaming-channels")!!
        assertEquals("rtsp://admin:x@10.0.0.9:554/Streaming/channels/402", UrlBuilder.render(h.sub, nvr.copy(host = "10.0.0.9"), "x", 4, StreamKind.SUB))
        assertEquals("rtsp://u:p@h:554/x/2/1/main/1/0", UrlBuilder.render("rtsp://{user}:{pass}@{ip}:{port}/x/{ch}/{ch0}/{stream}/{streamnum}/{stream0}", nvr.copy(username = "u", host = "h"), "p", 2, StreamKind.MAIN))
        assertEquals("rtsp://u:p@h:554/x/2/1/sub/2/1", UrlBuilder.render("rtsp://{user}:{pass}@{ip}:{port}/x/{ch}/{ch0}/{stream}/{streamnum}/{stream0}", nvr.copy(username = "u", host = "h"), "p", 2, StreamKind.SUB))
    }

    @Test fun everyPresetHasPlaceholdersOrIsManual() {
        for (p in Presets.all) {
            if (p.main.isEmpty()) continue
            assertTrue(p.id, p.main.contains("{ip}") && p.main.contains("{pass}"))
            assertTrue(p.id, p.sub.isNotEmpty())
        }
        assertTrue(Presets.forBrand(Brand.PROVISION).size >= 6)
    }

    @Test fun onvifUriGetsCredentialsAndOverridesTemplate() {
        val cam = Camera("c", "n1", 1, "Cam", onvifMainUri = "rtsp://192.168.1.50:554/h264Preview_01_main", onvifSubUri = null)
        assertEquals("rtsp://admin:pw@192.168.1.50:554/h264Preview_01_main", UrlBuilder.forCamera(nvr, cam, "pw", StreamKind.MAIN))
        // No sub URI → falls back to main
        assertEquals("rtsp://admin:pw@192.168.1.50:554/h264Preview_01_main", UrlBuilder.forCamera(nvr, cam, "pw", StreamKind.SUB))
        assertEquals("rtsp://x:y@h/a", UrlBuilder.withCredentials("rtsp://x:y@h/a", "admin", "pw"))
    }

    @Test fun maskHidesPasswords() {
        Mask.register("Sup3rSecret")
        val m = Mask.text("rtsp://admin:Sup3rSecret@1.2.3.4/Preview_01_main and token=abc and later Sup3rSecret")
        assertFalse(m, m.contains("Sup3rSecret"))
        assertFalse(m.contains("abc"))
        assertTrue(m.contains("rtsp://admin:****@1.2.3.4"))
    }

    @Test fun digestAuthMatchesRfc2617Example() {
        // RFC 2617 section 3.5 example
        val ha1 = RtspProbe.md5("Mufasa:testrealm@host.com:Circle Of Life")
        val ha2 = RtspProbe.md5("GET:/dir/index.html")
        val resp = RtspProbe.md5("$ha1:dcd98b7102dd2f0e8b11d0f600bfb0c093:00000001:0a4f113b:auth:$ha2")
        assertEquals("6629fae49393a05397450978507c4ef1", resp)
        val hdr = RtspProbe.buildAuth(listOf("Digest realm=\"r\", nonce=\"n\""), "u", "p", "DESCRIBE", "rtsp://h/x")!!
        val expected = RtspProbe.md5("${RtspProbe.md5("u:r:p")}:n:${RtspProbe.md5("DESCRIBE:rtsp://h/x")}")
        assertTrue(hdr, hdr.contains("response=\"$expected\""))
        assertTrue(RtspProbe.buildAuth(listOf("Basic realm=\"x\""), "u", "p", "DESCRIBE", "/")!!.startsWith("Basic "))
    }

    @Test fun sdpCodec() {
        val sdp = "v=0\r\nm=audio 0 RTP/AVP 97\r\na=rtpmap:97 MPEG4-GENERIC/16000\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\n"
        assertEquals("H.265", RtspProbe.codecFromSdp(sdp.replace("\r", "")))
        assertEquals("H.264", RtspProbe.codecFromSdp("m=video 0 RTP/AVP 96\na=rtpmap:96 H264/90000"))
    }
}

class FitLayoutTest {
    private val w = 1920f
    private val h = 1080f
    private fun fit(n: Int) = io.github.codemastervy.nvrview.data.LayoutOps.fitRows(n, w, h)

    @org.junit.Test fun fullPagesMatchTheNormalGrid() {
        for (g in listOf(1, 2, 3, 4, 8)) org.junit.Assert.assertEquals(List(g) { g }, fit(g * g))
    }

    @org.junit.Test fun partialPagesHaveNoEmptySquares() {
        for (n in 1..64) {
            val rows = fit(n)
            org.junit.Assert.assertEquals(n, rows.sum())
            org.junit.Assert.assertTrue("rows differ by at most one for $n: $rows", rows.max() - rows.min() <= 1)
            org.junit.Assert.assertEquals("fuller rows first for $n", rows.sortedDescending(), rows)
        }
        org.junit.Assert.assertEquals(listOf(3, 2, 2), fit(7))
        org.junit.Assert.assertEquals(listOf(1), fit(1))
        org.junit.Assert.assertEquals(listOf(2, 1), fit(3))
    }
}

class AutoSetupTest {
    @org.junit.Test fun candidatesPutTheGuessedBrandFirstAndSingleCamerasLast() {
        val c = io.github.codemastervy.nvrview.stream.AutoSetup.candidates(io.github.codemastervy.nvrview.model.Brand.PROVISION)
        org.junit.Assert.assertEquals(io.github.codemastervy.nvrview.model.Brand.PROVISION, c.first().brand)
        org.junit.Assert.assertTrue(c.takeLastWhile { it.cameraDirect }.isNotEmpty())
        org.junit.Assert.assertTrue(c.none { it.main.isEmpty() })
        org.junit.Assert.assertEquals(io.github.codemastervy.nvrview.model.Brand.REOLINK, io.github.codemastervy.nvrview.stream.AutoSetup.candidates(null).first().brand)
    }

    @org.junit.Test fun brandHints() {
        val a = io.github.codemastervy.nvrview.stream.AutoSetup
        org.junit.Assert.assertEquals(io.github.codemastervy.nvrview.model.Brand.REOLINK, a.guessBrand(setOf(554, 9000)))
        org.junit.Assert.assertEquals(io.github.codemastervy.nvrview.model.Brand.PROVISION, a.guessBrand(setOf(554, 6036)))
        org.junit.Assert.assertNull(a.guessBrand(setOf(554)))
        org.junit.Assert.assertEquals(io.github.codemastervy.nvrview.model.Brand.PROVISION, a.brandFromUri("rtsp://x/chID=1&streamType=main"))
        org.junit.Assert.assertEquals(io.github.codemastervy.nvrview.model.Brand.REOLINK, a.brandFromUri("rtsp://x/Preview_01_sub"))
    }
}

class RtspFixStreamTest {
    @org.junit.Test fun fixesReolinkSdpAndLeavesVideoAlone() {
        val sdp = "v=0\r\nm=video 0 RTP/AVP 96\r\na=framerate:25.000\n\ra=control:trackID=1\r\n"
        val text = "RTSP/1.0 200 OK\r\nCSeq: 2\r\nContent-Length: ${sdp.length}\r\n\r\n$sdp"
        val rtp = byteArrayOf('$'.code.toByte(), 0, 0, 6, 1, '\n'.code.toByte(), '\r'.code.toByte(), 2, '\n'.code.toByte(), '\r'.code.toByte())
        val input = text.toByteArray(Charsets.ISO_8859_1) + rtp + text.toByteArray(Charsets.ISO_8859_1)
        val out = io.github.codemastervy.nvrview.player.RtspFixStream(java.io.ByteArrayInputStream(input)).readBytes()
        val fixedText = text.replace("25.000\n\ra=", "25.000\r\na=").toByteArray(Charsets.ISO_8859_1)
        org.junit.Assert.assertArrayEquals(fixedText + rtp + fixedText, out)
    }

    @org.junit.Test fun normalLineEndingsUnchanged() {
        val b = "a\r\nb\r\n\r\nc".toByteArray()
        val copy = b.copyOf()
        io.github.codemastervy.nvrview.player.RtspFixStream.fixLineEndings(b)
        org.junit.Assert.assertArrayEquals(copy, b)
    }
}

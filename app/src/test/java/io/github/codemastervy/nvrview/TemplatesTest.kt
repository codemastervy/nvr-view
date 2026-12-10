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

class SdpFixerTest {
    private val F = io.github.codemastervy.nvrview.player.SdpFixer
    // The real description from a Reolink RLN36 (address changed), with its "\n\r" line endings.
    private val reolink = "v=0\r\no=- 1795870824178348 1 IN IP4 10.0.0.4\r\ns=Session streamed by \"preview\"\r\ni=Preview_01_sub\r\nt=0 0\r\n" +
        "a=tool:BC Streaming Media v2022.02.07\r\na=type:broadcast\r\na=control:*\r\na=range:npt=now-\r\n" +
        "m=video 0 RTP/AVP 96\r\nc=IN IP4 0.0.0.0\r\nb=AS:500\r\na=rtpmap:96 H264/90000\r\n" +
        "a=fmtp:96 packetization-mode=1;profile-level-id=640033;sprop-parameter-sets=Z2QAM6wVFKCgPZA=,aO48sA==\r\n" +
        "a=framerate:25.000\n\ra=control:trackID=1\r\nm=audio 0 RTP/AVP 97\r\nc=IN IP4 0.0.0.0\r\nb=AS:256\r\n" +
        "a=rtpmap:97 MPEG4-GENERIC/16000\r\na=fmtp:97 streamtype=5;profile-level-id=15;mode=AAC-hbr;sizelength=13;indexlength=3;indexdeltalength=3;config=1408; profile=1;\r\n" +
        "a=framerate:25.000\n\ra=control:trackID=2\r\n"

    @org.junit.Test fun reolinkLineEndingsAndAudio() {
        val r = F.fix(reolink, stripAudio = true, params = null)
        org.junit.Assert.assertFalse(r.sdp.contains("\n\r"))
        org.junit.Assert.assertTrue(r.sdp.contains("a=framerate:25.000\r\na=control:trackID=1\r\n"))
        org.junit.Assert.assertFalse(r.sdp.contains("m=audio"))
        org.junit.Assert.assertTrue(r.sdp.contains("sprop-parameter-sets=Z2QAM6wVFKCgPZA=,aO48sA=="))
        org.junit.Assert.assertFalse(r.needsParams)
        // Sound on: the (valid) audio track stays.
        org.junit.Assert.assertTrue(F.fix(reolink, stripAudio = false, params = null).sdp.contains("m=audio"))
    }

    private val noSprop = "v=0\r\ns=x\r\nt=0 0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\na=fmtp:96 packetization-mode=1\r\na=control:track1\r\n"
    private val params = io.github.codemastervy.nvrview.player.SdpFixer.VideoParams("H264", "Z2QAM6wVFKCgPZA=", "aO48sA==")

    @org.junit.Test fun missingSpropIsFilledFromTheStream() {
        org.junit.Assert.assertTrue(F.fix(noSprop, true, null).needsParams)
        val r = F.fix(noSprop, true, params)
        org.junit.Assert.assertFalse(r.needsParams)
        org.junit.Assert.assertTrue(r.sdp, r.sdp.contains("a=fmtp:96 packetization-mode=1;sprop-parameter-sets=Z2QAM6wVFKCgPZA=,aO48sA==;profile-level-id=640033"))
    }

    @org.junit.Test fun missingFmtpLineIsAdded() {
        val sdp = "v=0\r\ns=x\r\nt=0 0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\na=control:track1\r\n"
        val r = F.fix(sdp, true, params)
        org.junit.Assert.assertTrue(r.sdp, r.sdp.contains("a=rtpmap:96 H264/90000\r\na=fmtp:96 sprop-parameter-sets=Z2QAM6wVFKCgPZA=,aO48sA==;profile-level-id=640033\r\na=control:track1"))
    }

    @org.junit.Test fun profileLevelIdFromExistingSprop() {
        val sdp = noSprop.replace("packetization-mode=1", "packetization-mode=1;sprop-parameter-sets=Z2QAM6wVFKCgPZA=,aO48sA==")
        val r = F.fix(sdp, true, null)
        org.junit.Assert.assertFalse(r.needsParams)
        org.junit.Assert.assertTrue(r.sdp.contains("profile-level-id=640033"))
    }

    @org.junit.Test fun clockRangeBrokenAacAndMetadata() {
        val sdp = "v=0\r\ns=x\r\nt=0 0\r\na=range:clock=20250319T200000Z-20250319T210000Z\r\n" +
            "m=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\na=fmtp:96 sprop-parameter-sets=Z2QAM6wVFKCgPZA=,aO48sA==;profile-level-id=640033\r\n" +
            "m=audio 0 RTP/AVP 97\r\na=rtpmap:97 MPEG4-GENERIC/16000\r\na=fmtp:97 streamtype=5;mode=AAC-hbr\r\n" +
            "m=application 0 RTP/AVP 107\r\na=rtpmap:107 vnd.onvif.metadata/90000\r\n"
        val r = F.fix(sdp, stripAudio = false, params = null)
        org.junit.Assert.assertTrue(r.sdp.contains("a=range:npt=now-"))
        org.junit.Assert.assertFalse(r.sdp.contains("m=audio"))
        org.junit.Assert.assertFalse(r.sdp.contains("m=application"))
        org.junit.Assert.assertTrue(r.sdp.contains("m=video"))
    }

    @org.junit.Test fun h265SetupData() {
        val sdp = "v=0\r\ns=x\r\nt=0 0\r\nm=video 0 RTP/AVP 98\r\na=rtpmap:98 H265/90000\r\na=control:track1\r\n"
        org.junit.Assert.assertTrue(F.fix(sdp, true, null).needsParams)
        val r = F.fix(sdp, true, io.github.codemastervy.nvrview.player.SdpFixer.VideoParams("H265", "QgE=", "RAE=", "QAE="))
        org.junit.Assert.assertTrue(r.sdp, r.sdp.contains("a=fmtp:98 sprop-vps=QAE=;sprop-sps=QgE=;sprop-pps=RAE="))
    }

    @org.junit.Test fun h265FmtpTaggedWithADifferentPayloadType() {
        // Real Provision-ISR NVR (seen on hardware 2026-12-10): the media/rtpmap is payload 98,
        // but the fmtp is tagged 62. Media3 keeps only the last fmtp per media block, so our added
        // fmtp must REPLACE the stray one in place (rebuilt with PT 98), not sit beside it -- otherwise
        // the leftover a=fmtp:62 (no sprop-vps) clobbers it and playback fails "missing sprop-vps".
        val sdp = "v=0\r\ns=x\r\nt=0 0\r\nm=video 0 RTP/AVP 98\r\na=control:track1\r\n" +
            "a=rtpmap:98 H265/90000\r\na=fmtp:62 profile-level-id=42e032;sprop-parameter-sets=RAHA8saNA7JA;packetization-mode=1\r\n"
        val r = F.fix(sdp, true, io.github.codemastervy.nvrview.player.SdpFixer.VideoParams("H265", "QgE=", "RAE=", "QAE="))
        org.junit.Assert.assertTrue(r.sdp, r.sdp.contains("a=fmtp:98"))
        org.junit.Assert.assertTrue(r.sdp, r.sdp.contains("sprop-vps=QAE=") && r.sdp.contains("sprop-sps=QgE=") && r.sdp.contains("sprop-pps=RAE="))
        org.junit.Assert.assertFalse("stray mismatched fmtp must be gone: ${r.sdp}", r.sdp.contains("a=fmtp:62"))
    }

    @org.junit.Test fun keyIgnoresCredentialsAndDefaultPort() {
        org.junit.Assert.assertEquals(F.key("rtsp://10.0.0.5/chID=1&streamType=sub"), F.key("rtsp://admin:p%40ss@10.0.0.5:554/chID=1&streamType=sub"))
    }

    @org.junit.Test fun nalCollectorFindsParameterSets() {
        val c = io.github.codemastervy.nvrview.player.SpropProbe.NalCollector(hevc = false)
        val sps = byteArrayOf(0x67, 0x64, 0x00, 0x33, 0x11); val pps = byteArrayOf(0x68, 0x2E, 0x3C)
        // STAP-A carrying SPS and PPS
        c.payload(byteArrayOf(0x78, 0, sps.size.toByte()) + sps + byteArrayOf(0, pps.size.toByte()) + pps)
        org.junit.Assert.assertTrue(c.complete())
        // FU-A fragments rebuild the NAL header
        val f = io.github.codemastervy.nvrview.player.SpropProbe.NalCollector(hevc = false)
        f.payload(byteArrayOf(0x7C, (0x80 or 7).toByte(), 0x64, 0x00)); f.payload(byteArrayOf(0x7C, (0x40 or 7).toByte(), 0x33, 0x11))
        f.payload(pps)
        org.junit.Assert.assertEquals("Z2QAMxE=", f.params()?.sps)
    }

    @org.junit.Test fun h265NalCollectorReadsVpsSpsPpsFromAp() {
        // 5MP+ Provision/TVT cameras often use H.265 and omit the setup data from the SDP.
        val c = io.github.codemastervy.nvrview.player.SpropProbe.NalCollector(hevc = true)
        val vps = byteArrayOf(0x40, 0x01, 0x0c, 0x01)                               // NAL type 32
        val sps = byteArrayOf(0x42, 0x01, 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte()) // type 33
        val pps = byteArrayOf(0x44, 0x01, 0xC0.toByte())                             // type 34
        // Aggregation packet (type 48): 2-byte header, then each NAL length-prefixed.
        val ap = byteArrayOf(0x60, 0x01) +
            byteArrayOf(0, vps.size.toByte()) + vps +
            byteArrayOf(0, sps.size.toByte()) + sps +
            byteArrayOf(0, pps.size.toByte()) + pps
        c.payload(ap)
        org.junit.Assert.assertTrue(c.complete())
        val p = c.params()!!
        org.junit.Assert.assertEquals("H265", p.codec)
        org.junit.Assert.assertEquals("QgGqu8w=", p.sps)
        org.junit.Assert.assertEquals("QAEMAQ==", p.vps)
    }

    @org.junit.Test fun h265NalCollectorRebuildsSpsFromFragments() {
        val f = io.github.codemastervy.nvrview.player.SpropProbe.NalCollector(hevc = true)
        f.payload(byteArrayOf(0x40, 0x01, 0x0c, 0x01))     // VPS, single NAL
        f.payload(byteArrayOf(0x44, 0x01, 0xC0.toByte()))  // PPS, single NAL
        // SPS split across two FU packets (type 49); the 2-byte NAL header is rebuilt.
        f.payload(byteArrayOf(0x62, 0x01, (0x80 or 33).toByte(), 0xAA.toByte(), 0xBB.toByte()))
        f.payload(byteArrayOf(0x62, 0x01, (0x40 or 33).toByte(), 0xCC.toByte()))
        org.junit.Assert.assertTrue(f.complete())
        org.junit.Assert.assertEquals("QgGqu8w=", f.params()?.sps)
    }

    @org.junit.Test fun versionCompareIsNumericNotLexical() {
        val V = io.github.codemastervy.nvrview.update.Versions
        org.junit.Assert.assertTrue(V.compare("0.2.10", "0.2.9") > 0)   // 10 > 9, not "10" < "9"
        org.junit.Assert.assertTrue(V.compare("1.0.0", "0.9.9") > 0)
        org.junit.Assert.assertEquals(0, V.compare("v0.2.4", "0.2.4"))  // the v prefix is ignored
    }

    @org.junit.Test fun updateDetectionAcrossReleases() {
        val V = io.github.codemastervy.nvrview.update.Versions
        org.junit.Assert.assertTrue(V.isNewer("v0.2.4", "0.2.3"))       // the release this session ships
        org.junit.Assert.assertFalse(V.isNewer("v0.2.3", "0.2.3"))      // same version: no update
        org.junit.Assert.assertFalse(V.isNewer("v0.2.2", "0.2.3"))      // older release: no downgrade
        // A pre-release sorts below the matching final, so it isn't offered over it.
        org.junit.Assert.assertFalse(V.isNewer("v1.0.0-beta.1", "1.0.0"))
        org.junit.Assert.assertTrue(V.isNewer("v1.0.0", "1.0.0-beta.1"))
    }

    @org.junit.Test fun recordSdpStoresUnderTheStreamKeyForDiagnostics() {
        val url = "rtsp://admin:p%40ss@10.0.0.9:554/chID=3&streamType=main&linkType=tcp"
        val sdp = "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\n"
        F.recordSdp(F.key(url), sdp)
        // Diagnostics looks it up by the same key, computed from the credential-free camera URL.
        org.junit.Assert.assertEquals(sdp, F.lastSdp[F.key("rtsp://10.0.0.9/chID=3&streamType=main&linkType=tcp")])
    }
}

class OnvifChannelsTest {
    private fun profile(src: String, w: Int, h: Int, uri: String) =
        io.github.codemastervy.nvrview.stream.OnvifClient.Profile(
            token = src, name = src, sourceToken = src, encoding = "H265", width = w, height = h, uri = uri)

    @org.junit.Test fun groupsProvisionMainAndSubByChannelIdNotSourceToken() {
        // Real Provision-ISR (hardware 2026-12-10): each camera's main and sub are separate ONVIF
        // "sources" with DIFFERENT source tokens, so grouping by source token made 3 cameras into 6
        // tiles. Group by the chID=N in the stream URL instead.
        val profiles = listOf(
            profile("entities_1_0_1", 1920, 1080, "rtsp://10.0.0.1:554/chID=1&streamType=main&linkType=udp"),
            profile("entities_1_1_1", 704, 576, "rtsp://10.0.0.1:554/chID=1&streamType=sub&linkType=udp"),
            profile("entities_2_0_1", 1920, 1080, "rtsp://10.0.0.1:554/chID=2&streamType=main&linkType=udp"),
            profile("entities_2_1_1", 704, 576, "rtsp://10.0.0.1:554/chID=2&streamType=sub&linkType=udp"),
            profile("entities_3_0_1", 1920, 1080, "rtsp://10.0.0.1:554/chID=3&streamType=main&linkType=udp"),
            profile("entities_3_1_1", 704, 576, "rtsp://10.0.0.1:554/chID=3&streamType=sub&linkType=udp"),
        )
        val chans = io.github.codemastervy.nvrview.stream.Onvif.channels(profiles)
        org.junit.Assert.assertEquals(3, chans.size)
        chans.forEach {
            org.junit.Assert.assertTrue("main is higher-res", it.main.width >= (it.sub?.width ?: 0))
            org.junit.Assert.assertNotNull("each camera keeps its sub stream", it.sub)
        }
    }

    @org.junit.Test fun fallsBackToSourceTokenWhenNoChannelIdInUrl() {
        // Reolink-style URLs have no chID=, so grouping stays by source token (one source per channel).
        val profiles = listOf(
            profile("src1", 2560, 1920, "rtsp://10.0.0.2:554/h264Preview_01_main"),
            profile("src1", 640, 480, "rtsp://10.0.0.2:554/h264Preview_01_sub"),
            profile("src2", 2560, 1920, "rtsp://10.0.0.2:554/h264Preview_02_main"),
        )
        val chans = io.github.codemastervy.nvrview.stream.Onvif.channels(profiles)
        org.junit.Assert.assertEquals(2, chans.size)
    }
}

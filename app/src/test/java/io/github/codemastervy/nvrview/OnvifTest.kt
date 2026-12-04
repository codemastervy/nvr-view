package io.github.codemastervy.nvrview

import io.github.codemastervy.nvrview.stream.Onvif
import io.github.codemastervy.nvrview.stream.OnvifClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class OnvifTest {
    @Test fun passwordDigestMatchesKnownVector() {
        // Vector from the ONVIF Application Programmer's Guide (UsernameToken example).
        val nonce = Base64.getDecoder().decode("LKqI6G/AikKCQrN0zqZFlg==")
        val d = OnvifClient.passwordDigest(nonce, "2010-09-16T07:50:45Z", "userpassword")
        assertEquals("tuOSpGlFlIXsozq4HFNeeGeFLEI=", d)
    }

    private fun soap(body: String) = """<?xml version="1.0"?><SOAP-ENV:Envelope xmlns:SOAP-ENV="http://www.w3.org/2003/05/soap-envelope" xmlns:trt="http://www.onvif.org/ver10/media/wsdl" xmlns:tt="http://www.onvif.org/ver10/schema" xmlns:tds="http://www.onvif.org/ver10/device/wsdl"><SOAP-ENV:Body>$body</SOAP-ENV:Body></SOAP-ENV:Envelope>"""

    private fun profile(token: String, src: String, w: Int, h: Int, enc: String) =
        """<trt:Profiles token="$token" fixed="true"><tt:Name>$token</tt:Name><tt:VideoSourceConfiguration token="V$src"><tt:SourceToken>$src</tt:SourceToken></tt:VideoSourceConfiguration><tt:VideoEncoderConfiguration token="E$token"><tt:Encoding>$enc</tt:Encoding><tt:Resolution><tt:Width>$w</tt:Width><tt:Height>$h</tt:Height></tt:Resolution></tt:VideoEncoderConfiguration></trt:Profiles>"""

    @Test fun discoversChannelsFromMockReolinkNvr() {
        val server = MockWebServer()
        val seen = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val b = request.body.readUtf8()
                seen += b
                val port = server.port
                val body = when {
                    "GetSystemDateAndTime" in b -> soap("<tds:GetSystemDateAndTimeResponse><tds:SystemDateAndTime><tt:UTCDateTime><tt:Time><tt:Hour>7</tt:Hour><tt:Minute>50</tt:Minute><tt:Second>45</tt:Second></tt:Time><tt:Date><tt:Year>2026</tt:Year><tt:Month>12</tt:Month><tt:Day>5</tt:Day></tt:Date></tt:UTCDateTime></tds:SystemDateAndTime></tds:GetSystemDateAndTimeResponse>")
                    "GetCapabilities" in b -> soap("<tds:GetCapabilitiesResponse><tds:Capabilities><tt:Media><tt:XAddr>http://10.9.9.9:$port/onvif/Media</tt:XAddr></tt:Media></tds:Capabilities></tds:GetCapabilitiesResponse>")
                    "GetProfiles" in b -> soap("<trt:GetProfilesResponse>" +
                        profile("000", "000", 2560, 1440, "H265") + profile("001", "000", 640, 360, "H264") +
                        profile("100", "001", 3840, 2160, "H265") + profile("101", "001", 896, 512, "H264") + "</trt:GetProfilesResponse>")
                    "GetStreamUri" in b -> {
                        val tok = Regex("ProfileToken>(\\d+)<").find(b)!!.groupValues[1]
                        val ch = tok[0].digitToInt() + 1
                        val kind = if (tok.endsWith("0")) "main" else "sub"
                        soap("<trt:GetStreamUriResponse><trt:MediaUri><tt:Uri>rtsp://10.9.9.9:554/h264Preview_0${ch}_$kind</tt:Uri></trt:MediaUri></trt:GetStreamUriResponse>")
                    }
                    else -> return MockResponse().setResponseCode(400)
                }
                return MockResponse().setBody(body).setHeader("Content-Type", "application/soap+xml")
            }
        }
        server.start()
        val nvr = io.github.codemastervy.nvrview.model.Nvr("n", "NVR", host = server.hostName, onvifPort = server.port, username = "admin")
        val chans = Onvif.discover(nvr, "secret")
        assertEquals(2, chans.size)
        assertEquals(2560, chans[0].main.width)
        assertEquals(640, chans[0].sub!!.width)
        // Host from the response is replaced with the address we used.
        assertEquals("rtsp://${server.hostName}:554/h264Preview_01_main", chans[0].main.uri)
        assertEquals("rtsp://${server.hostName}:554/h264Preview_02_sub", chans[1].sub!!.uri)
        assertTrue(seen.drop(1).all { "PasswordDigest" in it && "<wsse:Username>admin</wsse:Username>" in it })
        assertTrue(seen.none { "secret" in it })
        server.shutdown()
    }
}

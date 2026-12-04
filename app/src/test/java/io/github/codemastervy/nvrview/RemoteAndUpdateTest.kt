package io.github.codemastervy.nvrview

import io.github.codemastervy.nvrview.data.AppJson
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.remote.RemoteMerge
import io.github.codemastervy.nvrview.update.Versions
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteAndUpdateTest {
    @Test fun versionCompare() {
        assertTrue(Versions.compare("v1.2.0", "1.1.9") > 0)
        assertTrue(Versions.compare("v1.10.0", "v1.9.0") > 0)
        assertEquals(0, Versions.compare("v1.2", "1.2.0"))
        assertTrue(Versions.compare("v1.2.0", "v1.2.0-beta.1") > 0)
        assertTrue(Versions.compare("v1.2.0-beta.2", "v1.2.0-beta.1") > 0)
        assertTrue(Versions.isNewer("v0.2.0", "0.1.0"))
        assertFalse(Versions.isNewer("v0.1.0", "0.1.0"))
    }

    private fun local(): AppConfig {
        val nvr = Nvr("nvr-a", "Reolink", host = "192.168.1.50", username = "admin", passwordEnc = "k1:SECRET", channels = 2)
        return NvrOps.syncCameras(AppConfig(nvrs = listOf(nvr)), nvr)
    }

    @Test fun remoteKeepsLocalPasswordsAndOnlyTouchesGivenSections() {
        val l = local()
        val remote = AppJson.parseToJsonElement("""
            { "version": 3,
              "nvrs": [ { "id": "nvr-a", "name": "Shed NVR", "brand": "REOLINK", "host": "192.168.1.50", "username": "admin", "channels": 3, "passwordEnc": "k1:EVIL" } ],
              "settings": { "tourEnabled": true, "tourSeconds": 30 },
              "motd": "Back on Friday" }""").jsonObject
        val m = RemoteMerge.merge(l, remote)
        assertEquals("k1:SECRET", m.nvrs[0].passwordEnc)
        assertEquals("Shed NVR", m.nvrs[0].name)
        assertEquals(3, m.cameras.size)            // channel 3 added, cameras kept
        assertTrue(m.settings.tourEnabled)
        assertEquals(30, m.settings.tourSeconds)
        assertEquals(l.settings.decoderCap, m.settings.decoderCap) // untouched keys keep their value
        assertEquals("Back on Friday", m.settings.motd)
        assertEquals(l.groups, m.groups)
    }

    @Test fun remoteMatchesNvrByHostWhenIdDiffers() {
        val remote = AppJson.parseToJsonElement("""{ "nvrs": [ { "id": "other", "name": "X", "host": "192.168.1.50", "username": "admin", "channels": 2 } ] }""").jsonObject
        val m = RemoteMerge.merge(local(), remote)
        assertEquals("nvr-a", m.nvrs[0].id)
        assertEquals("k1:SECRET", m.nvrs[0].passwordEnc)
        assertEquals(2, m.cameras.size)
    }

    @Test fun exportHasNoSecrets() {
        val l = local().copy(secretsEnc = mapOf("githubToken" to "k1:T"))
        val json = AppJson.encodeToString(AppConfig.serializer(), l.withoutSecrets())
        assertFalse(json.contains("k1:SECRET"))
        assertFalse(json.contains("k1:T"))
    }

    @Test fun exampleConfigParses() {
        val text = java.io.File("../config.example.json").readText()
        val merged = RemoteMerge.merge(local(), AppJson.parseToJsonElement(text).jsonObject)
        assertTrue(merged.nvrs.size >= 1)
        assertTrue(merged.groups.isNotEmpty())
    }
}

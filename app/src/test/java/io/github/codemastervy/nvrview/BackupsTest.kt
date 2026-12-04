package io.github.codemastervy.nvrview

import io.github.codemastervy.nvrview.backup.Backups
import io.github.codemastervy.nvrview.data.ConfigStore
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Group
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class BackupsTest {
    @Test fun pruneRestoreAndUndo() = runBlocking {
        val dir = Files.createTempDirectory("nvrview").toFile()
        val ctx = object : android.content.ContextWrapper(null) { override fun getFilesDir() = dir }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = ConfigStore(ctx, scope)
        val backups = Backups(java.io.File(dir, "backups"), store).apply { limit = 3 }
        store.replace(AppConfig(groups = listOf(Group("g1", "Front"))))
        val first = backups.take("first", "auto")
        repeat(5) { Thread.sleep(2); backups.take("auto $it", "auto") }
        backups.take("mine", "manual")
        assertEquals(3, backups.list.value.count { it.kind != "manual" })
        assertEquals(1, backups.list.value.count { it.kind == "manual" })
        // first auto snapshot was pruned
        assertTrue(backups.list.value.none { it.id == first.id })

        val keep = backups.list.value.first { it.kind == "manual" }
        store.replace(AppConfig(groups = listOf(Group("g2", "Yard"))))
        assertTrue(backups.restore(keep.id))
        assertEquals("Front", store.current.groups.single().name)
        // a "before restore" snapshot holds the Yard setup, so the restore can be undone
        val undo = backups.list.value.first { it.kind == "before-restore" }
        assertEquals("Yard", backups.load(undo.id)!!.config.groups.single().name)
        scope.cancel()
    }
}

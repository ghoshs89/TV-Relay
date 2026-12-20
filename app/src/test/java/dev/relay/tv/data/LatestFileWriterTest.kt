package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executor

/** Watch next rows are saved in order, newest wins, with no shared temporary file. */
class LatestFileWriterTest {
    @Test fun encodingWaitsForWriterAndSkipsSupersededRows() {
        val worker = Manual()
        val writer = LatestFileWriter(worker)
        val file = tmp.newFile()
        var encoded = 0
        writer.submitLazy(file) { encoded++; "old" }
        writer.submitLazy(file) { encoded++; "new" }
        assertEquals(0, encoded)
        worker.runAll()
        assertEquals(1, encoded)
        assertEquals("new", file.readText())
    }

    @get:Rule val tmp = TemporaryFolder()

    /** Runs queued work only when asked: the test decides when the writer's turn comes. */
    private class Manual : Executor {
        val queue = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { queue.addLast(command) }
        fun runAll() { while (queue.isNotEmpty()) queue.removeFirst().run() }
    }

    @Test fun anOlderSaveThatHasntRunYetNeverOverwritesANewerOne() {
        val exec = Manual()
        val writer = LatestFileWriter(exec)
        val file = tmp.root.resolve("watchnext/p1.json")
        writer.submit(file, "old")
        writer.submit(file, "new")
        exec.runAll()
        assertEquals("new", file.readText())
        assertTrue("no temporary file is left behind", file.parentFile!!.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test fun profilesAreWrittenIndependentlyAndNullDeletes() {
        val exec = Manual()
        val writer = LatestFileWriter(exec)
        val a = tmp.root.resolve("a.json")
        val b = tmp.root.resolve("b.json")
        writer.submit(a, "A")
        writer.submit(b, "B")
        exec.runAll()
        assertEquals("A", a.readText())
        assertEquals("B", b.readText())
        writer.submit(a, null)
        exec.runAll()
        assertFalse(a.exists())
        assertEquals("B", b.readText())
    }

    @Test fun aFailedWriteIsReportedNotThrown() {
        val exec = Manual()
        var error: Throwable? = null
        val writer = LatestFileWriter(exec) { error = it }
        // A file where the folder should be: the write cannot happen.
        val blocker = tmp.newFile("blocked")
        writer.submit(blocker.resolve("x.json"), "x")
        exec.runAll()
        assertTrue(error != null)
    }

    @Test fun failedRenamePreservesExistingSyncState() {
        val state = tmp.root.resolve("nested/sync-state.json")
        replaceText(state, "old")
        org.junit.Assert.assertThrows(java.io.IOException::class.java) {
            replaceText(state, "new") { temp, destination ->
                assertEquals("new", temp.readText())
                assertEquals(state, destination)
                assertEquals("old", destination.readText())
                false
            }
        }
        assertEquals("old", state.readText())
        assertFalse(state.resolveSibling("sync-state.json.tmp").exists())
    }

    @Test fun cleanupCannotUnlinkAnOpenPersistenceFile() {
        val files = tmp.newFolder("files")
        val cache = tmp.newFolder("cache")
        for (name in listOf("sync-state.json.tmp", "watchnext/p.json.1.tmp")) {
            val staging = files.resolve(name)
            staging.parentFile!!.mkdirs()
            staging.outputStream().use {
                it.write(65)
                kotlin.concurrent.thread { TempFileCleanup.clean(cache, files) }.join()
                it.write(66)
            }
            val target = files.resolve(name.substringBefore(".json") + ".json")
            assertTrue(staging.renameTo(target))
            assertEquals("AB", target.readText())
        }
    }
}

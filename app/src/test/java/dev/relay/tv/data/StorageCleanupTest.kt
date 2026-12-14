package dev.relay.tv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageCleanupTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun cleanRemovesStagingTmpDeletedDirsAndStaleCachesWhilePreservingUserData() {
        val cacheDir = tmp.newFolder("cache")
        val filesDir = tmp.newFolder("files")
        val now = 10_000_000_000L

        // Staging & temp files that MUST be removed
        val cacheStaging = File(cacheDir, "catalog/staging/part.json").apply { parentFile!!.mkdirs(); writeText("x") }
        val filesStaging = File(filesDir, "catalog/staging/part.json").apply { parentFile!!.mkdirs(); writeText("x") }
        val rootTmp = File(cacheDir, "misc.tmp").apply { writeText("x") }
        val filesTmp = File(filesDir, "other.tmp").apply { writeText("x") }
        val catDel = File(filesDir, "catalog_del_123/a.json").apply { parentFile!!.mkdirs(); writeText("x") }
        val learnedDel = File(filesDir, "learned_del_123/a.json").apply { parentFile!!.mkdirs(); writeText("x") }
        val metaDel = File(filesDir, "meta_del_123/a.json").apply { parentFile!!.mkdirs(); writeText("x") }
        val updatesApk = File(cacheDir, "updates/relay.apk").apply { parentFile!!.mkdirs(); writeText("apk") }
        val staleTs = File(cacheDir, "timeshift/r1/s0.ts").apply { parentFile!!.mkdirs(); writeText("ts") }
        val activeTsDir = File(cacheDir, "timeshift/r2").apply { mkdirs() }
        val activeTsSeg = File(activeTsDir, "s0.ts").apply { writeText("active") }
        val staleSub = File(cacheDir, "subs/old.srt").apply {
            parentFile!!.mkdirs()
            writeText("srt")
            setLastModified(now - 25L * 3_600_000L)
        }
        val tmpSub = File(cacheDir, "subs/new.srt.tmp").apply { writeText("tmp") }
        val freshSub = File(cacheDir, "subs/fresh.srt").apply {
            writeText("fresh")
            setLastModified(now - 60_000L)
        }

        // Protected user data that MUST be preserved
        val downloadsJson = File(filesDir, "downloads.json").apply { writeText("[]") }
        val downloadPart = File(filesDir, "movie.mp4.part").apply { writeText("part") }
        val catalogGz = File(filesDir, "catalog/channels.json.gz").apply { parentFile!!.mkdirs(); writeText("gz") }
        val librarySnap = File(filesDir, "library.snap").apply { writeText("snap") }
        val xmltvJson = File(filesDir, "xmltv.json").apply { writeText("{}") }
        val ratingsJson = File(filesDir, "ratings.json").apply { writeText("{}") }
        val learnedJson = File(filesDir, "learned_en.json").apply { writeText("{}") }
        val syncState = File(filesDir, "sync-state.json").apply { writeText("{}") }
        val syncBackup = File(filesDir, "sync-backups/b1.json").apply { parentFile!!.mkdirs(); writeText("{}") }

        val freed = TempFileCleanup.clean(
            cacheDir = cacheDir,
            filesDir = filesDir,
            catalogLoading = false,
            updaterBusy = false,
            activeTimeshiftDir = activeTsDir,
            nowMs = now,
        )
        assertTrue(freed > 0L)

        // Removed
        assertFalse(cacheStaging.exists())
        assertFalse(filesStaging.exists())
        assertFalse(rootTmp.exists())
        assertFalse(filesTmp.exists())
        assertFalse(catDel.parentFile!!.exists())
        assertFalse(learnedDel.parentFile!!.exists())
        assertFalse(metaDel.parentFile!!.exists())
        assertFalse(updatesApk.exists())
        assertFalse(staleTs.exists())
        assertFalse(staleSub.exists())
        assertFalse(tmpSub.exists())

        // Preserved
        assertTrue(activeTsSeg.exists())
        assertTrue(freshSub.exists())
        assertTrue(downloadsJson.exists())
        assertTrue(downloadPart.exists())
        assertTrue(catalogGz.exists())
        assertTrue(librarySnap.exists())
        assertTrue(xmltvJson.exists())
        assertTrue(ratingsJson.exists())
        assertTrue(learnedJson.exists())
        assertTrue(syncState.exists())
        assertTrue(syncBackup.exists())
    }

    @Test
    fun cleanRespectsCatalogLoadingAndUpdaterBusyGuards() {
        val cacheDir = tmp.newFolder("cache2")
        val filesDir = tmp.newFolder("files2")

        val updatesApk = File(cacheDir, "updates/relay.apk").apply { parentFile!!.mkdirs(); writeText("apk") }
        val filesStaging = File(filesDir, "catalog/staging/part.json").apply { parentFile!!.mkdirs(); writeText("x") }
        val catDel = File(filesDir, "catalog_del_9/a.json").apply { parentFile!!.mkdirs(); writeText("x") }
        val catTmp = File(filesDir, "catalog/work.tmp").apply { writeText("x") }

        TempFileCleanup.clean(
            cacheDir = cacheDir,
            filesDir = filesDir,
            catalogLoading = true,
            updaterBusy = true,
        )

        assertTrue("updaterBusy must protect updates/", updatesApk.exists())
        assertTrue("catalogLoading must protect catalog/staging", filesStaging.exists())
        assertTrue("catalogLoading must protect catalog_del_*", catDel.exists())
        assertTrue("catalogLoading must protect catalog/*.tmp", catTmp.exists())
    }
}

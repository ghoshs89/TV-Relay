package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Rule

class DownloadPlacesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val own = DownloadPlace("/storage/emulated/0/Android/data/dev.relay.tv/files", "This device", 5_000_000_000, removable = false)
    private val usb = DownloadPlace("/storage/ABCD-1234/Android/data/dev.relay.tv/files", "USB drive", 64_000_000_000, removable = true)
    private val nas = DownloadPlace("content://com.android.externalstorage.documents/tree/nas%3A", "NAS", -1L)

    @Test fun aTvOffersOnlyDrivesAndChosenFolders() {
        assertEquals(listOf(usb, nas), DownloadPlaces.allowed(true, listOf(own, usb, nas)))
        assertTrue("A TV with nothing plugged in has nowhere", DownloadPlaces.allowed(true, listOf(own)).isEmpty())
    }

    @Test fun aPhoneKeepsItsOwnStorage() {
        assertEquals(listOf(own, usb), DownloadPlaces.allowed(false, listOf(own, usb)))
    }

    @Test fun theChosenPlaceWinsOtherwiseTheFirstDrive() {
        assertEquals(nas, DownloadPlaces.pick(listOf(usb, nas), nas.path))
        assertEquals(usb, DownloadPlaces.pick(listOf(usb, nas), ""))
        assertNull(DownloadPlaces.pick(listOf(usb), "/storage/GONE/files"))
        assertNull(DownloadPlaces.pick(emptyList(), ""))
    }

    @Test fun aFolderPickIsRecognisedByItsAddress() {
        assertTrue(nas.isFolderPick)
        assertFalse(usb.isFolderPick)
    }

    @Test fun theOwnStorageSettingIsNotUsedOnATvWhenADriveIsThere() {
        // An old setting that named the TV's own storage must not send a new download there.
        val allowed = DownloadPlaces.allowed(true, listOf(own, usb))
        assertNull(DownloadPlaces.pick(allowed, own.path))
    }

    @Test fun usbSubfoldersCannotEscapeOrFollowSymlinks() {
        val drive = usb.copy(path = tmp.newFolder("drive").absolutePath)
        val roots = listOf(drive)
        val root = DownloadDestination.resolve(roots, "") as DownloadDestination.Local
        val shows = requireNotNull(root.child("Shows", create = true))
        assertEquals(root, shows.parent())
        assertNull(root.parent())
        assertEquals(shows, DownloadDestination.resolve(roots, shows.path))
        assertNull(root.child("../escape", create = true))
        assertNull(DownloadDestination.resolve(roots, shows.path + "/.."))
        java.nio.file.Files.createSymbolicLink(root.directory.resolve("link").toPath(), tmp.root.toPath())
        assertNull(root.child("link"))
        assertEquals(listOf(shows), root.children())
        assertNull(DownloadDestination.resolve(emptyList(), shows.path))
    }

    @Test fun aPartFileInAFolderGrowsByAppending() {
        val part = LocalPart(tmp.root.resolve("a/b/film.mkv.part"))
        assertEquals(0L, part.length())
        part.append().use { it.write(ByteArray(10)) }
        part.append().use { it.write(ByteArray(5)) }
        assertEquals(15L, part.length())
        part.delete()
        assertEquals(0L, part.length())
    }
}

class NotificationThrottleTest {
    @Test fun rebuildsOnlyWhenThePercentChangesAndASecondHasPassed() {
        val t = NotificationThrottle(1_000)
        assertTrue(t.shouldShow(0, null, 0))
        assertFalse("same percent", t.shouldShow(0, null, 400))
        assertFalse("changed but too soon", t.shouldShow(1, null, 800))
        assertTrue("changed and a second has passed", t.shouldShow(1, null, 1_100))
        assertFalse(t.shouldShow(1, null, 5_000))
    }

    @Test fun newWordsAreShownAtOnce() {
        val t = NotificationThrottle(1_000)
        assertTrue(t.shouldShow(30, null, 0))
        assertTrue("Waiting replaces the percentage straight away", t.shouldShow(30, "Waiting", 10))
        assertFalse(t.shouldShow(30, "Waiting", 20))
    }
}

class ExitReasonsTest {
    private fun exit(at: Long, reason: Int, desc: String? = null) = ExitReasons.Exit(at, reason, desc, 400, 300_000, 450_000)

    @Test fun onlyNewerExitsAreWrittenOldestFirst() {
        val all = listOf(exit(300, 8), exit(100, 3), exit(200, 10))
        assertEquals(listOf(200L, 300L), ExitReasons.fresh(all, 100).map { it.timeMs })
        assertTrue(ExitReasons.fresh(all, 300).isEmpty())
    }

    @Test fun wordsSayWhyAndHowMuchMemory() {
        val line = ExitReasons.describe(exit(1_700_000_000_000, 8, "swap low"))
        assertTrue(line, line.contains("low memory"))
        assertTrue(line, line.contains("292 MB used"))
        assertTrue(line, line.contains("Android says: swap low"))
    }

    @Test fun troubleIsSeparatedFromOrdinaryEndings() {
        assertTrue(ExitReasons.isTrouble(8))
        assertTrue(ExitReasons.isTrouble(4))
        assertFalse("the viewer closing it", ExitReasons.isTrouble(10))
        assertFalse("an update", ExitReasons.isTrouble(16))
    }
}

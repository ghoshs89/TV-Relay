package dev.relay.tv.sync

import android.content.SharedPreferences
import dev.relay.tv.data.SyncSeal
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.lang.reflect.Proxy

class SyncSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val file get() = tmp.root.resolve("sync-state.json")
    private val previous = SyncSettings.Config(Repo("user", "old"), "old-token", SyncSeal.newKey())
    private val next = SyncSettings.Config(Repo("user", "new"), "new-token", SyncSeal.newKey())
    private val oldState = SyncState(version = "old")
    private val newState = SyncState(version = "new", synced = true)
    private var store = "old"
    private var onCommit: () -> Boolean = { true }

    // Android exposes the edits in memory even when the disk commit returns false.
    private val values = mutableMapOf<String, Any>()
    private val prefs = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(SharedPreferences::class.java, SharedPreferences.Editor::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getString", "getBoolean" -> values[args[0]] ?: args[1]
            "edit" -> proxy
            "putString", "putBoolean" -> proxy.also { values[args[0] as String] = args[1] }
            "apply" -> null
            "remove" -> proxy.also { values.remove(args[0]) }
            "commit" -> onCommit()
            else -> error(method.name)
        }
    } as SharedPreferences
    private val settings by lazy { SyncSettings(prefs, file) }

    private fun seed() {
        settings.config = previous
        settings.stateStore.save(oldState)
    }

    private fun assertOriginal() {
        assertEquals("old", store)
        val current = settings.config!!
        assertEquals(previous.repo, current.repo)
        assertEquals(previous.token, current.token)
        assertArrayEquals(previous.key, current.key)
        assertEquals(oldState, settings.stateStore.load())
    }

    private fun applyStore(): () -> Unit {
        store = "new"
        return { store = "old" }
    }

    @Test fun activationIsLastAndFailureRestoresBothFilesAndStore() {
        seed()
        val original = file.readBytes()
        onCommit = {
            onCommit = { true }
            assertEquals("new", store)
            assertEquals(newState, settings.stateStore.load())
            false
        }
        assertThrows(IOException::class.java) {
            settings.installJoin(next, newState) {
                assertOriginal()
                applyStore()
            }
        }
        assertOriginal()
        assertArrayEquals(original, file.readBytes())
    }

    @Test fun failedFirstActivationLeavesNoStateOrConfig() {
        settings.pendingChanges = true
        onCommit = {
            onCommit = { true }
            false
        }
        assertThrows(IOException::class.java) { settings.installJoin(next, newState, ::applyStore) }
        assertFalse(file.exists())
        assertFalse(settings.enabled)
        assertEquals(true, settings.pendingChanges)
        assertEquals("old", store)
    }

    @Test fun failedStateWriteUndoesStoreWithoutActivating() {
        seed()
        tmp.newFolder("sync-state.json.tmp")
        onCommit = { error("activation attempted") }
        assertThrows(IOException::class.java) { settings.installJoin(next, newState, ::applyStore) }
        assertOriginal()
    }

    @Test fun rejectedStoreWriteLeavesStateAndConfigUntouched() {
        seed()
        onCommit = { error("activation attempted") }
        assertThrows(IOException::class.java) {
            settings.installJoin(next, newState) { throw IOException("Local data changed during join") }
        }
        assertOriginal()
    }

    @Test fun successfulActivationKeepsTheJoinedStoreAndState() {
        seed()
        settings.installJoin(next, newState, ::applyStore)
        assertEquals(next.repo, settings.config!!.repo)
        assertEquals(newState, settings.stateStore.load())
        assertEquals("new", store)
    }
}

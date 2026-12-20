package dev.relay.tv.data.smb

import dev.relay.tv.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.spec.SecretKeySpec

class SmbCredentialStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val target = SmbTarget("files.lan", "PrivateShare", "local-user", "Secret123", "Network", "TV/Media", true)
    private fun store(seed: Int) = SmbCredentialStore(temp.newFolder()) {
        SecretKeySpec(ByteArray(32) { seed.toByte() }, "AES")
    }

    @Test fun encryptedRecordsAreBoundToTheirOpaqueIds() {
        val store = store(1)
        val ids = store.restore(listOf(target, target))
        assertEquals(2, ids.distinct().size)
        assertNull(store.validated(ids.first()))
        val files = temp.root.walk().filter { it.isFile }.toList()
        assertEquals(2, files.size)
        for (file in files) {
            assertTrue(file.nameWithoutExtension in ids)
            for (secret in listOf(target.host, target.share, target.username, target.password, target.domain, target.subfolder))
                assertFalse(file.readText().contains(secret))
        }
        assertNotEquals(files.first().readText(), files.last().readText())
        files.last().writeBytes(files.first().readBytes())
        assertThrows(SmbFailure::class.java) { store.export() }
    }

    @Test fun onlyExplicitProtectedExportTransfersTargetsAndImportRequiresValidation() {
        val sender = store(1)
        val id = sender.restore(listOf(target)).single()
        val settings = Settings(downloadDir = "smb:$id")
        assertTrue(SettingsSplit.changed(Settings(), settings).isEmpty())
        val plain = Backups.encode(BackupFile(profiles = listOf(Profile("p", "Adult")), settings = settings))
        assertFalse(plain.contains(id))
        val password = "test password".toCharArray()
        val protected = BackupProtection.encrypt(plain, SourceCredentials(), password, sender.export())
        assertFalse(protected.contains(target.host))
        val backup = BackupProtection.decrypt(protected, password)
        assertTrue(backup.credentials.isEmpty())
        val receiver = store(2)
        val newId = receiver.restore(backup.smb).single()
        assertNotEquals(id, newId)
        assertNull(receiver.validated(newId))
        val copy = receiver.export().single()
        assertEquals(target.password, copy.password)
        assertEquals(target.subfolder, copy.subfolder)
        assertTrue(copy.requireEncryption)
    }

    @Test fun logsRemoveWholeSensitiveLinesIncludingSpaces() {
        val details = listOf("smb://local-user:Secret123@files.lan/PrivateShare/TV Media",
            "\\\\files.lan\\PrivateShare\\TV Media", "SMB host=files.lan user=local-user password=Secret123",
            "com.hierynomus.smbj.SMBException: files.lan")
        details.forEach { assertEquals("safe\n[private SMB details]", AppLog.redact("safe\n$it")) }
        assertFalse(target.toString().contains(target.host))
    }
}

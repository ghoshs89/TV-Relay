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
        assertEquals(1, store.export().size)
        assertEquals(1, store.listSummaries().count { it.damaged })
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

    @Test fun validationDeletionAndOfflineResumeAreIndependent() {
        val store = SmbCredentialStore(temp.newFolder(), {}) { SecretKeySpec(ByteArray(32), "AES") }
        val id = store.restore(listOf(target)).single()
        assertFalse(store.listSummaries().single().validated)
        store.save(target, id)
        assertTrue(store.listSummaries().single().validated)
        store.delete(id)
        assertTrue(store.listSummaries().isEmpty())
        assertTrue(DownloadPlaces.waiting(DownloadPlaces.SMB_OFFLINE))
        assertFalse(DownloadPlaces.waiting("Permission denied"))
    }

    @Test fun retainsSafeDiagnosticsWithoutThirdPartyExceptions() {
        val message = "target=123 dialect=SMB_3_1_1 signing=true encrypted=false retry=2 result=OFFLINE"
        assertEquals(message, AppLog.redact(message))
        assertNull(AppLog.safeThrowable("SMB", Exception(target.host)))
        assertNull(AppLog.safeThrowable("Player", Exception(com.hierynomus.mssmb2.SMBApiException(1, null, target.host, null))))
    }

    @Test fun backupImportPreservesExistingValidatedDestinationAndNeverAutoSelects() {
        val local = SmbCredentialStore(temp.newFolder(), {}) { SecretKeySpec(ByteArray(32), "AES") }
        val original = local.save(target)
        val text = Backups.encode(BackupFile(profiles = listOf(Profile("p", "Adult")), settings = Settings(downloadDir = "smb:$original")))
        assertTrue(Backups.decode(text).settings.downloadDir.isEmpty())
        val pass = "password-123".toCharArray()
        val encrypted = BackupProtection.encrypt(text, SourceCredentials(), pass, listOf(target.copy(label = "Other")))
        assertThrows(BackupException::class.java) { BackupProtection.decrypt(encrypted, "wrong".toCharArray()) }
        val incoming = local.restore(BackupProtection.decrypt(encrypted, pass).smb).single()
        assertNull(local.validated(incoming))
        assertEquals(target, local.validated(original))
        assertEquals("Other", local.load(incoming).label)
        val old = Jsons.json.decodeFromString(ProtectedBackup.serializer(), """{"backup":"old","credentials":{}}""")
        assertTrue(old.smb.isEmpty())
    }

    @Test fun errorDetailsNeverPassThroughNestedSmbFailures() {
        val cause = com.hierynomus.mssmb2.SMBApiException(0xc0000022L, null, target.password, null)
        val wrapped = java.io.IOException(target.host, cause)
        assertNull(AppLog.safeThrowable("Downloads", wrapped))
        val failure = assertThrows(SmbFailure::class.java) { smbOperation { throw wrapped } }
        assertEquals(SmbError.DENIED, failure.category)
        assertNull(failure.cause)
        assertFalse(failure.stackTraceToString().contains(target.password))
    }

    @Test fun logsRemoveWholeSensitiveLinesIncludingSpaces() {
        val details = listOf("smb://local-user:Secret123@files.lan/PrivateShare/TV Media",
            "\\\\files.lan\\PrivateShare\\TV Media", "SMB host=files.lan user=local-user password=Secret123",
            "com.hierynomus.smbj.SMBException: files.lan")
        details.forEach { assertEquals("safe\n[private SMB details]", AppLog.redact("safe\n$it")) }
        assertFalse(target.toString().contains(target.host))
    }
}

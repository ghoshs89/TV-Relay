package dev.relay.tv.data

import org.junit.Assert.*
import org.junit.Test

class BackupProtectionTest {
    private val password = "test password".toCharArray()
    private val standard = Backups.encode(BackupFile(
        profiles = listOf(Profile("p", "Viewer", pin = "1234")),
        settings = Settings(tmdbKey = "sample-tmdb-token", torboxKey = "sample-torbox-token"),
    ))

    @Test fun ordinaryBackupOmitsCredentialsAndPins() {
        assertFalse(standard.contains("sample-tmdb-token"))
        assertFalse(standard.contains("sample-torbox-token"))
        assertEquals(null, Backups.decode(standard).profiles.single().pin)
    }

    @Test fun encryptedBackupRestoresOnlyFieldsSelectedByTheUser() {
        val local = Settings(tmdbKey = "local-tmdb", torboxKey = "local-torbox")
        val protected = BackupProtection.encrypt(standard, SourceCredentials(tmdb = "new-tmdb"), password)
        assertFalse(protected.contains("new-tmdb"))
        val restored = BackupProtection.decrypt(protected, password)
        assertEquals(standard, restored.backup)
        val applied = restored.credentials.applyTo(local, replaceAddons = true)
        assertEquals("new-tmdb", applied.tmdbKey)
        assertEquals("local-torbox", applied.torboxKey)
        assertEquals(local, SourceCredentials().applyTo(local, replaceAddons = true))
    }

    @Test fun wrongPasswordAndTamperingAreRejected() {
        val original = BackupProtection.encrypt(standard, SourceCredentials(ratings = "example"), password)
        assertThrows(BackupException::class.java) {
            BackupProtection.decrypt(original, "wrong password".toCharArray())
        }
        val index = original.indexOf('\n') + 30
        val tampered = original.replaceRange(index, index + 1, if (original[index] == 'A') "B" else "A")
        assertThrows(BackupException::class.java) { BackupProtection.decrypt(tampered, password) }
    }

    @Test fun encryptedBackupOptionallyRestoresXmltvUrl() {
        val local = Settings(xmltvUrl = "https://local.example/epg.xml")
        val protected = BackupProtection.encrypt(
            standard,
            SourceCredentials(xmltvUrl = "https://backup.example/epg.xml?token=abc"),
            password,
        )
        assertFalse(protected.contains("backup.example"))
        val restored = BackupProtection.decrypt(protected, password)
        val applied = restored.credentials.applyTo(local, replaceAddons = false)
        assertEquals("https://backup.example/epg.xml?token=abc", applied.xmltvUrl)
        assertEquals(local.xmltvUrl, SourceCredentials().applyTo(local, replaceAddons = false).xmltvUrl)
    }
}

package dev.relay.tv.data.smb

import dev.relay.tv.ui.SmbDraft
import org.junit.Assert.*
import org.junit.Test

class SmbStorageUiTest {
    private val form = SmbDraft("Living room", "nas", "TV", "user", " pass ")

    @Test fun formRequiresCompleteAuthenticatedTargetAndPreservesPassword() {
        assertNull(SmbDraft().target())
        assertNull(form.copy(username = "guest").target())
        assertNull(form.copy(host = "smb://nas").target())
        assertNull(form.copy(share = "a/b").target())
        val t = form.copy(encryption = true).target()!!
        assertTrue(t.requireEncryption)
        assertEquals(" pass ", t.password)
        assertEquals(t, SmbDraft(t).target())
        assertFalse(form.toString().contains("pass"))
    }

    @Test fun navigationStaysInsideShare() {
        assertEquals(form, form.parent())
        val child = form.child("Movies")!!.child("Family")!!
        assertEquals("Movies/Family", child.folder)
        assertEquals(form, child.parent().parent())
        for (bad in listOf(".", "..", "", "/absolute", "a\\b", "a/b", "file:stream", "trailing."))
            assertNull(child.child(bad))
    }
}

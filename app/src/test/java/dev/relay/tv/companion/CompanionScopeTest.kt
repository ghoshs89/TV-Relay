package dev.relay.tv.companion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionScopeTest {
    @Test
    fun noScopeAcceptsCredentials() {
        val retired = listOf("login", "keys", "sources", "sync", "join", "sources-stremio", "torbox-key")
        CompanionScope.entries.forEach { scope ->
            retired.forEach { route -> assertFalse("$scope allows $route", scope.allows("POST", route)) }
        }
    }

    @Test
    fun onlyTheFullPageServesRestoreAndRemove() {
        assertTrue(CompanionScope.FULL.allows("POST", "restore"))
        assertTrue(CompanionScope.FULL.allows("POST", "sources-remove"))
        assertFalse(CompanionScope.JOIN.allows("POST", "restore"))
        assertTrue(CompanionScope.JOIN.pairs)
        assertFalse(CompanionScope.FULL.pairs)
    }

    @Test
    fun addOnFormOnlyOffersRemoval() {
        val page = CompanionServer.buildSourcesSectionHtml("test", listOf("addon.example"))
        assertTrue("/test/sources-remove" in page)
        assertFalse("password" in page)
        assertFalse("textarea" in page)
    }
}

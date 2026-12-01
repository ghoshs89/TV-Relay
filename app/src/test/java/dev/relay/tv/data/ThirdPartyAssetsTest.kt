package dev.relay.tv.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every logo and badge picture shipped in assets/ must be credited in docs/THIRD-PARTY-ASSETS.md. */
class ThirdPartyAssetsTest {
    private fun root(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "docs/THIRD-PARTY-ASSETS.md").exists()) d = d.parentFile
        return d ?: error("docs/THIRD-PARTY-ASSETS.md not found")
    }

    @Test
    fun everyLogoIsListed() {
        val r = root()
        val doc = File(r, "docs/THIRD-PARTY-ASSETS.md").readText()
        val files = File(r, "app/src/main/assets/logos").listFiles { f -> f.extension == "svg" }.orEmpty()
        assertTrue("no logos found", files.isNotEmpty())
        val missing = files.map { it.name }.filter { "`$it`" !in doc }
        assertTrue("Not credited in THIRD-PARTY-ASSETS.md: $missing", missing.isEmpty())
    }

    @Test
    fun everyBadgeIsListed() {
        val r = root()
        val doc = File(r, "docs/THIRD-PARTY-ASSETS.md").readText()
        val files = File(r, "app/src/main/assets/badges").listFiles { f -> f.extension == "svg" }.orEmpty()
        assertTrue("no badges found", files.isNotEmpty())
        val missing = files.map { it.nameWithoutExtension }.filter { n -> Regex("(^|[\\s`])" + Regex.escape(n) + "([\\s`]|$)").find(doc) == null }
        assertTrue("Not credited in THIRD-PARTY-ASSETS.md: $missing", missing.isEmpty())
    }
}

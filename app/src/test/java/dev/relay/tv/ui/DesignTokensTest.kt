package dev.relay.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * U-11: text sizes and colours come from [Type], [Palette] and [BrandColors], so a theme change reaches
 * every screen and sizes stay on one scale. Screens under `ui/` and `player/` may not carry their own.
 */
class DesignTokensTest {
    private fun sources(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "app/src/main/java/dev/relay/tv/ui").isDirectory) d = d.parentFile
        return File(d ?: error("app/src/main/java/dev/relay/tv/ui not found"), "app/src/main/java/dev/relay/tv")
    }

    /** The files that define the tokens, the only places their values may be written out. */
    private val allowed = setOf("ui/Type.kt", "ui/Palette.kt", "ui/BrandColors.kt")

    private val rules = listOf(
        "text size written as a number (use Type)" to Regex("""fontSize\s*=\s*[^,\n]*?\b\d+(\.\d+)?\.sp\b"""),
        "colour written as hex (use Palette or BrandColors)" to Regex("""Color\(0x"""),
        "colour written as an Android int (use Palette.….toArgb())" to Regex("""\b0x[0-9A-Fa-f]{8}\.toInt\(\)"""),
    )

    private fun offences(): List<String> {
        val root = sources()
        val files = listOf("ui", "player").flatMap { dir ->
            File(root, dir).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        }
        assertTrue("no sources found under $root", files.size > 20)
        return files.flatMap { f ->
            val rel = f.relativeTo(root).invariantSeparatorsPath
            if (rel in allowed) return@flatMap emptyList()
            f.readLines().mapIndexedNotNull { i, line ->
                val code = line.trim()
                if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) return@mapIndexedNotNull null
                rules.firstOrNull { (_, re) -> re.containsMatchIn(line) }?.let { (what, _) -> "$rel:${i + 1}: $what: $code" }
            }
        }
    }

    @Test
    fun screensUseTheSharedTextSizesAndColours() {
        val found = offences()
        assertEquals("Literal sizes or colours outside $allowed:\n" + found.joinToString("\n"), 0, found.size)
    }

    @Test
    fun theRuleCatchesEachFormItIsFor() {
        val samples = listOf(
            "Text(a, fontSize = 18.sp)",
            "Text(a, fontSize = if (tv) Type.body else 17.sp)",
            ".background(Color(0xCC000000))",
            "setBackgroundColor(0xDD0B1220.toInt())",
        )
        samples.forEach { s -> assertTrue(s, rules.any { (_, re) -> re.containsMatchIn(s) }) }
        val fine = listOf("Text(a, fontSize = Type.body, lineHeight = 20.sp)", "x and 0xFFFFFFFFL", "Color.Black")
        fine.forEach { s -> assertTrue(s, rules.none { (_, re) -> re.containsMatchIn(s) }) }
    }

    @Test
    fun theTextScaleClimbsAndNothingIsSmallerThanLabel() {
        val scale = listOf(
            Type.label, Type.caption, Type.small, Type.body, Type.bodyLarge, Type.subtitle,
            Type.title, Type.heading, Type.headline, Type.hero, Type.display, Type.wordmark,
        ).map { it.value }
        assertEquals(12f, scale.first())
        assertEquals(scale.sorted().distinct(), scale)
        assertEquals(40f, Type.display.value)
        assertEquals(28f, Type.hero.value)
    }

    @Test
    fun panelsOverVideoFollowTheTheme() {
        val before = Palette.neutral
        try {
            Palette.neutral = false
            val navy = Triple(Palette.overlay, Palette.overlayStrong, Palette.overlayButton)
            Palette.neutral = true
            val neutral = Triple(Palette.overlay, Palette.overlayStrong, Palette.overlayButton)
            assertNotEquals(navy.first, neutral.first)
            assertNotEquals(navy.second, neutral.second)
            assertNotEquals(navy.third, neutral.third)
            assertEquals(Palette.bg.copy(alpha = Palette.overlay.alpha), Palette.overlay)
        } finally {
            Palette.neutral = before
        }
    }
}

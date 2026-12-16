package dev.relay.tv.ui

import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.relay.tv.MainActivity
import dev.relay.tv.RelayApp
import dev.relay.tv.data.Catalog
import dev.relay.tv.data.Channel
import dev.relay.tv.data.EpgEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ResponsiveLayoutTest {
    @get:Rule val compose = createEmptyComposeRule()

    private data class ViewportCase(val widthDp: Float, val tv: Boolean, val fontScale: Float)

    private val matrix: List<ViewportCase> = buildList {
        val widths = listOf(320f to false, 360f to false, 411f to false, 960f to true)
        val scales = listOf(1.0f, 1.3f, 1.5f, 2.0f)
        for ((w, tv) in widths) {
            for (s in scales) add(ViewportCase(w, tv, s))
        }
    }

    /** Posters carry no text under them; a poster with no picture shows its name on the card itself. */
    @Test fun postersHaveNoTextUnderThemAndNameTheMissingPicture() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    dev.relay.tv.ui.RelayTheme {
                        Box(Modifier.wrapContentSize().testTag("poster_host")) {
                            dev.relay.tv.ui.PosterCard(
                                "EN - Quiet Harbour (2019)", image = null, onClick = {}, key = "test:poster",
                                width = 150.dp, subtitle = "2019",
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()
            val host = compose.onNodeWithTag("poster_host").fetchSemanticsNode().boundsInRoot
            // The card is the whole poster: 2:3, nothing below it.
            assertEquals("poster height must be just the picture", 150f * 1.5f, host.height / compose.density.density, 2f)
            val name = compose.onNodeWithText("Quiet Harbour", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("the name must sit on the card ($name inside $host)", name.top >= host.top - 1f && name.bottom <= host.bottom + 1f)
            compose.onNodeWithContentDescription("Quiet Harbour, 2019").assertExists()
        }
    }

    @Test fun continueCardContentFitsAndNeverOverflowsAcrossViewportsAndFontScales() {
        var activeCase by mutableStateOf<ViewportCase?>(null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val c = activeCase ?: return@setContent
                    val baseDensity = LocalDensity.current
                    val baseConfig = LocalConfiguration.current
                    val customDensity = Density(density = baseDensity.density, fontScale = c.fontScale)
                    val customConfig = Configuration(baseConfig).apply {
                        screenWidthDp = c.widthDp.toInt()
                        screenHeightDp = if (c.tv) 540 else 800
                        fontScale = c.fontScale
                    }
                    RelayTheme {
                        key(c) {
                            CompositionLocalProvider(
                                LocalDensity provides customDensity,
                                LocalConfiguration provides customConfig,
                                LocalFocusMemory provides FocusMemory(),
                            ) {
                                Box(Modifier.wrapContentSize(unbounded = true, align = Alignment.TopStart)) {
                                    Box(Modifier.width(c.widthDp.dp).height(if (c.tv) 540.dp else 800.dp)) {
                                        ContinueCardContent(
                                            title = "A Very Long Movie Title That Tests Overflow Behavior",
                                            episode = "S1 E4 · The Longest Episode Title",
                                            badge = "45m left",
                                            image = null,
                                            inProgress = true,
                                            progressFraction = 0.45f,
                                            tv = c.tv,
                                            focusKey = "cw:test",
                                            availableWidthDp = c.widthDp,
                                            play = {},
                                            options = {},
                                            onFocused = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            for (c in matrix) {
                var viewportWidthPx = 0f
                scenario.onActivity { activity ->
                    viewportWidthPx = c.widthDp * activity.resources.displayMetrics.density
                    activeCase = c
                }
                compose.waitForIdle()

                val label = "${c.widthDp}dp tv=${c.tv} scale=${c.fontScale}"
                val artNode = compose.onNodeWithTag("continue_card_art", useUnmergedTree = true).fetchSemanticsNode()
                val artBounds = artNode.boundsInRoot
                val ratio = artBounds.width / artBounds.height
                assertEquals("$label: continue_card_art must be 16:9", 16f / 9f, ratio, 0.05f)
                assertTrue(
                    "$label: continue_card_art must fit within viewport (${artBounds.left}..${artBounds.right} <= $viewportWidthPx)",
                    artBounds.left >= -1f && artBounds.right <= viewportWidthPx + 1f,
                )

                if (!c.tv) {
                    val badgeBounds = compose.onNodeWithTag("continue_card_badge", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    val optionsBounds = compose.onNodeWithTag("continue_card_options", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    assertFalse("$label: badge must not overlap options", badgeBounds.overlaps(optionsBounds))
                }

                val textNode = compose.onNodeWithTag("continue_card_text", useUnmergedTree = true).fetchSemanticsNode()
                // The title sits on the picture, over its dark fade: inside it, and clear of the time-left badge.
                assertTrue(
                    "$label: continue_card_text (${textNode.boundsInRoot}) must sit inside continue_card_art ($artBounds)",
                    textNode.boundsInRoot.top >= artBounds.top - 1f && textNode.boundsInRoot.bottom <= artBounds.bottom + 1f,
                )
                val badgeArea = compose.onNodeWithTag("continue_card_badge", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                assertFalse("$label: continue_card_text must not overlap the badge", textNode.boundsInRoot.overlaps(badgeArea))

                assertNoTextHeightOverflow(textNode, "$label continue_card_text")
                val badgeNode = compose.onNodeWithTag("continue_card_badge", useUnmergedTree = true).fetchSemanticsNode()
                assertNoTextHeightOverflow(badgeNode, "$label continue_card_badge")
            }
        }
    }

    @Test fun channelRowContentMatchesHeightAndPreservesTouchTargetsAcrossViewportsAndFontScales() {
        var activeCase by mutableStateOf<ViewportCase?>(null)
        val now = System.currentTimeMillis() / 1000L
        val ch = Channel(
            id = 42, num = 104, name = "US| Extended Channel Name HD",
            logo = null, categoryId = "1", epgId = "ch42", archiveDays = 3,
        )
        val nowNext = EpgEntry("Current Programme With Long Title", "", now - 900, now + 900, false, now - 900, now + 900) to
            EpgEntry("Next Programme", "", now + 900, now + 2700, false, now + 900, now + 2700)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val c = activeCase ?: return@setContent
                    val baseDensity = LocalDensity.current
                    val baseConfig = LocalConfiguration.current
                    val customDensity = Density(density = baseDensity.density, fontScale = c.fontScale)
                    val customConfig = Configuration(baseConfig).apply {
                        screenWidthDp = c.widthDp.toInt()
                        screenHeightDp = if (c.tv) 540 else 800
                        fontScale = c.fontScale
                    }
                    RelayTheme {
                        key(c) {
                            CompositionLocalProvider(
                                LocalDensity provides customDensity,
                                LocalConfiguration provides customConfig,
                                LocalFocusMemory provides FocusMemory(),
                            ) {
                                Box(Modifier.wrapContentSize(unbounded = true, align = Alignment.TopStart)) {
                                    Box(Modifier.width(c.widthDp.dp).height(if (c.tv) 540.dp else 800.dp)) {
                                        ChannelRowContent(
                                            ch = ch,
                                            name = "Extended Channel Name HD",
                                            showNumber = true,
                                            tv = c.tv,
                                            fav = false,
                                            nowNext = nowNext,
                                            onInfo = if (!c.tv) ({}) else null,
                                            onToggleFav = {},
                                            onClick = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            for (c in matrix) {
                var minTouchPx = 0f
                scenario.onActivity { activity ->
                    minTouchPx = 48f * activity.resources.displayMetrics.density
                    activeCase = c
                }
                compose.waitForIdle()
                val found = runCatching {
                    compose.waitUntil(timeoutMillis = 5_000) {
                        val nodes = compose.onAllNodesWithTag("channel_row_title", useUnmergedTree = true).fetchSemanticsNodes()
                        nodes.isNotEmpty() && nodes.first().boundsInRoot.height > 0f
                    }
                }
                if (found.isFailure) {
                    val titleNodes = compose.onAllNodesWithTag("channel_row_title", useUnmergedTree = true).fetchSemanticsNodes()
                    val mainNodes = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("channel row") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith("ch:") == true }, useUnmergedTree = true).fetchSemanticsNodes()
                    throw AssertionError(
                        "Timed out waiting for channel_row_title for case=$c: " +
                            "titleNodes=${titleNodes.map { it.boundsInRoot }}, " +
                            "mainNodes=${mainNodes.map { it.boundsInRoot }}",
                        found.exceptionOrNull(),
                    )
                }

                val label = "${c.widthDp}dp tv=${c.tv} scale=${c.fontScale}"
                val mainBounds = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("channel row") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith("ch:") == true }, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
                val favBounds = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("chfav:") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith("chfav:") == true }, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
                assertTrue(
                    "$label: fav height (${favBounds.height}) must match main (${mainBounds.height})",
                    abs(favBounds.height - mainBounds.height) <= 2f,
                )

                if (!c.tv) {
                    val infoBounds = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("chinfo:") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith("chinfo:") == true }, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
                    assertTrue(
                        "$label: info height (${infoBounds.height}) must match main (${mainBounds.height})",
                        abs(infoBounds.height - mainBounds.height) <= 2f,
                    )
                    assertTrue("$label: info touch target >= 48dp", infoBounds.width >= minTouchPx - 1f && infoBounds.height >= minTouchPx - 1f)
                    assertTrue("$label: fav touch target >= 48dp", favBounds.width >= minTouchPx - 1f && favBounds.height >= minTouchPx - 1f)
                    assertTrue("$label: main touch target height >= 48dp", mainBounds.height >= minTouchPx - 1f)
                }

                val titleNode = compose.onNodeWithTag("channel_row_title", useUnmergedTree = true).fetchSemanticsNode()
                val epgNode = compose.onNodeWithTag("channel_row_epg", useUnmergedTree = true).fetchSemanticsNode()
                val titleBounds = titleNode.boundsInRoot
                val epgBounds = epgNode.boundsInRoot

                assertFalse("$label: title must not overlap epg", titleBounds.overlaps(epgBounds))
                assertTrue("$label: title must sit above epg", titleBounds.bottom <= epgBounds.top + 1f)
                assertTrue(
                    "$label: title must stay inside main bounds",
                    titleBounds.left >= mainBounds.left - 1f &&
                        titleBounds.right <= mainBounds.right + 1f &&
                        titleBounds.top >= mainBounds.top - 1f,
                )
                assertTrue(
                    "$label: epg must stay inside main bounds",
                    epgBounds.left >= mainBounds.left - 1f &&
                        epgBounds.right <= mainBounds.right + 1f &&
                        epgBounds.bottom <= mainBounds.bottom + 1f,
                )

                assertNoTextHeightOverflow(titleNode, "$label channel_row_title")
                assertNoTextHeightOverflow(epgNode, "$label channel_row_epg")
            }
        }
    }

    @Test fun phoneBarSingleLineAt320dpAndGuideRowNonClippingAt150Percent() {
        val now = System.currentTimeMillis() / 1000L
        val ch = Channel(
            id = 777, num = 77, name = "UK| News Channel",
            logo = null, categoryId = "1", epgId = "ch777", archiveDays = 0,
        )
        val epgEntry = EpgEntry(
            start = now - 900,
            end = now + 2700,
            title = "Evening News Hour With Extended Headline",
            description = "Hermetic EPG entry",
            hasArchive = false,
            rawStart = now - 900,
            rawEnd = now + 2700,
        )

        var showGuide by mutableStateOf(false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val catalog = RelayApp.instance.catalog
                val field = Catalog::class.java.getDeclaredField("gridCache").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                val cache = field.get(catalog) as MutableMap<Int, Pair<Long, List<EpgEntry>>>
                cache[ch.id] = System.currentTimeMillis() to listOf(epgEntry)

                activity.setContent {
                    val baseDensity = LocalDensity.current
                    val baseConfig = LocalConfiguration.current
                    val widthDp = if (showGuide) 960 else 320
                    val heightDp = if (showGuide) 540 else 640
                    val customDensity = Density(density = baseDensity.density, fontScale = 1.5f)
                    val customConfig = Configuration(baseConfig).apply {
                        screenWidthDp = widthDp
                        screenHeightDp = heightDp
                        fontScale = 1.5f
                    }
                    RelayTheme {
                        CompositionLocalProvider(
                            LocalDensity provides customDensity,
                            LocalConfiguration provides customConfig,
                            LocalFocusMemory provides FocusMemory(),
                        ) {
                            Box(Modifier.wrapContentSize(unbounded = true, align = Alignment.TopStart)) {
                                Box(Modifier.width(widthDp.dp).height(heightDp.dp)) {
                                    if (showGuide) {
                                        GuideGrid(listOf(ch))
                                    } else {
                                        PhoneBar()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            compose.waitForIdle()
            for (d in Dest.PHONE_BAR) {
                val label = if (d == Dest.LIVE) "Live" else d.label
                val node = compose.onNodeWithTag("phone_bar_label_$label", useUnmergedTree = true).fetchSemanticsNode()
                val layout = textLayoutResult(node)
                assertNotNull("Missing TextLayoutResult for phone_bar_label_$label", layout)
                assertEquals("PhoneBarItem '$label' must stay single-line at 320dp x 1.5f", 1, layout!!.lineCount)
                assertFalse("PhoneBarItem '$label' must not overflow height", layout.didOverflowHeight)
            }

            scenario.onActivity { showGuide = true }
            compose.waitUntil(timeoutMillis = 5_000) {
                compose.onAllNodesWithTag("guide_prog_title", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            val titleNode = compose.onAllNodesWithTag("guide_prog_title", useUnmergedTree = true).fetchSemanticsNodes().first()
            val timeNode = compose.onAllNodesWithTag("guide_prog_time", useUnmergedTree = true).fetchSemanticsNodes().first()
            assertNoTextHeightOverflow(titleNode, "guide_prog_title at 1.5f")
            assertNoTextHeightOverflow(timeNode, "guide_prog_time at 1.5f")
        }
    }

    @Test fun searchFieldFillsWidthAndLandscapeRailNeverClipsAtShortHeight() {
        var landscape by mutableStateOf(false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val baseDensity = LocalDensity.current
                    val baseConfig = LocalConfiguration.current
                    val widthDp = if (landscape) 860 else 360
                    val heightDp = if (landscape) 380 else 760
                    val customConfig = Configuration(baseConfig).apply {
                        screenWidthDp = widthDp
                        screenHeightDp = heightDp
                        fontScale = 1.0f
                    }
                    RelayTheme {
                        CompositionLocalProvider(
                            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
                            LocalConfiguration provides customConfig,
                            LocalFocusMemory provides FocusMemory(),
                        ) {
                            Box(Modifier.wrapContentSize(unbounded = true, align = Alignment.TopStart)) {
                                Box(Modifier.width(widthDp.dp).height(heightDp.dp)) {
                                    NavFrame(tv = false, sidebar = {}, onProfile = {}) {
                                        Row(Modifier.fillMaxWidth()) {
                                            TvTextField(
                                                value = "",
                                                onValueChange = {},
                                                label = "Search channels, movies and series",
                                                modifier = Modifier.fillMaxWidth().widthIn(max = 680.dp).testTag("search_field"),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            compose.waitForIdle()
            var density = 1f
            scenario.onActivity { density = it.resources.displayMetrics.density }
            val portraitField = compose.onNodeWithTag("search_field", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Portrait Search field (${portraitField.width}px) must fill 360dp width (>= 320dp)",
                portraitField.width >= 320f * density,
            )

            scenario.onActivity { landscape = true }
            compose.waitUntil(timeoutMillis = 5_000) {
                compose.onAllNodesWithTag("phone_rail", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            val railNode = compose.onNodeWithTag("phone_rail", useUnmergedTree = true).fetchSemanticsNode()
            assertTrue("Landscape rail must be present and non-empty", railNode.boundsInRoot.height > 0f)
            for (d in Dest.PHONE_BAR) {
                val label = if (d == Dest.LIVE) "Live" else d.label
                val nodeInteraction = compose.onNodeWithTag("phone_bar_label_$label", useUnmergedTree = true)
                nodeInteraction.performScrollTo()
                val itemNode = nodeInteraction.fetchSemanticsNode()
                assertNoTextHeightOverflow(itemNode, "Landscape rail '$label'")
            }
            val landscapeField = compose.onNodeWithTag("search_field", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Landscape Search field (${landscapeField.width}px) must expand beyond 280dp (>= 500dp)",
                landscapeField.width >= 500f * density,
            )
        }
    }

    private fun textLayoutResult(node: SemanticsNode): TextLayoutResult? {
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
        val out = mutableListOf<TextLayoutResult>()
        action(out)
        return out.firstOrNull()
    }

    private fun assertNoTextHeightOverflow(node: SemanticsNode, context: String) {
        val own = textLayoutResult(node)
        if (own != null && own.lineCount > 0) {
            val lastBottom = own.getLineBottom(own.lineCount - 1)
            assertTrue(
                "$context: last line bottom ($lastBottom) exceeds bounds height (${node.boundsInRoot.height})",
                lastBottom <= node.boundsInRoot.height + 1f,
            )
        }
        for (child in node.children) {
            assertNoTextHeightOverflow(child, context)
        }
    }
}

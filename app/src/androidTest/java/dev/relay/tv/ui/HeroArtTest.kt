package dev.relay.tv.ui

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.relay.tv.MainActivity
import dev.relay.tv.data.TitleRef
import dev.relay.tv.data.Tmdb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class HeroArtTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun refreshedReasonKeepsLoadedTvBackdropButAnotherTitleDoesNot() {
        val title = TitleRef(false, 7, "Film", "2020", null, "1", 7.0, 0)
        val target = mutableStateOf(HeroFocus.Title(title.name, null, title, reason = "First"))
        val url = "https://image.tmdb.org/t/p/w500/still.jpg"
        val info = Tmdb.Info(null, url, null, null, null, emptyList(), emptyList())
        val painter = ColorPainter(Color.Black)
        lateinit var art: HeroArt
        compose.runOnUiThread {
            compose.activity.setContent { art = rememberHeroArt(target.value, "adult", 1L) }
        }
        val original = compose.runOnIdle {
            val request = heroImageSource(url, featured = false, portrait = false, pixels = 1280)
            assertEquals(url, request)
            art.loaded(info, request, painter)
            target.value = target.value.copy(ref = title.copy(rating = 9.0), reason = "Refreshed")
            art
        }
        compose.runOnIdle {
            assertSame(original, art)
            art.loaded(info, "https://image.tmdb.org/t/p/w500/old.jpg", ColorPainter(Color.Red))
            assertSame(painter, art.backdrop?.second)
            target.value = target.value.copy(ref = title.copy(id = 8))
        }
        compose.runOnIdle { assertNotSame(original, art) }
    }
}

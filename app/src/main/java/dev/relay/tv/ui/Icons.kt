package dev.relay.tv.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small shapes the built-in icon set doesn't have, so every TV draws the same thing instead of its own emoji font. */
object RelayIcons {
    /** A speech bubble, for lists grouped by language. */
    val Language: ImageVector by lazy {
        ImageVector.Builder("Language", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
            moveTo(4f, 4f)
            horizontalLineTo(20f)
            verticalLineTo(16f)
            horizontalLineTo(8f)
            lineTo(4f, 20f)
            close()
        }.build()
    }

    /** A television on a stand, for "Play on TV". */
    val Tv: ImageVector by lazy {
        ImageVector.Builder("Tv", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 5f)
            horizontalLineTo(21f)
            verticalLineTo(17f)
            horizontalLineTo(3f)
            close()
            moveTo(8f, 19f)
            horizontalLineTo(16f)
            verticalLineTo(20.5f)
            horizontalLineTo(8f)
            close()
        }.build()
    }

    /** A thumb up, for rating a title (the Material "thumb up" outline filled). */
    val ThumbUp: ImageVector by lazy {
        ImageVector.Builder("ThumbUp", 24.dp, 24.dp, 24f, 24f).addPath(
            androidx.compose.ui.graphics.vector.PathParser()
                .parsePathString("M1 21h4V9H1v12zm22-11c0-1.1-.9-2-2-2h-6.31l.95-4.57.03-.32c0-.41-.17-.79-.44-1.06L14.17 1 7.59 7.59C7.22 7.95 7 8.45 7 9v10c0 1.1.9 2 2 2h9c.83 0 1.54-.5 1.84-1.22l3.02-7.05c.09-.23.14-.47.14-.73v-2z")
                .toNodes(),
            fill = SolidColor(Color.Black),
        ).build()
    }

    /** An arrow into a tray, for downloads. */
    val Download: ImageVector by lazy {
        ImageVector.Builder("Download", 24.dp, 24.dp, 24f, 24f).addPath(
            androidx.compose.ui.graphics.vector.PathParser().parsePathString("M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z").toNodes(),
            fill = SolidColor(Color.Black),
        ).build()
    }

    /** A thumb down: the thumb up turned over. */
    val ThumbDown: ImageVector by lazy {
        ImageVector.Builder("ThumbDown", 24.dp, 24.dp, 24f, 24f).addGroup(rotate = 180f, pivotX = 12f, pivotY = 12f).addPath(
            androidx.compose.ui.graphics.vector.PathParser()
                .parsePathString("M1 21h4V9H1v12zm22-11c0-1.1-.9-2-2-2h-6.31l.95-4.57.03-.32c0-.41-.17-.79-.44-1.06L14.17 1 7.59 7.59C7.22 7.95 7 8.45 7 9v10c0 1.1.9 2 2 2h9c.83 0 1.54-.5 1.84-1.22l3.02-7.05c.09-.23.14-.47.14-.73v-2z")
                .toNodes(),
            fill = SolidColor(Color.Black),
        ).clearGroup().build()
    }
}

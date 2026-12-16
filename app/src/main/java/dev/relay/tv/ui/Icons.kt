package dev.relay.tv.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small shapes the built-in icon set doesn't have, so every TV draws the same thing instead of its own emoji font. */
object RelayIcons {
    private fun material(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toNodes(),
            fill = SolidColor(Color.Black),
        ).build()

    /** Stacked drives (Material "storage"), for Storage & performance. */
    val Storage: ImageVector by lazy {
        material("Storage", "M2 20h20v-4H2v4zm2-3h2v2H4v-2zM2 4v4h20V4H2zm4 3H4V5h2v2zm-4 7h20v-4H2v4zm2-3h2v2H4v-2z")
    }

    /** A cloud with an up arrow (Material "backup"), for Backup & phone. */
    val Backup: ImageVector by lazy {
        material(
            "Backup",
            "M19.35 10.04C18.67 6.59 15.64 4 12 4 9.11 4 6.6 5.64 5.35 8.04 2.34 8.36 0 10.91 0 14c0 3.31 2.69 6 6 6h13" +
                "c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96zM14 13v4h-4v-4H7l5-5 5 5h-3z",
        )
    }

    /** Sliders (Material "tune"), for Advanced playback. */
    val Tune: ImageVector by lazy {
        material(
            "Tune",
            "M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z",
        )
    }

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

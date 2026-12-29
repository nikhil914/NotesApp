package dev.nikhil.notepad.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons on a 24 by 24 grid, drawn here so the app needs no icon library. */
internal object Icons {
    val Add = icon("Add", "M12 5V19M5 12H19")
    val Close = icon("Close", "M6 6L18 18M18 6L6 18")
    val Check = icon("Check", "M5 12.5L10 17.5L19 7")
    val Back = icon("Back", "M19 12H5M11 6L5 12L11 18")
    val ChevronRight = icon("ChevronRight", "M9 6L15 12L9 18", autoMirror = true)
    val ChevronDown = icon("ChevronDown", "M6 9L12 15L18 9")
    val Up = icon("Up", "M12 19V5M6 11L12 5L18 11")
    val Down = icon("Down", "M12 5V19M6 13L12 19L18 13")
    val Left = icon("Left", "M19 12H5M11 6L5 12L11 18")
    val Right = icon("Right", "M5 12H19M13 6L19 12L13 18")
    val Undo = icon("Undo", "M8 5L4 9L8 13M4 9H14A5.5 5.5 0 0 1 14 20H9")
    val Redo = icon("Redo", "M16 5L20 9L16 13M20 9H10A5.5 5.5 0 0 0 10 20H15")
    val Search = icon("Search", "M10.5 4A6.5 6.5 0 1 1 10.5 17A6.5 6.5 0 1 1 10.5 4M15.5 15.5L20 20")
    val Settings = icon("Settings", "M4 7H13M17 7H20M4 17H7M11 17H20M15 5V9M9 15V19")
    val Save = icon("Save", "M5 4H16L20 8V20H4V4ZM8 4V9H15V4M8 20V14H16V20")
    val Open = icon("Open", "M3 19V5H9L11 8H19V11M3 19L6.5 11H22L18.5 19Z")
    val File = icon("File", "M6 3H14L19 8V21H6ZM14 3V8H19")
    val Split = icon("Split", "M4 5H20V19H4ZM12 5V19")
    val Record = icon("Record", "M12 6A6 6 0 1 1 12 18A6 6 0 1 1 12 6")
    val Stop = icon("Stop", "M7 7H17V17H7Z")
    val Play = icon("Play", "M8 5L19 12L8 19Z")
    val ExitFullScreen = icon("ExitFullScreen", "M9 4V9H4M15 4V9H20M9 20V15H4M15 20V15H20")
    val Delete = icon("Delete", "M4 7H20M9 7V4H15V7M6 7L7 20H17L18 7")
    val HideKeyboard = icon("HideKeyboard", "M3 5H21V15H3ZM7 9H7.1M12 9H12.1M17 9H17.1M8 12H16M9 19L12 22L15 19")

    val Pause = icon("Pause", "M8 5V19M16 5V19")
    val SkipBack = icon("SkipBack", "M19 6V18L10 12ZM6 6V18")
    val SkipForward = icon("SkipForward", "M5 6V18L14 12ZM18 6V18")
    val Speaker = icon("Speaker", "M4 9.5V14.5H7.5L12 18.5V5.5L7.5 9.5ZM15.5 9A4.5 4.5 0 0 1 15.5 15M18 6.5A8 8 0 0 1 18 17.5")
    val Voice = icon("Voice", "M12 4A4 4 0 1 1 12 12A4 4 0 1 1 12 4M5 20C5 16.5 8 15 12 15S19 16.5 19 20")
    val Translate = icon("Translate", "M3 6H13M8 4V6M11 6C10 11 7 14 3 16M5.5 9.5C7 12.5 9.5 14.5 12 15.5M12 20L16.5 10L21 20M13.6 16.5H19.4")
    val Timer = icon("Timer", "M12 6A7 7 0 1 1 12 20A7 7 0 1 1 12 6M12 9.5V13L14.5 14.5M9.5 3H14.5")
    val Bookmark = icon("Bookmark", "M7 4H17V20L12 16L7 20Z")
    val BookmarkSet = icon("BookmarkSet", "M7 4H17V20L12 16L7 20Z", isFilled = true)
    val Copy = icon("Copy", "M9 8H20V21H9ZM5 16H4V3H15V4")
    val Pen = icon("Pen", "M4 20L5 15L16 4L20 8L9 19ZM13.5 6.5L17.5 10.5")
    val Note = icon("Note", "M4 5H20V16H13L8 20V16H4ZM8 9H16M8 12H13")
    val More = icon("More", "M12 5H12.1M12 12H12.1M12 19H12.1")
    val Contents = icon("Contents", "M4 6H4.1M8 6H20M4 12H4.1M8 12H20M4 18H4.1M8 18H20")

    /** Google's logo, which has to keep its colors. */
    val Google: ImageVector = ImageVector.Builder("Google", 18.dp, 18.dp, 48f, 48f)
        .addPath(addPathNodes("M24 9.5C27.54 9.5 30.71 10.72 33.21 13.1L40.06 6.25C35.9 2.38 30.47 0 24 0C14.62 0 6.51 5.38 2.56 13.22L10.54 19.41C12.43 13.72 17.74 9.5 24 9.5Z"), fill = SolidColor(Color(0xFFEA4335)))
        .addPath(addPathNodes("M46.98 24.55C46.98 22.98 46.83 21.46 46.6 20H24V29.02H36.94C36.36 31.98 34.68 34.5 32.16 36.2L39.89 42.2C44.4 38.02 46.98 31.84 46.98 24.55Z"), fill = SolidColor(Color(0xFF4285F4)))
        .addPath(addPathNodes("M10.53 28.59C10.05 27.14 9.77 25.6 9.77 24S10.04 20.86 10.53 19.41L2.55 13.22C0.92 16.46 0 20.12 0 24S0.92 31.54 2.56 34.78Z"), fill = SolidColor(Color(0xFFFBBC05)))
        .addPath(addPathNodes("M24 48C30.48 48 35.93 45.87 39.89 42.19L32.16 36.19C30.01 37.64 27.24 38.49 24 38.49C17.74 38.49 12.43 34.27 10.53 28.58L2.55 34.77C6.51 42.62 14.62 48 24 48Z"), fill = SolidColor(Color(0xFF34A853)))
        .build()

    private fun icon(name: String, path: String, autoMirror: Boolean = false, isFilled: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = autoMirror).addPath(
            pathData = addPathNodes(path),
            fill = if (isFilled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}

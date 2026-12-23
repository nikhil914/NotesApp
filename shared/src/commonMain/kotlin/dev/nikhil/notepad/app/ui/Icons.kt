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

    private fun icon(name: String, path: String, autoMirror: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = autoMirror).addPath(
            pathData = addPathNodes(path),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}

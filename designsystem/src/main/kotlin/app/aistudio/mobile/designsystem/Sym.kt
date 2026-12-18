package app.aistudio.mobile.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small in-tree vector set; no extended icon library or font download is required. */
public object Sym {
    public val Menu: ImageVector = ImageVector.Builder("Menu", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 6f); horizontalLineTo(21f); verticalLineTo(8f); horizontalLineTo(3f); close()
            moveTo(3f, 11f); horizontalLineTo(21f); verticalLineTo(13f); horizontalLineTo(3f); close()
            moveTo(3f, 16f); horizontalLineTo(21f); verticalLineTo(18f); horizontalLineTo(3f); close()
        }
    }.build()

    public val Tune: ImageVector = ImageVector.Builder("Tune", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 5f); horizontalLineTo(9f); verticalLineTo(7f); horizontalLineTo(3f); close()
            moveTo(11f, 3f); horizontalLineTo(13f); verticalLineTo(9f); horizontalLineTo(11f); close()
            moveTo(15f, 5f); horizontalLineTo(21f); verticalLineTo(7f); horizontalLineTo(15f); close()
            moveTo(3f, 11f); horizontalLineTo(5f); verticalLineTo(13f); horizontalLineTo(3f); close()
            moveTo(7f, 9f); horizontalLineTo(9f); verticalLineTo(15f); horizontalLineTo(7f); close()
            moveTo(11f, 11f); horizontalLineTo(21f); verticalLineTo(13f); horizontalLineTo(11f); close()
            moveTo(3f, 17f); horizontalLineTo(15f); verticalLineTo(19f); horizontalLineTo(3f); close()
            moveTo(17f, 15f); horizontalLineTo(19f); verticalLineTo(21f); horizontalLineTo(17f); close()
            moveTo(21f, 17f); horizontalLineTo(22f); verticalLineTo(19f); horizontalLineTo(21f); close()
        }
    }.build()

    public val Add: ImageVector = ImageVector.Builder("Add", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(11f, 4f); horizontalLineTo(13f); verticalLineTo(11f); horizontalLineTo(20f)
            verticalLineTo(13f); horizontalLineTo(13f); verticalLineTo(20f); horizontalLineTo(11f)
            verticalLineTo(13f); horizontalLineTo(4f); verticalLineTo(11f); horizontalLineTo(11f); close()
        }
    }.build()
}

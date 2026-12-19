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

    public val Check: ImageVector = ImageVector.Builder("Check", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(9f, 16.17f); lineTo(4.83f, 12f); lineTo(3.41f, 13.41f)
            lineTo(9f, 19f); lineTo(21f, 7f); lineTo(19.59f, 5.59f); close()
        }
    }.build()

    public val Add: ImageVector = ImageVector.Builder("Add", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(11f, 4f); horizontalLineTo(13f); verticalLineTo(11f); horizontalLineTo(20f)
            verticalLineTo(13f); horizontalLineTo(13f); verticalLineTo(20f); horizontalLineTo(11f)
            verticalLineTo(13f); horizontalLineTo(4f); verticalLineTo(11f); horizontalLineTo(11f); close()
        }
    }.build()
    public val Chat: ImageVector = ImageVector.Builder("Chat", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(4f, 4f); horizontalLineTo(20f); verticalLineTo(17f); horizontalLineTo(9f)
            lineTo(4f, 21f); close()
        }
    }.build()

    public val Live: ImageVector = ImageVector.Builder("Live", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(9f, 3f); horizontalLineTo(15f); verticalLineTo(13f); horizontalLineTo(9f); close()
            moveTo(5f, 11f); horizontalLineTo(7f); verticalLineTo(13f); curveTo(7f, 20f, 17f, 20f, 17f, 13f)
            verticalLineTo(11f); horizontalLineTo(19f); verticalLineTo(13f); curveTo(19f, 17f, 16f, 20f, 13f, 20f)
            verticalLineTo(22f); horizontalLineTo(11f); verticalLineTo(20f); curveTo(8f, 20f, 5f, 17f, 5f, 13f); close()
        }
    }.build()

    public val Media: ImageVector = ImageVector.Builder("Media", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 4f); horizontalLineTo(21f); verticalLineTo(6f); horizontalLineTo(3f); close()
            moveTo(3f, 18f); horizontalLineTo(21f); verticalLineTo(20f); horizontalLineTo(3f); close()
            moveTo(3f, 6f); horizontalLineTo(5f); verticalLineTo(18f); horizontalLineTo(3f); close()
            moveTo(19f, 6f); horizontalLineTo(21f); verticalLineTo(18f); horizontalLineTo(19f); close()
            moveTo(6f, 17f); horizontalLineTo(18f); lineTo(14f, 11f); lineTo(11f, 15f); lineTo(9f, 13f); close()
        }
    }.build()

    public val Templates: ImageVector = ImageVector.Builder("Templates", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(4f, 3f); horizontalLineTo(17f); verticalLineTo(6f); horizontalLineTo(7f); verticalLineTo(19f)
            horizontalLineTo(4f); close()
            moveTo(9f, 8f); horizontalLineTo(20f); verticalLineTo(22f); horizontalLineTo(9f); close()
        }
    }.build()

    public val Code: ImageVector = ImageVector.Builder("Code", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(8f, 5f); lineTo(10f, 7f); lineTo(5f, 12f); lineTo(10f, 17f); lineTo(8f, 19f); lineTo(1f, 12f); close()
            moveTo(16f, 5f); lineTo(23f, 12f); lineTo(16f, 19f); lineTo(14f, 17f); lineTo(19f, 12f); lineTo(14f, 7f); close()
        }
    }.build()

}

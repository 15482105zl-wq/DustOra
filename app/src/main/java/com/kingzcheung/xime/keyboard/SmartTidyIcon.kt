package com.kingzcheung.xime.keyboard

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.unit.dp

/** 智能整理图标：细线羽毛叶形，左上小星光（仿豆包，boss 2026-12-16 截图定）。 */
internal val SmartTidyIcon: ImageVector by lazy {
    ImageVector.Builder("SmartTidyIcon", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            PathData {
                moveTo(19.5f, 4.5f)
                curveTo(14f, 4.8f, 9.5f, 7.5f, 7.2f, 12f)
                curveTo(5.8f, 14.8f, 5.2f, 17.8f, 5f, 20f)
                curveTo(7.2f, 19.8f, 10.2f, 19.2f, 13f, 17.8f)
                curveTo(17.5f, 15.5f, 20.2f, 10f, 19.5f, 4.5f)
                close()
                moveTo(5f, 20f)
                curveTo(8f, 15.5f, 12.5f, 10.5f, 18f, 6f)
            },
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
        .addPath(
            PathData {
                moveTo(6f, 2.5f); lineTo(6.7f, 4.8f); lineTo(9f, 5.5f); lineTo(6.7f, 6.2f)
                lineTo(6f, 8.5f); lineTo(5.3f, 6.2f); lineTo(3f, 5.5f); lineTo(5.3f, 4.8f); close()
            },
            fill = SolidColor(Color.Black),
        )
        .build()
}

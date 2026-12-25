package squareup.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

enum class Glyph { EVENTS, CALCULATIONS, PROFILE, PLUS, BACK, DOWN, MORE, CHECK, REFRESH, CLOSE, ARROW, EDIT, COPY, DOWNLOAD }

@Composable
fun AppIcon(icon: Glyph, color: Color, sizeDp: Int = 22) {
    Canvas(Modifier.size(sizeDp.dp)) {
        val u = size.width / 24f
        val stroke = u * 2.6f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, Offset(x1*u,y1*u), Offset(x2*u,y2*u), stroke, StrokeCap.Square)
        fun rect(x: Float, y: Float, w: Float, h: Float, filled: Boolean = false) {
            if (filled) drawRect(color, Offset(x*u,y*u), Size(w*u,h*u))
            else drawRect(color, Offset(x*u,y*u), Size(w*u,h*u), style = Stroke(stroke))
        }
        when (icon) {
            Glyph.EVENTS -> { rect(4f,5f,16f,16f); line(4f,10f,20f,10f); line(8f,3f,8f,7f); line(16f,3f,16f,7f); rect(8f,14f,3f,3f,true); rect(14f,14f,3f,3f,true) }
            Glyph.CALCULATIONS -> { line(3f,8f,21f,8f); line(16f,3f,21f,8f); line(16f,13f,21f,8f); line(21f,17f,3f,17f); line(8f,12f,3f,17f); line(8f,22f,3f,17f) }
            Glyph.PROFILE -> { drawCircle(color,4*u,Offset(12*u,7*u),style=Stroke(stroke)); line(4f,21f,4f,18f); line(4f,18f,8f,14f); line(8f,14f,16f,14f); line(16f,14f,20f,18f); line(20f,18f,20f,21f) }
            Glyph.PLUS -> { line(12f,4f,12f,20f); line(4f,12f,20f,12f) }
            Glyph.BACK -> { line(15f,4f,7f,12f); line(7f,12f,15f,20f) }
            Glyph.DOWN -> { line(5f,9f,12f,16f); line(12f,16f,19f,9f) }
            Glyph.MORE -> { rect(3f,10f,4f,4f,true); rect(10f,10f,4f,4f,true); rect(17f,10f,4f,4f,true) }
            Glyph.CHECK -> { line(4f,12f,9f,17f); line(9f,17f,20f,6f) }
            Glyph.REFRESH -> {
                val arrow = Path().apply {
                    moveTo(13f * u, 8f * u)
                    lineTo(19f * u, 8f * u)
                    lineTo(19f * u, 2f * u)
                }
                val bounds = Rect(4f * u, 4f * u, 20f * u, 20f * u)
                val arc = Path().apply { arcTo(bounds, -30f, -300f, forceMoveTo = true) }
                val style = Stroke(stroke, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
                drawPath(arc, color, style = style)
                drawPath(arrow, color, style = style)
            }
            Glyph.CLOSE -> { line(5f,5f,19f,19f); line(19f,5f,5f,19f) }
            Glyph.ARROW -> { line(3f,12f,21f,12f); line(14f,5f,21f,12f); line(14f,19f,21f,12f) }
            Glyph.DOWNLOAD -> { line(12f,4f,12f,15f); line(7f,10f,12f,15f); line(12f,15f,17f,10f); line(5f,20f,19f,20f) }
            Glyph.COPY -> { rect(9f,8f,11f,13f); line(5f,16f,5f,4f); line(5f,4f,15f,4f) }
            Glyph.EDIT -> { line(5f,19f,9f,19f); line(5f,19f,5f,15f); line(5f,15f,17f,3f); line(9f,19f,21f,7f); line(17f,3f,21f,7f) }
        }
    }
}

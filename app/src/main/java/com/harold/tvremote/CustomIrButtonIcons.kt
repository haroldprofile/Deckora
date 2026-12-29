package com.harold.tvremote

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

enum class CustomIrButtonSize(val label: String, val heightDp: Int, val colSpan: Int) {
    SMALL("S", 48, 1),
    MEDIUM("M", 56, 1),
    LARGE("L", 68, 1),
    WIDE("Wide", 56, 2),
    TALL("Tall", 84, 1)
}

enum class CustomIrButtonShape(val label: String) {
    ROUNDED("Rounded"),
    CIRCLE("Circle"),
    PILL("Pill"),
    SQUARE("Square");

    fun toComposeShape(): Shape = when (this) {
        ROUNDED -> RoundedCornerShape(18.dp)
        CIRCLE -> CircleShape
        PILL -> RoundedCornerShape(50)
        SQUARE -> RoundedCornerShape(6.dp)
    }
}

enum class CustomIrButtonColor(val label: String) {
    NEUTRAL("Neutral"),
    ACCENT("Teal"),
    SECONDARY("Indigo"),
    DANGER("Red");

    fun resolveColor(palette: TvPalette, role: CustomIrButtonRole): Color = when (this) {
        NEUTRAL -> if (role == CustomIrButtonRole.POWER) palette.danger else palette.keyBase
        ACCENT -> palette.accent
        SECONDARY -> palette.secondary
        DANGER -> palette.danger
    }
}

data class CustomIrIconEntry(val id: String, val label: String)

/**
 * 40 built-in lightweight vector icons for Custom IR buttons, rendered identically in
 * Jetpack Compose and Android home-screen widgets (zero external icon-pack dependency).
 */
object CustomIrButtonIcons {
    val all: List<CustomIrIconEntry> = listOf(
        CustomIrIconEntry("power", "Power"),
        CustomIrIconEntry("vol_up", "Vol +"),
        CustomIrIconEntry("vol_down", "Vol -"),
        CustomIrIconEntry("mute", "Mute"),
        CustomIrIconEntry("ch_up", "Ch +"),
        CustomIrIconEntry("ch_down", "Ch -"),
        CustomIrIconEntry("up", "Up"),
        CustomIrIconEntry("down", "Down"),
        CustomIrIconEntry("left", "Left"),
        CustomIrIconEntry("right", "Right"),
        CustomIrIconEntry("ok", "OK"),
        CustomIrIconEntry("back", "Back"),
        CustomIrIconEntry("home", "Home"),
        CustomIrIconEntry("menu", "Menu"),
        CustomIrIconEntry("source", "Input"),
        CustomIrIconEntry("play", "Play"),
        CustomIrIconEntry("pause", "Pause"),
        CustomIrIconEntry("stop", "Stop"),
        CustomIrIconEntry("rewind", "Rewind"),
        CustomIrIconEntry("ff", "Fast Fwd"),
        CustomIrIconEntry("prev", "Prev"),
        CustomIrIconEntry("next", "Next"),
        CustomIrIconEntry("eject", "Eject"),
        CustomIrIconEntry("record", "Record"),
        CustomIrIconEntry("fan", "Fan"),
        CustomIrIconEntry("snow", "Cool"),
        CustomIrIconEntry("sun", "Heat"),
        CustomIrIconEntry("flame", "Turbo"),
        CustomIrIconEntry("wind", "Dry"),
        CustomIrIconEntry("swing", "Swing"),
        CustomIrIconEntry("timer", "Timer"),
        CustomIrIconEntry("temp_up", "Temp +"),
        CustomIrIconEntry("temp_down", "Temp -"),
        CustomIrIconEntry("light", "Light"),
        CustomIrIconEntry("bright_up", "Bright +"),
        CustomIrIconEntry("bright_down", "Bright -"),
        CustomIrIconEntry("tv", "TV"),
        CustomIrIconEntry("speaker", "Audio"),
        CustomIrIconEntry("settings", "Settings"),
        CustomIrIconEntry("info", "Info"),
        CustomIrIconEntry("star", "Fav")
    )

    val validIds: Set<String> = all.map { it.id }.toSet()

    fun isValid(id: String?): Boolean = id != null && id in validIds
}

@Composable
fun CustomIrVectorIcon(
    iconId: String,
    tint: Color,
    modifier: Modifier = Modifier.size(22.dp)
) {
    Canvas(modifier = modifier) {
        drawCustomIrIcon(iconId, tint)
    }
}

private fun DrawScope.drawCustomIrIcon(iconId: String, tint: Color) {
    val w = size.width
    val h = size.height
    val c = Offset(w / 2f, h / 2f)
    val sw = (size.minDimension * 0.10f).coerceIn(1.8f, 3.2f)
    val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

    when (iconId) {
        "power" -> {
            val r = size.minDimension * 0.34f
            drawArc(tint, -55f, 290f, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = stroke)
            drawLine(tint, Offset(c.x, c.y - r * 1.15f), Offset(c.x, c.y - r * 0.1f), sw, StrokeCap.Round)
        }
        "vol_up" -> {
            drawSpeakerGlyph(tint, stroke)
            drawLine(tint, Offset(w * 0.64f, h * 0.50f), Offset(w * 0.88f, h * 0.50f), sw, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.76f, h * 0.38f), Offset(w * 0.76f, h * 0.62f), sw, StrokeCap.Round)
        }
        "vol_down" -> {
            drawSpeakerGlyph(tint, stroke)
            drawLine(tint, Offset(w * 0.64f, h * 0.50f), Offset(w * 0.88f, h * 0.50f), sw, StrokeCap.Round)
        }
        "mute" -> {
            drawSpeakerGlyph(tint, stroke)
            drawLine(tint, Offset(w * 0.66f, h * 0.38f), Offset(w * 0.86f, h * 0.62f), sw, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.86f, h * 0.38f), Offset(w * 0.66f, h * 0.62f), sw, StrokeCap.Round)
        }
        "ch_up", "up", "temp_up" -> {
            val p = Path().apply {
                moveTo(w * 0.22f, h * 0.64f)
                lineTo(w * 0.50f, h * 0.32f)
                lineTo(w * 0.78f, h * 0.64f)
            }
            drawPath(p, tint, style = stroke)
            if (iconId == "temp_up") {
                drawCircle(tint, w * 0.08f, Offset(w * 0.50f, h * 0.76f))
            }
        }
        "ch_down", "down", "temp_down" -> {
            val p = Path().apply {
                moveTo(w * 0.22f, h * 0.36f)
                lineTo(w * 0.50f, h * 0.68f)
                lineTo(w * 0.78f, h * 0.36f)
            }
            drawPath(p, tint, style = stroke)
            if (iconId == "temp_down") {
                drawCircle(tint, w * 0.08f, Offset(w * 0.50f, h * 0.24f))
            }
        }
        "left" -> {
            val p = Path().apply {
                moveTo(w * 0.64f, h * 0.22f)
                lineTo(w * 0.32f, h * 0.50f)
                lineTo(w * 0.64f, h * 0.78f)
            }
            drawPath(p, tint, style = stroke)
        }
        "right" -> {
            val p = Path().apply {
                moveTo(w * 0.36f, h * 0.22f)
                lineTo(w * 0.68f, h * 0.50f)
                lineTo(w * 0.36f, h * 0.78f)
            }
            drawPath(p, tint, style = stroke)
        }
        "ok" -> {
            drawCircle(tint, size.minDimension * 0.34f, c, style = stroke)
            drawCircle(tint, size.minDimension * 0.14f, c)
        }
        "back" -> {
            val p = Path().apply {
                moveTo(w * 0.52f, h * 0.24f)
                lineTo(w * 0.24f, h * 0.50f)
                lineTo(w * 0.52f, h * 0.76f)
            }
            drawPath(p, tint, style = stroke)
            drawLine(tint, Offset(w * 0.26f, h * 0.50f), Offset(w * 0.80f, h * 0.50f), sw, StrokeCap.Round)
        }
        "home" -> {
            val p = Path().apply {
                moveTo(w * 0.16f, h * 0.48f)
                lineTo(w * 0.50f, h * 0.18f)
                lineTo(w * 0.84f, h * 0.48f)
                lineTo(w * 0.84f, h * 0.82f)
                lineTo(w * 0.16f, h * 0.82f)
                close()
            }
            drawPath(p, tint, style = stroke)
        }
        "menu" -> {
            drawLine(tint, Offset(w * 0.20f, h * 0.30f), Offset(w * 0.80f, h * 0.30f), sw, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.20f, h * 0.50f), Offset(w * 0.80f, h * 0.50f), sw, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.20f, h * 0.70f), Offset(w * 0.80f, h * 0.70f), sw, StrokeCap.Round)
        }
        "source" -> {
            drawRoundRect(tint, Offset(w * 0.14f, h * 0.22f), Size(w * 0.72f, h * 0.56f), CornerRadius(sw * 1.5f), style = stroke)
            drawLine(tint, Offset(w * 0.28f, h * 0.50f), Offset(w * 0.62f, h * 0.50f), sw, StrokeCap.Round)
            val a = Path().apply {
                moveTo(w * 0.52f, h * 0.38f)
                lineTo(w * 0.64f, h * 0.50f)
                lineTo(w * 0.52f, h * 0.62f)
            }
            drawPath(a, tint, style = stroke)
        }
        "play" -> {
            val p = Path().apply {
                moveTo(w * 0.28f, h * 0.20f)
                lineTo(w * 0.82f, h * 0.50f)
                lineTo(w * 0.28f, h * 0.80f)
                close()
            }
            drawPath(p, tint)
        }
        "pause" -> {
            drawRoundRect(tint, Offset(w * 0.24f, h * 0.22f), Size(w * 0.18f, h * 0.56f), CornerRadius(sw))
            drawRoundRect(tint, Offset(w * 0.58f, h * 0.22f), Size(w * 0.18f, h * 0.56f), CornerRadius(sw))
        }
        "stop" -> {
            drawRoundRect(tint, Offset(w * 0.24f, h * 0.24f), Size(w * 0.52f, h * 0.52f), CornerRadius(sw))
        }
        "record" -> {
            drawCircle(tint, size.minDimension * 0.28f, c)
        }
        "rewind" -> {
            val p1 = Path().apply { moveTo(w * 0.48f, h * 0.24f); lineTo(w * 0.16f, h * 0.50f); lineTo(w * 0.48f, h * 0.76f); close() }
            val p2 = Path().apply { moveTo(w * 0.84f, h * 0.24f); lineTo(w * 0.52f, h * 0.50f); lineTo(w * 0.84f, h * 0.76f); close() }
            drawPath(p1, tint); drawPath(p2, tint)
        }
        "ff" -> {
            val p1 = Path().apply { moveTo(w * 0.16f, h * 0.24f); lineTo(w * 0.48f, h * 0.50f); lineTo(w * 0.16f, h * 0.76f); close() }
            val p2 = Path().apply { moveTo(w * 0.52f, h * 0.24f); lineTo(w * 0.84f, h * 0.50f); lineTo(w * 0.52f, h * 0.76f); close() }
            drawPath(p1, tint); drawPath(p2, tint)
        }
        "prev" -> {
            drawLine(tint, Offset(w * 0.22f, h * 0.24f), Offset(w * 0.22f, h * 0.76f), sw, StrokeCap.Round)
            val p = Path().apply { moveTo(w * 0.78f, h * 0.24f); lineTo(w * 0.34f, h * 0.50f); lineTo(w * 0.78f, h * 0.76f); close() }
            drawPath(p, tint)
        }
        "next" -> {
            val p = Path().apply { moveTo(w * 0.22f, h * 0.24f); lineTo(w * 0.66f, h * 0.50f); lineTo(w * 0.22f, h * 0.76f); close() }
            drawPath(p, tint)
            drawLine(tint, Offset(w * 0.78f, h * 0.24f), Offset(w * 0.78f, h * 0.76f), sw, StrokeCap.Round)
        }
        "eject" -> {
            val p = Path().apply { moveTo(w * 0.22f, h * 0.56f); lineTo(w * 0.50f, h * 0.22f); lineTo(w * 0.78f, h * 0.56f); close() }
            drawPath(p, tint)
            drawLine(tint, Offset(w * 0.22f, h * 0.74f), Offset(w * 0.78f, h * 0.74f), sw, StrokeCap.Round)
        }
        "fan" -> {
            drawCircle(tint, w * 0.10f, c)
            for (i in 0 until 3) {
                val a = i * (2.0 * Math.PI / 3.0) - Math.PI / 2.0
                val bx = (c.x + cos(a) * w * 0.26f).toFloat()
                val by = (c.y + sin(a) * h * 0.26f).toFloat()
                drawCircle(tint, w * 0.14f, Offset(bx, by), style = stroke)
            }
        }
        "snow" -> {
            for (i in 0 until 3) {
                val a = i * (Math.PI / 3.0)
                val dx = (cos(a) * w * 0.36f).toFloat()
                val dy = (sin(a) * h * 0.36f).toFloat()
                drawLine(tint, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), sw, StrokeCap.Round)
            }
        }
        "sun", "bright_up", "light" -> {
            val r = size.minDimension * 0.20f
            drawCircle(tint, r, c, style = stroke)
            for (i in 0 until 8) {
                val a = i * (Math.PI / 4.0)
                drawLine(
                    tint,
                    Offset((c.x + cos(a) * w * 0.30f).toFloat(), (c.y + sin(a) * h * 0.30f).toFloat()),
                    Offset((c.x + cos(a) * w * 0.43f).toFloat(), (c.y + sin(a) * h * 0.43f).toFloat()),
                    sw,
                    StrokeCap.Round
                )
            }
        }
        "bright_down" -> {
            val r = size.minDimension * 0.24f
            drawCircle(tint, r, c, style = stroke)
            drawLine(tint, Offset(c.x - r * 0.55f, c.y), Offset(c.x + r * 0.55f, c.y), sw, StrokeCap.Round)
        }
        "flame" -> {
            val p = Path().apply {
                moveTo(w * 0.50f, h * 0.16f)
                lineTo(w * 0.76f, h * 0.56f)
                lineTo(w * 0.64f, h * 0.84f)
                lineTo(w * 0.36f, h * 0.84f)
                lineTo(w * 0.24f, h * 0.56f)
                close()
            }
            drawPath(p, tint, style = stroke)
        }
        "wind", "swing" -> {
            drawLine(tint, Offset(w * 0.18f, h * 0.34f), Offset(w * 0.76f, h * 0.34f), sw, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.18f, h * 0.52f), Offset(w * 0.84f, h * 0.52f), sw, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.18f, h * 0.70f), Offset(w * 0.64f, h * 0.70f), sw, StrokeCap.Round)
        }
        "timer" -> {
            val r = size.minDimension * 0.34f
            drawCircle(tint, r, c, style = stroke)
            drawLine(tint, c, Offset(c.x, c.y - r * 0.55f), sw, StrokeCap.Round)
            drawLine(tint, c, Offset(c.x + r * 0.45f, c.y + r * 0.20f), sw, StrokeCap.Round)
        }
        "tv" -> {
            drawRoundRect(tint, Offset(w * 0.14f, h * 0.22f), Size(w * 0.72f, h * 0.48f), CornerRadius(sw * 1.4f), style = stroke)
            drawLine(tint, Offset(w * 0.34f, h * 0.80f), Offset(w * 0.66f, h * 0.80f), sw, StrokeCap.Round)
        }
        "speaker" -> {
            drawRoundRect(tint, Offset(w * 0.24f, h * 0.14f), Size(w * 0.52f, h * 0.72f), CornerRadius(sw * 1.5f), style = stroke)
            drawCircle(tint, w * 0.06f, Offset(w * 0.50f, h * 0.32f))
            drawCircle(tint, w * 0.14f, Offset(w * 0.50f, h * 0.62f), style = stroke)
        }
        "settings" -> {
            drawCircle(tint, w * 0.14f, c, style = stroke)
            drawCircle(tint, w * 0.30f, c, style = stroke)
        }
        "info" -> {
            drawCircle(tint, size.minDimension * 0.36f, c, style = stroke)
            drawCircle(tint, sw * 0.6f, Offset(c.x, c.y - h * 0.14f))
            drawLine(tint, Offset(c.x, c.y - h * 0.02f), Offset(c.x, c.y + h * 0.20f), sw, StrokeCap.Round)
        }
        "star" -> {
            val p = Path()
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) size.minDimension * 0.38f else size.minDimension * 0.17f
                val a = i * (Math.PI / 5.0) - Math.PI / 2.0
                val x = (c.x + cos(a) * r).toFloat()
                val y = (c.y + sin(a) * r).toFloat()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
            drawPath(p, tint, style = stroke)
        }
        else -> {
            drawCircle(tint, size.minDimension * 0.26f, c, style = stroke)
        }
    }
}

private fun DrawScope.drawSpeakerGlyph(tint: Color, stroke: Stroke) {
    val w = size.width
    val h = size.height
    val p = Path().apply {
        moveTo(w * 0.14f, h * 0.40f)
        lineTo(w * 0.30f, h * 0.40f)
        lineTo(w * 0.50f, h * 0.22f)
        lineTo(w * 0.50f, h * 0.78f)
        lineTo(w * 0.30f, h * 0.60f)
        lineTo(w * 0.14f, h * 0.60f)
        close()
    }
    drawPath(p, tint, style = stroke)
}

/**
 * Renders a Custom IR widget button (background shape, color, and icon OR label) to a crisp
 * Android [Bitmap] so home-screen widgets match the exact in-app button customization.
 */
object CustomIrWidgetButtonRenderer {
    fun renderButtonBitmap(
        button: CustomIrButton,
        widthPx: Int,
        heightPx: Int,
        bgColorInt: Int,
        fgColorInt: Int,
        borderColorInt: Int
    ): Bitmap {
        val w = widthPx.coerceAtLeast(64)
        val h = heightPx.coerceAtLeast(48)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        val rect = RectF(2f, 2f, w - 2f, h - 2f)

        val cornerRadius = when (button.shape) {
            CustomIrButtonShape.CIRCLE -> minOf(w, h) / 2f
            CustomIrButtonShape.PILL -> h / 2f
            CustomIrButtonShape.ROUNDED -> minOf(w, h) * 0.26f
            CustomIrButtonShape.SQUARE -> 10f
        }
        val drawRect = if (button.shape == CustomIrButtonShape.CIRCLE) {
            val side = minOf(rect.width(), rect.height())
            val dx = (rect.width() - side) / 2f
            val dy = (rect.height() - side) / 2f
            RectF(rect.left + dx, rect.top + dy, rect.right - dx, rect.bottom - dy)
        } else {
            rect
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = bgColorInt
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = borderColorInt
        }
        canvas.drawRoundRect(drawRect, cornerRadius, cornerRadius, fillPaint)
        canvas.drawRoundRect(drawRect, cornerRadius, cornerRadius, borderPaint)

        val iconId = button.iconId?.takeIf { CustomIrButtonIcons.isValid(it) }
        if (iconId != null) {
            drawWidgetGlyph(canvas, iconId, drawRect.centerX(), drawRect.centerY(), minOf(drawRect.width(), drawRect.height()) * 0.44f, fgColorInt)
        } else {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColorInt
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
                textSize = (minOf(w, h) * 0.28f).coerceIn(18f, 34f)
            }
            val label = button.label.take(10)
            val fm = textPaint.fontMetrics
            val ty = drawRect.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, drawRect.centerX(), ty, textPaint)
        }
        return bmp
    }

    private fun drawWidgetGlyph(
        canvas: AndroidCanvas,
        iconId: String,
        cx: Float,
        cy: Float,
        s: Float,
        colorInt: Int
    ) {
        val sw = (s * 0.14f).coerceIn(3f, 6f)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = sw
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = colorInt
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = colorInt
        }
        val r = s * 0.72f
        when (iconId) {
            "power" -> {
                canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -55f, 290f, false, strokePaint)
                canvas.drawLine(cx, cy - r * 1.15f, cx, cy - r * 0.1f, strokePaint)
            }
            "up", "ch_up", "temp_up" -> {
                val p = AndroidPath().apply {
                    moveTo(cx - r * 0.75f, cy + r * 0.35f)
                    lineTo(cx, cy - r * 0.45f)
                    lineTo(cx + r * 0.75f, cy + r * 0.35f)
                }
                canvas.drawPath(p, strokePaint)
            }
            "down", "ch_down", "temp_down" -> {
                val p = AndroidPath().apply {
                    moveTo(cx - r * 0.75f, cy - r * 0.35f)
                    lineTo(cx, cy + r * 0.45f)
                    lineTo(cx + r * 0.75f, cy - r * 0.35f)
                }
                canvas.drawPath(p, strokePaint)
            }
            "left", "back" -> {
                val p = AndroidPath().apply {
                    moveTo(cx + r * 0.35f, cy - r * 0.7f)
                    lineTo(cx - r * 0.45f, cy)
                    lineTo(cx + r * 0.35f, cy + r * 0.7f)
                }
                canvas.drawPath(p, strokePaint)
            }
            "right" -> {
                val p = AndroidPath().apply {
                    moveTo(cx - r * 0.35f, cy - r * 0.7f)
                    lineTo(cx + r * 0.45f, cy)
                    lineTo(cx - r * 0.35f, cy + r * 0.7f)
                }
                canvas.drawPath(p, strokePaint)
            }
            "play" -> {
                val p = AndroidPath().apply {
                    moveTo(cx - r * 0.5f, cy - r * 0.7f)
                    lineTo(cx + r * 0.75f, cy)
                    lineTo(cx - r * 0.5f, cy + r * 0.7f)
                    close()
                }
                canvas.drawPath(p, fillPaint)
            }
            "pause" -> {
                canvas.drawRoundRect(RectF(cx - r * 0.6f, cy - r * 0.7f, cx - r * 0.15f, cy + r * 0.7f), 4f, 4f, fillPaint)
                canvas.drawRoundRect(RectF(cx + r * 0.15f, cy - r * 0.7f, cx + r * 0.6f, cy + r * 0.7f), 4f, 4f, fillPaint)
            }
            "stop" -> {
                canvas.drawRoundRect(RectF(cx - r * 0.6f, cy - r * 0.6f, cx + r * 0.6f, cy + r * 0.6f), 6f, 6f, fillPaint)
            }
            "home" -> {
                val p = AndroidPath().apply {
                    moveTo(cx - r * 0.8f, cy)
                    lineTo(cx, cy - r * 0.75f)
                    lineTo(cx + r * 0.8f, cy)
                    lineTo(cx + r * 0.8f, cy + r * 0.75f)
                    lineTo(cx - r * 0.8f, cy + r * 0.75f)
                    close()
                }
                canvas.drawPath(p, strokePaint)
            }
            "menu" -> {
                canvas.drawLine(cx - r * 0.7f, cy - r * 0.45f, cx + r * 0.7f, cy - r * 0.45f, strokePaint)
                canvas.drawLine(cx - r * 0.7f, cy, cx + r * 0.7f, cy, strokePaint)
                canvas.drawLine(cx - r * 0.7f, cy + r * 0.45f, cx + r * 0.7f, cy + r * 0.45f, strokePaint)
            }
            "vol_up" -> {
                canvas.drawLine(cx - r * 0.6f, cy, cx + r * 0.6f, cy, strokePaint)
                canvas.drawLine(cx, cy - r * 0.6f, cx, cy + r * 0.6f, strokePaint)
            }
            "vol_down", "bright_down" -> {
                canvas.drawLine(cx - r * 0.6f, cy, cx + r * 0.6f, cy, strokePaint)
            }
            "mute" -> {
                canvas.drawLine(cx - r * 0.55f, cy - r * 0.55f, cx + r * 0.55f, cy + r * 0.55f, strokePaint)
                canvas.drawLine(cx + r * 0.55f, cy - r * 0.55f, cx - r * 0.55f, cy + r * 0.55f, strokePaint)
            }
            "sun", "bright_up", "light" -> {
                canvas.drawCircle(cx, cy, r * 0.42f, strokePaint)
                for (i in 0 until 8) {
                    val a = i * (Math.PI / 4.0)
                    canvas.drawLine(
                        (cx + cos(a) * r * 0.65f).toFloat(),
                        (cy + sin(a) * r * 0.65f).toFloat(),
                        (cx + cos(a) * r * 0.95f).toFloat(),
                        (cy + sin(a) * r * 0.95f).toFloat(),
                        strokePaint
                    )
                }
            }
            "snow" -> {
                for (i in 0 until 3) {
                    val a = i * (Math.PI / 3.0)
                    val dx = (cos(a) * r * 0.85f).toFloat()
                    val dy = (sin(a) * r * 0.85f).toFloat()
                    canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, strokePaint)
                }
            }
            else -> {
                // Draw clean short icon text badge for specialized glyphs (fan, timer, etc.)
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colorInt
                    textAlign = Paint.Align.CENTER
                    isFakeBoldText = true
                    textSize = (s * 0.62f).coerceIn(16f, 28f)
                }
                val entry = CustomIrButtonIcons.all.firstOrNull { it.id == iconId }?.label ?: iconId
                val fm = textPaint.fontMetrics
                canvas.drawText(entry.take(6), cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
            }
        }
    }
}

package com.harold.tvremote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Distinct, recognizable vector icon for every saved device and remote control target type.
 */
@Composable
fun DeviceTypeIcon(
    kind: DeviceIconKind,
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null
) {
    val semanticsMod = if (!contentDescription.isNullOrBlank()) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
            .then(semanticsMod)
    ) {
        val w = size.width
        val h = size.height
        val sw = (size.minDimension * 0.085f).coerceIn(1.5.dp.toPx(), 2.6.dp.toPx())
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val thinStroke = Stroke(width = sw * 0.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (kind) {
            DeviceIconKind.TV -> {
                // Widescreen monitor/TV bezel + stand
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.16f),
                    size = Size(w * 0.80f, h * 0.54f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.50f, h * 0.70f), Offset(w * 0.50f, h * 0.84f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.30f, h * 0.84f), Offset(w * 0.70f, h * 0.84f), sw, StrokeCap.Round)
                drawCircle(tint, radius = sw * 0.55f, center = Offset(w * 0.50f, h * 0.62f))
            }

            DeviceIconKind.PC_LAPTOP -> {
                // Laptop screen + angled keyboard base
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.46f),
                    cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                    style = stroke
                )
                val base = Path().apply {
                    moveTo(w * 0.16f, h * 0.66f)
                    lineTo(w * 0.84f, h * 0.66f)
                    lineTo(w * 0.92f, h * 0.80f)
                    lineTo(w * 0.08f, h * 0.80f)
                    close()
                }
                drawPath(base, color = tint, style = stroke)
                drawLine(tint, Offset(w * 0.42f, h * 0.73f), Offset(w * 0.58f, h * 0.73f), sw * 0.85f, StrokeCap.Round)
            }

            DeviceIconKind.PHONE -> {
                // Smartphone body + earpiece + bottom gesture pill
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.27f, h * 0.10f),
                    size = Size(w * 0.46f, h * 0.80f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.43f, h * 0.20f), Offset(w * 0.57f, h * 0.20f), sw * 0.8f, StrokeCap.Round)
                drawCircle(tint, radius = sw * 0.65f, center = Offset(w * 0.50f, h * 0.78f))
            }

            DeviceIconKind.WIFI_DIRECT -> {
                // Dual wireless arcs + peer-to-peer nodes
                drawArc(
                    color = tint,
                    startAngle = 225f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.12f, h * 0.18f),
                    size = Size(w * 0.76f, h * 0.64f),
                    style = stroke
                )
                drawArc(
                    color = tint,
                    startAngle = 225f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.27f, h * 0.36f),
                    size = Size(w * 0.46f, h * 0.40f),
                    style = stroke
                )
                drawCircle(tint, radius = sw * 0.9f, center = Offset(w * 0.26f, h * 0.76f))
                drawCircle(tint, radius = sw * 0.9f, center = Offset(w * 0.74f, h * 0.76f))
                drawLine(tint, Offset(w * 0.34f, h * 0.76f), Offset(w * 0.66f, h * 0.76f), sw * 0.85f, StrokeCap.Round)
            }

            DeviceIconKind.BLUETOOTH -> {
                // Classic geometric Bluetooth rune
                val bt = Path().apply {
                    moveTo(w * 0.32f, h * 0.30f)
                    lineTo(w * 0.68f, h * 0.68f)
                    lineTo(w * 0.50f, h * 0.86f)
                    lineTo(w * 0.50f, h * 0.14f)
                    lineTo(w * 0.68f, h * 0.32f)
                    lineTo(w * 0.32f, h * 0.70f)
                }
                drawPath(bt, color = tint, style = stroke)
            }

            DeviceIconKind.AIR_CONDITIONER -> {
                // Split AC housing + louver + cool breeze waves
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.18f),
                    size = Size(w * 0.80f, h * 0.38f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.20f, h * 0.45f), Offset(w * 0.80f, h * 0.45f), sw * 0.85f, StrokeCap.Round)
                drawCircle(tint, radius = sw * 0.55f, center = Offset(w * 0.76f, h * 0.30f))
                for (xFrac in listOf(0.28f, 0.50f, 0.72f)) {
                    val wave = Path().apply {
                        moveTo(w * xFrac, h * 0.64f)
                        quadraticBezierTo(w * (xFrac - 0.05f), h * 0.73f, w * xFrac, h * 0.82f)
                    }
                    drawPath(wave, color = tint, style = thinStroke)
                }
            }

            DeviceIconKind.FAN -> {
                // Guard ring + 3 blades + stand
                val c = Offset(w * 0.50f, h * 0.42f)
                val r = w * 0.31f
                drawCircle(tint, radius = r, center = c, style = stroke)
                drawCircle(tint, radius = sw * 0.75f, center = c)
                for (i in 0 until 3) {
                    val rad = (i * 120.0 - 90.0) * (PI / 180.0)
                    val tip = Offset(
                        c.x + (cos(rad) * r * 0.76f).toFloat(),
                        c.y + (sin(rad) * r * 0.76f).toFloat()
                    )
                    drawLine(tint, c, tip, sw * 1.15f, StrokeCap.Round)
                }
                drawLine(tint, Offset(w * 0.50f, h * 0.73f), Offset(w * 0.50f, h * 0.86f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.32f, h * 0.86f), Offset(w * 0.68f, h * 0.86f), sw, StrokeCap.Round)
            }

            DeviceIconKind.AUDIO -> {
                // Speaker cabinet + tweeter + woofer cone
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.22f, h * 0.12f),
                    size = Size(w * 0.56f, h * 0.76f),
                    cornerRadius = CornerRadius(w * 0.09f, w * 0.09f),
                    style = stroke
                )
                drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.50f, h * 0.31f), style = thinStroke)
                drawCircle(tint, radius = w * 0.17f, center = Offset(w * 0.50f, h * 0.63f), style = stroke)
                drawCircle(tint, radius = w * 0.05f, center = Offset(w * 0.50f, h * 0.63f))
            }

            DeviceIconKind.SET_TOP_BOX -> {
                // Sleek STB chassis + LEDs + top antenna arcs
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.46f),
                    size = Size(w * 0.76f, h * 0.32f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.24f, h * 0.62f), Offset(w * 0.44f, h * 0.62f), sw * 0.85f, StrokeCap.Round)
                drawCircle(tint, radius = sw * 0.6f, center = Offset(w * 0.64f, h * 0.62f))
                drawCircle(tint, radius = sw * 0.6f, center = Offset(w * 0.76f, h * 0.62f))
                drawArc(
                    color = tint,
                    startAngle = 225f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.26f, h * 0.16f),
                    size = Size(w * 0.48f, h * 0.36f),
                    style = thinStroke
                )
            }

            DeviceIconKind.PROJECTOR -> {
                // Projector housing + optical lens + light beam
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.32f),
                    size = Size(w * 0.58f, h * 0.40f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke
                )
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.48f, h * 0.52f), style = stroke)
                drawLine(tint, Offset(w * 0.68f, h * 0.46f), Offset(w * 0.90f, h * 0.30f), sw * 0.85f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.68f, h * 0.58f), Offset(w * 0.90f, h * 0.74f), sw * 0.85f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.22f, h * 0.72f), Offset(w * 0.22f, h * 0.80f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.56f, h * 0.72f), Offset(w * 0.56f, h * 0.80f), sw, StrokeCap.Round)
            }

            DeviceIconKind.STREAMING -> {
                // Streaming box + center Play triangle
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.20f),
                    size = Size(w * 0.72f, h * 0.60f),
                    cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                    style = stroke
                )
                val play = Path().apply {
                    moveTo(w * 0.42f, h * 0.36f)
                    lineTo(w * 0.66f, h * 0.50f)
                    lineTo(w * 0.42f, h * 0.64f)
                    close()
                }
                drawPath(play, color = tint)
            }

            DeviceIconKind.DVD_BLURAY -> {
                // Optical disc + spindle hole + deck slot
                val c = Offset(w * 0.50f, h * 0.46f)
                drawCircle(tint, radius = w * 0.31f, center = c, style = stroke)
                drawCircle(tint, radius = w * 0.09f, center = c, style = thinStroke)
                drawLine(tint, Offset(w * 0.16f, h * 0.84f), Offset(w * 0.84f, h * 0.84f), sw, StrokeCap.Round)
            }

            DeviceIconKind.LED_LIGHTING -> {
                // Bulb globe + screw base + glow rays
                val c = Offset(w * 0.50f, h * 0.44f)
                drawCircle(tint, radius = w * 0.22f, center = c, style = stroke)
                drawLine(tint, Offset(w * 0.40f, h * 0.72f), Offset(w * 0.60f, h * 0.72f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.43f, h * 0.82f), Offset(w * 0.57f, h * 0.82f), sw, StrokeCap.Round)
                for (deg in listOf(-90.0, -35.0, -145.0, 20.0, 160.0)) {
                    val rad = deg * (PI / 180.0)
                    val s = Offset(c.x + (cos(rad) * w * 0.31f).toFloat(), c.y + (sin(rad) * w * 0.31f).toFloat())
                    val e = Offset(c.x + (cos(rad) * w * 0.40f).toFloat(), c.y + (sin(rad) * w * 0.40f).toFloat())
                    drawLine(tint, s, e, sw * 0.8f, StrokeCap.Round)
                }
            }

            DeviceIconKind.CUSTOM_IR -> {
                // Remote silhouette + IR emitter wave
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.29f, h * 0.24f),
                    size = Size(w * 0.42f, h * 0.66f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                    style = stroke
                )
                drawCircle(tint, radius = sw * 0.6f, center = Offset(w * 0.50f, h * 0.42f))
                drawCircle(tint, radius = sw * 0.85f, center = Offset(w * 0.50f, h * 0.64f), style = thinStroke)
                drawArc(
                    color = tint,
                    startAngle = 225f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.30f, h * 0.06f),
                    size = Size(w * 0.40f, h * 0.22f),
                    style = thinStroke
                )
            }
        }
    }
}

/**
 * Convenience alias for appliance picker cards and remote headers.
 */
@Composable
fun ApplianceVectorIcon(
    icon: DeviceIconKind,
    tint: Color,
    modifier: Modifier = Modifier
) {
    DeviceTypeIcon(
        kind = icon,
        tint = tint,
        modifier = modifier
    )
}

package com.harold.tvremote

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Pure helper determining whether a connection/discovery status represents an active in-flight
 * operation that should render an animated connecting/scanning indicator.
 */
internal fun isActiveConnectionStatus(status: String, connected: Boolean): Boolean {
    if (connected) return false
    val normalized = status.trim().lowercase()
    if (normalized.isEmpty()) return false
    return normalized.contains("connecting") ||
        normalized.contains("scanning") ||
        normalized.contains("discovering") ||
        normalized.contains("searching") ||
        normalized.contains("syncing") ||
        normalized.contains("pairing") ||
        normalized.contains("preparing") ||
        normalized.contains("sending") ||
        normalized.contains("transferring")
}

/**
 * Theme-aware circular progress ring supporting both indeterminate spinning/pulsing animation
 * (`progress == null`) and smooth determinate progress (`progress in 0f..1f`).
 */
@Composable
fun DeckoraAnimatedProgressRing(
    modifier: Modifier = Modifier,
    progress: Float? = null,
    accent: Color = Accent,
    size: Dp = 24.dp,
    strokeWidth: Dp = 2.6.dp
) {
    val palette = LocalTvPalette.current
    val trackColor = palette.keyBase
    val animatedProgress by animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 220),
        label = "ringProgress"
    )
    val transition = rememberInfiniteTransition(label = "ringInfinite")
    val spinAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ringSpin"
    )
    val sweepPulse by transition.animateFloat(
        initialValue = 75f,
        targetValue = 165f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ringSweepPulse"
    )

    Canvas(modifier = modifier.size(size)) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
        if (progress != null) {
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = 360f * animatedProgress,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        } else {
            drawArc(
                color = accent,
                startAngle = spinAngle - 90f,
                sweepAngle = sweepPulse,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * Theme-aware horizontal progress bar supporting both indeterminate sweep (`progress == null`)
 * and smooth determinate progress (`progress in 0f..1f`).
 */
@Composable
fun DeckoraAnimatedProgressBar(
    modifier: Modifier = Modifier,
    progress: Float? = null,
    accent: Color = Accent,
    height: Dp = 6.dp
) {
    val palette = LocalTvPalette.current
    val trackColor = palette.keyBase
    val animatedProgress by animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 220),
        label = "barProgress"
    )
    val transition = rememberInfiniteTransition(label = "barInfinite")
    val sweepFraction by transition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "barSweep"
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(50))
    ) {
        val radius = CornerRadius(this.size.height / 2f, this.size.height / 2f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = this.size,
            cornerRadius = radius
        )
        if (progress != null) {
            val fillWidth = (this.size.width * animatedProgress).coerceIn(0f, this.size.width)
            if (fillWidth > 0f) {
                drawRoundRect(
                    color = accent,
                    topLeft = Offset.Zero,
                    size = Size(fillWidth, this.size.height),
                    cornerRadius = radius
                )
            }
        } else {
            val segWidth = this.size.width * 0.35f
            val startX = (this.size.width * sweepFraction).coerceIn(0f, this.size.width)
            val endX = (this.size.width * sweepFraction + segWidth).coerceIn(0f, this.size.width)
            val visibleWidth = (endX - startX).coerceAtLeast(0f)
            if (visibleWidth > 0f) {
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(startX, 0f),
                    size = Size(visibleWidth, this.size.height),
                    cornerRadius = radius
                )
            }
        }
    }
}

/**
 * Reusable animated progress banner for discovery, clipboard/screenshot sync, APK preparation,
 * and async operations. Renders nothing when [active] is false.
 */
@Composable
fun DeckoraAnimatedProgressBanner(
    title: String,
    detail: String,
    active: Boolean,
    progress: Float? = null,
    accent: Color = Accent,
    modifier: Modifier = Modifier
) {
    if (!active) return

    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(16.dp)
    val borderColor = lerp(palette.borderSubtle, accent, 0.45f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(DeckoraTestTags.PROGRESS_BANNER)
            .clip(shape)
            .background(palette.panelElevated, shape)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            DeckoraAnimatedProgressRing(
                progress = progress,
                accent = accent,
                size = 26.dp,
                strokeWidth = 2.8.dp
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    color = palette.textMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        color = palette.textDim,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (progress != null) {
                val pct = (progress.coerceIn(0f, 1f) * 100f).toInt()
                Badge3D(text = "$pct%", tone = accent)
            }
        }
        DeckoraAnimatedProgressBar(
            progress = progress,
            accent = accent,
            height = 6.dp
        )
    }
}

/**
 * Compact status indicator showing an animated spinning ring when [status] is actively connecting
 * or scanning, and a crisp status dot otherwise.
 */
@Composable
fun DeckoraConnectingBadge(
    status: String,
    connected: Boolean,
    modifier: Modifier = Modifier,
    accent: Color = Accent,
    isActive: Boolean? = null
) {
    val palette = LocalTvPalette.current
    val active = isActive ?: isActiveConnectionStatus(status, connected)
    val dotColor = when {
        connected -> palette.good
        status.startsWith("Failed", ignoreCase = true) ||
            status.startsWith("TV denied", ignoreCase = true) ||
            status.startsWith("No IR", ignoreCase = true) ||
            status.startsWith("Error", ignoreCase = true) ||
            status == "IR mode required" -> palette.danger
        else -> palette.warn
    }

    Row(
        modifier = modifier
            .testTag(DeckoraTestTags.CONNECTING_INDICATOR)
            .semantics { contentDescription = status },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (active) {
            DeckoraAnimatedProgressRing(
                progress = null,
                accent = accent,
                size = 14.dp,
                strokeWidth = 2.dp
            )
        } else {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(dotColor, CircleShape)
            )
        }
        Text(
            text = status,
            color = if (active) palette.textMain else palette.textDim,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Pure UI animated file/payload transfer progress card showing transport badge, percentage,
 * byte/speed detail, optional fallback notice, and Cancel action. Accepts primitive parameters
 * so it remains decoupled from transport enum definitions.
 */
@Composable
fun DeckoraTransferProgressCard(
    title: String,
    transportLabel: String,
    progress: Float?,
    detail: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    speedLabel: String = "",
    fallbackNotice: String = "",
    accent: Color = Accent,
    onCancel: (() -> Unit)? = null
) {
    if (!active) return

    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(18.dp)
    val borderColor = lerp(palette.borderSubtle, accent, 0.45f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(DeckoraTestTags.PROGRESS_BANNER)
            .clip(shape)
            .background(palette.panelElevated, shape)
            .border(1.dp, borderColor, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DeckoraAnimatedProgressRing(
                progress = progress,
                accent = accent,
                size = 28.dp,
                strokeWidth = 2.8.dp
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    color = palette.textMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        color = palette.textDim,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (transportLabel.isNotBlank()) {
                Badge3D(text = transportLabel, tone = accent)
            }
        }

        DeckoraAnimatedProgressBar(
            progress = progress,
            accent = accent,
            height = 7.dp
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val statusSummary = buildString {
                if (progress != null) {
                    append("${(progress.coerceIn(0f, 1f) * 100f).toInt()}%")
                } else {
                    append("Transferring…")
                }
                if (speedLabel.isNotBlank()) {
                    append(" · ")
                    append(speedLabel)
                }
            }
            Text(
                text = statusSummary,
                color = palette.textMain,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (onCancel != null) {
                Key3D(
                    label = "Cancel",
                    base = palette.danger,
                    faceHeight = 48.dp,
                    fontSize = 12.sp,
                    onClick = onCancel
                )
            }
        }

        if (fallbackNotice.isNotBlank()) {
            Text(
                text = fallbackNotice,
                color = palette.warn,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

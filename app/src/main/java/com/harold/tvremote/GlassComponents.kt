package com.harold.tvremote

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Clean solid themed scaffold background (no radial glow or glassmorphism backdrop).
 */
@Composable
fun GlassScaffoldBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BgTop)
    ) {
        content()
    }
}

/**
 * Solid circular Material 3 action button with >= 48dp touch target and crisp border.
 * (No glow shadow or frosted gradient.)
 */
@Composable
fun GlassCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    glowColor: Color? = null,
    accentFill: Boolean = false,
    contentDescription: String? = null,
    content: @Composable BoxScope.(iconTint: Color) -> Unit
) {
    val palette = LocalTvPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "circleBtnScale"
    )
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    val baseFill = if (accentFill) palette.accent else palette.panel
    val pressBlend = if (palette.isDark) Color.White else palette.textMain
    val fillColor = if (pressed) lerp(baseFill, pressBlend, 0.12f) else baseFill
    val iconTint = if (accentFill) palette.onAccent else palette.textMain
    val borderColor = when {
        pressed -> palette.accent
        glowColor != null -> lerp(palette.borderSubtle, glowColor, 0.55f)
        else -> palette.borderSubtle
    }

    Box(
        modifier = modifier
            .size(size.coerceAtLeast(48.dp))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(fillColor, CircleShape)
            .border(1.dp, borderColor, CircleShape)
            .semantics {
                if (!contentDescription.isNullOrBlank()) {
                    this.contentDescription = contentDescription
                }
            }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                Haptics.vibrateTap(context)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        content(iconTint)
    }
}

/**
 * Solid themed capsule selector pill (e.g. `Samsung · Wi-Fi`) with >= 48dp touch target.
 */
@Composable
fun GlassPillSelector(
    title: String,
    statusColor: Color,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    val palette = LocalTvPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.98f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "pillScale"
    )
    val shape = RoundedCornerShape(50)
    val pressBlend = if (palette.isDark) Color.White else palette.textMain
    val fillColor = if (pressed) lerp(palette.panel, pressBlend, 0.08f) else palette.panel

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(fillColor, shape)
            .border(1.dp, if (pressed) palette.accent else palette.borderSubtle, shape)
            .semantics {
                contentDescription = if (subtitle.isNullOrBlank()) {
                    "Active device: $title. Tap to switch"
                } else {
                    "Active device: $title, $subtitle. Tap to switch"
                }
            }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(statusColor, CircleShape)
        )
        Column(modifier = Modifier.widthIn(max = 180.dp)) {
            Text(
                text = title,
                color = TextMain,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = TextDim,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        GlassIconChevronRight(tint = TextDim, modifier = Modifier.size(14.dp))
    }
}

/**
 * Clean solid themed circular D-pad with 4 directional quadrants and a solid primary `OK` button.
 * (All radial halos, sweep-gradient glows, and frosted rims removed.)
 */
@Composable
fun GlowingCircularDPad(
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 216.dp
) {
    val palette = LocalTvPalette.current
    val outerFill = palette.panel
    val outerBorder = palette.borderSubtle
    val innerTrack = palette.outline
    val arrowColor = palette.textMain
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    fun trigger(action: () -> Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        Haptics.vibrateTap(context)
        action()
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            val outerR = this.size.minDimension * 0.48f

            // Solid circular surface
            drawCircle(
                color = outerFill,
                radius = outerR,
                center = c
            )

            // Crisp 1.5dp solid outer border
            drawCircle(
                color = outerBorder,
                radius = outerR,
                center = c,
                style = Stroke(width = 1.5.dp.toPx())
            )

            // Inner track ring separating directional pad from OK button
            drawCircle(
                color = innerTrack.copy(alpha = 0.45f),
                radius = outerR * 0.45f,
                center = c,
                style = Stroke(width = 1.dp.toPx())
            )

            // Directional chevrons (Up, Down, Left, Right)
            val chevronOffset = outerR * 0.71f
            val chSize = 7.dp.toPx()
            val stroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Up
            val upPath = Path().apply {
                moveTo(c.x - chSize, c.y - chevronOffset + chSize * 0.45f)
                lineTo(c.x, c.y - chevronOffset - chSize * 0.45f)
                lineTo(c.x + chSize, c.y - chevronOffset + chSize * 0.45f)
            }
            drawPath(upPath, color = arrowColor, style = stroke)

            // Down
            val downPath = Path().apply {
                moveTo(c.x - chSize, c.y + chevronOffset - chSize * 0.45f)
                lineTo(c.x, c.y + chevronOffset + chSize * 0.45f)
                lineTo(c.x + chSize, c.y + chevronOffset - chSize * 0.45f)
            }
            drawPath(downPath, color = arrowColor, style = stroke)

            // Left
            val leftPath = Path().apply {
                moveTo(c.x - chevronOffset + chSize * 0.45f, c.y - chSize)
                lineTo(c.x - chevronOffset - chSize * 0.45f, c.y)
                lineTo(c.x - chevronOffset + chSize * 0.45f, c.y + chSize)
            }
            drawPath(leftPath, color = arrowColor, style = stroke)

            // Right
            val rightPath = Path().apply {
                moveTo(c.x + chevronOffset - chSize * 0.45f, c.y - chSize)
                lineTo(c.x + chevronOffset + chSize * 0.45f, c.y)
                lineTo(c.x + chevronOffset - chSize * 0.45f, c.y + chSize)
            }
            drawPath(rightPath, color = arrowColor, style = stroke)
        }

        // 4 quadrant tap targets (>= 48dp guaranteed)
        val quadW = (size * 0.38f).coerceAtLeast(48.dp)
        val quadH = (size * 0.28f).coerceAtLeast(48.dp)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
                .size(quadW, quadH)
                .clip(CircleShape)
                .semantics { contentDescription = "Up" }
                .clickable(role = Role.Button) { trigger(onUp) }
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
                .size(quadW, quadH)
                .clip(CircleShape)
                .semantics { contentDescription = "Down" }
                .clickable(role = Role.Button) { trigger(onDown) }
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 8.dp)
                .size(quadH, quadW)
                .clip(CircleShape)
                .semantics { contentDescription = "Left" }
                .clickable(role = Role.Button) { trigger(onLeft) }
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 8.dp)
                .size(quadH, quadW)
                .clip(CircleShape)
                .semantics { contentDescription = "Right" }
                .clickable(role = Role.Button) { trigger(onRight) }
        )

        // Solid primary center OK button
        val okSize = (size * 0.35f).coerceAtLeast(56.dp)
        val okInteraction = remember { MutableInteractionSource() }
        val okPressed by okInteraction.collectIsPressedAsState()
        val okScale by animateFloatAsState(
            targetValue = if (okPressed) 0.93f else 1f,
            animationSpec = tween(durationMillis = 150),
            label = "okScale"
        )
        val pressBlend = if (palette.isDark) Color.White else palette.textMain
        val okFill = if (okPressed) lerp(palette.accent, pressBlend, 0.14f) else palette.accent

        Box(
            modifier = Modifier
                .size(okSize)
                .graphicsLayer {
                    scaleX = okScale
                    scaleY = okScale
                }
                .clip(CircleShape)
                .background(okFill, CircleShape)
                .border(1.dp, palette.outline, CircleShape)
                .semantics { contentDescription = "OK" }
                .clickable(interactionSource = okInteraction, indication = null, role = Role.Button) {
                    trigger(onOk)
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "OK",
                color = palette.onAccent,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/**
 * Solid themed vertical capsule rocker (`+` / label / `−`) for Volume and Channel controls.
 */
@Composable
fun GlassVerticalRocker(
    label: String,
    onUp: () -> Unit,
    onDown: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 200.dp
) {
    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(28.dp)
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    fun fire(action: () -> Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        Haptics.vibrateTap(context)
        action()
    }

    Column(
        modifier = modifier
            .height(height.coerceAtLeast(160.dp))
            .clip(shape)
            .background(palette.panel, shape)
            .border(1.dp, palette.borderSubtle, shape),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .semantics { contentDescription = "$label Up" }
                .clickable(role = Role.Button) { fire(onUp) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "+",
                color = TextMain,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 12.dp),
            thickness = 0.8.dp,
            color = BorderSubtle
        )
        Text(
            text = label,
            color = TextDim,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(vertical = 6.dp)
        )
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 12.dp),
            thickness = 0.8.dp,
            color = BorderSubtle
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .semantics { contentDescription = "$label Down" }
                .clickable(role = Role.Button) { fire(onDown) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "−",
                color = TextMain,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Primary top navigation strip placing **Remote**, **Touchpad**, and **Tools** first and
 * visually prominent, followed by secondary tabs (Apps). Horizontally scrollable at large font
 * scales so labels never clip, with >= 48dp touch targets and solid Material 3 surfaces.
 */
@Composable
fun DeckoraTopTabStrip(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    iconContent: @Composable (index: Int, tint: Color) -> Unit
) {
    val palette = LocalTvPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEachIndexed { index, label ->
            val isSelected = selectedIndex == index
            val isPrimaryEntry = index <= 2 // Remote, Touchpad & Tools are the primary entries
            val shape = RoundedCornerShape(14.dp)
            val bgColor = when {
                isSelected -> palette.primaryContainer
                isPrimaryEntry -> palette.panelElevated
                else -> palette.panel
            }
            val borderColor = when {
                isSelected -> palette.accent
                isPrimaryEntry -> palette.outline
                else -> palette.borderSubtle
            }
            val contentColor = if (isSelected) palette.onPrimaryContainer else palette.textMain

            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("${DeckoraTestTags.TOP_TAB_PREFIX}${label.lowercase()}")
                    .clip(shape)
                    .background(bgColor, shape)
                    .border(if (isSelected) 1.5.dp else 1.dp, borderColor, shape)
                    .semantics {
                        selected = isSelected
                        contentDescription = label
                    }
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = if (isPrimaryEntry) 14.dp else 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                iconContent(index, if (isSelected) palette.onPrimaryContainer else if (isPrimaryEntry) palette.accent else palette.textDim)
                Text(
                    text = label,
                    color = contentColor,
                    fontSize = if (isPrimaryEntry) 14.sp else 13.sp,
                    fontWeight = if (isSelected || isPrimaryEntry) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Grouped solid Material 3 section container for Settings and Tools.
 */
@Composable
fun GlassSettingsGroup(
    header: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = header.uppercase(),
            color = TextDim,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Card3D(
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(vertical = 4.dp, horizontal = 0.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
            content = content
        )
    }
}

@Composable
fun GlassSettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.8.dp,
        color = BorderSubtle
    )
}

/**
 * Interactive settings row with solid leading icon badge, >= 48dp height, title, subtitle,
 * value label, and trailing chevron or custom accessory.
 */
@Composable
fun GlassSettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    iconTint: Color? = null,
    icon: (@Composable (Color) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val palette = LocalTvPalette.current
    val resolvedTint = iconTint ?: palette.accent
    val rowModifier = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    } else {
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    }

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(palette.panelElevated, RoundedCornerShape(10.dp))
                    .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                icon(resolvedTint)
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = TextMain,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = TextDim,
                    fontSize = 12.sp
                )
            }
        }
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                color = TextDim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp)
            )
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null) {
            GlassIconChevronRight(tint = TextDim, modifier = Modifier.size(14.dp))
        }
    }
}

// ----- Vector Canvas Icons (zero external icon-pack dependency) -----

@Composable
fun ThemeModeIcon(mode: ThemeMode, tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (mode) {
            ThemeMode.LIGHT -> {
                val r = size.minDimension * 0.22f
                drawCircle(color = tint, radius = r, center = c, style = stroke)
                for (i in 0 until 8) {
                    val angle = i * (Math.PI / 4.0)
                    val sx = (c.x + cos(angle) * (size.minDimension * 0.33f)).toFloat()
                    val sy = (c.y + sin(angle) * (size.minDimension * 0.33f)).toFloat()
                    val ex = (c.x + cos(angle) * (size.minDimension * 0.44f)).toFloat()
                    val ey = (c.y + sin(angle) * (size.minDimension * 0.44f)).toFloat()
                    drawLine(tint, Offset(sx, sy), Offset(ex, ey), strokeWidth = 1.9.dp.toPx(), cap = StrokeCap.Round)
                }
            }
            ThemeMode.DARK -> {
                val r = size.minDimension * 0.35f
                drawArc(
                    color = tint,
                    startAngle = 35f,
                    sweepAngle = 250f,
                    useCenter = false,
                    topLeft = Offset(c.x - r, c.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = stroke
                )
                drawArc(
                    color = tint,
                    startAngle = 60f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(c.x - r * 0.55f, c.y - r * 0.85f),
                    size = Size(r * 1.45f, r * 1.45f),
                    style = stroke
                )
            }
            ThemeMode.SYSTEM -> {
                val r = size.minDimension * 0.36f
                drawCircle(color = tint, radius = r, center = c, style = stroke)
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(c.x - r, c.y - r),
                    size = Size(r * 2f, r * 2f)
                )
            }
        }
    }
}

@Composable
fun GlassIconPower(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.36f
        drawArc(
            color = tint,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(c.x - r, c.y - r),
            size = Size(r * 2, r * 2),
            style = stroke
        )
        drawLine(
            color = tint,
            start = Offset(c.x, c.y - r * 1.15f),
            end = Offset(c.x, c.y - r * 0.15f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun GlassIconCast(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.10f, h * 0.18f),
            size = Size(w * 0.80f, h * 0.56f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            style = stroke
        )
        drawArc(
            color = tint,
            startAngle = -90f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(-w * 0.10f, h * 0.52f),
            size = Size(w * 0.48f, h * 0.48f),
            style = stroke
        )
        drawCircle(color = tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.16f, h * 0.76f))
    }
}

@Composable
fun GlassIconBack(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(w * 0.56f, h * 0.24f)
            lineTo(w * 0.28f, h * 0.50f)
            lineTo(w * 0.56f, h * 0.76f)
        }
        drawPath(path, color = tint, style = stroke)
        drawLine(tint, Offset(w * 0.30f, h * 0.50f), Offset(w * 0.76f, h * 0.50f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

@Composable
fun GlassIconHome(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(w * 0.16f, h * 0.46f)
            lineTo(w * 0.50f, h * 0.18f)
            lineTo(w * 0.84f, h * 0.46f)
            lineTo(w * 0.84f, h * 0.82f)
            lineTo(w * 0.16f, h * 0.82f)
            close()
        }
        drawPath(path, color = tint, style = stroke)
    }
}

@Composable
fun GlassIconMenu(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = 2.dp.toPx()
        drawLine(tint, Offset(w * 0.22f, h * 0.30f), Offset(w * 0.78f, h * 0.30f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.22f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.22f, h * 0.70f), Offset(w * 0.78f, h * 0.70f), sw, StrokeCap.Round)
    }
}

@Composable
fun GlassIconMute(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val speaker = Path().apply {
            moveTo(w * 0.16f, h * 0.40f)
            lineTo(w * 0.32f, h * 0.40f)
            lineTo(w * 0.52f, h * 0.22f)
            lineTo(w * 0.52f, h * 0.78f)
            lineTo(w * 0.32f, h * 0.60f)
            lineTo(w * 0.16f, h * 0.60f)
            close()
        }
        drawPath(speaker, color = tint, style = stroke)
        drawLine(tint, Offset(w * 0.66f, h * 0.38f), Offset(w * 0.84f, h * 0.62f), 1.9.dp.toPx(), StrokeCap.Round)
        drawLine(tint, Offset(w * 0.84f, h * 0.38f), Offset(w * 0.66f, h * 0.62f), 1.9.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
fun GlassIconSource(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.14f, h * 0.22f),
            size = Size(w * 0.72f, h * 0.56f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            style = stroke
        )
        drawLine(tint, Offset(w * 0.28f, h * 0.50f), Offset(w * 0.62f, h * 0.50f), 1.8.dp.toPx(), StrokeCap.Round)
        val arrow = Path().apply {
            moveTo(w * 0.52f, h * 0.38f)
            lineTo(w * 0.64f, h * 0.50f)
            lineTo(w * 0.52f, h * 0.62f)
        }
        drawPath(arrow, color = tint, style = stroke)
    }
}

@Composable
fun GlassIconRewind(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val p1 = Path().apply {
            moveTo(w * 0.48f, h * 0.24f)
            lineTo(w * 0.16f, h * 0.50f)
            lineTo(w * 0.48f, h * 0.76f)
            close()
        }
        val p2 = Path().apply {
            moveTo(w * 0.84f, h * 0.24f)
            lineTo(w * 0.52f, h * 0.50f)
            lineTo(w * 0.84f, h * 0.76f)
            close()
        }
        drawPath(p1, color = tint)
        drawPath(p2, color = tint)
    }
}

@Composable
fun GlassIconPlay(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val p = Path().apply {
            moveTo(w * 0.28f, h * 0.20f)
            lineTo(w * 0.82f, h * 0.50f)
            lineTo(w * 0.28f, h * 0.80f)
            close()
        }
        drawPath(p, color = tint)
    }
}

@Composable
fun GlassIconPause(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.25f, h * 0.22f),
            size = Size(w * 0.18f, h * 0.56f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.57f, h * 0.22f),
            size = Size(w * 0.18f, h * 0.56f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
    }
}

@Composable
fun GlassIconFastForward(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val p1 = Path().apply {
            moveTo(w * 0.16f, h * 0.24f)
            lineTo(w * 0.48f, h * 0.50f)
            lineTo(w * 0.16f, h * 0.76f)
            close()
        }
        val p2 = Path().apply {
            moveTo(w * 0.52f, h * 0.24f)
            lineTo(w * 0.84f, h * 0.50f)
            lineTo(w * 0.52f, h * 0.76f)
            close()
        }
        drawPath(p1, color = tint)
        drawPath(p2, color = tint)
    }
}

@Composable
fun GlassIconChevronRight(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.34f, h * 0.20f)
            lineTo(w * 0.68f, h * 0.50f)
            lineTo(w * 0.34f, h * 0.80f)
        }
        drawPath(path, color = tint, style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun GlassIconWifi(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
        drawArc(tint, 225f, 90f, false, Offset(w * 0.10f, h * 0.22f), Size(w * 0.80f, h * 0.72f), style = stroke)
        drawArc(tint, 225f, 90f, false, Offset(w * 0.26f, h * 0.42f), Size(w * 0.48f, h * 0.44f), style = stroke)
        drawCircle(tint, radius = 1.8.dp.toPx(), center = Offset(w * 0.50f, h * 0.78f))
    }
}

@Composable
fun GlassIconPalette(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.36f
        drawCircle(tint, radius = r, center = c, style = Stroke(width = 1.8.dp.toPx()))
        drawCircle(tint, radius = 1.8.dp.toPx(), center = Offset(c.x - r * 0.35f, c.y - r * 0.2f))
        drawCircle(tint, radius = 1.8.dp.toPx(), center = Offset(c.x + r * 0.28f, c.y - r * 0.25f))
        drawCircle(tint, radius = 1.8.dp.toPx(), center = Offset(c.x + r * 0.22f, c.y + r * 0.30f))
    }
}

@Composable
fun GlassIconRotate(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.34f
        drawArc(tint, 30f, 290f, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = stroke)
        val tip = Offset(c.x + r * 0.9f, c.y - r * 0.25f)
        drawLine(tint, tip, Offset(tip.x - 4.dp.toPx(), tip.y - 2.dp.toPx()), 1.8.dp.toPx(), StrokeCap.Round)
        drawLine(tint, tip, Offset(tip.x - 1.dp.toPx(), tip.y + 4.dp.toPx()), 1.8.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
fun GlassIconInfo(tint: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier = modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.38f
        drawCircle(tint, radius = r, center = c, style = Stroke(width = 1.8.dp.toPx()))
        drawCircle(tint, radius = 1.4.dp.toPx(), center = Offset(c.x, c.y - r * 0.36f))
        drawLine(tint, Offset(c.x, c.y - r * 0.06f), Offset(c.x, c.y + r * 0.45f), 1.9.dp.toPx(), StrokeCap.Round)
    }
}

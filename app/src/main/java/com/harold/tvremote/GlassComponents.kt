package com.harold.tvremote

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Full-screen atmospheric glassmorphism backdrop with vertical base gradient and
 * subtle radial [AmbientGlow] aura matching the dark & light reference screens.
 */
@Composable
fun GlassScaffoldBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val bgTop = BgTop
    val bgBottom = BgBottom
    val glow = AmbientGlow
    val isDark = LocalTvPalette.current.isDark

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val topCenter = Offset(size.width * 0.5f, size.height * 0.14f)
            val topRadius = size.minDimension * 0.85f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glow, glow.copy(alpha = glow.alpha * 0.35f), Color.Transparent),
                    center = topCenter,
                    radius = topRadius
                ),
                radius = topRadius,
                center = topCenter
            )
            val bottomCenter = Offset(size.width * 0.82f, size.height * 0.88f)
            val bottomRadius = size.minDimension * 0.65f
            val bottomGlowAlpha = if (isDark) glow.alpha * 0.38f else glow.alpha * 0.55f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glow.copy(alpha = bottomGlowAlpha), Color.Transparent),
                    center = bottomCenter,
                    radius = bottomRadius
                ),
                radius = bottomRadius,
                center = bottomCenter
            )
        }
        content()
    }
}

/**
 * Circular frosted glass action button with specular top rim and optional [glowColor] aura.
 */
@Composable
fun GlassCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 50.dp,
    glowColor: Color? = null,
    accentFill: Boolean = false,
    contentDescription: String? = null,
    content: @Composable BoxScope.(iconTint: Color) -> Unit
) {
    val palette = LocalTvPalette.current
    val isDark = palette.isDark
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, label = "circleBtnScale")
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    val fillTop = if (accentFill) {
        resolveKeyFaceTop(palette.accent, palette, Color.White)
    } else {
        GlassSurfaceElevated
    }
    val fillBottom = if (accentFill) palette.accent else Panel
    val iconTint = if (accentFill) Color.White else TextMain
    val rimColor = glowColor?.copy(alpha = if (isDark) 0.65f else 0.55f) ?: GlassBorder
    val shadowColor = glowColor?.copy(alpha = if (isDark) 0.45f else 0.25f)
        ?: if (isDark) Color.Black.copy(alpha = 0.50f) else DepthShadow.copy(alpha = 0.70f)

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = if (glowColor != null) 12.dp else 6.dp,
                shape = CircleShape,
                ambientColor = shadowColor,
                spotColor = shadowColor
            )
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(fillTop, fillBottom)), CircleShape)
            .border(1.dp, rimColor, CircleShape)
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
 * Centered frosted capsule selector pill (e.g. `Samsung · Wi-Fi >`) for the Remote hero header.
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
    val isDark = palette.isDark
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, label = "pillScale")
    val shape = RoundedCornerShape(50)
    val shadowColor = if (isDark) Color.Black.copy(alpha = 0.45f) else DepthShadow.copy(alpha = 0.65f)

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(6.dp, shape, ambientColor = shadowColor, spotColor = shadowColor)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(GlassSurfaceElevated, Panel)), shape)
            .border(1.dp, GlassBorder, shape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(statusColor, CircleShape)
        )
        Column(modifier = Modifier.widthIn(max = 175.dp)) {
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
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        GlassIconChevronRight(tint = TextDim, modifier = Modifier.size(13.dp))
    }
}

/**
 * Reference-matched concentric circular D-pad with outer [DpadGlow] halo, 4-quadrant directional
 * navigation arrows, and glowing circular `OK` center button.
 */
@Composable
fun GlowingCircularDPad(
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onOk: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 218.dp
) {
    val palette = LocalTvPalette.current
    val isDark = palette.isDark
    val glow = palette.dpadGlow
    val outerTop = GlassSurfaceElevated
    val outerBottom = Panel
    val glassRim = GlassBorder
    val borderSubtle = palette.borderSubtle
    val arrowColor = TextMain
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
            val outerR = this.size.minDimension * 0.45f
            val haloR = this.size.minDimension * 0.52f

            // Ambient glowing halo behind the ring (burnt orange in dark, cool sapphire in light)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glow.copy(alpha = if (isDark) 0.46f else 0.24f),
                        glow.copy(alpha = if (isDark) 0.16f else 0.08f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = haloR
                ),
                radius = haloR,
                center = c
            )

            // Frosted outer disc
            drawCircle(
                brush = Brush.verticalGradient(listOf(outerTop, outerBottom)),
                radius = outerR,
                center = c
            )

            // Luminous glowing accent ring
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        glow.copy(alpha = if (isDark) 0.92f else 0.65f),
                        glow.copy(alpha = if (isDark) 0.48f else 0.28f),
                        glow.copy(alpha = if (isDark) 0.92f else 0.65f)
                    ),
                    center = c
                ),
                radius = outerR - 2.dp.toPx(),
                center = c,
                style = Stroke(width = if (isDark) 3.5.dp.toPx() else 2.2.dp.toPx())
            )

            // Crisp specular outer rim
            drawCircle(
                color = glassRim,
                radius = outerR,
                center = c,
                style = Stroke(width = 1.dp.toPx())
            )

            // Inner track groove separating direction ring from OK center
            drawCircle(
                color = borderSubtle,
                radius = outerR * 0.44f,
                center = c,
                style = Stroke(width = 1.dp.toPx())
            )

            // Directional chevrons (Up, Down, Left, Right)
            val chevronOffset = outerR * 0.69f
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

        // 4 quadrant tap targets positioned cleanly around OK
        val quadW = size * 0.36f
        val quadH = size * 0.27f
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
                .size(quadW, quadH)
                .clip(CircleShape)
                .semantics { contentDescription = "Up" }
                .clickable(role = Role.Button) { trigger(onUp) }
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .size(quadW, quadH)
                .clip(CircleShape)
                .semantics { contentDescription = "Down" }
                .clickable(role = Role.Button) { trigger(onDown) }
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 12.dp)
                .size(quadH, quadW)
                .clip(CircleShape)
                .semantics { contentDescription = "Left" }
                .clickable(role = Role.Button) { trigger(onLeft) }
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp)
                .size(quadH, quadW)
                .clip(CircleShape)
                .semantics { contentDescription = "Right" }
                .clickable(role = Role.Button) { trigger(onRight) }
        )

        // Glowing center OK button
        val okSize = size * 0.34f
        val okInteraction = remember { MutableInteractionSource() }
        val okPressed by okInteraction.collectIsPressedAsState()
        val okScale by animateFloatAsState(if (okPressed) 0.92f else 1f, label = "okScale")
        val okTop = resolveKeyFaceTop(palette.accent, palette, Color.White)

        Box(
            modifier = Modifier
                .size(okSize)
                .graphicsLayer {
                    scaleX = okScale
                    scaleY = okScale
                }
                .shadow(
                    elevation = 14.dp,
                    shape = CircleShape,
                    ambientColor = glow.copy(alpha = 0.65f),
                    spotColor = glow.copy(alpha = 0.65f)
                )
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(okTop, palette.accent)), CircleShape)
                .border(1.2.dp, Color.White.copy(alpha = if (isDark) 0.30f else 0.65f), CircleShape)
                .clickable(interactionSource = okInteraction, indication = null, role = Role.Button) {
                    trigger(onOk)
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "OK",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/**
 * Vertical frosted glass capsule rocker (`+` / label / `−`) flanking [GlowingCircularDPad]
 * for Volume and Channel controls.
 */
@Composable
fun GlassVerticalRocker(
    label: String,
    onUp: () -> Unit,
    onDown: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 196.dp
) {
    val palette = LocalTvPalette.current
    val isDark = palette.isDark
    val shape = RoundedCornerShape(30.dp)
    val shadowColor = if (isDark) Color.Black.copy(alpha = 0.50f) else DepthShadow.copy(alpha = 0.70f)
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    fun fire(action: () -> Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        Haptics.vibrateTap(context)
        action()
    }

    Column(
        modifier = modifier
            .height(height)
            .shadow(6.dp, shape, ambientColor = shadowColor, spotColor = shadowColor)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(GlassSurfaceElevated, Panel)), shape)
            .border(1.dp, GlassBorder, shape),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
        Text(
            text = label,
            color = TextDim,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
 * Frosted glassmorphic 6-tab bottom navigation bar preserving all TvRemote tabs.
 */
@Composable
fun GlassFloatingNavBar(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    iconContent: @Composable (index: Int, tint: Color) -> Unit
) {
    val palette = LocalTvPalette.current
    val isDark = palette.isDark
    val activeColor = if (isDark) palette.dpadGlow else palette.accent
    val pillBg = activeColor.copy(alpha = if (isDark) 0.18f else 0.12f)
    val pillBorder = activeColor.copy(alpha = if (isDark) 0.45f else 0.28f)
    val barShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 14.dp,
                shape = barShape,
                ambientColor = if (isDark) Color.Black else DepthShadow,
                spotColor = if (isDark) Color.Black else DepthShadow
            )
            .clip(barShape)
            .background(NavBarGlass)
            .border(1.dp, GlassBorder, barShape)
            .navigationBarsPadding()
            .padding(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, label ->
                val selected = selectedIndex == index
                val tint = if (selected) activeColor else TextDim
                val textColor = if (selected) TextMain else TextDim
                val itemShape = RoundedCornerShape(16.dp)
                val padV by animateDpAsState(if (selected) 6.dp else 5.dp, label = "navPad")

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(itemShape)
                        .then(
                            if (selected) {
                                Modifier
                                    .background(pillBg, itemShape)
                                    .border(1.dp, pillBorder, itemShape)
                            } else {
                                Modifier
                            }
                        )
                        .clickable { onSelect(index) }
                        .padding(vertical = padV, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    iconContent(index, tint)
                    Text(
                        text = label,
                        color = textColor,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Grouped glassmorphic section container matching Reference Image 2's Settings screen.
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
            letterSpacing = 1.sp,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        Card3D(
            cornerRadius = 22.dp,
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
 * Interactive settings row with leading frosted icon badge, title, optional subtitle,
 * optional value label, and trailing chevron or custom accessory.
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
    val resolvedTint = iconTint ?: if (palette.isDark) palette.dpadGlow else palette.accent
    val rowModifier = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    } else {
        modifier
            .fillMaxWidth()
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
                    .size(34.dp)
                    .background(
                        lerp(KeyBase, resolvedTint, if (palette.isDark) 0.16f else 0.12f),
                        RoundedCornerShape(10.dp)
                    )
                    .border(0.8.dp, resolvedTint.copy(alpha = 0.30f), RoundedCornerShape(10.dp)),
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

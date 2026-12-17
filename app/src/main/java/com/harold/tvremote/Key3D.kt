package com.harold.tvremote

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun resolveKeyLabelColor(resolvedBase: Color, palette: TvPalette): Color {
    val opaqueBase = compositeOverOpaque(resolvedBase, palette.bgBottom)
    val darkText = palette.onAccent
    val lightText = palette.textMain
    return if (wcagContrastRatio(darkText, opaqueBase) >= wcagContrastRatio(lightText, opaqueBase)) {
        darkText
    } else {
        lightText
    }
}

/**
 * Resolves the top specular gradient color of a [Key3D] button while capping white-lerp on
 * filled dark/colored buttons (`<= 0.12f` dark, `<= 0.14f` light) and enforcing >= 4.5:1 WCAG AA
 * contrast against [labelColor].
 */
internal fun resolveKeyFaceTop(
    resolvedBase: Color,
    palette: TvPalette,
    labelColor: Color
): Color {
    val opaqueBase = compositeOverOpaque(resolvedBase, palette.bgBottom)
    val initialMix = when {
        palette.isDark -> 0.12f
        labelColor == Color.White -> 0.14f
        else -> 0.34f
    }
    var mix = initialMix
    while (mix > 0f) {
        val candidate = lerp(resolvedBase, Color.White, mix)
        val opaqueCandidate = compositeOverOpaque(candidate, palette.bgBottom)
        if (wcagContrastRatio(labelColor, opaqueCandidate) >= 4.55 ||
            wcagContrastRatio(labelColor, opaqueBase) < 4.55
        ) {
            return candidate
        }
        mix = (mix - 0.02f).coerceAtLeast(0f)
    }
    return resolvedBase
}

internal fun resolveBadgeTextColor(tone: Color, palette: TvPalette): Color {
    val bgTop = lerp(tone.copy(alpha = if (palette.isDark) 0.24f else 0.16f), Color.White, 0.06f)
    val effectiveBg = compositeOverOpaque(bgTop, compositeOverOpaque(palette.panel, palette.bgBottom))
    val candidate = if (palette.isDark) {
        lerp(tone, Color.White, 0.55f)
    } else {
        lerp(tone, Color.Black, 0.25f)
    }
    if (wcagContrastRatio(candidate, effectiveBg) >= 4.5) return candidate
    return if (wcagContrastRatio(palette.textMain, effectiveBg) >= wcagContrastRatio(Color.White, effectiveBg)) {
        palette.textMain
    } else {
        Color.White
    }
}

/**
 * A raised glassmorphic key: translucent beveled face with specular rim highlight and subtle
 * bottom depth ledge. Pressing pushes the face down with haptic feedback.
 */
@Composable
fun Key3D(
    label: String,
    modifier: Modifier = Modifier,
    base: Color = Color.Unspecified,
    faceHeight: Dp = 54.dp,
    shape: Shape = RoundedCornerShape(16.dp),
    fontSize: TextUnit = 16.sp,
    onClick: () -> Unit
) {
    val palette = LocalTvPalette.current
    val resolvedBase = if (base == Color.Unspecified) KeyBase else base
    val isDark = palette.isDark
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val depth = 4.dp
    val travel by animateDpAsState(if (pressed) depth else 0.dp, label = "keyTravel")
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    val labelColor = resolveKeyLabelColor(resolvedBase, palette)
    val faceTop = resolveKeyFaceTop(resolvedBase, palette, labelColor)
    val sideColor = if (isDark) {
        lerp(resolvedBase, Color.Black, 0.58f).copy(alpha = 0.92f)
    } else {
        lerp(resolvedBase, DepthShadow, 0.55f)
    }
    val rimBrush = Brush.verticalGradient(
        listOf(
            if (isDark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.92f),
            if (isDark) Color.White.copy(alpha = 0.06f) else palette.borderSubtle
        )
    )

    Box(modifier = modifier.height(faceHeight + depth)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(faceHeight)
                .offset(y = depth)
                .background(sideColor, shape)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(faceHeight)
                .offset(y = travel)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(faceTop, resolvedBase)), shape)
                .border(1.dp, rimBrush, shape)
                .clickable(interactionSource = interaction, indication = null) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    Haptics.vibrateTap(context)
                    onClick()
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = labelColor,
                fontSize = fontSize,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
    }
}

/**
 * Frosted glassmorphic card surface with specular top-left rim highlight, translucent gradient,
 * and soft ambient depth shadow.
 */
@Composable
fun Card3D(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    elevated: Boolean = false,
    accentBorder: Color? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(10.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val palette = LocalTvPalette.current
    val isDark = palette.isDark
    val topColor = if (elevated) GlassSurfaceElevated else GlassSurface
    val bottomColor = if (elevated) PanelElevated else Panel
    val rimBrush = Brush.verticalGradient(
        listOf(
            accentBorder ?: RimHighlight,
            accentBorder?.copy(alpha = 0.40f) ?: BorderSubtle
        )
    )
    val shadowColor = if (isDark) Color.Black.copy(alpha = 0.55f) else DepthShadow.copy(alpha = 0.65f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (elevated) 10.dp else 6.dp,
                shape = shape,
                ambientColor = shadowColor,
                spotColor = shadowColor
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.verticalGradient(listOf(topColor, bottomColor)), shape)
                .border(1.dp, rimBrush, shape)
                .padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content
        )
    }
}

/**
 * Compact glassmorphic status/count badge pill with contrast-verified label color.
 */
@Composable
fun Badge3D(
    text: String,
    modifier: Modifier = Modifier,
    tone: Color = Accent,
    textColor: Color? = null
) {
    val palette = LocalTvPalette.current
    val isDark = palette.isDark
    val pillShape = RoundedCornerShape(50)
    val bgTop = lerp(tone.copy(alpha = if (isDark) 0.24f else 0.16f), Color.White, 0.06f)
    val bgBottom = tone.copy(alpha = if (isDark) 0.14f else 0.10f)
    val resolvedTextColor = textColor ?: resolveBadgeTextColor(tone, palette)

    Box(
        modifier = modifier
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)), pillShape)
            .border(1.dp, tone.copy(alpha = 0.45f), pillShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = resolvedTextColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

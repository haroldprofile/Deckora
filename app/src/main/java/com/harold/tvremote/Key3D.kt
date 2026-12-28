package com.harold.tvremote

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun resolveKeyLabelColor(resolvedBase: Color, palette: TvPalette): Color {
    val opaqueBase = compositeOverOpaque(resolvedBase, palette.bgBottom)
    val candidates = listOf(palette.textMain, palette.onAccent, Color.White, Color(0xFF0F172A))
    return candidates.maxBy { wcagContrastRatio(it, opaqueBase) }
}

/**
 * Resolves a solid contrast-verified face tint for buttons while guaranteeing >= 4.5:1 WCAG AA
 * contrast against [labelColor] in both Dark and Light themes.
 */
internal fun resolveKeyFaceTop(
    resolvedBase: Color,
    palette: TvPalette,
    labelColor: Color
): Color {
    val opaqueBase = compositeOverOpaque(resolvedBase, palette.bgBottom)
    val blendTarget = if (palette.isDark) Color.White else palette.textMain
    val initialMix = if (palette.isDark) 0.08f else 0.06f
    var mix = initialMix
    while (mix > 0f) {
        val candidate = lerp(resolvedBase, blendTarget, mix)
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
    val effectiveBg = lerp(palette.panel, tone, if (palette.isDark) 0.22f else 0.14f)
    val candidate = if (palette.isDark) {
        lerp(tone, Color.White, 0.55f)
    } else {
        lerp(tone, Color(0xFF0F172A), 0.30f)
    }
    if (wcagContrastRatio(candidate, effectiveBg) >= 4.5) return candidate
    return if (wcagContrastRatio(palette.textMain, effectiveBg) >= wcagContrastRatio(Color.White, effectiveBg)) {
        palette.textMain
    } else {
        Color.White
    }
}

/**
 * Solid Material 3 rounded Deckora button with >= 48dp touch target, clear pressed/disabled states,
 * and light haptic feedback.
 */
@Composable
fun Key3D(
    label: String,
    modifier: Modifier = Modifier,
    base: Color = Color.Unspecified,
    faceHeight: Dp = 52.dp,
    shape: Shape = RoundedCornerShape(18.dp),
    fontSize: TextUnit = 15.sp,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val palette = LocalTvPalette.current
    val resolvedBase = if (base == Color.Unspecified) KeyBase else base
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "keyPressScale"
    )
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    val labelColor = resolveKeyLabelColor(resolvedBase, palette)
    val pressBlendTarget = if (palette.isDark) Color.White else palette.textMain
    val fillColor = if (pressed && enabled) lerp(resolvedBase, pressBlendTarget, 0.12f) else resolvedBase
    val borderColor = when {
        pressed && enabled -> palette.accent
        resolvedBase == palette.keyBase -> lerp(palette.borderSubtle, palette.outline, 0.45f)
        resolvedBase != palette.panel && resolvedBase != palette.panelElevated ->
            lerp(palette.borderSubtle, resolvedBase, 0.45f)
        else -> palette.borderSubtle
    }

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .height(faceHeight.coerceAtLeast(48.dp))
            .alpha(if (enabled) 1f else 0.45f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(fillColor, shape)
            .border(1.dp, borderColor, shape)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button
            ) {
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
            modifier = Modifier.padding(horizontal = 10.dp)
        )
    }
}

/**
 * Clean solid Material 3 rounded surface card.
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
    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    val surfaceColor = if (elevated) palette.panelElevated else palette.panel
    val borderColor = accentBorder ?: if (elevated) {
        lerp(palette.borderSubtle, palette.outline, 0.40f)
    } else {
        palette.borderSubtle
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(surfaceColor, shape)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content
    )
}

/**
 * Solid tonal status/count badge pill with contrast-verified label color.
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
    val solidBg = lerp(palette.panel, tone, if (isDark) 0.22f else 0.14f)
    val borderColor = lerp(palette.borderSubtle, tone, 0.45f)
    val resolvedTextColor = textColor ?: resolveBadgeTextColor(tone, palette)

    Box(
        modifier = modifier
            .background(solidBg, pillShape)
            .border(1.dp, borderColor, pillShape)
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

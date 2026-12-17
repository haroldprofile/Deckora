package com.harold.tvremote

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun IrSetupScreen(vm: RemoteViewModel) {
    val state = vm.irSetupState ?: return

    BackHandler {
        vm.goBackIrSetup()
    }

    val stepNumber = when (state.step) {
        IrSetupStep.CATEGORY -> 1
        IrSetupStep.BRAND -> 2
        IrSetupStep.TEST_TEMPLATE -> 3
    }
    val stepTitle = when (state.step) {
        IrSetupStep.CATEGORY -> "Choose appliance"
        IrSetupStep.BRAND -> "${state.category.label} brands"
        IrSetupStep.TEST_TEMPLATE -> "Test template"
    }

    GlassScaffoldBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card3D(
                elevated = true,
                cornerRadius = 20.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Key3D(
                        label = if (state.step == IrSetupStep.CATEGORY) "Close" else "Back",
                        modifier = Modifier.width(78.dp),
                        faceHeight = 38.dp,
                        fontSize = 13.sp
                    ) {
                        vm.goBackIrSetup()
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stepTitle,
                            color = TextMain,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Badge3D(text = "Step $stepNumber / 3", tone = Accent)
                    }
                    Key3D(
                        label = "Done",
                        modifier = Modifier.width(72.dp),
                        base = KeyBase,
                        faceHeight = 38.dp,
                        fontSize = 13.sp
                    ) {
                        vm.closeIrSetup()
                    }
                }
            }

            when (state.step) {
                IrSetupStep.CATEGORY -> CategoryStepView(
                    selectedCategory = state.category,
                    onSelectCategory = { vm.selectIrSetupCategory(it) }
                )
                IrSetupStep.BRAND -> BrandStepView(
                    state = state,
                    onSearchChange = { vm.updateIrSetupSearch(it) },
                    onSelectBrand = { vm.selectIrSetupBrand(it) }
                )
                IrSetupStep.TEST_TEMPLATE -> TestTemplateStepView(
                    vm = vm,
                    state = state
                )
            }
        }
    }
}

@Composable
private fun CategoryStepView(
    selectedCategory: ApplianceCategory,
    onSelectCategory: (ApplianceCategory) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Select the appliance type you want to control with your IR blaster.",
            color = TextDim,
            fontSize = 13.sp
        )

        ApplianceCategory.values().toList().chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                pair.forEach { category ->
                    val brandsCount = remember(category) { IrDatabase.brandGroupsFor(category).size }
                    val templatesCount = remember(category) { IrDatabase.profilesFor(category).size }
                    CategoryCard3D(
                        category = category,
                        subtitle = "$brandsCount brands · $templatesCount templates",
                        selected = category == selectedCategory,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelectCategory(category) }
                    )
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun CategoryCard3D(
    category: ApplianceCategory,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val isDark = LocalTvPalette.current.isDark
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val depth = 6.dp
    val travel by animateDpAsState(if (pressed) depth else 0.dp, label = "catCardTravel")
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val shape = RoundedCornerShape(22.dp)

    val faceBase = if (selected) lerp(GlassSurfaceElevated, Accent, if (isDark) 0.22f else 0.12f) else GlassSurface
    val faceTop = lerp(faceBase, Color.White, if (isDark) 0.08f else 0.30f)
    val sideColor = lerp(faceBase, Color.Black, if (isDark) 0.50f else 0.16f)
    val borderColor = if (selected) DpadGlow else GlassBorder
    val iconColor = if (selected) DpadGlow else TextMain
    val cardHeight = 148.dp

    Box(modifier = modifier.height(cardHeight + depth)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(cardHeight)
                .offset(y = depth)
                .background(sideColor, shape)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(cardHeight)
                .offset(y = travel)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(faceTop, faceBase)), shape)
                .border(if (selected) 1.5.dp else 1.dp, borderColor, shape)
                .clickable(interactionSource = interaction, indication = null) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    Haptics.vibrateTap(context)
                    onClick()
                }
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Appliance3DIcon(
                category = category,
                tint = iconColor,
                accent = AccentText,
                modifier = Modifier.size(54.dp)
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = category.label,
                    color = TextMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = TextDim,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BrandStepView(
    state: IrSetupUiState,
    onSearchChange: (String) -> Unit,
    onSelectBrand: (String) -> Unit
) {
    val allGroups = remember(state.category) { IrDatabase.brandGroupsFor(state.category) }
    val filtered = remember(state.category, state.brandSearch) {
        IrSetupReducer.filteredBrands(state)
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = state.brandSearch,
            onValueChange = onSearchChange,
            label = { Text("Search brand (${allGroups.size} available)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (filtered.isEmpty()) {
                Card3D(elevated = false) {
                    Text(
                        text = "No brands match \"${state.brandSearch.trim()}\" in ${state.category.label}.",
                        color = TextDim,
                        fontSize = 14.sp
                    )
                }
            } else {
                filtered.forEach { (brandGroup, templates) ->
                    BrandRow3D(
                        brandGroup = brandGroup,
                        templateCount = templates.size,
                        onClick = { onSelectBrand(brandGroup) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun BrandRow3D(
    brandGroup: String,
    templateCount: Int,
    onClick: () -> Unit
) {
    val isDark = LocalTvPalette.current.isDark
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val depth = 4.dp
    val travel by animateDpAsState(if (pressed) depth else 0.dp, label = "brandRowTravel")
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val shape = RoundedCornerShape(18.dp)
    val rowHeight = 58.dp

    val topColor = lerp(PanelElevated, Color.White, if (isDark) 0.06f else 0.30f)
    val sideColor = lerp(Panel, Color.Black, if (isDark) 0.45f else 0.20f)

    Box(modifier = Modifier.fillMaxWidth().height(rowHeight + depth)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight)
                .offset(y = depth)
                .background(sideColor, shape)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight)
                .offset(y = travel)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(topColor, Panel)), shape)
                .border(1.dp, RimHighlight, shape)
                .clickable(interactionSource = interaction, indication = null) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    Haptics.vibrateTap(context)
                    onClick()
                }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = brandGroup,
                color = TextMain,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Badge3D(text = "$templateCount templates", tone = Accent)
            Text(
                text = ">",
                color = TextDim,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun TestTemplateStepView(
    vm: RemoteViewModel,
    state: IrSetupUiState
) {
    val profile = IrSetupReducer.currentTemplate(state)
    val brandLabel = state.selectedBrandGroup ?: profile?.brand ?: state.category.label
    val progress = IrSetupReducer.progressLabel(state)

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card3D(elevated = true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "$brandLabel · ${state.category.label}",
                        color = TextMain,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = profile?.description ?: "No template description available.",
                        color = TextDim,
                        fontSize = 12.sp
                    )
                }
                Badge3D(text = progress, tone = Accent)
            }
            if (profile != null) {
                Text(
                    text = "Aim your IR blaster at the ${state.category.label.lowercase()} and test the buttons below. Use Previous or Next until it responds, then tap Save remote.",
                    color = TextDim,
                    fontSize = 12.sp
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (profile == null) {
                Card3D {
                    Text(
                        text = "No IR templates are available for $brandLabel in ${state.category.label}.",
                        color = Warn,
                        fontSize = 14.sp
                    )
                }
            } else {
                val actions = remember(state.category) {
                    IrSetupHelpers.testActionsFor(state.category)
                }
                Card3D {
                    Text(
                        text = "Test controls (${profile.brand})",
                        color = TextMain,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    actions.chunked(2).forEach { rowActions ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rowActions.forEach { action ->
                                val baseColor = when (action) {
                                    IrAction.POWER,
                                    IrAction.AC_POWER_TOGGLE,
                                    IrAction.FAN_POWER -> Danger
                                    IrAction.OK,
                                    IrAction.VOL_UP,
                                    IrAction.AC_TEMP_UP,
                                    IrAction.FAN_SPEED,
                                    IrAction.PLAY,
                                    IrAction.BRIGHTNESS_UP -> Accent
                                    else -> KeyBase
                                }
                                Key3D(
                                    label = action.label,
                                    modifier = Modifier.weight(1f),
                                    base = baseColor,
                                    faceHeight = 56.dp,
                                    fontSize = 15.sp
                                ) {
                                    vm.testIrProfileAction(profile, action)
                                }
                            }
                            if (rowActions.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Key3D(
                label = "Previous",
                modifier = Modifier.weight(1f),
                faceHeight = 48.dp,
                fontSize = 14.sp
            ) {
                vm.stepIrSetupTemplate(-1)
            }
            Key3D(
                label = "Next",
                modifier = Modifier.weight(1f),
                faceHeight = 48.dp,
                fontSize = 14.sp
            ) {
                vm.stepIrSetupTemplate(1)
            }
            Key3D(
                label = "Save remote",
                modifier = Modifier.weight(1.3f),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 14.sp
            ) {
                if (profile != null) {
                    vm.saveMatchedIrTemplate(profile)
                }
            }
        }
    }
}

@Composable
private fun Appliance3DIcon(
    category: ApplianceCategory,
    tint: Color,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val shadowTint = tint.copy(alpha = 0.25f)
        val fillTint = accent.copy(alpha = 0.20f)

        when (category) {
            ApplianceCategory.TV -> {
                // 3D depth backplate
                drawRoundRect(
                    color = shadowTint,
                    topLeft = Offset(w * 0.14f, h * 0.20f),
                    size = Size(w * 0.76f, h * 0.50f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                // Screen body
                drawRoundRect(
                    color = fillTint,
                    topLeft = Offset(w * 0.10f, h * 0.15f),
                    size = Size(w * 0.76f, h * 0.50f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.15f),
                    size = Size(w * 0.76f, h * 0.50f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    style = stroke
                )
                // Specular highlight bar
                drawLine(
                    color = tint.copy(alpha = 0.45f),
                    start = Offset(w * 0.20f, h * 0.26f),
                    end = Offset(w * 0.48f, h * 0.26f),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                // Stand
                drawLine(tint, Offset(w * 0.48f, h * 0.65f), Offset(w * 0.48f, h * 0.80f), strokeWidth = 2.4.dp.toPx())
                drawLine(tint, Offset(w * 0.28f, h * 0.82f), Offset(w * 0.68f, h * 0.82f), strokeWidth = 2.6.dp.toPx(), cap = StrokeCap.Round)
            }
            ApplianceCategory.AIR_CONDITIONER -> {
                // 3D split AC indoor unit
                drawRoundRect(
                    color = shadowTint,
                    topLeft = Offset(w * 0.12f, h * 0.22f),
                    size = Size(w * 0.80f, h * 0.34f),
                    cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx())
                )
                drawRoundRect(
                    color = fillTint,
                    topLeft = Offset(w * 0.08f, h * 0.18f),
                    size = Size(w * 0.80f, h * 0.34f),
                    cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx())
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.08f, h * 0.18f),
                    size = Size(w * 0.80f, h * 0.34f),
                    cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx()),
                    style = stroke
                )
                // Vent louver & LED
                drawLine(tint, Offset(w * 0.18f, h * 0.43f), Offset(w * 0.78f, h * 0.43f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(accent, radius = 2.2.dp.toPx(), center = Offset(w * 0.76f, h * 0.29f))
                // Cool air waves
                for (i in 0..2) {
                    val x = w * (0.28f + i * 0.20f)
                    val wave = Path().apply {
                        moveTo(x, h * 0.60f)
                        quadraticBezierTo(x - w * 0.06f, h * 0.70f, x, h * 0.80f)
                    }
                    drawPath(wave, color = accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                }
            }
            ApplianceCategory.FAN -> {
                val center = Offset(w * 0.50f, h * 0.40f)
                val radius = w * 0.28f
                drawCircle(color = shadowTint, radius = radius, center = Offset(center.x + 2.dp.toPx(), center.y + 2.dp.toPx()))
                drawCircle(color = fillTint, radius = radius, center = center)
                drawCircle(color = tint, radius = radius, center = center, style = stroke)
                drawCircle(color = tint, radius = 3.dp.toPx(), center = center)
                // Three blades
                for (i in 0..2) {
                    val angle = Math.toRadians((i * 120 - 90).toDouble())
                    val ex = (center.x + cos(angle) * radius * 0.78f).toFloat()
                    val ey = (center.y + sin(angle) * radius * 0.78f).toFloat()
                    drawLine(tint, center, Offset(ex, ey), strokeWidth = 2.6.dp.toPx(), cap = StrokeCap.Round)
                }
                // Stand & base
                drawLine(tint, Offset(w * 0.50f, h * 0.68f), Offset(w * 0.50f, h * 0.84f), strokeWidth = 2.4.dp.toPx())
                drawLine(tint, Offset(w * 0.28f, h * 0.85f), Offset(w * 0.72f, h * 0.85f), strokeWidth = 2.8.dp.toPx(), cap = StrokeCap.Round)
            }
            ApplianceCategory.AUDIO -> {
                // 3D Soundbar body
                drawRoundRect(
                    color = shadowTint,
                    topLeft = Offset(w * 0.12f, h * 0.36f),
                    size = Size(w * 0.80f, h * 0.32f),
                    cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                )
                drawRoundRect(
                    color = fillTint,
                    topLeft = Offset(w * 0.08f, h * 0.32f),
                    size = Size(w * 0.80f, h * 0.32f),
                    cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.08f, h * 0.32f),
                    size = Size(w * 0.80f, h * 0.32f),
                    cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                    style = stroke
                )
                // Speaker drivers
                drawCircle(tint, radius = 5.dp.toPx(), center = Offset(w * 0.25f, h * 0.48f), style = stroke)
                drawCircle(tint, radius = 5.dp.toPx(), center = Offset(w * 0.71f, h * 0.48f), style = stroke)
                drawCircle(accent, radius = 2.5.dp.toPx(), center = Offset(w * 0.48f, h * 0.48f))
            }
            ApplianceCategory.SET_TOP_BOX -> {
                // 3D STB box
                drawRoundRect(
                    color = shadowTint,
                    topLeft = Offset(w * 0.14f, h * 0.44f),
                    size = Size(w * 0.76f, h * 0.30f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                drawRoundRect(
                    color = fillTint,
                    topLeft = Offset(w * 0.10f, h * 0.40f),
                    size = Size(w * 0.76f, h * 0.30f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.40f),
                    size = Size(w * 0.76f, h * 0.30f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    style = stroke
                )
                // Display & LED
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.20f, h * 0.50f),
                    size = Size(w * 0.32f, h * 0.10f),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
                drawCircle(accent, radius = 2.5.dp.toPx(), center = Offset(w * 0.72f, h * 0.55f))
                // Signal arc above box
                drawArc(
                    color = accent,
                    startAngle = 225f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.34f, h * 0.18f),
                    size = Size(w * 0.28f, h * 0.22f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            ApplianceCategory.PROJECTOR -> {
                // 3D Projector body
                drawRoundRect(
                    color = shadowTint,
                    topLeft = Offset(w * 0.12f, h * 0.38f),
                    size = Size(w * 0.66f, h * 0.32f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                drawRoundRect(
                    color = fillTint,
                    topLeft = Offset(w * 0.08f, h * 0.34f),
                    size = Size(w * 0.66f, h * 0.32f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.08f, h * 0.34f),
                    size = Size(w * 0.66f, h * 0.32f),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    style = stroke
                )
                // Lens on right side of chassis
                val lensCenter = Offset(w * 0.54f, h * 0.50f)
                drawCircle(color = fillTint, radius = 7.dp.toPx(), center = lensCenter)
                drawCircle(color = tint, radius = 7.dp.toPx(), center = lensCenter, style = stroke)
                drawCircle(color = accent, radius = 2.8.dp.toPx(), center = lensCenter)
                // Projection light rays
                drawLine(accent, Offset(w * 0.78f, h * 0.44f), Offset(w * 0.92f, h * 0.32f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(accent, Offset(w * 0.78f, h * 0.50f), Offset(w * 0.94f, h * 0.50f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                drawLine(accent, Offset(w * 0.78f, h * 0.56f), Offset(w * 0.92f, h * 0.68f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            }
            ApplianceCategory.STREAMING -> {
                // Streaming box / hub
                drawRoundRect(
                    color = shadowTint,
                    topLeft = Offset(w * 0.22f, h * 0.26f),
                    size = Size(w * 0.60f, h * 0.54f),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                )
                drawRoundRect(
                    color = fillTint,
                    topLeft = Offset(w * 0.18f, h * 0.22f),
                    size = Size(w * 0.60f, h * 0.54f),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.18f, h * 0.22f),
                    size = Size(w * 0.60f, h * 0.54f),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                    style = stroke
                )
                // Play triangle inside
                val play = Path().apply {
                    moveTo(w * 0.42f, h * 0.38f)
                    lineTo(w * 0.60f, h * 0.49f)
                    lineTo(w * 0.42f, h * 0.60f)
                    close()
                }
                drawPath(play, color = accent)
                drawPath(play, color = tint, style = Stroke(width = 1.8.dp.toPx(), join = StrokeJoin.Round))
            }
            ApplianceCategory.DVD_BLURAY -> {
                // Optical disc
                val center = Offset(w * 0.50f, h * 0.42f)
                val radius = w * 0.26f
                drawCircle(color = shadowTint, radius = radius, center = Offset(center.x + 2.dp.toPx(), center.y + 2.dp.toPx()))
                drawCircle(color = fillTint, radius = radius, center = center)
                drawCircle(color = tint, radius = radius, center = center, style = stroke)
                drawCircle(color = accent, radius = radius * 0.26f, center = center, style = stroke)
                // Slim disc tray below
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.74f),
                    size = Size(w * 0.72f, h * 0.12f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    style = stroke
                )
            }
            ApplianceCategory.LED_LIGHTING -> {
                // LED bulb dome + rays + screw base
                val center = Offset(w * 0.50f, h * 0.44f)
                val radius = w * 0.22f
                drawCircle(color = shadowTint, radius = radius, center = Offset(center.x + 2.dp.toPx(), center.y + 2.dp.toPx()))
                drawCircle(color = fillTint, radius = radius, center = center)
                drawCircle(color = tint, radius = radius, center = center, style = stroke)
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.38f, h * 0.67f),
                    size = Size(w * 0.24f, h * 0.14f),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = stroke
                )
                // Glow rays
                for (deg in listOf(-135.0, -90.0, -45.0)) {
                    val rad = Math.toRadians(deg)
                    val sx = (center.x + cos(rad) * (radius + 4.dp.toPx())).toFloat()
                    val sy = (center.y + sin(rad) * (radius + 4.dp.toPx())).toFloat()
                    val ex = (center.x + cos(rad) * (radius + 10.dp.toPx())).toFloat()
                    val ey = (center.y + sin(rad) * (radius + 10.dp.toPx())).toFloat()
                    drawLine(accent, Offset(sx, sy), Offset(ex, ey), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
    }
}

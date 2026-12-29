package com.harold.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun AppliancePickerDialog(
    selectedOption: RemoteApplianceOption?,
    onSelectOption: (RemoteApplianceOption) -> Unit,
    onOpenIrWizard: () -> Unit,
    onOpenSavedDevices: () -> Unit,
    onDismiss: () -> Unit,
    onOpenCustomIr: () -> Unit = {}
) {
    val rotate180 = LocalRotateUi180.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .graphicsLayer { rotationZ = if (rotate180) 180f else 0f },
            contentAlignment = Alignment.Center
        ) {
            AppliancePickerDialogContent(
                selectedOption = selectedOption,
                onSelectOption = onSelectOption,
                onOpenIrWizard = onOpenIrWizard,
                onOpenSavedDevices = onOpenSavedDevices,
                onDismiss = onDismiss,
                onOpenCustomIr = onOpenCustomIr
            )
        }
    }
}

@Composable
fun AppliancePickerDialogContent(
    selectedOption: RemoteApplianceOption?,
    onSelectOption: (RemoteApplianceOption) -> Unit,
    onOpenIrWizard: () -> Unit,
    onOpenSavedDevices: () -> Unit,
    onDismiss: () -> Unit,
    onOpenCustomIr: () -> Unit = {}
) {
    val palette = LocalTvPalette.current
    val dialogShape = RoundedCornerShape(24.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 520.dp)
            .testTag(DeckoraTestTags.APPLIANCE_PICKER_DIALOG)
            .clip(dialogShape)
            .background(palette.panel, dialogShape)
            .border(1.dp, palette.borderSubtle, dialogShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Choose Appliance",
                    color = palette.textMain,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Switch remote layout for TVs, IR appliances, PCs, or phones",
                    color = palette.textDim,
                    fontSize = 12.sp
                )
            }
            Key3D(
                label = "Close",
                base = palette.keyBase,
                faceHeight = 48.dp,
                fontSize = 12.sp,
                onClick = onDismiss
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RemoteApplianceOption.values().toList().chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { option ->
                        val isSelected = selectedOption == option
                        ApplianceOptionCard(
                            option = option,
                            selected = isSelected,
                            onClick = { onSelectOption(option) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // Prominent Custom / Replicate IR entry with dedicated icon
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(palette.secondaryContainer, RoundedCornerShape(18.dp))
                .border(1.dp, palette.secondary, RoundedCornerShape(18.dp))
                .clickable(role = Role.Button, onClick = onOpenCustomIr)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.secondary, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                CustomIrVectorIcon(
                    iconId = "star",
                    tint = palette.onSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Custom / Replicate IR Remote",
                    color = palette.onSecondaryContainer,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Learn buttons from any physical remote & customize layout",
                    color = palette.onSecondaryContainer.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Key3D(
                label = "IR Brand Wizard",
                modifier = Modifier.weight(1f),
                base = palette.accent,
                faceHeight = 48.dp,
                fontSize = 13.sp,
                onClick = onOpenIrWizard
            )
            Key3D(
                label = "Saved Devices",
                modifier = Modifier.weight(1f),
                base = palette.keyBase,
                faceHeight = 48.dp,
                fontSize = 13.sp,
                onClick = onOpenSavedDevices
            )
        }
    }
}

@Composable
private fun ApplianceOptionCard(
    option: RemoteApplianceOption,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(16.dp)
    val bgColor = if (selected) palette.primaryContainer else palette.panelElevated
    val borderColor = if (selected) palette.accent else palette.borderSubtle
    val titleColor = if (selected) palette.onPrimaryContainer else palette.textMain
    val hintColor = if (selected) palette.onPrimaryContainer.copy(alpha = 0.85f) else palette.textDim
    val iconTint = if (selected) palette.onPrimaryContainer else palette.accent
    val iconBadgeBg = if (selected) palette.panel else palette.keyBase

    Column(
        modifier = modifier
            .heightIn(min = 92.dp)
            .testTag("${DeckoraTestTags.APPLIANCE_OPTION_PREFIX}${option.name.lowercase()}")
            .clip(shape)
            .background(bgColor, shape)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, shape)
            .semantics {
                this.selected = selected
                contentDescription = "${option.title}, ${option.hint}"
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBadgeBg, RoundedCornerShape(10.dp))
                    .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                ApplianceVectorIcon(
                    icon = option.iconKind,
                    tint = if (selected) palette.accent else iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            if (selected) {
                Badge3D(text = "Active", tone = palette.accent)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = option.title,
                color = titleColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = option.hint,
                color = hintColor,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 14.sp
            )
        }
    }
}

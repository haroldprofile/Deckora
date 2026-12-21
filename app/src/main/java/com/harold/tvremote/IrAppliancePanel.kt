package com.harold.tvremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun IrAppliancePanel(vm: RemoteViewModel) {
    when (vm.irCategory) {
        ApplianceCategory.AIR_CONDITIONER -> AcIrPanel(vm)
        ApplianceCategory.FAN -> FanIrPanel(vm)
        ApplianceCategory.AUDIO -> AudioIrPanel(vm)
        ApplianceCategory.SET_TOP_BOX -> SetTopBoxIrPanel(vm)
        ApplianceCategory.PROJECTOR -> ProjectorIrPanel(vm)
        ApplianceCategory.STREAMING -> StreamingIrPanel(vm)
        ApplianceCategory.DVD_BLURAY -> DvdBlurayIrPanel(vm)
        ApplianceCategory.LED_LIGHTING -> LedLightingIrPanel(vm)
        ApplianceCategory.TV -> Unit
    }
}

@Composable
private fun AcIrPanel(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    val targetShape = RoundedCornerShape(16.dp)
    Card3D(
        cornerRadius = 24.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card3D(
            cornerRadius = 18.dp,
            elevated = true,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Badge3D(
                        text = if (vm.acPowerOn) "Running" else "Standby",
                        tone = if (vm.acPowerOn) palette.good else palette.outline
                    )
                    Text(
                        text = "Mode: ${vm.acMode.label}  ·  Fan: ${vm.acFanSpeed.label}",
                        color = palette.textMain,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${vm.acTempC}°C",
                    color = palette.accentText,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D(
                label = if (vm.acPowerOn) "Power (On)" else "Power (Off)",
                modifier = Modifier.weight(1f),
                base = if (vm.acPowerOn) palette.good else palette.danger,
                faceHeight = 50.dp,
                fontSize = 13.sp
            ) { vm.toggleAcPower() }
            Key3D(
                label = "Mode: ${vm.acMode.label}",
                modifier = Modifier.weight(1f),
                base = palette.accent,
                faceHeight = 50.dp,
                fontSize = 13.sp
            ) { vm.cycleAcMode() }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Key3D("Temp −", Modifier.weight(1f), faceHeight = 50.dp, fontSize = 14.sp) {
                vm.adjustAcTemp(-1)
            }
            Column(
                modifier = Modifier
                    .weight(0.85f)
                    .heightIn(min = 50.dp)
                    .clip(targetShape)
                    .background(palette.panelElevated, targetShape)
                    .border(1.dp, palette.borderSubtle, targetShape)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("Target", color = palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text("${vm.acTempC}°C", color = palette.textMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Key3D("Temp +", Modifier.weight(1f), faceHeight = 50.dp, fontSize = 14.sp) {
                vm.adjustAcTemp(1)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D(
                label = "Fan: ${vm.acFanSpeed.label}",
                modifier = Modifier.weight(1.1f),
                faceHeight = 48.dp,
                fontSize = 13.sp
            ) { vm.cycleAcFanSpeed() }
            Key3D("Swing", Modifier.weight(0.95f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.AC_SWING)
            }
            Key3D("Timer", Modifier.weight(0.95f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.AC_TIMER)
            }
        }
    }
}

@Composable
private fun FanIrPanel(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    Card3D(
        cornerRadius = 24.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Power", Modifier.weight(1f), base = palette.danger, faceHeight = 52.dp) {
                vm.sendIrAction(IrAction.FAN_POWER)
            }
            Key3D("Speed", Modifier.weight(1f), base = palette.accent, faceHeight = 52.dp) {
                vm.sendIrAction(IrAction.FAN_SPEED)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Oscillate", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.FAN_OSCILLATE)
            }
            Key3D("Mode", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.FAN_MODE)
            }
            Key3D("Timer", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.FAN_TIMER)
            }
        }
    }
}

@Composable
private fun AudioIrPanel(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    Card3D(
        cornerRadius = 24.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Power", Modifier.weight(1f), base = palette.danger, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.POWER)
            }
            Key3D("Mute", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.MUTE)
            }
            Key3D("Source", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.SOURCE)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Vol −", Modifier.weight(1f), faceHeight = 52.dp) {
                vm.sendIrAction(IrAction.VOL_DOWN)
            }
            Key3D("Vol +", Modifier.weight(1f), base = palette.accent, faceHeight = 52.dp) {
                vm.sendIrAction(IrAction.VOL_UP)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D("<<", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 14.sp) {
                vm.sendIrAction(IrAction.REWIND)
            }
            Key3D("Play", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.PLAY)
            }
            Key3D("Pause", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.PAUSE)
            }
            Key3D(">>", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 14.sp) {
                vm.sendIrAction(IrAction.FAST_FORWARD)
            }
        }
    }
}

@Composable
private fun SetTopBoxIrPanel(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Power", Modifier.weight(1f), base = palette.danger, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.POWER)
            }
            Key3D("Mute", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.MUTE)
            }
            Key3D("Info", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.INFO)
            }
        }

        IrDPadCard(vm)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Card3D(
                modifier = Modifier.weight(1f),
                cornerRadius = 24.dp,
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("+", Modifier.fillMaxWidth(), faceHeight = 52.dp, fontSize = 22.sp) {
                    vm.sendIrAction(IrAction.VOL_UP)
                }
                Text(
                    text = "Volume",
                    color = palette.textDim,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Key3D("−", Modifier.fillMaxWidth(), faceHeight = 52.dp, fontSize = 22.sp) {
                    vm.sendIrAction(IrAction.VOL_DOWN)
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Key3D("Menu", Modifier.fillMaxWidth(), faceHeight = 48.dp, fontSize = 14.sp) {
                    vm.sendIrAction(IrAction.MENU)
                }
                Key3D("Back", Modifier.fillMaxWidth(), faceHeight = 48.dp, fontSize = 14.sp) {
                    vm.sendIrAction(IrAction.BACK)
                }
                Key3D("Home", Modifier.fillMaxWidth(), faceHeight = 48.dp, fontSize = 14.sp) {
                    vm.sendIrAction(IrAction.HOME)
                }
            }
            Card3D(
                modifier = Modifier.weight(1f),
                cornerRadius = 24.dp,
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("+", Modifier.fillMaxWidth(), faceHeight = 52.dp, fontSize = 22.sp) {
                    vm.sendIrAction(IrAction.CH_UP)
                }
                Text(
                    text = "Channel",
                    color = palette.textDim,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Key3D("−", Modifier.fillMaxWidth(), faceHeight = 52.dp, fontSize = 22.sp) {
                    vm.sendIrAction(IrAction.CH_DOWN)
                }
            }
        }
    }
}

@Composable
private fun ProjectorIrPanel(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Power", Modifier.weight(1f), base = palette.danger, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.POWER)
            }
            Key3D("Source", Modifier.weight(1f), base = palette.accent, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.SOURCE)
            }
            Key3D("Menu", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.MENU)
            }
        }

        IrDPadCard(vm)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D("Back", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.BACK)
            }
            Key3D("Vol −", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.VOL_DOWN)
            }
            Key3D("Vol +", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.VOL_UP)
            }
            Key3D("Mute", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.MUTE)
            }
        }
    }
}

@Composable
private fun StreamingIrPanel(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Power", Modifier.weight(1f), base = palette.danger, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.POWER)
            }
            Key3D("Home", Modifier.weight(1f), base = palette.accent, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.HOME)
            }
            Key3D("Back", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.BACK)
            }
        }

        IrDPadCard(vm)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D("<<", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 14.sp) {
                vm.sendIrAction(IrAction.REWIND)
            }
            Key3D("Play", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.PLAY)
            }
            Key3D("Pause", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.PAUSE)
            }
            Key3D(">>", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 14.sp) {
                vm.sendIrAction(IrAction.FAST_FORWARD)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Vol −", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.VOL_DOWN)
            }
            Key3D("Mute", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.MUTE)
            }
            Key3D("Vol +", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.VOL_UP)
            }
        }
    }
}

@Composable
private fun DvdBlurayIrPanel(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Power", Modifier.weight(1f), base = palette.danger, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.POWER)
            }
            Key3D("Eject", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.EJECT)
            }
            Key3D("Menu", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.MENU)
            }
        }

        Card3D(
            cornerRadius = 24.dp,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Key3D("Play", Modifier.weight(1f), base = palette.accent, faceHeight = 48.dp, fontSize = 13.sp) {
                    vm.sendIrAction(IrAction.PLAY)
                }
                Key3D("Pause", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                    vm.sendIrAction(IrAction.PAUSE)
                }
                Key3D("Stop", Modifier.weight(1f), base = palette.danger, faceHeight = 48.dp, fontSize = 13.sp) {
                    vm.sendIrAction(IrAction.STOP)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key3D("|<", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 14.sp) {
                    vm.sendIrAction(IrAction.PREV)
                }
                Key3D("<<", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 14.sp) {
                    vm.sendIrAction(IrAction.REWIND)
                }
                Key3D(">>", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 14.sp) {
                    vm.sendIrAction(IrAction.FAST_FORWARD)
                }
                Key3D(">|", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 14.sp) {
                    vm.sendIrAction(IrAction.NEXT)
                }
            }
        }

        IrDPadCard(vm)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Back", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.BACK)
            }
            Key3D("Home", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.HOME)
            }
            Key3D("Info", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.INFO)
            }
        }
    }
}

@Composable
private fun LedLightingIrPanel(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    Card3D(
        cornerRadius = 24.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Power", Modifier.weight(1f), base = palette.danger, faceHeight = 50.dp) {
                vm.sendIrAction(IrAction.POWER)
            }
            Key3D("Mode", Modifier.weight(1f), base = palette.accent, faceHeight = 50.dp) {
                vm.sendIrAction(IrAction.LED_MODE)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("Bright −", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.BRIGHTNESS_DOWN)
            }
            Key3D("Bright +", Modifier.weight(1f), base = palette.accent, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.BRIGHTNESS_UP)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D("Red", Modifier.weight(1f), base = palette.danger, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.LED_RED)
            }
            Key3D("Green", Modifier.weight(1f), base = palette.good, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.LED_GREEN)
            }
            Key3D("Blue", Modifier.weight(1f), base = palette.accent, faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.LED_BLUE)
            }
            Key3D("White", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 13.sp) {
                vm.sendIrAction(IrAction.LED_WHITE)
            }
        }
    }
}

@Composable
private fun IrDPadCard(vm: RemoteViewModel) {
    val palette = LocalTvPalette.current
    Card3D(
        cornerRadius = 28.dp,
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(modifier = Modifier.weight(1f))
            Key3D("▲", Modifier.weight(1f), faceHeight = 60.dp, fontSize = 20.sp) {
                vm.sendIrAction(IrAction.UP)
            }
            Spacer(modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key3D("◀", Modifier.weight(1f), faceHeight = 60.dp, fontSize = 20.sp) {
                vm.sendIrAction(IrAction.LEFT)
            }
            Key3D(
                "OK",
                Modifier.weight(1f),
                base = palette.accent,
                faceHeight = 60.dp,
                shape = RoundedCornerShape(30.dp),
                fontSize = 18.sp
            ) { vm.sendIrAction(IrAction.OK) }
            Key3D("▶", Modifier.weight(1f), faceHeight = 60.dp, fontSize = 20.sp) {
                vm.sendIrAction(IrAction.RIGHT)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(modifier = Modifier.weight(1f))
            Key3D("▼", Modifier.weight(1f), faceHeight = 60.dp, fontSize = 20.sp) {
                vm.sendIrAction(IrAction.DOWN)
            }
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

package com.harold.tvremote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

data class AdaptiveMediaActionSpec(
    val label: String,
    val action: String
)

object AdaptiveMediaControls {
    fun effectiveProfile(
        selected: MediaPlayerProfile,
        nowPlayingPlayer: String
    ): MediaPlayerProfile {
        if (selected != MediaPlayerProfile.AUTO) return selected
        val detected = MediaPlayerProfile.fromWireName(nowPlayingPlayer)
        return if (detected == MediaPlayerProfile.AUTO) MediaPlayerProfile.GENERIC else detected
    }

    fun actionsFor(profile: MediaPlayerProfile): List<AdaptiveMediaActionSpec> = when (profile) {
        MediaPlayerProfile.YOUTUBE -> listOf(
            AdaptiveMediaActionSpec("Seek −10s", "seek_back"),
            AdaptiveMediaActionSpec("Play/Pause", "play_pause"),
            AdaptiveMediaActionSpec("Seek +10s", "seek_fwd"),
            AdaptiveMediaActionSpec("Prev Video", "prev"),
            AdaptiveMediaActionSpec("Next Video", "next"),
            AdaptiveMediaActionSpec("Fullscreen", "fullscreen"),
            AdaptiveMediaActionSpec("Theater", "theater"),
            AdaptiveMediaActionSpec("Miniplayer", "miniplayer"),
            AdaptiveMediaActionSpec("Captions", "captions"),
            AdaptiveMediaActionSpec("Speed −", "speed_down"),
            AdaptiveMediaActionSpec("Speed +", "speed_up"),
            AdaptiveMediaActionSpec("Mute", "mute")
        )
        MediaPlayerProfile.NETFLIX -> listOf(
            AdaptiveMediaActionSpec("Seek −10s", "seek_back"),
            AdaptiveMediaActionSpec("Play/Pause", "play_pause"),
            AdaptiveMediaActionSpec("Seek +10s", "seek_fwd"),
            AdaptiveMediaActionSpec("Skip Intro", "skip_intro"),
            AdaptiveMediaActionSpec("Fullscreen", "fullscreen"),
            AdaptiveMediaActionSpec("Captions", "captions"),
            AdaptiveMediaActionSpec("Audio", "audio_track"),
            AdaptiveMediaActionSpec("Mute", "mute")
        )
        MediaPlayerProfile.VLC -> listOf(
            AdaptiveMediaActionSpec("Seek −10s", "seek_back"),
            AdaptiveMediaActionSpec("Play/Pause", "play_pause"),
            AdaptiveMediaActionSpec("Seek +10s", "seek_fwd"),
            AdaptiveMediaActionSpec("Prev", "prev"),
            AdaptiveMediaActionSpec("Next", "next"),
            AdaptiveMediaActionSpec("Stop", "stop"),
            AdaptiveMediaActionSpec("Fullscreen", "fullscreen"),
            AdaptiveMediaActionSpec("Subtitles", "captions"),
            AdaptiveMediaActionSpec("Audio Track", "audio_track"),
            AdaptiveMediaActionSpec("Aspect", "aspect_ratio"),
            AdaptiveMediaActionSpec("Speed −", "speed_down"),
            AdaptiveMediaActionSpec("Speed +", "speed_up")
        )
        MediaPlayerProfile.SPOTIFY -> listOf(
            AdaptiveMediaActionSpec("Prev", "prev"),
            AdaptiveMediaActionSpec("Play/Pause", "play_pause"),
            AdaptiveMediaActionSpec("Next", "next"),
            AdaptiveMediaActionSpec("Seek −5s", "seek_back"),
            AdaptiveMediaActionSpec("Seek +5s", "seek_fwd"),
            AdaptiveMediaActionSpec("Like", "like"),
            AdaptiveMediaActionSpec("Shuffle", "shuffle"),
            AdaptiveMediaActionSpec("Repeat", "repeat"),
            AdaptiveMediaActionSpec("Mute", "mute")
        )
        MediaPlayerProfile.GENERIC,
        MediaPlayerProfile.AUTO -> listOf(
            AdaptiveMediaActionSpec("Prev", "prev"),
            AdaptiveMediaActionSpec("Seek −10s", "seek_back"),
            AdaptiveMediaActionSpec("Play/Pause", "play_pause"),
            AdaptiveMediaActionSpec("Seek +10s", "seek_fwd"),
            AdaptiveMediaActionSpec("Next", "next"),
            AdaptiveMediaActionSpec("Stop", "stop"),
            AdaptiveMediaActionSpec("Fullscreen", "fullscreen"),
            AdaptiveMediaActionSpec("Mute", "mute")
        )
    }
}

data class ShortcutKeyChoice(val label: String, val usage: Int)

object ShortcutKeyCatalog {
    val keys: List<ShortcutKeyChoice> = buildList {
        for (c in 'A'..'Z') {
            add(ShortcutKeyChoice(c.toString(), 0x04 + (c - 'A')))
        }
        for (d in '1'..'9') {
            add(ShortcutKeyChoice(d.toString(), 0x1E + (d - '1')))
        }
        add(ShortcutKeyChoice("0", 0x27))
        for (f in 1..12) {
            add(ShortcutKeyChoice("F$f", 0x3A + (f - 1)))
        }
        add(ShortcutKeyChoice("Space", 0x2C))
        add(ShortcutKeyChoice("Enter", 0x28))
        add(ShortcutKeyChoice("Esc", 0x29))
        add(ShortcutKeyChoice("Tab", 0x2B))
        add(ShortcutKeyChoice("Bksp", 0x2A))
        add(ShortcutKeyChoice("Del", 0x4C))
        add(ShortcutKeyChoice("PgUp", 0x4B))
        add(ShortcutKeyChoice("PgDn", 0x4E))
        add(ShortcutKeyChoice("Up", 0x52))
        add(ShortcutKeyChoice("Down", 0x51))
        add(ShortcutKeyChoice("Left", 0x50))
        add(ShortcutKeyChoice("Right", 0x4F))
        add(ShortcutKeyChoice("-", 0x2D))
        add(ShortcutKeyChoice("=", 0x2E))
    }

    fun formatCombo(modifiers: Int, keyLabel: String): String {
        val parts = mutableListOf<String>()
        if ((modifiers and HidKeyMap.CTRL) != 0) parts.add("Ctrl")
        if ((modifiers and HidKeyMap.SHIFT) != 0) parts.add("Shift")
        if ((modifiers and HidKeyMap.ALT) != 0) parts.add("Alt")
        if ((modifiers and HidKeyMap.META) != 0) parts.add("Win")
        parts.add(keyLabel)
        return parts.joinToString("+")
    }
}

@Composable
private fun PcLinkNoticeCard(vm: RemoteViewModel) {
    if (vm.connectionMode == ConnectionMode.WIFI_INPUT && vm.connected) return
    Card3D(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        accentBorder = Warn.copy(alpha = 0.55f),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = if (vm.connectionMode != ConnectionMode.WIFI_INPUT) {
                "Connect in Wi-Fi Input mode for live Now Playing, Volume, Presenter notes/spotlight, App Launcher & Power controls."
            } else {
                "PC companion is ${vm.status}. Tap Connect when your PC receiver is running."
            },
            color = TextDim,
            fontSize = 12.sp
        )
        Key3D(
            label = if (vm.connectionMode == ConnectionMode.WIFI_INPUT) "Reconnect PC" else "Switch to Wi-Fi Input & Connect",
            modifier = Modifier.fillMaxWidth(),
            base = Accent,
            faceHeight = 40.dp,
            fontSize = 12.sp
        ) {
            vm.selectMode(ConnectionMode.WIFI_INPUT)
            vm.connect()
        }
    }
}

@Composable
fun MediaHtpcPanel(vm: RemoteViewModel) {
    val nowPlaying by vm.nowPlaying.collectAsState()
    val artworkBitmap by vm.nowPlayingArtworkBitmap.collectAsState()
    val volumeState by vm.volumeState.collectAsState()
    val selectedProfile by vm.selectedMediaProfile.collectAsState()
    val effectiveProfile = AdaptiveMediaControls.effectiveProfile(selectedProfile, nowPlaying.player)

    var sliderLevel by remember { mutableFloatStateOf(volumeState.level.toFloat()) }
    var draggingVolume by remember { mutableStateOf(false) }

    LaunchedEffect(volumeState.level) {
        if (!draggingVolume) {
            sliderLevel = volumeState.level.toFloat()
        }
    }

    LaunchedEffect(sliderLevel, draggingVolume) {
        if (draggingVolume) {
            delay(80L)
            vm.setPcVolume(level = sliderLevel.roundToInt().coerceIn(0, 100))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PcLinkNoticeCard(vm)

        // ----- Now Playing Card (Title, Artist, Album, Cover Art) -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, elevated = true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Now Playing",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Badge3D(
                    text = nowPlaying.appName.ifBlank { effectiveProfile.label },
                    tone = if (nowPlaying.status == "playing") Good else Accent
                )
                Badge3D(
                    text = nowPlaying.status.uppercase(),
                    tone = when (nowPlaying.status) {
                        "playing" -> Good
                        "paused" -> Warn
                        else -> TextDim
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val artShape = RoundedCornerShape(16.dp)
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(artShape)
                        .background(GlassSurface, artShape)
                        .border(1.dp, GlassBorder, artShape),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = artworkBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Cover art",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = effectiveProfile.label.take(2).uppercase(),
                            color = AccentText,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = nowPlaying.title.ifBlank { "Nothing playing on PC" },
                        color = TextMain,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (nowPlaying.artist.isNotBlank()) {
                        Text(
                            text = nowPlaying.artist,
                            color = TextDim,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (nowPlaying.album.isNotBlank()) {
                        Text(
                            text = nowPlaying.album,
                            color = TextDim,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Key3D(
                label = "Sync Now Playing",
                modifier = Modifier.fillMaxWidth(),
                faceHeight = 38.dp,
                fontSize = 12.sp
            ) {
                vm.requestNowPlaying()
            }
        }

        // ----- Adaptive Media Remote (YouTube / Netflix / VLC / Spotify / Generic) -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Adaptive Media Remote",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (selectedProfile == MediaPlayerProfile.AUTO) {
                        "Auto → ${effectiveProfile.label}"
                    } else {
                        selectedProfile.label
                    },
                    color = AccentText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            MediaPlayerProfile.values().toList().chunked(3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEach { profile ->
                        Key3D(
                            label = profile.label,
                            modifier = Modifier.weight(1f),
                            base = if (selectedProfile == profile) Accent else KeyBase,
                            faceHeight = 36.dp,
                            fontSize = 12.sp
                        ) {
                            vm.setSelectedMediaProfile(profile)
                        }
                    }
                    repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }

            val actions = AdaptiveMediaControls.actionsFor(effectiveProfile)
            actions.chunked(3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEach { spec ->
                        val isPrimary = spec.action == "play_pause"
                        Key3D(
                            label = spec.label,
                            modifier = Modifier.weight(1f),
                            base = if (isPrimary) Accent else KeyBase,
                            faceHeight = 42.dp,
                            fontSize = 12.sp
                        ) {
                            vm.sendMediaAction(spec.action, selectedProfile)
                        }
                    }
                    repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }

        // ----- PC System Volume Slider & Mute -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "PC System Volume",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Badge3D(
                    text = if (volumeState.muted) "MUTED · ${sliderLevel.roundToInt()}%" else "${sliderLevel.roundToInt()}%",
                    tone = if (volumeState.muted) Danger else Accent
                )
            }

            Slider(
                value = sliderLevel,
                onValueChange = {
                    draggingVolume = true
                    sliderLevel = it
                },
                onValueChangeFinished = {
                    draggingVolume = false
                    vm.setPcVolume(level = sliderLevel.roundToInt().coerceIn(0, 100))
                },
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(
                    thumbColor = DpadGlow,
                    activeTrackColor = Accent,
                    inactiveTrackColor = KeyBase
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "Vol −",
                    modifier = Modifier.weight(1f),
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    val next = (sliderLevel.roundToInt() - 5).coerceIn(0, 100)
                    sliderLevel = next.toFloat()
                    vm.setPcVolume(level = next)
                }
                Key3D(
                    label = if (volumeState.muted) "Unmute" else "Mute",
                    modifier = Modifier.weight(1f),
                    base = if (volumeState.muted) Danger else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    vm.setPcVolume(muted = !volumeState.muted)
                }
                Key3D(
                    label = "Vol +",
                    modifier = Modifier.weight(1f),
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    val next = (sliderLevel.roundToInt() + 5).coerceIn(0, 100)
                    sliderLevel = next.toFloat()
                    vm.setPcVolume(level = next)
                }
                Key3D(
                    label = "Sync",
                    modifier = Modifier.weight(0.8f),
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    vm.requestPcVolume()
                }
            }
        }

        // ----- HTPC / Media Center Couch Remote -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Text(
                text = "HTPC & Media Center Remote",
                color = TextMain,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Living-room TV-connected PC navigation, window switching & media shortcuts.",
                color = TextDim,
                fontSize = 12.sp
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                GlowingCircularDPad(
                    onUp = { vm.key(RemoteKey.UP) },
                    onDown = { vm.key(RemoteKey.DOWN) },
                    onLeft = { vm.key(RemoteKey.LEFT) },
                    onRight = { vm.key(RemoteKey.RIGHT) },
                    onOk = { vm.key(RemoteKey.OK) },
                    size = 192.dp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("Back", Modifier.weight(1f), faceHeight = 40.dp, fontSize = 12.sp) {
                    vm.key(RemoteKey.BACK)
                }
                Key3D("Home", Modifier.weight(1f), faceHeight = 40.dp, fontSize = 12.sp) {
                    vm.key(RemoteKey.HOME)
                }
                Key3D("Menu", Modifier.weight(1f), faceHeight = 40.dp, fontSize = 12.sp) {
                    vm.sendPcKey(PcKey.MENU_KEY)
                }
                Key3D("Info", Modifier.weight(1f), faceHeight = 40.dp, fontSize = 12.sp) {
                    vm.sendChar('i')
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("Fullscreen", Modifier.weight(1f), base = Accent, faceHeight = 40.dp, fontSize = 12.sp) {
                    vm.sendMediaAction("fullscreen", selectedProfile)
                }
                Key3D("Alt+Tab", Modifier.weight(1f), faceHeight = 40.dp, fontSize = 12.sp) {
                    vm.sendPcKey(PcKey.ALT_TAB)
                }
                Key3D("Close App", Modifier.weight(1f), base = Danger, faceHeight = 40.dp, fontSize = 12.sp) {
                    val altF4 = DefaultPcShortcuts.presets.first { it.id == "builtin_alt_f4" }
                    vm.sendCustomShortcut(altF4)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("Subtitles", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendMediaAction("captions", selectedProfile)
                }
                Key3D("Audio", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendMediaAction("audio_track", selectedProfile)
                }
                Key3D("PgUp", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendPcKey(PcKey.PAGE_UP)
                }
                Key3D("PgDn", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendPcKey(PcKey.PAGE_DOWN)
                }
            }
        }
    }
}

@Composable
fun PresenterPanel(vm: RemoteViewModel) {
    val slideInfo by vm.slideInfo.collectAsState()
    val spotlight by vm.spotlightState.collectAsState()
    val localNotes by vm.presenterNotes.collectAsState()
    val targetMinutes by vm.presenterTargetMinutes.collectAsState()

    var presenterMode by rememberSaveable { mutableStateOf("powerpoint") }
    var notesFontSp by rememberSaveable { mutableIntStateOf(15) }
    var timer by remember { mutableStateOf(PresenterTimerState(targetMinutes = targetMinutes)) }

    LaunchedEffect(targetMinutes) {
        timer = timer.withTargetMinutes(targetMinutes)
    }

    LaunchedEffect(timer.running) {
        while (timer.running) {
            delay(1_000L)
            timer = timer.tick(1)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PcLinkNoticeCard(vm)

        // ----- Slide Clicker (PowerPoint & Browser) -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, elevated = true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Presentation Clicker",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Badge3D(
                    text = if (slideInfo.totalSlides > 0) {
                        "Slide ${slideInfo.slideIndex} / ${slideInfo.totalSlides}"
                    } else if (slideInfo.inSlideshow) {
                        "SLIDESHOW"
                    } else {
                        "STANDBY"
                    },
                    tone = if (slideInfo.inSlideshow) Good else Accent
                )
            }

            if (slideInfo.title.isNotBlank()) {
                Text(
                    text = slideInfo.title,
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Mode Switcher: PowerPoint | Browser
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "PowerPoint",
                    modifier = Modifier.weight(1f),
                    base = if (presenterMode == "powerpoint") Accent else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 13.sp
                ) { presenterMode = "powerpoint" }
                Key3D(
                    label = "Browser",
                    modifier = Modifier.weight(1f),
                    base = if (presenterMode == "browser") Accent else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 13.sp
                ) { presenterMode = "browser" }
            }

            // Ergonomic Prev / Next primary clicker keys
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Key3D(
                    label = "◀ Prev Slide",
                    modifier = Modifier.weight(1f),
                    base = KeyBase,
                    faceHeight = 64.dp,
                    fontSize = 15.sp
                ) {
                    vm.sendPresentationAction(presenterMode, "prev")
                }
                Key3D(
                    label = "Next Slide ▶",
                    modifier = Modifier.weight(1.3f),
                    base = Accent,
                    faceHeight = 64.dp,
                    fontSize = 16.sp
                ) {
                    vm.sendPresentationAction(presenterMode, "next")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("Start", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendPresentationAction(presenterMode, "start")
                }
                Key3D("From Current", Modifier.weight(1.2f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendPresentationAction(presenterMode, "start_current")
                }
                Key3D("Exit", Modifier.weight(0.8f), base = Danger, faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendPresentationAction(presenterMode, "exit")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("Black Screen", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendPresentationAction(presenterMode, "black_screen")
                }
                Key3D("White Screen", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendPresentationAction(presenterMode, "white_screen")
                }
                Key3D("Sync", Modifier.weight(0.75f), faceHeight = 38.dp, fontSize = 12.sp) {
                    vm.sendPresentationAction(presenterMode, "sync")
                }
            }
        }

        // ----- Presenter Timer -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Presenter Timer",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Badge3D(
                    text = if (timer.isOvertime) "OVERTIME" else "Target ${timer.safeTargetMinutes}m",
                    tone = if (timer.isOvertime) Danger else if (timer.running) Good else Accent
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = timer.formattedElapsed,
                    color = if (timer.isOvertime) DangerText else TextMain,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold
                )
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = if (timer.isOvertime) "Overtime" else "Remaining",
                        color = TextDim,
                        fontSize = 11.sp
                    )
                    Text(
                        text = timer.formattedRemaining,
                        color = if (timer.isOvertime) DangerText else AccentText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = if (timer.running) "Pause" else "Start",
                    modifier = Modifier.weight(1.2f),
                    base = if (timer.running) Warn else Accent,
                    faceHeight = 42.dp,
                    fontSize = 13.sp
                ) {
                    timer = if (timer.running) timer.pause() else timer.start()
                }
                Key3D(
                    label = "Reset",
                    modifier = Modifier.weight(1f),
                    faceHeight = 42.dp,
                    fontSize = 13.sp
                ) {
                    timer = timer.reset()
                }
                Key3D("-5m", Modifier.weight(0.75f), faceHeight = 42.dp, fontSize = 12.sp) {
                    vm.setPresenterTargetMinutes(targetMinutes - 5)
                }
                Key3D("+5m", Modifier.weight(0.75f), faceHeight = 42.dp, fontSize = 12.sp) {
                    vm.setPresenterTargetMinutes(targetMinutes + 5)
                }
            }
        }

        // ----- Slide Notes Display -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Slide Notes",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Key3D("A−", Modifier.width(52.dp), faceHeight = 32.dp, fontSize = 12.sp) {
                    notesFontSp = (notesFontSp - 2).coerceIn(12, 24)
                }
                Key3D("A+", Modifier.width(52.dp), faceHeight = 32.dp, fontSize = 12.sp) {
                    notesFontSp = (notesFontSp + 2).coerceIn(12, 24)
                }
            }

            if (slideInfo.notes.isNotBlank()) {
                val boxShape = RoundedCornerShape(14.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(GlassSurface, boxShape)
                        .border(1.dp, Accent.copy(alpha = 0.45f), boxShape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "PC PowerPoint Speaker Notes",
                        color = AccentText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = slideInfo.notes,
                        color = TextMain,
                        fontSize = notesFontSp.sp
                    )
                }
            }

            OutlinedTextField(
                value = localNotes,
                onValueChange = { vm.setPresenterNotes(it) },
                label = { Text("Local speaker notes (saved on phone)") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // ----- On-Screen Spotlight & Laser Control -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            val palette = LocalTvPalette.current
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "On-Screen Spotlight & Laser",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Badge3D(
                    text = if (spotlight.enabled) spotlight.mode.uppercase() else "OFF",
                    tone = if (spotlight.enabled) Good else TextDim
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = if (spotlight.enabled) "Turn Off" else "Turn On",
                    modifier = Modifier.weight(1f),
                    base = if (spotlight.enabled) Danger else Accent,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    vm.sendSpotlight(enabled = !spotlight.enabled, mode = spotlight.mode)
                }
                Key3D(
                    label = "Spotlight",
                    modifier = Modifier.weight(1f),
                    base = if (spotlight.mode == "spotlight") Accent else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    vm.sendSpotlight(enabled = true, mode = "spotlight")
                }
                Key3D(
                    label = "Laser",
                    modifier = Modifier.weight(1f),
                    base = if (spotlight.mode == "laser") Accent else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    vm.sendSpotlight(enabled = true, mode = "laser")
                }
            }

            // Interactive Spotlight Touch Pad
            val padShape = RoundedCornerShape(18.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clipToBounds()
                    .clip(padShape)
                    .background(Brush.verticalGradient(listOf(GlassSurfaceElevated, Panel)), padShape)
                    .border(
                        width = if (spotlight.enabled) 1.5.dp else 1.dp,
                        color = if (spotlight.enabled) palette.dpadGlow else GlassBorder,
                        shape = padShape
                    )
                    .pointerInput(spotlight.mode, spotlight.radius, spotlight.opacity) {
                        detectTapGestures { offset ->
                            val w = size.width.coerceAtLeast(1)
                            val h = size.height.coerceAtLeast(1)
                            val nx = (offset.x / w).coerceIn(0f, 1f)
                            val ny = (offset.y / h).coerceIn(0f, 1f)
                            vm.sendSpotlight(
                                enabled = true,
                                mode = spotlight.mode,
                                x = nx,
                                y = ny,
                                radius = spotlight.radius,
                                opacity = spotlight.opacity
                            )
                        }
                    }
                    .pointerInput(spotlight.mode, spotlight.radius, spotlight.opacity) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val w = size.width.coerceAtLeast(1)
                            val h = size.height.coerceAtLeast(1)
                            val nx = (change.position.x / w).coerceIn(0f, 1f)
                            val ny = (change.position.y / h).coerceIn(0f, 1f)
                            vm.sendSpotlight(
                                enabled = true,
                                mode = spotlight.mode,
                                x = nx,
                                y = ny,
                                radius = spotlight.radius,
                                opacity = spotlight.opacity
                            )
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = spotlight.x.coerceIn(0f, 1f) * size.width
                    val cy = spotlight.y.coerceIn(0f, 1f) * size.height
                    drawLine(
                        color = palette.borderSubtle,
                        start = Offset(0f, size.height / 2f),
                        end = Offset(size.width, size.height / 2f),
                        strokeWidth = 1.dp.toPx()
                    )
                    drawLine(
                        color = palette.borderSubtle,
                        start = Offset(size.width / 2f, 0f),
                        end = Offset(size.width / 2f, size.height),
                        strokeWidth = 1.dp.toPx()
                    )
                    if (spotlight.mode == "laser") {
                        drawCircle(
                            color = Color(0xFFFF3B30).copy(alpha = 0.28f),
                            radius = 18.dp.toPx(),
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            color = Color(0xFFFF3B30),
                            radius = 6.dp.toPx(),
                            center = Offset(cx, cy)
                        )
                    } else {
                        val rPx = (spotlight.radius / 260f) * (size.minDimension * 0.28f)
                        drawCircle(
                            color = palette.dpadGlow.copy(alpha = 0.22f),
                            radius = rPx,
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            color = palette.dpadGlow,
                            radius = rPx,
                            center = Offset(cx, cy),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
                Text(
                    text = "Tap or drag to move ${spotlight.mode} (${(spotlight.x * 100).roundToInt()}%, ${(spotlight.y * 100).roundToInt()}%)",
                    color = TextDim,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                )
            }

            Text(
                text = "Radius: ${spotlight.radius}px",
                color = TextDim,
                fontSize = 12.sp
            )
            Slider(
                value = spotlight.radius.toFloat(),
                onValueChange = { nextR ->
                    vm.sendSpotlight(
                        enabled = spotlight.enabled,
                        mode = spotlight.mode,
                        radius = nextR.roundToInt().coerceIn(30, 260)
                    )
                },
                valueRange = 30f..260f,
                colors = SliderDefaults.colors(
                    thumbColor = DpadGlow,
                    activeTrackColor = Accent,
                    inactiveTrackColor = KeyBase
                )
            )

            Text(
                text = "Dimming Opacity: ${(spotlight.opacity * 100).roundToInt()}%",
                color = TextDim,
                fontSize = 12.sp
            )
            Slider(
                value = spotlight.opacity,
                onValueChange = { nextOp ->
                    vm.sendSpotlight(
                        enabled = spotlight.enabled,
                        mode = spotlight.mode,
                        opacity = nextOp.coerceIn(0.2f, 0.9f)
                    )
                },
                valueRange = 0.2f..0.9f,
                colors = SliderDefaults.colors(
                    thumbColor = DpadGlow,
                    activeTrackColor = Accent,
                    inactiveTrackColor = KeyBase
                )
            )
        }
    }
}

@Composable
fun AppsPowerShortcutsPanel(vm: RemoteViewModel) {
    val pcApps by vm.pcApps.collectAsState()
    val commandResult by vm.commandResult.collectAsState()
    val customShortcuts by vm.customPcShortcuts.collectAsState()

    var appSearch by remember { mutableStateOf("") }
    var pendingPowerAction by remember { mutableStateOf<String?>(null) }
    var cancelCountdownSec by remember { mutableIntStateOf(0) }
    var shortcutCategory by rememberSaveable { mutableStateOf("All") }
    var showShortcutDialog by remember { mutableStateOf(false) }
    var editingShortcut by remember { mutableStateOf<CustomPcShortcut?>(null) }

    LaunchedEffect(cancelCountdownSec) {
        if (cancelCountdownSec > 0) {
            delay(1_000L)
            cancelCountdownSec -= 1
        }
    }

    val pendingPower = pendingPowerAction
    if (pendingPower != null) {
        val rotate180 = LocalRotateUi180.current
        val label = pendingPower.replaceFirstChar { it.uppercase() }
        AlertDialog(
            onDismissRequest = { pendingPowerAction = null },
            modifier = Modifier
                .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
                .border(1.dp, GlassBorder, RoundedCornerShape(24.dp)),
            containerColor = PanelElevated,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Confirm PC $label", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = when (pendingPower) {
                        "shutdown" -> "Shut down the connected PC? Windows will wait 5 seconds so you can abort if needed."
                        "restart" -> "Restart the connected PC? Windows will wait 5 seconds so you can abort if needed."
                        else -> "Put the connected PC to sleep?"
                    },
                    color = TextDim,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Key3D(
                    label = label,
                    modifier = Modifier.width(108.dp),
                    base = Danger,
                    faceHeight = 38.dp,
                    fontSize = 13.sp
                ) {
                    vm.sendPowerAction(pendingPower, confirm = true)
                    if (pendingPower == "shutdown" || pendingPower == "restart") {
                        cancelCountdownSec = 5
                    }
                    pendingPowerAction = null
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPowerAction = null }) {
                    Text("Cancel", color = TextDim)
                }
            }
        )
    }

    if (showShortcutDialog) {
        CustomShortcutEditorDialog(
            initial = editingShortcut,
            onDismiss = {
                showShortcutDialog = false
                editingShortcut = null
            },
            onSave = { saved ->
                vm.addOrUpdateCustomShortcut(saved)
                showShortcutDialog = false
                editingShortcut = null
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PcLinkNoticeCard(vm)

        val result = commandResult
        if (result != null && result.message.isNotBlank()) {
            val shape = RoundedCornerShape(16.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GlassSurfaceElevated, shape)
                    .border(
                        1.dp,
                        if (result.ok) Good.copy(alpha = 0.55f) else Danger.copy(alpha = 0.55f),
                        shape
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(if (result.ok) Good else Danger, CircleShape)
                )
                Text(
                    text = result.message,
                    color = if (result.ok) Good else DangerText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // ----- Remote App Launcher -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, elevated = true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Remote PC App Launcher",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Key3D("Refresh", Modifier.width(88.dp), base = Accent, faceHeight = 36.dp, fontSize = 12.sp) {
                    vm.refreshPcApps()
                }
            }

            OutlinedTextField(
                value = appSearch,
                onValueChange = { appSearch = it },
                label = { Text("Filter allowlisted PC apps") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            val filteredApps = remember(pcApps, appSearch) {
                val q = appSearch.trim()
                if (q.isEmpty()) pcApps else pcApps.filter {
                    it.name.contains(q, ignoreCase = true) ||
                        it.category.contains(q, ignoreCase = true) ||
                        it.id.contains(q, ignoreCase = true)
                }
            }

            if (filteredApps.isEmpty()) {
                Text(
                    text = if (pcApps.isEmpty()) {
                        "Tap Refresh while connected over Wi-Fi Input to load allowlisted Windows apps."
                    } else {
                        "No apps match \"$appSearch\"."
                    },
                    color = TextDim,
                    fontSize = 12.sp
                )
            } else {
                filteredApps.take(24).forEach { app ->
                    val rowShape = RoundedCornerShape(14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GlassSurface, rowShape)
                            .border(1.dp, BorderSubtle, rowShape)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.name, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            val meta = listOfNotNull(
                                app.category.takeIf { it.isNotBlank() },
                                app.source.takeIf { it.isNotBlank() }
                            ).joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(meta, color = TextDim, fontSize = 11.sp)
                            }
                        }
                        Key3D("Launch", Modifier.width(86.dp), base = Accent, faceHeight = 36.dp, fontSize = 12.sp) {
                            vm.launchPcApp(app.id)
                        }
                    }
                }
            }
        }

        // ----- Power Controls -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Text(
                text = "PC Power Controls",
                color = TextMain,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Sleep, Restart, and Shutdown require confirmation.",
                color = TextDim,
                fontSize = 12.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("Lock", Modifier.weight(1f), base = KeyBase, faceHeight = 42.dp, fontSize = 13.sp) {
                    vm.sendPowerAction("lock", confirm = true)
                }
                Key3D("Sleep", Modifier.weight(1f), base = KeyBase, faceHeight = 42.dp, fontSize = 13.sp) {
                    pendingPowerAction = "sleep"
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D("Restart", Modifier.weight(1f), base = Danger, faceHeight = 42.dp, fontSize = 13.sp) {
                    pendingPowerAction = "restart"
                }
                Key3D("Shutdown", Modifier.weight(1f), base = Danger, faceHeight = 42.dp, fontSize = 13.sp) {
                    pendingPowerAction = "shutdown"
                }
            }

            if (cancelCountdownSec > 0) {
                Key3D(
                    label = "Cancel Shutdown / Restart (${cancelCountdownSec}s)",
                    modifier = Modifier.fillMaxWidth(),
                    base = Accent,
                    faceHeight = 44.dp,
                    fontSize = 13.sp
                ) {
                    vm.sendPowerAction("cancel_shutdown", confirm = true)
                    cancelCountdownSec = 0
                }
            }
        }

        // ----- Ready-Made & Custom Shortcuts -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Keyboard Shortcuts",
                        color = TextMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Works over both Wi-Fi Input and Bluetooth HID.",
                        color = TextDim,
                        fontSize = 11.sp
                    )
                }
                Key3D("+ Add", Modifier.width(82.dp), base = Accent, faceHeight = 36.dp, fontSize = 12.sp) {
                    editingShortcut = null
                    showShortcutDialog = true
                }
            }

            val categories = listOf("All", "Productivity", "Window", "Browser", "Custom")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { cat ->
                    val active = shortcutCategory == cat
                    Key3D(
                        label = cat,
                        modifier = Modifier.width(92.dp),
                        base = if (active) Accent else KeyBase,
                        faceHeight = 34.dp,
                        fontSize = 11.sp
                    ) {
                        shortcutCategory = cat
                    }
                }
            }

            val allShortcuts = remember(customShortcuts, shortcutCategory) {
                val combined = DefaultPcShortcuts.presets + customShortcuts
                if (shortcutCategory == "All") {
                    combined
                } else {
                    combined.filter { it.category.equals(shortcutCategory, ignoreCase = true) }
                }
            }

            if (allShortcuts.isEmpty()) {
                Text(
                    text = "No shortcuts in $shortcutCategory yet. Tap + Add to create one.",
                    color = TextDim,
                    fontSize = 12.sp
                )
            } else {
                allShortcuts.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { shortcut ->
                            val comboText = ShortcutKeyCatalog.formatCombo(shortcut.modifiers, shortcut.keyLabel)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Key3D(
                                    label = "${shortcut.label} ($comboText)",
                                    modifier = Modifier.fillMaxWidth(),
                                    base = if (shortcut.isBuiltIn) KeyBase else Accent,
                                    faceHeight = 42.dp,
                                    fontSize = 11.sp
                                ) {
                                    vm.sendCustomShortcut(shortcut)
                                }
                                if (!shortcut.isBuiltIn) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Key3D("Edit", Modifier.weight(1f), faceHeight = 30.dp, fontSize = 10.sp) {
                                            editingShortcut = shortcut
                                            showShortcutDialog = true
                                        }
                                        Key3D("Del", Modifier.weight(1f), base = Danger, faceHeight = 30.dp, fontSize = 10.sp) {
                                            vm.deleteCustomShortcut(shortcut.id)
                                        }
                                    }
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomShortcutEditorDialog(
    initial: CustomPcShortcut?,
    onDismiss: () -> Unit,
    onSave: (CustomPcShortcut) -> Unit
) {
    val rotate180 = LocalRotateUi180.current
    var label by remember { mutableStateOf(initial?.label ?: "") }
    var ctrl by remember { mutableStateOf(((initial?.modifiers ?: HidKeyMap.CTRL) and HidKeyMap.CTRL) != 0) }
    var shift by remember { mutableStateOf(((initial?.modifiers ?: 0) and HidKeyMap.SHIFT) != 0) }
    var alt by remember { mutableStateOf(((initial?.modifiers ?: 0) and HidKeyMap.ALT) != 0) }
    var win by remember { mutableStateOf(((initial?.modifiers ?: 0) and HidKeyMap.META) != 0) }
    var selectedKey by remember {
        mutableStateOf(
            ShortcutKeyCatalog.keys.firstOrNull { it.usage == initial?.usage }
                ?: ShortcutKeyCatalog.keys.first()
        )
    }
    var errorMsg by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
            .border(1.dp, GlassBorder, RoundedCornerShape(24.dp)),
        containerColor = PanelElevated,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = if (initial == null) "New Custom Shortcut" else "Edit Custom Shortcut",
                color = TextMain,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = {
                        label = it.take(28)
                        errorMsg = ""
                    },
                    label = { Text("Shortcut name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Modifiers", color = TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Key3D("Ctrl", Modifier.weight(1f), base = if (ctrl) Accent else KeyBase, faceHeight = 36.dp, fontSize = 11.sp) {
                        ctrl = !ctrl
                    }
                    Key3D("Shift", Modifier.weight(1f), base = if (shift) Accent else KeyBase, faceHeight = 36.dp, fontSize = 11.sp) {
                        shift = !shift
                    }
                    Key3D("Alt", Modifier.weight(1f), base = if (alt) Accent else KeyBase, faceHeight = 36.dp, fontSize = 11.sp) {
                        alt = !alt
                    }
                    Key3D("Win", Modifier.weight(1f), base = if (win) Accent else KeyBase, faceHeight = 36.dp, fontSize = 11.sp) {
                        win = !win
                    }
                }
                val currentMods = (if (ctrl) HidKeyMap.CTRL else 0) or
                    (if (shift) HidKeyMap.SHIFT else 0) or
                    (if (alt) HidKeyMap.ALT else 0) or
                    (if (win) HidKeyMap.META else 0)
                Text(
                    text = "Key: ${ShortcutKeyCatalog.formatCombo(currentMods, selectedKey.label)}",
                    color = AccentText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
                    items(ShortcutKeyCatalog.keys.chunked(4)) { row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            row.forEach { choice ->
                                Key3D(
                                    label = choice.label,
                                    modifier = Modifier.weight(1f),
                                    base = if (selectedKey.usage == choice.usage) Accent else KeyBase,
                                    faceHeight = 34.dp,
                                    fontSize = 11.sp
                                ) {
                                    selectedKey = choice
                                }
                            }
                            repeat(4 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                }
                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, color = DangerText, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Key3D("Save", Modifier.width(96.dp), base = Accent, faceHeight = 38.dp, fontSize = 13.sp) {
                val clean = label.trim()
                if (clean.isEmpty()) {
                    errorMsg = "Enter a shortcut name."
                    return@Key3D
                }
                val mods = (if (ctrl) HidKeyMap.CTRL else 0) or
                    (if (shift) HidKeyMap.SHIFT else 0) or
                    (if (alt) HidKeyMap.ALT else 0) or
                    (if (win) HidKeyMap.META else 0)
                onSave(
                    CustomPcShortcut(
                        id = initial?.id ?: "custom_${System.currentTimeMillis()}",
                        label = clean,
                        modifiers = mods,
                        usage = selectedKey.usage,
                        keyLabel = selectedKey.label,
                        category = "Custom",
                        isBuiltIn = false
                    )
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextDim)
            }
        }
    )
}

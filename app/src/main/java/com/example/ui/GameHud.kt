package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import com.example.R
import com.example.game.CityLayout
import com.example.game.GraphicsQuality
import com.example.game.HudSnapshot
import com.example.game.RaceResultRecord
import com.example.game.ReplayCamera
import com.example.ui.theme.DeepIndigo
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassPanel
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCrimson
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonIce
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.SpaceGroteskFamily
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VoidNight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Live touch pedal/steering flags forwarded into the shared physics input merger. */
data class TouchDriveState(
    val left: Boolean = false,
    val right: Boolean = false,
    val gas: Boolean = false,
    val brake: Boolean = false,
    val handbrake: Boolean = false,
    val nitro: Boolean = false,
)

enum class TouchControl { LEFT, RIGHT, GAS, BRAKE, HANDBRAKE, NITRO }

@Composable
fun GameHud(
    hud: HudSnapshot,
    isMuted: Boolean,
    showKeysDialog: Boolean,
    touchState: TouchDriveState,
    onTouchControl: (TouchControl, Boolean) -> Unit,
    onCycleCamera: () -> Unit,
    onCycleTimeOfDay: () -> Unit,
    onToggleGraphics: () -> Unit,
    onToggleTour: () -> Unit,
    onOpenMenu: () -> Unit,
    onResetCar: () -> Unit,
    onRestartRace: () -> Unit,
    onStartReplay: () -> Unit,
    onStopReplay: () -> Unit,
    onSelectReplayCamera: (ReplayCamera) -> Unit,
    onToggleMute: () -> Unit,
    onToggleKeysDialog: (Boolean) -> Unit,
) {
    // ── REPLAY PLAYBACK MODE: clean camera bar + progress + exit ──
    if (hud.replayActive) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(12.dp),
        ) {
            Surface(
                color = NeonCrimson.copy(alpha = 0.25f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, NeonCrimson),
                modifier = Modifier.align(Alignment.TopStart),
            ) {
                Text(
                    text = "● REPLAY • ${hud.speedKmh} KM/H",
                    color = TextPrimary,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            Surface(
                color = GlassPanel,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(260.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color(0xFF1A2540)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(hud.replayProgress.coerceIn(0f, 1f))
                                .background(NeonCyan),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (rc in ReplayCamera.entries) {
                            val selected = rc == hud.replayCamera
                            Surface(
                                onClick = { onSelectReplayCamera(rc) },
                                color = if (selected) NeonCyan.copy(alpha = 0.30f) else Color.Transparent,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (selected) NeonCyan else GlassBorder),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("replay_cam_${rc.name.lowercase()}"),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 9.dp),
                                ) {
                                    Text(
                                        text = rc.label,
                                        color = if (selected) NeonIce else TextSecondary,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                        }
                        Button(
                            onClick = onStopReplay,
                            colors = ButtonDefaults.buttonColors(containerColor = NeonCrimson, contentColor = TextPrimary),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("replay_exit_button"),
                        ) {
                            Text("EXIT", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
        return
    }

    // Clean cinema mode for clip recording: hide pedals, dials & score clutter
    if (hud.tourActive) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(14.dp),
        ) {
            Surface(
                onClick = onToggleTour,
                color = GlassPanel.copy(alpha = 0.72f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .height(48.dp)
                    .testTag("exit_tour_pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_movie),
                        contentDescription = "Movie Tour Active",
                        tint = NeonCyan,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "${hud.tourLandmark}  •  TAP OR PRESS T TO EXIT",
                        color = TextPrimary,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        letterSpacing = 0.8.sp,
                    )
                }
            }
            HudIconButton(
                onClick = onToggleMute,
                painter = painterResource(if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up),
                contentDesc = if (isMuted) stringResource(R.string.action_unmute) else stringResource(R.string.action_mute),
                tint = if (isMuted) NeonCrimson else NeonCyan,
                tag = "tour_mute_button",
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
        return
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        val compact = maxWidth < 800.dp
        val radarSize = if (compact) 74.dp else 94.dp
        val padSize = if (compact) 62.dp else 70.dp
        val gasWidth = if (compact) 78.dp else 88.dp
        val dialSize = if (compact) 96.dp else 116.dp
        val nitroWidth = if (compact) 104.dp else 124.dp

        // UNIFIED TOP BAR: prevents minimap, drift score & quick toolbar from ever overlapping
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            // TOP-LEFT: Rotating heading-up minimap + compact District / Telemetry badge beside it
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                MinimapRadar(
                    hud = hud,
                    size = radarSize,
                )
                DistrictBadge(
                    districtName = hud.districtName,
                    fps = hud.fps,
                    physicsHz = hud.physicsHz,
                    skyPhaseLabel = hud.skyPhaseLabel,
                    rainLabel = hud.rainLabel,
                    rainPct = (hud.rainIntensity * 100f).toInt(),
                    compact = compact,
                )
            }

            // TOP-CENTER: Race telemetry when racing, or Drift Score card in Free Roam
            Column(
                modifier = Modifier.padding(horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (hud.raceActive) {
                    RaceStatusCard(
                        position = hud.racePosition,
                        totalRacers = hud.raceTotalRacers,
                        lap = hud.raceLap,
                        totalLaps = hud.raceTotalLaps,
                        checkpoint = hud.raceCheckpoint,
                        totalCheckpoints = hud.raceTotalCheckpoints,
                        timerSec = hud.raceTimerSec,
                        compact = compact,
                    )
                } else {
                    DriftScoreCard(
                        totalScore = hud.totalDriftScore,
                        bestScore = hud.bestDriftScore,
                        compact = compact,
                    )
                }
                AnimatedVisibility(visible = hud.slowMoActive) {
                    Surface(
                        color = NeonAmber.copy(alpha = 0.28f),
                        border = BorderStroke(1.2.dp, NeonAmber),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = "SLOW-MO IMPACT",
                            color = NeonAmber,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = hud.isDrifting || hud.liveDriftPoints > 0,
                    enter = fadeIn() + scaleIn(initialScale = 0.85f),
                    exit = fadeOut() + scaleOut(targetScale = 0.85f),
                ) {
                    LiveDriftPill(
                        points = hud.liveDriftPoints,
                        multiplier = hud.driftMultiplier,
                        angleDeg = hud.driftAngleDeg,
                    )
                }
                AnimatedVisibility(
                    visible = !hud.isDrifting && hud.liveDriftPoints == 0 && hud.lastBankedToast > 0,
                    enter = fadeIn() + scaleIn(initialScale = 0.9f),
                    exit = fadeOut(),
                ) {
                    Surface(
                        color = NeonEmerald.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, NeonEmerald.copy(alpha = 0.8f)),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = "+${hud.lastBankedToast} BANKED",
                            color = NeonEmerald,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.6.sp,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            // TOP-RIGHT: Day/Night, Camera, Replay, Tour, Menu, Graphics, Reset, Mute (all >= 48.dp)
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = onCycleTimeOfDay,
                        color = GlassPanel,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("hud_time_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text(
                                text = hud.timeOfDay.label,
                                color = NeonAmber,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                            )
                        }
                    }
                    CameraCycleChip(
                        cameraLabel = hud.cameraView.label,
                        compact = compact,
                        onClick = onCycleCamera,
                    )
                    if (hud.replayAvailable) {
                        Surface(
                            onClick = onStartReplay,
                            color = GlassPanel,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("hud_replay_button"),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                                Text("RPL", color = NeonCyan, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                            }
                        }
                    }
                    HudIconButton(
                        onClick = onToggleTour,
                        painter = painterResource(R.drawable.ic_movie),
                        contentDesc = "Movie Tour (T)",
                        tint = NeonMagenta,
                        tag = "tour_button",
                    )
                    HudIconButton(
                        onClick = onOpenMenu,
                        icon = Icons.Rounded.Home,
                        contentDesc = "Garage Menu",
                        tint = NeonIce,
                        tag = "menu_button",
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GraphicsToggleChip(
                        quality = hud.graphicsQuality,
                        compact = compact,
                        onClick = onToggleGraphics,
                    )
                    HudIconButton(
                        onClick = { onToggleKeysDialog(true) },
                        painter = painterResource(R.drawable.ic_keyboard),
                        contentDesc = stringResource(R.string.action_keys),
                        tint = NeonIce,
                        tag = "keys_button",
                    )
                    HudIconButton(
                        onClick = if (hud.raceActive) onRestartRace else onResetCar,
                        painter = painterResource(R.drawable.ic_restart_alt),
                        contentDesc = stringResource(R.string.action_reset),
                        tint = NeonAmber,
                        tag = "reset_button",
                    )
                    HudIconButton(
                        onClick = onToggleMute,
                        painter = painterResource(if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up),
                        contentDesc = if (isMuted) stringResource(R.string.action_unmute) else stringResource(R.string.action_mute),
                        tint = if (isMuted) NeonCrimson else NeonCyan,
                        tag = "mute_button",
                    )
                }
            }
        }

        // CENTER RACE COUNTDOWN (3 / 2 / 1)
        if (hud.raceActive && hud.raceCountdownSec > 0) {
            Box(
                modifier = Modifier.align(Alignment.Center),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = Color(0xCC060A18),
                    shape = CircleShape,
                    border = BorderStroke(3.dp, NeonAmber),
                    modifier = Modifier.size(116.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "${hud.raceCountdownSec}",
                            color = NeonAmber,
                            fontFamily = SpaceGroteskFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 54.sp,
                        )
                    }
                }
            }
        }

        // BOTTOM-LEFT: Multi-touch Steering pads
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            HoldPadButton(
                label = "LEFT",
                active = touchState.left,
                accentColor = NeonCyan,
                width = padSize,
                height = padSize,
                testTag = "steer_left_button",
                onHoldChange = { held -> onTouchControl(TouchControl.LEFT, held) },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Steer Left",
                    tint = if (touchState.left) VoidNight else TextPrimary,
                    modifier = Modifier.size(if (compact) 26.dp else 28.dp),
                )
            }
            HoldPadButton(
                label = "RIGHT",
                active = touchState.right,
                accentColor = NeonCyan,
                width = padSize,
                height = padSize,
                testTag = "steer_right_button",
                onHoldChange = { held -> onTouchControl(TouchControl.RIGHT, held) },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = "Steer Right",
                    tint = if (touchState.right) VoidNight else TextPrimary,
                    modifier = Modifier.size(if (compact) 26.dp else 28.dp),
                )
            }
        }

        // BOTTOM-CENTER: Circular Speed Dial + Gear + Nitro Gauge + Damage bar
        Column(
            modifier = Modifier.align(Alignment.BottomCenter),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            SpeedDialGauge(
                speedKmh = hud.speedKmh,
                rpmNorm = hud.rpmNorm,
                gear = hud.gear,
                isBraking = hud.isBraking,
                isDrifting = hud.isDrifting,
                dialSize = dialSize,
                compact = compact,
            )
            NitroBar(nitroNorm = hud.nitroNorm, barWidth = nitroWidth)
            if (hud.damageNorm > 0.01f) {
                Box(
                    modifier = Modifier
                        .width(nitroWidth)
                        .height(4.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0xFF1A2540)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth((1f - hud.damageNorm).coerceIn(0f, 1f))
                            .background(if (hud.damageNorm > 0.55f) NeonCrimson else NeonAmber),
                    )
                }
            }
        }

        // BOTTOM-RIGHT: Multi-touch DRIFT / NITRO + BRAKE / GAS pedals
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 4.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
                HoldPadButton(
                    label = stringResource(R.string.label_drift),
                    active = touchState.handbrake,
                    accentColor = NeonMagenta,
                    width = if (compact) 70.dp else 76.dp,
                    height = 48.dp,
                    testTag = "drift_button",
                    onHoldChange = { held -> onTouchControl(TouchControl.HANDBRAKE, held) },
                ) {
                    Text(
                        text = stringResource(R.string.label_drift),
                        color = if (touchState.handbrake) VoidNight else NeonMagenta,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        letterSpacing = 0.6.sp,
                    )
                }
                HoldPadButton(
                    label = stringResource(R.string.label_nitro),
                    active = touchState.nitro,
                    accentColor = NeonCyan,
                    width = if (compact) 70.dp else 76.dp,
                    height = 48.dp,
                    testTag = "nitro_button",
                    onHoldChange = { held -> onTouchControl(TouchControl.NITRO, held) },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_bolt),
                            contentDescription = stringResource(R.string.label_nitro),
                            tint = if (touchState.nitro) VoidNight else NeonCyan,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "NOS",
                            color = if (touchState.nitro) VoidNight else NeonCyan,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                PedalButton(
                    label = "BRAKE",
                    active = touchState.brake,
                    accentColor = NeonCrimson,
                    width = if (compact) 68.dp else 76.dp,
                    height = if (compact) 74.dp else 84.dp,
                    testTag = "brake_button",
                    onHoldChange = { held -> onTouchControl(TouchControl.BRAKE, held) },
                )
                PedalButton(
                    label = "GAS",
                    active = touchState.gas,
                    accentColor = NeonEmerald,
                    width = if (compact) 68.dp else 76.dp,
                    height = if (compact) 114.dp else 128.dp,
                    testTag = "gas_button",
                    onHoldChange = { held -> onTouchControl(TouchControl.GAS, held) },
                )
            }
        }
    }

    if (hud.raceFinished && hud.raceResult != null) {
        RaceResultsDialog(
            result = hud.raceResult,
            onReplay = onStartReplay,
            onRestart = onRestartRace,
            onGarage = onOpenMenu,
        )
    }

    if (showKeysDialog) {
        KeysHelpDialog(onDismiss = { onToggleKeysDialog(false) })
    }
}

@Composable
private fun GraphicsToggleChip(
    quality: GraphicsQuality,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val accent = when (quality) {
        GraphicsQuality.LOW -> TextSecondary
        GraphicsQuality.MEDIUM -> NeonEmerald
        GraphicsQuality.HIGH -> NeonCyan
        GraphicsQuality.ULTRA -> NeonMagenta
    }
    val active = quality != GraphicsQuality.LOW
    Surface(
        onClick = onClick,
        color = if (active) accent.copy(alpha = 0.22f) else GlassPanel,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (active) accent else GlassBorder),
        modifier = Modifier
            .height(48.dp)
            .testTag("graphics_toggle_button"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 8.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (compact) quality.shortLabel else quality.label,
                color = if (active) NeonIce else TextSecondary,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 0.6.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CameraCycleChip(
    cameraLabel: String,
    compact: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = GlassPanel,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier
            .height(48.dp)
            .testTag("camera_button"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 9.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_videocam),
                contentDescription = stringResource(R.string.action_camera),
                tint = NeonCyan,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = cameraLabel,
                color = TextPrimary,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 0.7.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun HudIconButton(
    onClick: () -> Unit,
    contentDesc: String,
    tint: Color,
    tag: String,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    painter: Painter? = null,
) {
    Surface(
        color = GlassPanel,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = modifier.size(48.dp),
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .fillMaxSize()
                .testTag(tag),
        ) {
            if (painter != null) {
                Icon(
                    painter = painter,
                    contentDescription = contentDesc,
                    tint = tint,
                    modifier = Modifier.size(21.dp),
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDesc,
                    tint = tint,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

@Composable
private fun HoldPadButton(
    label: String,
    active: Boolean,
    accentColor: Color,
    width: Dp,
    height: Dp,
    testTag: String,
    onHoldChange: (Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    val currentOnHold by rememberUpdatedState(onHoldChange)
    val bgColor = if (active) accentColor.copy(alpha = 0.92f) else GlassPanel
    val borderColor = if (active) accentColor else accentColor.copy(alpha = 0.55f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(16.dp))
            .background(bgColor)
            .border(width = if (active) 2.dp else 1.2.dp, color = borderColor, shape = RoundedCornerShape(16.dp))
            .semantics { contentDescription = label }
            .testTag(testTag)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    currentOnHold(true)
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        currentOnHold(false)
                    }
                }
            },
    ) {
        content()
    }
}

/** Realistic machined metal accelerator / brake pedal with multi-touch press feedback & anti-stuck release. */
@Composable
private fun PedalButton(
    label: String,
    active: Boolean,
    accentColor: Color,
    width: Dp,
    height: Dp,
    testTag: String,
    onHoldChange: (Boolean) -> Unit,
) {
    val currentOnHold by rememberUpdatedState(onHoldChange)
    val bgTop = if (active) accentColor.copy(alpha = 0.90f) else Color(0xCC242D42)
    val bgBot = if (active) accentColor.copy(alpha = 0.65f) else Color(0xE00C1222)
    val grooveColor = if (active) VoidNight.copy(alpha = 0.35f) else accentColor.copy(alpha = 0.48f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 10.dp, bottomEnd = 10.dp))
            .background(Brush.verticalGradient(listOf(bgTop, bgBot)))
            .border(
                width = if (active) 2.2.dp else 1.4.dp,
                color = if (active) accentColor else accentColor.copy(alpha = 0.65f),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 10.dp, bottomEnd = 10.dp),
            )
            .semantics { contentDescription = "$label Pedal" }
            .testTag(testTag)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    currentOnHold(true)
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        currentOnHold(false)
                    }
                }
            },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp),
        ) {
            repeat(if (height > 100.dp) 4 else 2) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(grooveColor),
                )
            }
            Text(
                text = label,
                color = if (active) VoidNight else accentColor,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 0.8.sp,
            )
        }
    }
}

@Composable
private fun RaceStatusCard(
    position: Int,
    totalRacers: Int,
    lap: Int,
    totalLaps: Int,
    checkpoint: Int,
    totalCheckpoints: Int,
    timerSec: Float,
    compact: Boolean,
) {
    val mins = (timerSec / 60f).toInt()
    val secs = timerSec - mins * 60f
    val formatted = "%d:%04.1f".format(mins, secs)
    Surface(
        color = GlassPanel,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.2.dp, NeonAmber.copy(alpha = 0.65f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 10.dp else 14.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 9.dp else 14.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("POS", color = TextSecondary, fontFamily = JetBrainsMonoFamily, fontSize = 8.sp)
                Text("$position/$totalRacers", color = NeonAmber, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 16.sp)
            }
            Box(Modifier.width(1.dp).height(20.dp).background(GlassBorder))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("LAP", color = TextSecondary, fontFamily = JetBrainsMonoFamily, fontSize = 8.sp)
                Text("$lap/$totalLaps", color = NeonIce, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 16.sp)
            }
            Box(Modifier.width(1.dp).height(20.dp).background(GlassBorder))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("TIME • CP $checkpoint/$totalCheckpoints", color = TextSecondary, fontFamily = JetBrainsMonoFamily, fontSize = 8.sp)
                Text(formatted, color = NeonCyan, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = if (compact) 13.sp else 15.sp)
            }
        }
    }
}

@Composable
private fun RaceResultsDialog(
    result: RaceResultRecord,
    onReplay: () -> Unit,
    onRestart: () -> Unit,
    onGarage: () -> Unit,
) {
    Dialog(onDismissRequest = onGarage) {
        Surface(
            color = DeepIndigo.copy(alpha = 0.96f),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.5.dp, if (result.position == 1) NeonAmber else NeonCyan),
            modifier = Modifier
                .widthIn(max = 390.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (result.position == 1) "VICTORY • P1!" else "FINISH • P${result.position} / ${result.totalRacers}",
                    color = if (result.position == 1) NeonAmber else NeonCyan,
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp,
                )
                Text(
                    text = "${result.location.displayName.uppercase()} • ${result.mode.label}",
                    color = TextSecondary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("TIME", color = TextSecondary, fontFamily = JetBrainsMonoFamily, fontSize = 9.sp)
                        Text("%.2fs".format(result.totalTimeSec), color = TextPrimary, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("BEST LAP", color = TextSecondary, fontFamily = JetBrainsMonoFamily, fontSize = 9.sp)
                        Text("%.2fs".format(result.bestLapSec), color = NeonIce, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("REWARD", color = TextSecondary, fontFamily = JetBrainsMonoFamily, fontSize = 9.sp)
                        Text("+${result.creditsEarned} CR", color = NeonEmerald, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
                Text(
                    text = "+${result.xpEarned} XP • ${result.carName}",
                    color = NeonAmber,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Button(
                        onClick = onReplay,
                        colors = ButtonDefaults.buttonColors(containerColor = NeonMagenta, contentColor = TextPrimary),
                        modifier = Modifier.weight(1f).height(48.dp).testTag("result_replay_button"),
                    ) {
                        Text("REPLAY", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                    Button(
                        onClick = onRestart,
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = VoidNight),
                        modifier = Modifier.weight(1f).height(48.dp).testTag("result_restart_button"),
                    ) {
                        Text("RACE", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                    Button(
                        onClick = onGarage,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF26334D), contentColor = TextPrimary),
                        modifier = Modifier.weight(1f).height(48.dp).testTag("result_garage_button"),
                    ) {
                        Text("GARAGE", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun DistrictBadge(
    districtName: String,
    fps: Int,
    physicsHz: Int,
    skyPhaseLabel: String,
    rainLabel: String,
    rainPct: Int,
    compact: Boolean,
) {
    val dotColor = when {
        districtName.startsWith("LANTERN") -> NeonMagenta
        districtName.startsWith("HARBOR") -> NeonEmerald
        else -> NeonCyan
    }
    Surface(
        color = GlassPanel,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = if (compact) 7.dp else 9.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = districtName.substringBefore(" "),
                    color = TextPrimary,
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 10.sp else 11.sp,
                    letterSpacing = 0.7.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = if (compact) "$skyPhaseLabel • $rainPct%" else "$skyPhaseLabel • $rainLabel $rainPct%",
                color = NeonIce.copy(alpha = 0.9f),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 8.sp,
                letterSpacing = 0.4.sp,
                maxLines = 1,
            )
            Text(
                text = "$fps FPS • ${physicsHz}HZ",
                color = TextSecondary,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 8.sp,
                letterSpacing = 0.4.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DriftScoreCard(
    totalScore: Int,
    bestScore: Int,
    compact: Boolean,
) {
    Surface(
        color = GlassPanel,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, GlassBorder),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 11.dp else 16.dp,
                vertical = if (compact) 5.dp else 7.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.label_score),
                    color = TextSecondary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 8.sp,
                    letterSpacing = 0.9.sp,
                )
                Text(
                    text = "%,d".format(totalScore),
                    color = NeonIce,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 14.sp else 17.sp,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(20.dp)
                    .background(GlassBorder),
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.label_best),
                    color = NeonAmber.copy(alpha = 0.85f),
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 8.sp,
                    letterSpacing = 0.9.sp,
                )
                Text(
                    text = "%,d".format(bestScore),
                    color = NeonAmber,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 13.sp else 15.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LiveDriftPill(points: Int, multiplier: Float, angleDeg: Int) {
    Surface(
        color = NeonMagenta.copy(alpha = 0.25f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.5.dp, NeonMagenta),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "DRIFT",
                color = NeonMagenta,
                fontFamily = SpaceGroteskFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 1.2.sp,
            )
            Text(
                text = "+$points",
                color = TextPrimary,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
            Text(
                text = "×${"%.1f".format(multiplier)} • ${angleDeg}°",
                color = NeonAmber,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun SpeedDialGauge(
    speedKmh: Int,
    rpmNorm: Float,
    gear: String,
    isBraking: Boolean,
    isDrifting: Boolean,
    dialSize: Dp,
    compact: Boolean,
) {
    val smoothRpm by animateFloatAsState(targetValue = rpmNorm.coerceIn(0f, 1.05f), label = "rpmArc")
    val ringColor = when {
        isDrifting -> NeonMagenta
        smoothRpm > 0.85f -> NeonCrimson
        smoothRpm > 0.65f -> NeonAmber
        else -> NeonCyan
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(dialSize)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xDA0B1228), Color(0xF0050814)),
                ),
            )
            .border(
                width = 1.4.dp,
                color = if (isBraking) NeonCrimson.copy(alpha = 0.75f) else ringColor.copy(alpha = 0.45f),
                shape = CircleShape,
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
            val strokeW = 7.dp.toPx()
            val arcSize = Size(size.width - strokeW, size.height - strokeW)
            val topLeft = Offset(strokeW / 2f, strokeW / 2f)
            val startDeg = 135f
            val totalSweep = 270f

            // Background dial track
            drawArc(
                color = Color(0xFF1D2944),
                startAngle = startDeg,
                sweepAngle = totalSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )

            // Redline zone accent
            drawArc(
                color = NeonCrimson.copy(alpha = 0.45f),
                startAngle = startDeg + totalSweep * 0.82f,
                sweepAngle = totalSweep * 0.18f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW * 0.55f, cap = StrokeCap.Round),
            )

            // Active RPM sweep
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(NeonCyan, NeonIce, NeonAmber, NeonMagenta, NeonCyan),
                ),
                startAngle = startDeg,
                sweepAngle = totalSweep * smoothRpm.coerceIn(0.02f, 1f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )

            // Radial tick marks
            val cx = size.width / 2f
            val cy = size.height / 2f
            val outerR = size.minDimension / 2f - strokeW - 3.dp.toPx()
            val innerR = outerR - 5.dp.toPx()
            for (i in 0..10) {
                val deg = startDeg + (totalSweep / 10f) * i
                val rad = deg * (PI / 180.0)
                val sx = cx + cos(rad).toFloat() * innerR
                val sy = cy + sin(rad).toFloat() * innerR
                val ex = cx + cos(rad).toFloat() * outerR
                val ey = cy + sin(rad).toFloat() * outerR
                drawLine(
                    color = if (i >= 8) NeonCrimson else TextSecondary.copy(alpha = 0.55f),
                    start = Offset(sx, sy),
                    end = Offset(ex, ey),
                    strokeWidth = if (i % 2 == 0) 2.dp.toPx() else 1.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // Sweeping needle
            val needleDeg = startDeg + totalSweep * smoothRpm.coerceIn(0f, 1f)
            val nRad = needleDeg * (PI / 180.0)
            val tipR = outerR + 1.dp.toPx()
            drawLine(
                color = ringColor,
                start = Offset(cx + cos(nRad).toFloat() * (innerR * 0.45f), cy + sin(nRad).toFloat() * (innerR * 0.45f)),
                end = Offset(cx + cos(nRad).toFloat() * tipR, cy + sin(nRad).toFloat() * tipR),
                strokeWidth = 2.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = speedKmh.toString(),
                color = TextPrimary,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = if (compact) 25.sp else 29.sp,
                lineHeight = if (compact) 25.sp else 29.sp,
            )
            Text(
                text = stringResource(R.string.label_kmh),
                color = TextSecondary,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 8.sp,
                letterSpacing = 0.9.sp,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(ringColor.copy(alpha = 0.22f))
                    .border(1.dp, ringColor.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 1.dp),
            ) {
                Text(
                    text = if (gear == "R") "REV" else "G$gear",
                    color = ringColor,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                )
            }
        }
    }
}

@Composable
private fun NitroBar(nitroNorm: Float, barWidth: Dp) {
    val pct by animateFloatAsState(targetValue = nitroNorm.coerceIn(0f, 1f), label = "nitroBar")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .width(barWidth)
            .clip(RoundedCornerShape(999.dp))
            .background(GlassPanel)
            .border(1.dp, GlassBorder, RoundedCornerShape(999.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_bolt),
            contentDescription = stringResource(R.string.label_nitro),
            tint = NeonCyan,
            modifier = Modifier.size(12.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xFF1A2540)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(pct)
                    .background(
                        Brush.horizontalGradient(listOf(NeonCyan, NeonIce, NeonMagenta)),
                    ),
            )
        }
    }
}

@Composable
private fun MinimapRadar(hud: HudSnapshot, size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0xDD070C1A))
            .border(1.5.dp, GlassBorder, CircleShape),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val radius = minOf(w, h) / 2f
            val clipCircle = Path().apply {
                addOval(androidx.compose.ui.geometry.Rect(0f, 0f, w, h))
            }

            // World meters represented from center to edge (~220m radius radar)
            val scale = radius / 220f
            val px = hud.playerX
            val pz = hud.playerZ
            val sinH = sin(hud.playerHeadingRad)
            val cosH = cos(hud.playerHeadingRad)

            fun worldToMap(wx: Float, wz: Float): Offset {
                val dx = wx - px
                val dz = wz - pz
                // Match right-handed Y-up basis: fwd = (sinH, cosH), right = (-cosH, sinH)
                val rightD = -dx * cosH + dz * sinH
                val fwdD = dx * sinH + dz * cosH
                return Offset(cx + rightD * scale, cy - fwdD * scale)
            }

            clipPath(clipCircle) {
                // District ground tint blocks
                val glassTL = worldToMap(-800f, 800f)
                val glassTR = worldToMap(0f, 800f)
                val glassBR = worldToMap(0f, CityLayout.CANAL_Z_NORTH)
                val glassBL = worldToMap(-800f, CityLayout.CANAL_Z_NORTH)
                drawPath(
                    Path().apply {
                        moveTo(glassTL.x, glassTL.y); lineTo(glassTR.x, glassTR.y)
                        lineTo(glassBR.x, glassBR.y); lineTo(glassBL.x, glassBL.y); close()
                    },
                    color = Color(0x2800B8D4),
                )

                val lanternTL = worldToMap(0f, 800f)
                val lanternTR = worldToMap(800f, 800f)
                val lanternBR = worldToMap(800f, CityLayout.CANAL_Z_NORTH)
                val lanternBL = worldToMap(0f, CityLayout.CANAL_Z_NORTH)
                drawPath(
                    Path().apply {
                        moveTo(lanternTL.x, lanternTL.y); lineTo(lanternTR.x, lanternTR.y)
                        lineTo(lanternBR.x, lanternBR.y); lineTo(lanternBL.x, lanternBL.y); close()
                    },
                    color = Color(0x26FF2A85),
                )

                // Canal water band
                val c1 = worldToMap(-800f, CityLayout.CANAL_Z_NORTH)
                val c2 = worldToMap(800f, CityLayout.CANAL_Z_NORTH)
                val c3 = worldToMap(800f, CityLayout.CANAL_Z_SOUTH)
                val c4 = worldToMap(-800f, CityLayout.CANAL_Z_SOUTH)
                drawPath(
                    Path().apply {
                        moveTo(c1.x, c1.y); lineTo(c2.x, c2.y); lineTo(c3.x, c3.y); lineTo(c4.x, c4.y); close()
                    },
                    color = Color(0xFF0A2E52),
                )

                // Harbor sea below -680
                val s1 = worldToMap(-800f, CityLayout.WATER_EDGE_SOUTH)
                val s2 = worldToMap(800f, CityLayout.WATER_EDGE_SOUTH)
                val s3 = worldToMap(800f, -980f)
                val s4 = worldToMap(-800f, -980f)
                drawPath(
                    Path().apply {
                        moveTo(s1.x, s1.y); lineTo(s2.x, s2.y); lineTo(s3.x, s3.y); lineTo(s4.x, s4.y); close()
                    },
                    color = Color(0xFF082442),
                )

                // Side streets
                for (sx in CityLayout.SIDE_X) {
                    drawLine(
                        color = Color(0xFF283A5E),
                        start = worldToMap(sx, -100f),
                        end = worldToMap(sx, 560f),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
                for (sz in CityLayout.SIDE_Z) {
                    drawLine(
                        color = Color(0xFF283A5E),
                        start = worldToMap(-400f, sz),
                        end = worldToMap(400f, sz),
                        strokeWidth = 2.dp.toPx(),
                    )
                }

                // Wide main roads
                for (mx in CityLayout.MAIN_X) {
                    val minZ = if (mx == -400f) -180f else CityLayout.WATER_EDGE_SOUTH
                    drawLine(
                        color = Color(0xFF536F9E),
                        start = worldToMap(mx, minZ),
                        end = worldToMap(mx, 740f),
                        strokeWidth = 4.6.dp.toPx(),
                    )
                }
                for (mz in CityLayout.MAIN_Z) {
                    drawLine(
                        color = Color(0xFF536F9E),
                        start = worldToMap(-700f, mz),
                        end = worldToMap(700f, mz),
                        strokeWidth = 4.6.dp.toPx(),
                    )
                }

                // Cable-stayed bridge highlight
                drawLine(
                    color = NeonEmerald,
                    start = worldToMap(CityLayout.BRIDGE_X, CityLayout.CANAL_Z_SOUTH),
                    end = worldToMap(CityLayout.BRIDGE_X, CityLayout.CANAL_Z_NORTH),
                    strokeWidth = 4.dp.toPx(),
                )
                drawLine(
                    color = NeonEmerald,
                    start = worldToMap(CityLayout.BRIDGE2_X, CityLayout.CANAL_Z_SOUTH),
                    end = worldToMap(CityLayout.BRIDGE2_X, CityLayout.CANAL_Z_NORTH),
                    strokeWidth = 4.dp.toPx(),
                )

                // Waterfall Park glowing cyan dot
                val wf = worldToMap(CityLayout.WATERFALL_X, CityLayout.WATERFALL_Z)
                drawCircle(color = NeonCyan.copy(alpha = 0.45f), radius = 6.dp.toPx(), center = wf)
                drawCircle(color = NeonIce, radius = 2.6.dp.toPx(), center = wf)

                // Nearby traffic & AI racer blips
                for (blip in hud.trafficBlips) {
                    val pt = worldToMap(blip.x, blip.z)
                    if (blip.isRacer) {
                        drawCircle(color = NeonCrimson, radius = 3.6.dp.toPx(), center = pt)
                    } else {
                        drawCircle(color = NeonAmber.copy(alpha = 0.85f), radius = 2.dp.toPx(), center = pt)
                    }
                }

                // Subtle radar ring
                drawCircle(
                    color = NeonCyan.copy(alpha = 0.22f),
                    radius = radius * 0.52f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.dp.toPx()),
                )

                // Player chevron (always pointing UP in heading-up radar)
                val arrow = Path().apply {
                    moveTo(cx, cy - 6.5.dp.toPx())
                    lineTo(cx + 5.dp.toPx(), cy + 5.dp.toPx())
                    lineTo(cx, cy + 2.5.dp.toPx())
                    lineTo(cx - 5.dp.toPx(), cy + 5.dp.toPx())
                    close()
                }
                drawPath(arrow, color = NeonCyan)
            }
        }
    }
}

@Composable
private fun KeysHelpDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = DeepIndigo.copy(alpha = 0.96f),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.2.dp, GlassBorder),
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.keys_dialog_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = NeonCyan,
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_keys_dialog"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = TextPrimary,
                        )
                    }
                }
                KeyRow("W / ↑", "Accelerate Forward")
                KeyRow("S / ↓", "Brake / Reverse")
                KeyRow("A / ←", "Steer Left")
                KeyRow("D / →", "Steer Right")
                KeyRow("SPACE", "Handbrake / Drift")
                KeyRow("SHIFT", "Nitro Boost")
                KeyRow("C", "Switch Camera (Behind / Hood / Inside / Movie)")
                KeyRow("T", "Toggle Slow Movie Tour of the City")
                KeyRow("N", "Toggle Day / Night / Auto Lighting")
                KeyRow("P", "Open Replay Mode (5 Cameras)")
                KeyRow("G", "Cycle Graphics (LOW / MED / HIGH / ULTRA)")
                KeyRow("ESC", "Garage Menu (Cars / Upgrades / Modes)")
                KeyRow("R", "Reset Car / Restart Race")
                KeyRow("M", "Mute / Unmute Synth Audio")
                KeyRow("H", "Show / Hide This Key Guide")
            }
        }
    }
}

@Composable
private fun KeyRow(keyText: String, actionText: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Surface(
            color = Color(0xFF17233E),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
        ) {
            Text(
                text = keyText,
                color = NeonIce,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Text(
            text = actionText,
            color = TextPrimary,
            fontFamily = SpaceGroteskFamily,
            fontSize = 12.sp,
        )
    }
}

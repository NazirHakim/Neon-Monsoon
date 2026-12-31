package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.game.CarSpec
import com.example.game.CarUpgrades
import com.example.game.GameMode
import com.example.game.TimeOfDay
import com.example.game.WeatherMode
import com.example.game.WorldLocation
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

@Composable
fun StartMenuOverlay(
    selectedCar: CarSpec,
    selectedCarUnlocked: Boolean,
    unlockedCars: Set<CarSpec>,
    carUpgrades: CarUpgrades,
    gameMode: GameMode,
    location: WorldLocation,
    timeOfDay: TimeOfDay,
    weatherMode: WeatherMode,
    credits: Int,
    playerLevel: Int,
    bestDriftScore: Int,
    isMuted: Boolean,
    isModeUnlocked: (GameMode) -> Boolean,
    onSelectCar: (CarSpec) -> Unit,
    onUnlockCar: (CarSpec) -> Unit,
    onUpgradeStat: (String) -> Unit,
    onSelectMode: (GameMode) -> Unit,
    onSelectLocation: (WorldLocation) -> Unit,
    onCycleTimeOfDay: () -> Unit,
    onSelectWeather: (WeatherMode) -> Unit,
    onToggleMute: () -> Unit,
    onStartDrive: () -> Unit,
    onStartTour: () -> Unit,
) {
    var showUpgrades by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0x9A040714),
                        Color(0x0A040714),
                        Color(0x0A040714),
                        Color(0xCA040714),
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        val compact = maxWidth < 760.dp
        val carCardHeight = if (compact) 80.dp else 90.dp
        val actionWidth = if (compact) 124.dp else 144.dp

        // ── TOP BAR: Title, CR/LVL, Day/Night, Weather, Mute ──
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "NEON MONSOON",
                            color = TextPrimary,
                            fontFamily = SpaceGroteskFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (compact) 18.sp else 23.sp,
                            letterSpacing = if (compact) 1.4.sp else 2.0.sp,
                            maxLines = 1,
                        )
                        Text(
                            text = "${location.displayName.uppercase()} • ${gameMode.label}",
                            color = NeonCyan,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            letterSpacing = 1.0.sp,
                            maxLines = 1,
                        )
                    }
                    Surface(
                        color = NeonAmber.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.52f)),
                    ) {
                        Text(
                            text = "CR ${"%,d".format(credits)} • LVL $playerLevel",
                            color = NeonAmber,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    if (!compact && bestDriftScore > 0) {
                        Surface(
                            color = NeonMagenta.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.45f)),
                        ) {
                            Text(
                                text = "BEST ${"%,d".format(bestDriftScore)}",
                                color = NeonMagenta,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                // Right cluster: TimeOfDay, Weather cycle, Mute
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = onCycleTimeOfDay,
                        color = GlassPanel,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("menu_time_button"),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 9.dp),
                        ) {
                            Text(
                                text = timeOfDay.label,
                                color = NeonAmber,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        }
                    }

                    Surface(
                        color = GlassPanel,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, GlassBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (mode in WeatherMode.entries) {
                                val selected = mode == weatherMode
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) NeonCyan.copy(alpha = 0.25f) else Color.Transparent)
                                        .border(
                                            width = if (selected) 1.dp else 0.dp,
                                            color = if (selected) NeonCyan else Color.Transparent,
                                            shape = RoundedCornerShape(8.dp),
                                        )
                                        .clickable { onSelectWeather(mode) }
                                        .padding(horizontal = if (compact) 6.dp else 9.dp)
                                        .testTag("weather_${mode.name.lowercase()}"),
                                ) {
                                    Text(
                                        text = mode.label,
                                        color = if (selected) NeonIce else TextSecondary,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 9.sp,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        color = GlassPanel,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, GlassBorder),
                        modifier = Modifier.size(48.dp),
                    ) {
                        IconButton(
                            onClick = onToggleMute,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("menu_mute_button"),
                        ) {
                            Icon(
                                painter = painterResource(if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up),
                                contentDescription = if (isMuted) "Unmute Audio" else "Mute Audio",
                                tint = if (isMuted) NeonCrimson else NeonCyan,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            // ── Compact horizontal Mode & Location chips (never blocks center 3D car!) ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (m in GameMode.entries) {
                    val unlocked = isModeUnlocked(m)
                    val active = m == gameMode
                    Surface(
                        onClick = { if (unlocked) onSelectMode(m) },
                        color = when {
                            active -> NeonCyan.copy(alpha = 0.28f)
                            unlocked -> GlassPanel
                            else -> Color(0x880B1020)
                        },
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(
                            width = if (active) 1.5.dp else 1.dp,
                            color = if (active) NeonCyan else if (unlocked) GlassBorder else Color(0x44FFFFFF),
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("mode_${m.name.lowercase()}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp),
                        ) {
                            if (!unlocked) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = "Locked Mode",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                            Text(
                                text = m.shortLabel,
                                color = if (active) NeonIce else if (unlocked) TextPrimary else TextSecondary,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(22.dp)
                        .background(GlassBorder),
                )

                for (loc in WorldLocation.entries) {
                    val active = loc == location
                    val locColor = Color(loc.accentR, loc.accentG, loc.accentB)
                    Surface(
                        onClick = { onSelectLocation(loc) },
                        color = if (active) locColor.copy(alpha = 0.24f) else GlassPanel,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, if (active) locColor else GlassBorder.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("loc_${loc.name.lowercase()}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 9.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(locColor),
                            )
                            Text(
                                text = if (loc.fullCustomMapBuilt) loc.shortLabel else "${loc.shortLabel}*",
                                color = if (active) NeonIce else TextSecondary,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Selected-car floating label + Upgrade button above bottom dock
        val accent = Color(selectedCar.accentR, selectedCar.accentG, selectedCar.accentB)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(bottom = carCardHeight + 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(accent),
                )
                Text(
                    text = selectedCar.displayName.uppercase(),
                    color = TextPrimary,
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    letterSpacing = 1.1.sp,
                )
                Text(
                    text = "${selectedCar.category.label} • ${if (location.fullCustomMapBuilt) location.tagline else "${location.tagline} • Palette Preview"}",
                    color = NeonIce.copy(alpha = 0.78f),
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (selectedCarUnlocked) {
                Surface(
                    onClick = { showUpgrades = true },
                    color = GlassPanel,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("garage_upgrades_button"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Build,
                            contentDescription = "Upgrade Car",
                            tint = accent,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "TUNE",
                            color = TextPrimary,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                        )
                    }
                }
            }
        }

        // ── BOTTOM DOCK: 6 Scrollable Car Cards + TOUR & DRIVE/RACE CTA ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (car in CarSpec.entries) {
                    CarPickerCard(
                        car = car,
                        selected = car == selectedCar,
                        unlocked = car in unlockedCars,
                        compact = compact,
                        modifier = Modifier
                            .width(if (compact) 118.dp else 132.dp)
                            .height(carCardHeight),
                        onClick = { onSelectCar(car) },
                    )
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Surface(
                    onClick = onStartTour,
                    color = NeonMagenta.copy(alpha = 0.24f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.2.dp, NeonMagenta),
                    modifier = Modifier
                        .width(actionWidth)
                        .height(48.dp)
                        .testTag("menu_tour_button"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_movie),
                            contentDescription = "Start Movie Tour",
                            tint = NeonIce,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "TOUR (T)",
                            color = TextPrimary,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            maxLines = 1,
                        )
                    }
                }

                if (selectedCarUnlocked) {
                    Button(
                        onClick = onStartDrive,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (gameMode.isRace) NeonAmber else NeonCyan,
                            contentColor = VoidNight,
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .width(actionWidth)
                            .height(48.dp)
                            .testTag("start_drive_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = if (gameMode.isRace) "Start Race" else "Start Driving",
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = if (gameMode.isRace) "RACE" else "DRIVE",
                            fontFamily = SpaceGroteskFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            letterSpacing = 1.0.sp,
                            maxLines = 1,
                        )
                    }
                } else {
                    val canAfford = credits >= selectedCar.unlockCostCr
                    Button(
                        onClick = { if (canAfford) onUnlockCar(selectedCar) },
                        enabled = canAfford,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonEmerald,
                            contentColor = VoidNight,
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .width(actionWidth)
                            .height(48.dp)
                            .testTag("unlock_car_button"),
                    ) {
                        Text(
                            text = "${selectedCar.unlockCostCr} CR",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    if (showUpgrades) {
        GarageUpgradesDialog(
            car = selectedCar,
            upgrades = carUpgrades,
            credits = credits,
            onUpgrade = onUpgradeStat,
            onDismiss = { showUpgrades = false },
        )
    }
}

@Composable
private fun CarPickerCard(
    car: CarSpec,
    selected: Boolean,
    unlocked: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bodyColor = Color(car.bodyR, car.bodyG, car.bodyB)
    val accentColor = Color(car.accentR, car.accentG, car.accentB)

    Surface(
        onClick = onClick,
        color = if (selected) Color(0xDC0D1730) else GlassPanel,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) accentColor else GlassBorder.copy(alpha = 0.35f),
        ),
        modifier = modifier.testTag("car_card_${car.name.lowercase()}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (compact) 7.dp else 9.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(bodyColor)
                            .border(2.dp, accentColor, CircleShape),
                    )
                    Text(
                        text = car.displayName,
                        color = if (selected) TextPrimary else TextSecondary,
                        fontFamily = SpaceGroteskFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (compact) 10.sp else 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!unlocked) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "Locked",
                        tint = NeonAmber,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                StatBar("SPD", car.speedRating, accentColor)
                StatBar("ACC", car.accelRating, accentColor)
                StatBar("GRP", car.gripRating, accentColor)
            }
        }
    }
}

@Composable
private fun StatBar(label: String, value: Float, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            color = TextSecondary,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 8.sp,
            modifier = Modifier.width(20.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(3.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(Color(0xFF1A2540)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(value.coerceIn(0.05f, 1f))
                    .background(color),
            )
        }
    }
}

@Composable
private fun GarageUpgradesDialog(
    car: CarSpec,
    upgrades: CarUpgrades,
    credits: Int,
    onUpgrade: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val rows = listOf(
        Triple("engine", "ENGINE", upgrades.engine),
        Triple("turbo", "TURBO", upgrades.turbo),
        Triple("grip", "TIRES / GRIP", upgrades.grip),
        Triple("nitro", "NITRO TANK", upgrades.nitro),
    )
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = DeepIndigo.copy(alpha = 0.96f),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.2.dp, GlassBorder),
            modifier = Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "${car.displayName.uppercase()} TUNING",
                            color = NeonCyan,
                            fontFamily = SpaceGroteskFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                        )
                        Text(
                            text = "BALANCE: ${"%,d".format(credits)} CR",
                            color = NeonAmber,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = TextPrimary)
                    }
                }
                for ((key, label, lvl) in rows) {
                    val cost = (lvl + 1) * 400
                    val canBuy = lvl < 3 && credits >= cost
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                            Text(label, color = TextPrimary, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (i in 1..3) {
                                    Box(
                                        modifier = Modifier
                                            .width(26.dp)
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(if (i <= lvl) NeonCyan else Color(0xFF1A2540)),
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Button(
                            onClick = { onUpgrade(key) },
                            enabled = canBuy,
                            colors = ButtonDefaults.buttonColors(containerColor = NeonEmerald, contentColor = VoidNight),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("upgrade_${key}_button"),
                        ) {
                            Text(
                                text = if (lvl >= 3) "MAX" else "$cost CR",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

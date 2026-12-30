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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.R
import com.example.game.CarSpec
import com.example.game.RaceMode
import com.example.game.WeatherMode
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassPanel
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCrimson
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonIce
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.SpaceGroteskFamily
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VoidNight

@Composable
fun StartMenuOverlay(
    selectedCar: CarSpec,
    weatherMode: WeatherMode,
    bestDriftScore: Int,
    isMuted: Boolean,
    selectedRaceMode: RaceMode,
    onCycleRaceMode: () -> Unit,
    onSelectCar: (CarSpec) -> Unit,
    onSelectWeather: (WeatherMode) -> Unit,
    onToggleMute: () -> Unit,
    onStartDrive: () -> Unit,
    onStartRace: () -> Unit,
    onStartTour: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0x90040714),
                        Color(0x0A040714),
                        Color(0x0A040714),
                        Color(0xB8040714),
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        val compact = maxWidth < 740.dp
        val carCardHeight = if (compact) 84.dp else 94.dp
        val actionWidth = if (compact) 128.dp else 148.dp

        // COMPACT MOBILE-NATIVE TOP HEADER: leaves center showcase completely unobstructed
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "NEON MONSOON",
                    color = TextPrimary,
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 20.sp else 26.sp,
                    letterSpacing = if (compact) 1.6.sp else 2.2.sp,
                    maxLines = 1,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (compact) "NIGHT DRIFT" else "OPEN-WORLD DRIFT",
                        color = NeonCyan,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        letterSpacing = 1.2.sp,
                        maxLines = 1,
                    )
                    if (bestDriftScore > 0) {
                        Surface(
                            color = NeonAmber.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.48f)),
                        ) {
                            Text(
                                text = "BEST ${"%,d".format(bestDriftScore)}",
                                color = NeonAmber,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                letterSpacing = 0.6.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            // Weather selector strip + Mute button (all >= 48.dp height)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = GlassPanel,
                    shape = RoundedCornerShape(12.dp),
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
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) NeonCyan.copy(alpha = 0.25f) else Color.Transparent)
                                    .border(
                                        width = if (selected) 1.dp else 0.dp,
                                        color = if (selected) NeonCyan else Color.Transparent,
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .clickable { onSelectWeather(mode) }
                                    .padding(horizontal = if (compact) 8.dp else 11.dp)
                                    .testTag("weather_${mode.name.lowercase()}"),
                            ) {
                                Text(
                                    text = mode.label,
                                    color = if (selected) NeonIce else TextSecondary,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    letterSpacing = 0.6.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                Surface(
                    color = GlassPanel,
                    shape = RoundedCornerShape(12.dp),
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
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
        }

        // Subtle selected-car badge floating just above the dock to keep hero view crisp
        val accent = Color(selectedCar.accentR, selectedCar.accentG, selectedCar.accentB)
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = carCardHeight + 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(accent),
            )
            Text(
                text = selectedCar.displayName.uppercase(),
                color = TextPrimary,
                fontFamily = SpaceGroteskFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                letterSpacing = 1.2.sp,
            )
            Text(
                text = selectedCar.tagline,
                color = NeonIce.copy(alpha = 0.78f),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.sp,
                maxLines = 1,
            )
        }

        // COMPACT BOTTOM DOCK: 4 Car Cards + TOUR & DRIVE controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (compact) {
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
                            compact = true,
                            modifier = Modifier
                                .width(126.dp)
                                .height(carCardHeight),
                            onClick = { onSelectCar(car) },
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (car in CarSpec.entries) {
                        CarPickerCard(
                            car = car,
                            selected = car == selectedCar,
                            compact = false,
                            modifier = Modifier
                                .weight(1f)
                                .height(carCardHeight),
                            onClick = { onSelectCar(car) },
                        )
                    }
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Surface(
                    onClick = onCycleRaceMode,
                    color = GlassPanel,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.width(actionWidth).height(34.dp).testTag("race_mode_selector"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "MODE: ${selectedRaceMode.title}",
                            color = NeonIce,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            maxLines = 1,
                        )
                    }
                }

                Surface(
                    onClick = onStartRace,
                    color = NeonCyan.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.2.dp, NeonCyan),
                    modifier = Modifier
                        .width(actionWidth)
                        .height(42.dp)
                        .testTag("start_race_button"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text(
                            text = "STREET RACE",
                            color = NeonIce,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.7.sp,
                            maxLines = 1,
                        )
                    }
                }

                Surface(
                    onClick = onStartTour,
                    color = NeonMagenta.copy(alpha = 0.24f),
                    shape = RoundedCornerShape(12.dp),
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
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "TOUR (T)",
                            color = TextPrimary,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            letterSpacing = 0.7.sp,
                            maxLines = 1,
                        )
                    }
                }

                Button(
                    onClick = onStartDrive,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonCyan,
                        contentColor = VoidNight,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .width(actionWidth)
                        .height(48.dp)
                        .testTag("start_drive_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Start Driving",
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "DRIVE",
                        fontFamily = SpaceGroteskFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        letterSpacing = 1.2.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun CarPickerCard(
    car: CarSpec,
    selected: Boolean,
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
                .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 16.dp else 18.dp)
                        .clip(CircleShape)
                        .background(bodyColor)
                        .border(2.dp, accentColor, CircleShape),
                )
                Text(
                    text = car.displayName,
                    color = if (selected) TextPrimary else TextSecondary,
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 11.sp else 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            color = TextSecondary,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 8.sp,
            modifier = Modifier.width(22.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(3.5.dp)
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

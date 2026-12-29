package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.ui.res.painterResource
import com.example.R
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.game.CarSpec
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
    onSelectCar: (CarSpec) -> Unit,
    onSelectWeather: (WeatherMode) -> Unit,
    onToggleMute: () -> Unit,
    onStartDrive: () -> Unit,
    onStartTour: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0x88040714),
                        Color(0x18040714),
                        Color(0xAA040714),
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        // TOP BAR: Game Title + Weather Switcher + Audio Mute
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "NEON MONSOON",
                    color = TextPrimary,
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    letterSpacing = 2.4.sp,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "OPEN-WORLD DRIFT",
                        color = NeonCyan,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 1.4.sp,
                    )
                    if (bestDriftScore > 0) {
                        Text(
                            text = "BEST ${"%,d".format(bestDriftScore)}",
                            color = NeonAmber,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.8.sp,
                        )
                    }
                }
            }

            // Weather selector pills + Mute button (all >= 48.dp height)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = GlassPanel,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, GlassBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (mode in WeatherMode.entries) {
                            val selected = mode == weatherMode
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) NeonCyan.copy(alpha = 0.25f) else Color.Transparent)
                                    .border(
                                        width = if (selected) 1.2.dp else 0.dp,
                                        color = if (selected) NeonCyan else Color.Transparent,
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .clickable { onSelectWeather(mode) }
                                    .padding(horizontal = 10.dp)
                                    .testTag("weather_${mode.name.lowercase()}"),
                            ) {
                                Text(
                                    text = mode.label,
                                    color = if (selected) NeonIce else TextSecondary,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    letterSpacing = 0.8.sp,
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
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }

        // BOTTOM SECTION: 4 Car Cards + Primary DRIVE & MOVIE TOUR Actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (car in CarSpec.entries) {
                    CarPickerCard(
                        car = car,
                        selected = car == selectedCar,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelectCar(car) },
                    )
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Surface(
                    onClick = onStartTour,
                    color = NeonMagenta.copy(alpha = 0.24f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.2.dp, NeonMagenta),
                    modifier = Modifier
                        .width(156.dp)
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
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "TOUR (T)",
                            color = TextPrimary,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            letterSpacing = 0.8.sp,
                        )
                    }
                }

                Button(
                    onClick = onStartDrive,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonCyan,
                        contentColor = VoidNight,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .width(156.dp)
                        .height(54.dp)
                        .testTag("start_drive_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Start Driving",
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "DRIVE",
                        fontFamily = SpaceGroteskFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        letterSpacing = 1.4.sp,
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bodyColor = Color(car.bodyR, car.bodyG, car.bodyB)
    val accentColor = Color(car.accentR, car.accentG, car.accentB)

    Surface(
        onClick = onClick,
        color = if (selected) Color(0xD80D1730) else GlassPanel,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) accentColor else GlassBorder.copy(alpha = 0.35f),
        ),
        modifier = modifier
            .height(110.dp)
            .testTag("car_card_${car.name.lowercase()}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(bodyColor)
                        .border(2.dp, accentColor, CircleShape),
                )
                Column {
                    Text(
                        text = car.displayName,
                        color = if (selected) TextPrimary else TextSecondary,
                        fontFamily = SpaceGroteskFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                    Text(
                        text = car.tagline,
                        color = accentColor.copy(alpha = 0.85f),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 8.sp,
                        maxLines = 1,
                    )
                }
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
                .height(4.dp)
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

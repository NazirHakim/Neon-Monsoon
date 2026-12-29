"""Zero-dependency 3D city renderer + top-down map generator + real FPS benchmark.

Outputs (in city_builder/output/):
  - top_down_map.png       (960x960 architectural map of full 1,600m x 1,600m city)
  - street_glasscore.png   (960x540 street view: Downtown towers, signs, waterfall)
  - street_lantern.png     (960x540 street view: Lantern Market arches & shop signs)
  - street_harbor.png      (960x540 street view: Cable-stayed bridge & Harbor Docks)
"""

from __future__ import annotations

import math
import os
import subprocess
import time
from array import array
from typing import Dict, List, Optional, Tuple

from building_pieces import FaceData, PieceMesh, RGB, Vec3, rot_y
from city_world import (
    BRIDGE2_X,
    BRIDGE_HALF_W,
    BRIDGE_X,
    CANAL_Z_NORTH,
    CANAL_Z_SOUTH,
    MAIN_HALF_W,
    MAIN_X,
    MAIN_Z,
    SIDEWALK_OUTER,
    SIDE_HALF_W,
    SIDE_X,
    SIDE_Z,
    WATERFALL_POS,
    WATER_EDGE_SOUTH,
    WORLD_HALF,
    CityWorld,
    ShopSign,
    district_of,
    generate_city,
    is_on_main_road,
    is_on_side_street,
    is_on_sidewalk,
    is_water,
)

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
OUTPUT_DIR = os.path.join(SCRIPT_DIR, "output")

# ---------------------------------------------------------------------------
# Built-in 5x7 Bitmap Font (zero external fonts needed!)
# ---------------------------------------------------------------------------

FONT_5X7: Dict[str, List[str]] = {
    "A": ["01110", "10001", "10001", "11111", "10001", "10001", "10001"],
    "B": ["11110", "10001", "10001", "11110", "10001", "10001", "11110"],
    "C": ["01111", "10000", "10000", "10000", "10000", "10000", "01111"],
    "D": ["11110", "10001", "10001", "10001", "10001", "10001", "11110"],
    "E": ["11111", "10000", "10000", "11110", "10000", "10000", "11111"],
    "F": ["11111", "10000", "10000", "11110", "10000", "10000", "10000"],
    "G": ["01111", "10000", "10000", "10111", "10001", "10001", "01110"],
    "H": ["10001", "10001", "10001", "11111", "10001", "10001", "10001"],
    "I": ["11111", "00100", "00100", "00100", "00100", "00100", "11111"],
    "K": ["10001", "10010", "10100", "11000", "10100", "10010", "10001"],
    "L": ["10000", "10000", "10000", "10000", "10000", "10000", "11111"],
    "M": ["10001", "11011", "10101", "10101", "10001", "10001", "10001"],
    "N": ["10001", "11001", "10101", "10011", "10001", "10001", "10001"],
    "O": ["01110", "10001", "10001", "10001", "10001", "10001", "01110"],
    "P": ["11110", "10001", "10001", "11110", "10000", "10000", "10000"],
    "Q": ["01110", "10001", "10001", "10001", "10101", "10010", "01101"],
    "R": ["11110", "10001", "10001", "11110", "10100", "10010", "10001"],
    "S": ["01111", "10000", "10000", "01110", "00001", "00001", "11110"],
    "T": ["11111", "00100", "00100", "00100", "00100", "00100", "00100"],
    "U": ["10001", "10001", "10001", "10001", "10001", "10001", "01110"],
    "V": ["10001", "10001", "10001", "10001", "10001", "01010", "00100"],
    "W": ["10001", "10001", "10001", "10101", "10101", "11011", "10001"],
    "X": ["10001", "10001", "01010", "00100", "01010", "10001", "10001"],
    "Y": ["10001", "10001", "01010", "00100", "00100", "00100", "00100"],
    "Z": ["11111", "00001", "00010", "00100", "01000", "10000", "11111"],
    "0": ["01110", "10011", "10101", "10101", "11001", "10001", "01110"],
    "1": ["00100", "01100", "00100", "00100", "00100", "00100", "01110"],
    "2": ["01110", "10001", "00001", "00110", "01000", "10000", "11111"],
    "3": ["11110", "00001", "00001", "01110", "00001", "00001", "11110"],
    "4": ["00010", "00110", "01010", "10010", "11111", "00010", "00010"],
    "6": ["01110", "10000", "10000", "11110", "10001", "10001", "01110"],
    ",": ["00000", "00000", "00000", "00000", "00100", "00100", "01000"],
    " ": ["00000", "00000", "00000", "00000", "00000", "00000", "00000"],
    "-": ["00000", "00000", "00000", "11111", "00000", "00000", "00000"],
    "·": ["00000", "00000", "00000", "00100", "00000", "00000", "00000"],
}


def v_sub(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def v_dot(a: Vec3, b: Vec3) -> float:
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def v_cross(a: Vec3, b: Vec3) -> Vec3:
    return (
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )


def v_norm(a: Vec3) -> Vec3:
    l = math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
    return (0.0, 1.0, 0.0) if l < 1e-9 else (a[0] / l, a[1] / l, a[2] / l)


def _aces(x: float) -> float:
    x = max(0.0, x)
    return (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14)


def _srgb(x: float) -> int:
    x = max(0.0, min(1.0, _aces(x)))
    s = x * 12.92 if x <= 0.0031308 else 1.055 * (x ** (1.0 / 2.4)) - 0.055
    return int(max(0, min(255, s * 255.0 + 0.5)))


def _save_png(col_r: array, col_g: array, col_b: array, width: int, height: int, out_png: str) -> None:
    ppm = out_png.replace(".png", ".ppm")
    buf = bytearray(width * height * 3)
    for i in range(width * height):
        buf[i * 3] = _srgb(col_r[i])
        buf[i * 3 + 1] = _srgb(col_g[i])
        buf[i * 3 + 2] = _srgb(col_b[i])
    with open(ppm, "wb") as f:
        f.write(f"P6\n{width} {height}\n255\n".encode("ascii"))
        f.write(buf)
    subprocess.run(["convert", ppm, out_png], check=True)
    os.remove(ppm)


def _draw_text_2d(
    col_r: array,
    col_g: array,
    col_b: array,
    width: int,
    height: int,
    text: str,
    x0: int,
    y0: int,
    scale: int,
    color: RGB,
    shadow: bool = True,
) -> None:
    cx = x0
    for ch in text.upper():
        glyph = FONT_5X7.get(ch, FONT_5X7[" "])
        for ry, row in enumerate(glyph):
            for rx, bit in enumerate(row):
                if bit == "1":
                    for dy in range(scale):
                        py = y0 + ry * scale + dy
                        if 0 <= py < height:
                            for dx in range(scale):
                                px = cx + rx * scale + dx
                                if 0 <= px < width:
                                    idx = py * width + px
                                    col_r[idx] = color[0]
                                    col_g[idx] = color[1]
                                    col_b[idx] = color[2]
        cx += 6 * scale


# ---------------------------------------------------------------------------
# Top-Down City Map (960 x 960)
# ---------------------------------------------------------------------------

def render_top_down_map(world: CityWorld, out_png: str) -> None:
    size = 960
    n = size * size
    col_r = array("f", [0.025]) * n
    col_g = array("f", [0.035]) * n
    col_b = array("f", [0.068]) * n

    def w2p(x: float, z: float) -> Tuple[int, int]:
        u = (x + WORLD_HALF) / (2.0 * WORLD_HALF)
        v = (WORLD_HALF - z) / (2.0 * WORLD_HALF)
        return int(u * (size - 1)), int(v * (size - 1))

    # Ground, district color tinting, water, wide roads, lane lines, crosswalks & sidewalks
    for py in range(size):
        wz = WORLD_HALF - (py / (size - 1)) * 2.0 * WORLD_HALF
        row = py * size
        for px in range(size):
            wx = -WORLD_HALF + (px / (size - 1)) * 2.0 * WORLD_HALF
            idx = row + px

            # Water (Neon Bay Canal & southern harbor sea)
            if is_water(wx, wz) and not (
                CANAL_Z_SOUTH <= wz <= CANAL_Z_NORTH
                and (abs(wx - BRIDGE_X) <= BRIDGE_HALF_W or abs(wx - BRIDGE2_X) <= BRIDGE_HALF_W)
            ):
                rip = 0.02 * math.sin(wx * 0.08 + wz * 0.14)
                col_r[idx] = 0.012
                col_g[idx] = 0.055 + rip
                col_b[idx] = 0.125 + rip * 1.4
                continue

            # Main 4-lane roads + lane lines + zebra crosswalks
            if is_on_main_road(wx, wz):
                col_r[idx] = 0.085
                col_g[idx] = 0.098
                col_b[idx] = 0.130
                on_mx = any(abs(wx - mx) <= MAIN_HALF_W for mx in MAIN_X)
                on_mz = any(abs(wz - mz) <= MAIN_HALF_W for mz in MAIN_Z)
                if on_mx and on_mz:
                    continue
                if on_mx:
                    dx = min(abs(wx - mx) for mx in MAIN_X)
                    dz_int = min(abs(wz - mz) for mz in MAIN_Z)
                    # Zebra crosswalk right next to intersections
                    if 13.5 <= dz_int <= 21.0 and int((wx + 800.0) / 2.6) % 2 == 0:
                        col_r[idx], col_g[idx], col_b[idx] = 0.86, 0.92, 1.0
                    elif dx < 0.7:
                        col_r[idx], col_g[idx], col_b[idx] = 1.0, 0.68, 0.12
                    elif abs(dx - 6.0) < 0.55 and int((wz + 800.0) / 14.0) % 2 == 0:
                        col_r[idx], col_g[idx], col_b[idx] = 0.82, 0.88, 0.98
                else:
                    dz = min(abs(wz - mz) for mz in MAIN_Z)
                    dx_int = min(abs(wx - mx) for mx in MAIN_X)
                    if 13.5 <= dx_int <= 21.0 and int((wz + 800.0) / 2.6) % 2 == 0:
                        col_r[idx], col_g[idx], col_b[idx] = 0.86, 0.92, 1.0
                    elif dz < 0.7:
                        col_r[idx], col_g[idx], col_b[idx] = 1.0, 0.68, 0.12
                    elif abs(dz - 6.0) < 0.55 and int((wx + 800.0) / 14.0) % 2 == 0:
                        col_r[idx], col_g[idx], col_b[idx] = 0.82, 0.88, 0.98
                continue

            # Secondary side streets
            if is_on_side_street(wx, wz):
                col_r[idx], col_g[idx], col_b[idx] = 0.068, 0.078, 0.105
                continue

            # Sidewalks along main corridors
            if is_on_sidewalk(wx, wz):
                col_r[idx], col_g[idx], col_b[idx] = 0.16, 0.19, 0.24
                continue

            # District ground tint
            d = district_of(wx, wz)
            if d == "Glasscore Downtown":
                col_r[idx], col_g[idx], col_b[idx] = 0.025, 0.055, 0.105
            elif d == "Lantern Market":
                col_r[idx], col_g[idx], col_b[idx] = 0.075, 0.032, 0.068
            else:
                col_r[idx], col_g[idx], col_b[idx] = 0.028, 0.068, 0.058

    def fill_rect(x0: float, z0: float, x1: float, z1: float, col: RGB) -> None:
        px0, py0 = w2p(min(x0, x1), max(z0, z1))
        px1, py1 = w2p(max(x0, x1), min(z0, z1))
        for py in range(max(0, py0), min(size, py1 + 1)):
            row = py * size
            for px in range(max(0, px0), min(size, px1 + 1)):
                idx = row + px
                col_r[idx], col_g[idx], col_b[idx] = col

    # Draw building footprints color-coded per district
    for inst in world.instances:
        x, y, z = inst.pos
        if inst.piece_id == "BP_01_GlassTowerBase":
            fill_rect(x - 11, z - 11, x + 11, z + 11, (0.04, 0.36, 0.62))
            fill_rect(x - 8.5, z - 8.5, x + 8.5, z + 8.5, (0.08, 0.72, 0.96))
        elif inst.piece_id == "BP_04_SkybridgeSpan":
            fill_rect(x - 14, z - 2.8, x + 14, z + 2.8, (0.15, 0.88, 1.0))
        elif inst.piece_id == "BP_05_MarketShopGround":
            fill_rect(x - 8.5, z - 7.5, x + 8.5, z + 7.5, (0.58, 0.14, 0.36))
            fill_rect(x - 6.0, z - 5.0, x + 6.0, z + 5.0, (1.0, 0.34, 0.56))
        elif inst.piece_id == "BP_08_AlleyArchFrame":
            fill_rect(x - 11, z - 1.5, x + 11, z + 1.5, (1.0, 0.66, 0.12))
        elif inst.piece_id == "BP_09_DockContainer":
            fill_rect(x - 6, z - 2.5, x + 6, z + 2.5, (0.08, 0.62, 0.42))
        elif inst.piece_id == "BP_10_DockWarehouse":
            fill_rect(x - 14, z - 10, x + 14, z + 10, (0.14, 0.34, 0.28))
        elif inst.piece_id == "BP_11_GantryCrane":
            fill_rect(x - 10, z - 6, x + 10, z + 6, (1.0, 0.58, 0.08))
            fill_rect(x - 2.5, z - 24, x + 2.5, z + 8, (1.0, 0.70, 0.14))
        elif inst.piece_id == "BP_12_FuelSiloTank":
            fill_rect(x - 6, z - 6, x + 6, z + 6, (0.28, 0.38, 0.44))

    # Draw Cable-Stayed Bridge highlight
    fill_rect(BRIDGE_X - 15.0, CANAL_Z_SOUTH, BRIDGE_X - 12.2, CANAL_Z_NORTH, (0.0, 0.96, 0.78))
    fill_rect(BRIDGE_X + 12.2, CANAL_Z_SOUTH, BRIDGE_X + 15.0, CANAL_Z_NORTH, (0.0, 0.96, 0.78))
    fill_rect(BRIDGE2_X - 14.5, CANAL_Z_SOUTH, BRIDGE2_X - 12.5, CANAL_Z_NORTH, (0.0, 0.85, 0.72))
    fill_rect(BRIDGE2_X + 12.5, CANAL_Z_SOUTH, BRIDGE2_X + 14.5, CANAL_Z_NORTH, (0.0, 0.85, 0.72))

    # Draw Waterfall Park Plaza
    wx, _, wz = WATERFALL_POS
    fill_rect(wx - 22, wz - 28, wx + 32, wz + 28, (0.06, 0.42, 0.62))
    fill_rect(wx - 2, wz - 20, wx + 18, wz + 20, (0.35, 0.95, 1.0))

    # Trees (green dots)
    for t in world.trees:
        px, py = w2p(t.pos[0], t.pos[2])
        for dy in range(-2, 3):
            for dx in range(-2, 3):
                if dx * dx + dy * dy <= 5 and 0 <= px + dx < size and 0 <= py + dy < size:
                    idx = (py + dy) * size + (px + dx)
                    col_r[idx], col_g[idx], col_b[idx] = (0.08, 0.72, 0.38)

    # Traffic cars (crisp glowing headlight-white dots along lanes)
    for c in world.traffic:
        pos, _ = c.world_pose()
        px, py = w2p(pos[0], pos[2])
        for dy in range(-1, 2):
            for dx in range(-1, 2):
                if 0 <= px + dx < size and 0 <= py + dy < size:
                    idx = (py + dy) * size + (px + dx)
                    col_r[idx], col_g[idx], col_b[idx] = (1.0, 0.96, 0.82)

    # Crisp legend & district title labels
    # Dark pill backing for readability
    def label_box(text: str, x: int, y: int, scale: int, fg: RGB):
        tw = len(text) * 6 * scale + 12
        th = 7 * scale + 10
        for py in range(max(0, y - 5), min(size, y + th - 5)):
            for px in range(max(0, x - 6), min(size, x + tw - 6)):
                idx = py * size + px
                col_r[idx] *= 0.25
                col_g[idx] *= 0.25
                col_b[idx] *= 0.25
        _draw_text_2d(col_r, col_g, col_b, size, size, text, x, y, scale, fg)

    label_box("NEON MONSOON - 1,600M X 1,600M MAP", 24, 22, 2, (0.0, 0.96, 1.0))
    label_box("GLASSCORE DOWNTOWN", 95, 250, 2, (0.20, 0.96, 1.0))
    label_box("LANTERN MARKET", 575, 250, 2, (1.0, 0.32, 0.62))
    label_box("WATERFALL", 355, 392, 2, (0.55, 0.98, 1.0))
    label_box("NEON BAY BRIDGE", 412, 636, 2, (0.0, 0.98, 0.78))
    label_box("HARBOR DOCKS", 385, 785, 2, (0.10, 0.96, 0.56))

    _save_png(col_r, col_g, col_b, size, size, out_png)
    print(f"Rendered {out_png} ({size}x{size})")


# ---------------------------------------------------------------------------
# Street-Level 3D Perspective Renderer (with 3D Bitmap Shop Signs & Bloom!)
# ---------------------------------------------------------------------------

def render_street_view(
    world: CityWorld,
    cam_pos: Vec3,
    cam_target: Vec3,
    fov_deg: float,
    out_png: str,
    width: int = 960,
    height: int = 540,
    sky_tint: RGB = (0.03, 0.06, 0.14),
    draw_dist: float = 340.0,
) -> float:
    t0 = time.perf_counter()

    fwd = v_norm(v_sub(cam_target, cam_pos))
    right = v_norm(v_cross(fwd, (0.0, 1.0, 0.0)))
    up = v_norm(v_cross(right, fwd))
    f_len = (height * 0.5) / math.tan(math.radians(fov_deg * 0.5))
    cx = width * 0.5
    cy = height * 0.5

    n_pix = width * height
    col_r = array("f", [0.0]) * n_pix
    col_g = array("f", [0.0]) * n_pix
    col_b = array("f", [0.0]) * n_pix
    glow_r = array("f", [0.0]) * n_pix
    glow_g = array("f", [0.0]) * n_pix
    glow_b = array("f", [0.0]) * n_pix
    zbuf = array("f", [1e9]) * n_pix

    fog_r, fog_g, fog_b = sky_tint

    # Rainy midnight sky gradient + analytic wet roads, lane lines, crosswalks & bay water
    for y in range(height):
        sy = (cy - y) / f_len
        v = y / max(1, height - 1)
        row = y * width
        # Smooth sky gradient
        sr = 0.008 + fog_r * (min(1.0, v * 1.9) ** 1.6)
        sg = 0.014 + fog_g * (min(1.0, v * 1.9) ** 1.5)
        sb = 0.036 + fog_b * (min(1.0, v * 1.9) ** 1.4)
        for x in range(width):
            sx = (x - cx) / f_len
            dx = right[0] * sx + up[0] * sy + fwd[0]
            dy = right[1] * sx + up[1] * sy + fwd[1]
            dz = right[2] * sx + up[2] * sy + fwd[2]
            idx = row + x
            if dy >= -0.002:
                col_r[idx] = sr
                col_g[idx] = sg
                col_b[idx] = sb
                continue
            t = -cam_pos[1] / dy
            if t <= 0.0 or t > draw_dist * 1.5:
                col_r[idx] = sr
                col_g[idx] = sg
                col_b[idx] = sb
                continue
            wx = cam_pos[0] + dx * t
            wz = cam_pos[2] + dz * t
            fog_f = math.exp(-((t / (draw_dist * 0.72)) ** 2))
            zbuf[idx] = t

            if is_water(wx, wz):
                rip = 0.035 * math.sin(wx * 0.35 + wz * 0.55)
                sheen = 0.14 * math.exp(-abs(wx) * 0.012)
                rr = 0.012 + sheen * 0.18
                gg = 0.048 + rip + sheen * 0.85
                bb = 0.11 + rip * 1.5 + sheen * 1.0
            elif is_on_main_road(wx, wz):
                # Wet asphalt puddle sheen
                puddle = 0.5 + 0.5 * math.sin(wx * 0.18) * math.cos(wz * 0.14)
                rr = 0.032 + puddle * 0.015
                gg = 0.040 + puddle * 0.022
                bb = 0.062 + puddle * 0.036
                # Subtle cyan/magenta wet streetlight reflection strip down avenues
                d_lane = min(abs(wx - mx) for mx in MAIN_X)
                if d_lane < MAIN_HALF_W:
                    glow_band = math.exp(-((d_lane - 9.0) / 3.8) ** 2) + math.exp(-((d_lane + 9.0) / 3.8) ** 2)
                    if wx > 200.0:
                        rr += glow_band * 0.16
                        gg += glow_band * 0.04
                        bb += glow_band * 0.12
                    else:
                        gg += glow_band * 0.11
                        bb += glow_band * 0.18
                # Lane markings & crosswalk zebra stripes
                on_mx = any(abs(wx - mx) <= MAIN_HALF_W for mx in MAIN_X)
                on_mz = any(abs(wz - mz) <= MAIN_HALF_W for mz in MAIN_Z)
                if on_mx and not on_mz:
                    dx_m = min(abs(wx - mx) for mx in MAIN_X)
                    dz_int = min(abs(wz - mz) for mz in MAIN_Z)
                    if 13.0 <= dz_int <= 21.0 and int((wx + 800.0) / 2.2) % 2 == 0:
                        rr, gg, bb = 0.82, 0.90, 1.0
                    elif dx_m < 0.28 or (0.55 < dx_m < 0.82):
                        rr, gg, bb = 1.0, 0.66, 0.10
                    elif abs(dx_m - 6.0) < 0.24 and int((wz + 800.0) / 9.0) % 2 == 0:
                        rr, gg, bb = 0.82, 0.88, 0.98
                    elif abs(dx_m - 11.4) < 0.22:
                        rr, gg, bb = 0.55, 0.72, 0.92
                elif on_mz and not on_mx:
                    dz_m = min(abs(wz - mz) for mz in MAIN_Z)
                    dx_int = min(abs(wx - mx) for mx in MAIN_X)
                    if 13.0 <= dx_int <= 21.0 and int((wz + 800.0) / 2.2) % 2 == 0:
                        rr, gg, bb = 0.82, 0.90, 1.0
                    elif dz_m < 0.28 or (0.55 < dz_m < 0.82):
                        rr, gg, bb = 1.0, 0.66, 0.10
                    elif abs(dz_m - 6.0) < 0.24 and int((wx + 800.0) / 9.0) % 2 == 0:
                        rr, gg, bb = 0.82, 0.88, 0.98
            elif is_on_side_street(wx, wz):
                rr, gg, bb = 0.036, 0.042, 0.058
            elif is_on_sidewalk(wx, wz):
                tile = 0.015 if ((int(wx * 0.5) + int(wz * 0.5)) % 2 == 0) else 0.0
                rr, gg, bb = 0.085 + tile, 0.095 + tile, 0.125 + tile
            else:
                rr, gg, bb = 0.025, 0.032, 0.052

            col_r[idx] = fog_r * (1.0 - fog_f) + rr * fog_f
            col_g[idx] = fog_g * (1.0 - fog_f) + gg * fog_f
            col_b[idx] = fog_b * (1.0 - fog_f) + bb * fog_f

    light_dir = v_norm((0.35, 0.78, -0.45))

    def draw_face(p0: Vec3, p1: Vec3, p2: Vec3, n: Vec3, base_col: RGB, em: float) -> None:
        r0 = v_sub(p0, cam_pos)
        r1 = v_sub(p1, cam_pos)
        r2 = v_sub(p2, cam_pos)
        cz0 = v_dot(r0, fwd)
        cz1 = v_dot(r1, fwd)
        cz2 = v_dot(r2, fwd)
        if cz0 <= 0.6 or cz1 <= 0.6 or cz2 <= 0.6:
            return
        avg_z = (cz0 + cz1 + cz2) / 3.0
        if avg_z > draw_dist:
            return

        x0 = cx + (v_dot(r0, right) / cz0) * f_len
        y0 = cy - (v_dot(r0, up) / cz0) * f_len
        x1 = cx + (v_dot(r1, right) / cz1) * f_len
        y1 = cy - (v_dot(r1, up) / cz1) * f_len
        x2 = cx + (v_dot(r2, right) / cz2) * f_len
        y2 = cy - (v_dot(r2, up) / cz2) * f_len

        area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
        if abs(area) < 0.15:
            return

        minx = max(0, int(min(x0, x1, x2)))
        maxx = min(width - 1, int(max(x0, x1, x2)) + 1)
        miny = max(0, int(min(y0, y1, y2)))
        maxy = min(height - 1, int(max(y0, y1, y2)) + 1)
        if minx > maxx or miny > maxy:
            return

        fog_f = math.exp(-((avg_z / (draw_dist * 0.78)) ** 2))
        if em > 0.0:
            rr = base_col[0] * (1.0 + em * 0.85)
            gg = base_col[1] * (1.0 + em * 0.85)
            bb = base_col[2] * (1.0 + em * 0.85)
            gr, gg_l, gb = base_col[0] * em * fog_f, base_col[1] * em * fog_f, base_col[2] * em * fog_f
        else:
            ndotl = abs(v_dot(n, light_dir))
            shade = 0.28 + 0.95 * ndotl
            rr = base_col[0] * shade
            gg = base_col[1] * shade
            bb = base_col[2] * shade
            gr = gg_l = gb = 0.0

        fr = fog_r * (1.0 - fog_f) + rr * fog_f
        fg = fog_g * (1.0 - fog_f) + gg * fog_f
        fb = fog_b * (1.0 - fog_f) + bb * fog_f

        inv_area = 1.0 / area
        iz0, iz1, iz2 = 1.0 / cz0, 1.0 / cz1, 1.0 / cz2
        is_glow = em > 0.45

        for py in range(miny, maxy + 1):
            pyf = py + 0.5
            row = py * width
            for px in range(minx, maxx + 1):
                pxf = px + 0.5
                w0 = ((x1 - pxf) * (y2 - pyf) - (y1 - pyf) * (x2 - pxf)) * inv_area
                if w0 < 0.0:
                    continue
                w1 = ((x2 - pxf) * (y0 - pyf) - (y2 - pyf) * (x0 - pxf)) * inv_area
                if w1 < 0.0:
                    continue
                w2 = 1.0 - w0 - w1
                if w2 < 0.0:
                    continue
                z = 1.0 / (w0 * iz0 + w1 * iz1 + w2 * iz2)
                idx = row + px
                if z < zbuf[idx]:
                    zbuf[idx] = z
                    col_r[idx] = fr
                    col_g[idx] = fg
                    col_b[idx] = fb
                    if is_glow:
                        glow_r[idx] = gr
                        glow_g[idx] = gg_l
                        glow_b[idx] = gb

    def draw_mesh_at(mesh: PieceMesh, pos: Vec3, yaw: float = 0.0, scale: float = 1.0, tint: Optional[RGB] = None) -> None:
        ox, oy, oz = pos
        # Coarse distance cull
        d_sq = (ox - cam_pos[0]) ** 2 + (oz - cam_pos[2]) ** 2
        if d_sq > (draw_dist + 40.0) ** 2:
            return
        if yaw == 0.0 and scale == 1.0:
            for f in mesh.faces:
                c = tint if (tint is not None and f.emissive == 0.0) else f.color
                draw_face(
                    (f.p0[0] + ox, f.p0[1] + oy, f.p0[2] + oz),
                    (f.p1[0] + ox, f.p1[1] + oy, f.p1[2] + oz),
                    (f.p2[0] + ox, f.p2[1] + oy, f.p2[2] + oz),
                    f.n, c, f.emissive,
                )
        else:
            cs, sn = math.cos(yaw), math.sin(yaw)
            for f in mesh.faces:
                c = tint if (tint is not None and f.emissive == 0.0) else f.color
                p0 = (f.p0[0] * cs + f.p0[2] * sn + ox, f.p0[1] + oy, -f.p0[0] * sn + f.p0[2] * cs + oz)
                p1 = (f.p1[0] * cs + f.p1[2] * sn + ox, f.p1[1] + oy, -f.p1[0] * sn + f.p1[2] * cs + oz)
                p2 = (f.p2[0] * cs + f.p2[2] * sn + ox, f.p2[1] + oy, -f.p2[0] * sn + f.p2[2] * cs + oz)
                nn = (f.n[0] * cs + f.n[2] * sn, f.n[1], -f.n[0] * sn + f.n[2] * cs)
                draw_face(p0, p1, p2, nn, c, f.emissive)

    # Render landmarks (Bridge & Waterfall) without aggressive distance cull
    for f in world.bridge_mesh.faces:
        draw_face(f.p0, f.p1, f.p2, f.n, f.color, f.emissive)
    for f in world.waterfall_mesh.faces:
        draw_face(f.p0, f.p1, f.p2, f.n, f.color, f.emissive)

    # Render instanced building pieces
    for inst in world.instances:
        draw_mesh_at(world.building_pieces[inst.piece_id], inst.pos, inst.rot_y, inst.scale)

    # Render streetlights, trees, traffic cars, pedestrians
    sl_mesh = world.prop_meshes["StreetLight"]
    for inst in world.streetlights:
        draw_mesh_at(sl_mesh, inst.pos, inst.rot_y)
    tr_mesh = world.prop_meshes["Tree"]
    for inst in world.trees:
        draw_mesh_at(tr_mesh, inst.pos, inst.rot_y)
    tc_mesh = world.prop_meshes["TrafficCar"]
    for car in world.traffic:
        pos, yaw = car.world_pose()
        draw_mesh_at(tc_mesh, pos, yaw)
    pd_mesh = world.prop_meshes["Pedestrian"]
    for ped in world.pedestrians:
        pos, yaw = ped.world_pose()
        draw_mesh_at(pd_mesh, pos, yaw)

    # Render glowing 3D Neon Shop Signs with real made-up names via 5x7 bitmap pixels!
    def draw_sign_3d(sign: ShopSign) -> None:
        ox, oy, oz = sign.pos
        d_sq = (ox - cam_pos[0]) ** 2 + (oz - cam_pos[2]) ** 2
        if d_sq > (draw_dist) ** 2:
            return
        # Frame backing board
        hw, hh = sign.width * 0.5, sign.height * 0.5
        cs, sn = math.cos(sign.rot_y), math.sin(sign.rot_y)
        def xform(lx: float, ly: float, lz: float) -> Vec3:
            return (lx * cs + lz * sn + ox, ly + oy, -lx * sn + lz * cs + oz)
        # Draw backing box quad
        nrm = (sn, 0.0, cs)
        p0, p1, p2, p3 = xform(-hw, -hh, 0.0), xform(hw, -hh, 0.0), xform(hw, hh, 0.0), xform(-hw, hh, 0.0)
        draw_face(p0, p1, p2, nrm, sign.bg_color, 0.25)
        draw_face(p0, p2, p3, nrm, sign.bg_color, 0.25)
        # Draw crisp glowing border trim
        b = 0.22
        for (ax, ay, bx, by) in [(-hw, hh - b, hw, hh), (-hw, -hh, hw, -hh + b), (-hw, -hh, -hw + b, hh), (hw - b, -hh, hw, hh)]:
            q0, q1, q2, q3 = xform(ax, ay, 0.08), xform(bx, ay, 0.08), xform(bx, by, 0.08), xform(ax, by, 0.08)
            draw_face(q0, q1, q2, nrm, sign.fg_color, 1.45)
            draw_face(q0, q2, q3, nrm, sign.fg_color, 1.45)
        # Draw glowing bitmap letters directly onto sign plane
        txt = sign.text.upper()
        cols = len(txt) * 6 - 1
        cell_w = (sign.width * 0.84) / max(1, cols)
        cell_h = (sign.height * 0.62) / 7.0
        for ci, ch in enumerate(txt):
            glyph = FONT_5X7.get(ch, FONT_5X7[" "])
            for gy, grow in enumerate(glyph):
                for gx, bit in enumerate(grow):
                    if bit != "1":
                        continue
                    lx0 = -sign.width * 0.42 + (ci * 6 + gx) * cell_w
                    ly1 = sign.height * 0.31 - gy * cell_h
                    lx1 = lx0 + cell_w * 0.92
                    ly0 = ly1 - cell_h * 0.92
                    q0 = xform(lx0, ly0, 0.14)
                    q1 = xform(lx1, ly0, 0.14)
                    q2 = xform(lx1, ly1, 0.14)
                    q3 = xform(lx0, ly1, 0.14)
                    draw_face(q0, q1, q2, nrm, sign.fg_color, 1.85)
                    draw_face(q0, q2, q3, nrm, sign.fg_color, 1.85)

    for sign in world.signs:
        draw_sign_3d(sign)

    # Subtle slanted rain streaks overlay (atmospheric rainy night feel!)
    rng_seed = int(cam_pos[0] * 17 + cam_pos[2] * 31) & 0xFFFF
    for i in range(180):
        rng_seed = (rng_seed * 1103515245 + 12345) & 0x7FFFFFFF
        rx = rng_seed % width
        rng_seed = (rng_seed * 1103515245 + 12345) & 0x7FFFFFFF
        ry = rng_seed % (height - 24)
        for s in range(16):
            px = rx + s // 4
            py = ry + s
            if 0 <= px < width and 0 <= py < height:
                idx = py * width + px
                col_r[idx] += 0.11
                col_g[idx] += 0.18
                col_b[idx] += 0.28

    # Fast separable box-blur bloom around neon windows, signs, lamps, waterfall & headlights
    def blur_glow(src: array, radius: int) -> array:
        tmp = array("f", [0.0]) * n_pix
        out = array("f", [0.0]) * n_pix
        inv = 1.0 / (2 * radius + 1)
        for y in range(height):
            row = y * width
            acc = 0.0
            for x in range(-radius, radius + 1):
                acc += src[row + max(0, min(width - 1, x))]
            for x in range(width):
                tmp[row + x] = acc * inv
                acc -= src[row + max(0, x - radius)]
                acc += src[row + min(width - 1, x + radius + 1)]
        for x in range(width):
            acc = 0.0
            for y in range(-radius, radius + 1):
                acc += tmp[max(0, min(height - 1, y)) * width + x]
            for y in range(height):
                out[y * width + x] = acc * inv
                acc -= tmp[max(0, y - radius) * width + x]
                acc += tmp[min(height - 1, y + radius + 1) * width + x]
        return out

    for rad, strength in ((4, 0.34), (11, 0.24)):
        br = blur_glow(glow_r, rad)
        bg = blur_glow(glow_g, rad)
        bb = blur_glow(glow_b, rad)
        for i in range(n_pix):
            col_r[i] += br[i] * strength
            col_g[i] += bg[i] * strength
            col_b[i] += bb[i] * strength

    _save_png(col_r, col_g, col_b, width, height, out_png)
    elapsed = time.perf_counter() - t0
    print(f"Rendered {out_png} ({width}x{height}) in {elapsed:.2f}s ({1.0 / elapsed:.2f} FPS)")
    return elapsed


def main():
    os.makedirs(OUTPUT_DIR, exist_ok=True)
    tg0 = time.perf_counter()
    world = generate_city(seed=42)
    gen_ms = (time.perf_counter() - tg0) * 1000.0

    # Benchmark simulation loop (200 ticks of 84 traffic cars + 160 pedestrians)
    ts0 = time.perf_counter()
    for _ in range(200):
        world.step_simulation(1.0 / 60.0)
    sim_fps = 200.0 / (time.perf_counter() - ts0)

    unique_bp_tris = sum(m.tri_count for m in world.building_pieces.values())
    total_inst_tris = world.total_instanced_triangles()
    print(f"City Stats:")
    print(f"  Map size               : 1,600 m x 1,600 m")
    print(f"  Unique building pieces : {len(world.building_pieces)} ({unique_bp_tris} unique tris)")
    print(f"  Building stacks placed : {world.building_count} ({len(world.instances)} piece instances)")
    print(f"  Streetlights / Trees   : {len(world.streetlights)} / {len(world.trees)}")
    print(f"  Shop signs (made-up)   : {len(world.signs)}")
    print(f"  Traffic cars / People  : {len(world.traffic)} / {len(world.pedestrians)}")
    print(f"  Total instanced tris   : {total_inst_tris}")
    print(f"  City generation time   : {gen_ms:.1f} ms")
    print(f"  Simulation tick rate   : {sim_fps:.0f} ticks/sec")

    # 1. Architectural Top-Down Map
    render_top_down_map(world, os.path.join(OUTPUT_DIR, "top_down_map.png"))

    # 2. Street View 1 — Glasscore Downtown + Waterfall Park + Shop Signs + Crosswalk + Traffic/People
    t1 = render_street_view(
        world,
        cam_pos=(6.5, 4.6, -135.0),
        cam_target=(-20.0, 13.5, 135.0),
        fov_deg=56.0,
        out_png=os.path.join(OUTPUT_DIR, "street_glasscore.png"),
        sky_tint=(0.025, 0.068, 0.165),
        draw_dist=380.0,
    )
    # 3. Street View 2 — Lantern Market + Overhead Lantern Arches + Made-Up Shop Signs
    t2 = render_street_view(
        world,
        cam_pos=(401.5, 4.0, -32.0),
        cam_target=(400.0, 10.0, 135.0),
        fov_deg=58.0,
        out_png=os.path.join(OUTPUT_DIR, "street_lantern.png"),
        sky_tint=(0.115, 0.032, 0.088),
        draw_dist=320.0,
    )
    # 4. Street View 3 — Cable-Stayed Neon Bay Bridge & Harbor Docks Gantry Cranes
    t3 = render_street_view(
        world,
        cam_pos=(-4.0, 8.8, -125.0),
        cam_target=(2.0, 12.5, -360.0),
        fov_deg=58.0,
        out_png=os.path.join(OUTPUT_DIR, "street_harbor.png"),
        sky_tint=(0.022, 0.075, 0.095),
        draw_dist=420.0,
    )
    avg_render_fps = 3.0 / (t1 + t2 + t3)
    print(f"Average Python software-render FPS (960x540): {avg_render_fps:.2f} FPS")


if __name__ == "__main__":
    main()

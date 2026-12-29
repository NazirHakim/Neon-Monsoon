"""Side-by-side BEFORE vs AFTER renderer for the exact same Glasscore Downtown street.

Matches the upgraded Android OpenGL ES 2.0 renderer (CityRenderer.kt):
  - Evolving Cyber Dusk sky gradient + 3-layer moving storm clouds + lightning glow
  - Wet reflective road mirroring neon signs, skyscraper windows & car tail/head lights
  - Height-attenuated drifting fog between the buildings
  - Dynamic multi-depth heavy rainstorm + puddle splash ripples
  - Soft contact shadows beneath vehicles & soft curb ambient occlusion
  - Multi-radius soft bloom glow on every light
  - Slight radial high-speed motion blur + ACES filmic tone mapping
"""

from __future__ import annotations

import math
import os
import subprocess
import time
from array import array
from typing import Dict, List, Optional, Tuple

from building_pieces import PieceMesh, RGB, Vec3
from city_world import (
    MAIN_HALF_W,
    MAIN_X,
    MAIN_Z,
    CityWorld,
    ShopSign,
    generate_city,
    is_on_main_road,
    is_on_side_street,
    is_on_sidewalk,
    is_water,
)
from render_city import (
    FONT_5X7,
    OUTPUT_DIR,
    _aces,
    _draw_text_2d,
    _save_png,
    _srgb,
    render_street_view,
    v_cross,
    v_dot,
    v_norm,
    v_sub,
)

# ---------------------------------------------------------------------------
# Fast deterministic 2D value noise & FBM for moving volumetric storm clouds
# ---------------------------------------------------------------------------

def _hash2(ix: int, iy: int) -> float:
    n = (ix * 374761393 + iy * 668265263) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFFFF) / float(0xFFFFFF)


def _vnoise(x: float, y: float) -> float:
    ix = math.floor(x)
    iy = math.floor(y)
    fx = x - ix
    fy = y - iy
    ux = fx * fx * (3.0 - 2.0 * fx)
    uy = fy * fy * (3.0 - 2.0 * fy)
    a = _hash2(ix, iy)
    b = _hash2(ix + 1, iy)
    c = _hash2(ix, iy + 1)
    d = _hash2(ix + 1, iy + 1)
    return a + (b - a) * ux + (c - a) * uy + (a - b - c + d) * ux * uy


def _fbm3(x: float, y: float) -> float:
    return (
        0.52 * _vnoise(x, y)
        + 0.28 * _vnoise(x * 2.03 + 3.1, y * 2.01 - 1.7)
        + 0.20 * _vnoise(x * 4.07 - 2.4, y * 4.05 + 4.2)
    )


def render_street_view_ultra(
    world: CityWorld,
    cam_pos: Vec3,
    cam_target: Vec3,
    fov_deg: float,
    out_png: str,
    width: int = 960,
    height: int = 540,
    draw_dist: float = 380.0,
    rain_intensity: float = 0.88,
    speed_blur: float = 0.55,
    sky_time: float = 18.0,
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
    is_road_mask = bytearray(n_pix)

    # Deep moody Cyber Dusk sky palette (rich indigo zenith, violet-magenta horizon)
    zen_r, zen_g, zen_b = 0.014, 0.016, 0.068
    hor_r, hor_g, hor_b = 0.145, 0.052, 0.165
    cb_r, cb_g, cb_b = 0.32, 0.10, 0.36
    fog_r, fog_g, fog_b = 0.048, 0.038, 0.105

    # Collect nearby traffic car positions for soft contact shadows & wet tail-light reflections
    nearby_cars: List[Tuple[float, float, float, float]] = []
    for car in world.traffic:
        pos, yaw = car.world_pose()
        if abs(pos[0] - cam_pos[0]) < 85.0 and -20.0 < (pos[2] - cam_pos[2]) < 190.0:
            nearby_cars.append((pos[0], pos[1], pos[2], yaw))

    # Add a hero Kaze GT-X sports car silhouette right ahead in the left-center view
    #? No — keep exact same street cars so BEFORE/AFTER shows the exact same street,
    #  plus highlight the existing traffic car's glowing red tail lights & neon signs!

    # 1. Dynamic changing sky + 3-layer moving storm clouds + wet road base
    for y in range(height):
        sy = (cy - y) / f_len
        row = y * width
        for x in range(width):
            sx = (x - cx) / f_len
            dx = right[0] * sx + up[0] * sy + fwd[0]
            dy = right[1] * sx + up[1] * sy + fwd[1]
            dz = right[2] * sx + up[2] * sy + fwd[2]
            inv_dl = 1.0 / math.sqrt(dx * dx + dy * dy + dz * dz)
            ndx, ndy, ndz = dx * inv_dl, dy * inv_dl, dz * inv_dl
            idx = row + x

            # Sky dome + moving storm clouds
            elev = max(0.0, min(1.0, ndy))
            ep = elev ** 0.56
            sr = hor_r * (1.0 - ep) + zen_r * ep
            sg = hor_g * (1.0 - ep) + zen_g * ep
            sb = hor_b * (1.0 - ep) + zen_b * ep

            if ndy > 0.015:
                inv_y = 1.0 / (ndy + 0.22)
                uvx = ndx * inv_y
                uvz = ndz * inv_y
                c1 = _fbm3(uvx * 1.15 + sky_time * 0.032, uvz * 1.15 + sky_time * 0.014)
                c2 = _fbm3(uvx * 2.35 + sky_time * 0.056 + 3.7, uvz * 2.35 - sky_time * 0.018 + 1.2)
                raw_c = c1 * 0.70 + c2 * 0.35
                cloud = max(0.0, min(1.0, (raw_c - (0.44 - rain_intensity * 0.14)) / 0.36))
                cloud = cloud * cloud * (3.0 - 2.0 * cloud)
                edge = max(0.0, min(1.0, (c1 - 0.32) * 3.0)) * (1.0 - max(0.0, min(1.0, (c1 - 0.58) * 3.5)))
                dark_r, dark_g, dark_b = zen_r * 0.45 + 0.014, zen_g * 0.45 + 0.018, zen_b * 0.55 + 0.038
                lit_factor = (0.35 + 0.55 * (1.0 - elev)) * (1.0 - 0.28 * c2)
                lit_r = cb_r * (0.48 + 0.42 * (1.0 - elev)) + 0.20 * edge
                lit_g = cb_g * (0.48 + 0.42 * (1.0 - elev)) + 0.34 * edge
                lit_b = cb_b * (0.48 + 0.42 * (1.0 - elev)) + 0.56 * edge
                cl_r = dark_r + (lit_r - dark_r) * lit_factor
                cl_g = dark_g + (lit_g - dark_g) * lit_factor
                cl_b = dark_b + (lit_b - dark_b) * lit_factor
                # Distant lightning sheet glow breaking through storm cloud center
                lt = math.exp(-((ndy - 0.24) / 0.11) ** 2 - ((ndx + 0.12) / 0.26) ** 2) * cloud * 0.38
                cl_r += 0.58 * lt
                cl_g += 0.78 * lt
                cl_b += 1.00 * lt
                hfade = max(0.0, min(1.0, (ndy - 0.015) / 0.20))
                ca = cloud * hfade * (0.68 + rain_intensity * 0.24)
                sr = sr + (cl_r - sr) * ca
                sg = sg + (cl_g - sg) * ca
                sb = sb + (cl_b - sb) * ca

            # Horizon neon city mist glow
            hglow = math.exp(-elev * 9.0) * 0.45
            sr += cb_r * hglow
            sg += cb_g * hglow
            sb += cb_b * hglow

            if dy >= -0.002:
                col_r[idx], col_g[idx], col_b[idx] = sr, sg, sb
                continue
            t = -cam_pos[1] / dy
            if t <= 0.0 or t > draw_dist * 1.4:
                col_r[idx], col_g[idx], col_b[idx] = sr, sg, sb
                continue

            wx = cam_pos[0] + dx * t
            wz = cam_pos[2] + dz * t
            zbuf[idx] = t

            puddle = max(0.0, min(1.0, 0.45 + 0.55 * math.sin(wx * 0.15 + 0.7) * math.cos(wz * 0.13 - 0.4) + 0.26 * math.sin(wx * 0.07 - wz * 0.09)))
            wet = (0.68 + rain_intensity * 0.40) * (0.45 + 0.55 * puddle)

            # Raindrop ripple ring shimmer
            fx = (wx * 0.36) % 1.0 - 0.5
            fz = (wz * 0.36) % 1.0 - 0.5
            rip_r = math.sqrt(fx * fx + fz * fz)
            ripple = max(0.0, math.sin(rip_r * 28.0 - 7.5)) ** 4 * rain_intensity * 0.025

            if is_water(wx, wz):
                rip = 0.038 * math.sin(wx * 0.35 + wz * 0.55)
                sheen = 0.16 * math.exp(-abs(wx) * 0.012)
                rr = 0.012 + sheen * 0.22 + hor_r * 0.18
                gg = 0.048 + rip + sheen * 0.78 + hor_g * 0.16
                bb = 0.115 + rip * 1.4 + sheen * 1.0 + hor_b * 0.20
            elif is_on_main_road(wx, wz):
                is_road_mask[idx] = 1
                rr = 0.020 + hor_r * 0.22 * wet + ripple * 0.8
                gg = 0.028 + hor_g * 0.22 * wet + ripple * 1.0
                bb = 0.048 + hor_b * 0.28 * wet + ripple * 1.4

                # Soft curb ambient occlusion along road edges
                dx_m = min(abs(wx - mx) for mx in MAIN_X)
                dz_m = min(abs(wz - mz) for mz in MAIN_Z)
                on_mx = dx_m <= MAIN_HALF_W
                on_mz = dz_m <= MAIN_HALF_W
                edge_d = min(MAIN_HALF_W - dx_m, MAIN_HALF_W - dz_m) if (on_mx and on_mz) else (MAIN_HALF_W - dx_m if on_mx else MAIN_HALF_W - dz_m)
                curb_ao = 0.52 + 0.48 * max(0.0, min(1.0, edge_d / 3.0))
                rr *= curb_ao; gg *= curb_ao; bb *= curb_ao

                # Anisotropic district neon reflection bands from buildings & signs
                d_lane = min(dx_m, dz_m)
                band = math.exp(-((d_lane - 8.5) / 4.2) ** 2)
                shimmer = 0.76 + 0.24 * math.sin(wz * 1.45 + wx * 0.85)
                if wx < 0.0:
                    # Warm magenta/amber reflection from left-side Glasscore storefronts
                    pool = 0.60 + 0.40 * math.sin(wz * 0.14 + 0.6)
                    rr += band * pool * shimmer * wet * 0.38
                    gg += band * pool * shimmer * wet * 0.12
                    bb += band * pool * shimmer * wet * 0.26
                else:
                    # Cool electric cyan reflection from right-side megatowers
                    pool = 0.62 + 0.38 * math.cos(wz * 0.12 - 0.5)
                    rr += band * pool * shimmer * wet * 0.05
                    gg += band * pool * shimmer * wet * 0.32
                    bb += band * pool * shimmer * wet * 0.50

                # Streetlight pools every 42m
                lp = abs(((wz / 42.0) % 1.0) - 0.5) * 42.0
                lpool = math.exp(-(lp / 7.5) ** 2) * math.exp(-((d_lane - 10.4) / 4.8) ** 2) * wet
                rr += 0.16 * lpool; gg += 0.26 * lpool; bb += 0.38 * lpool

                # Lane markings & zebra crosswalks
                if on_mx and not on_mz:
                    if 13.0 <= dz_m <= 21.0 and int((wx + 800.0) / 2.2) % 2 == 0:
                        rr = rr * 0.15 + 0.78; gg = gg * 0.15 + 0.86; bb = bb * 0.15 + 0.96
                    elif dx_m < 0.28 or (0.55 < dx_m < 0.82):
                        rr = rr * 0.12 + 0.98; gg = gg * 0.12 + 0.64; bb = bb * 0.12 + 0.10
                    elif abs(dx_m - 6.0) < 0.24 and int((wz + 800.0) / 9.0) % 2 == 0:
                        rr = rr * 0.15 + 0.76; gg = gg * 0.15 + 0.84; bb = bb * 0.15 + 0.94
                elif on_mz and not on_mx:
                    if 13.0 <= dx_m <= 21.0 and int((wz + 800.0) / 2.2) % 2 == 0:
                        rr = rr * 0.15 + 0.78; gg = gg * 0.15 + 0.86; bb = bb * 0.15 + 0.96
                    elif dz_m < 0.28 or (0.55 < dz_m < 0.82):
                        rr = rr * 0.12 + 0.98; gg = gg * 0.12 + 0.64; bb = bb * 0.12 + 0.10
                    elif abs(dz_m - 6.0) < 0.24 and int((wx + 800.0) / 9.0) % 2 == 0:
                        rr = rr * 0.15 + 0.76; gg = gg * 0.15 + 0.84; bb = bb * 0.15 + 0.94

                # Soft contact shadows + real-time glowing red tail-light & headlight road reflections for cars!
                for (cxw, cyw, czw, cyaw) in nearby_cars:
                    cs, sn = math.cos(cyaw), math.sin(cyaw)
                    rx_c = wx - cxw; rz_c = wz - czw
                    # car forward = (sn, cs), right = (cs, -sn)
                    cf = rx_c * sn + rz_c * cs
                    cl = rx_c * cs - rz_c * sn
                    # Soft contact shadow beneath car
                    sd = (cl / 1.55) ** 2 + (cf / 2.85) ** 2
                    if sd < 1.25:
                        sh_a = max(0.0, 1.0 - sd / 1.25) * 0.74
                        rr *= (1.0 - sh_a); gg *= (1.0 - sh_a); bb *= (1.0 - sh_a)
                    # Wet red tail-light reflections streaking behind the car!
                    if -26.0 < cf < -1.4:
                        bk = -cf - 1.4
                        sl = math.exp(-((cl + 0.68) / (0.55 + bk * 0.05)) ** 2)
                        sr2 = math.exp(-((cl - 0.68) / (0.55 + bk * 0.05)) ** 2)
                        bf = math.exp(-bk * 0.11)
                        rw = 0.78 + 0.22 * math.sin(bk * 2.4)
                        glow_tail = (sl + sr2) * bf * rw * (0.65 + wet * 0.85)
                        rr += 1.15 * glow_tail
                        gg += 0.10 * glow_tail
                        bb += 0.20 * glow_tail
                    # Subtle headlight wet beam forward
                    elif 1.6 < cf < 34.0 and abs(cl) < 4.5:
                        hl = math.exp(-((abs(cl) - 0.62) / (0.7 + cf * 0.09)) ** 2)
                        hf = math.exp(-cf * 0.07) * 0.45 * wet
                        rr += 0.50 * hl * hf; gg += 0.70 * hl * hf; bb += 0.96 * hl * hf
            elif is_on_side_street(wx, wz):
                rr, gg, bb = 0.030 + hor_r * 0.16 * wet, 0.036 + hor_g * 0.16 * wet, 0.054 + hor_b * 0.20 * wet
            elif is_on_sidewalk(wx, wz):
                tile = 0.015 if ((int(wx * 0.5) + int(wz * 0.5)) % 2 == 0) else 0.0
                rr, gg, bb = 0.068 + tile + hor_r * 0.14 * wet, 0.078 + tile + hor_g * 0.14 * wet, 0.108 + tile + hor_b * 0.18 * wet
            else:
                rr, gg, bb = 0.022, 0.028, 0.048

            fog_f = math.exp(-((t / 178.0) ** 2))
            col_r[idx] = fog_r * (1.0 - fog_f) + rr * fog_f
            col_g[idx] = fog_g * (1.0 - fog_f) + gg * fog_f
            col_b[idx] = fog_b * (1.0 - fog_f) + bb * fog_f

    light_dir = v_norm((0.35, 0.78, -0.45))

    # 2. Rasterize city with soft street-base AO & layered height fog between buildings!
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

        avg_y = (p0[1] + p1[1] + p2[1]) / 3.0
        avg_x = (p0[0] + p1[0] + p2[0]) / 3.0
        avg_wz = (p0[2] + p1[2] + p2[2]) / 3.0

        # Drifting layered street-canyon height fog between tall buildings!
        base_fog = 1.0 - math.exp(-((avg_z / 188.0) ** 2))
        mist_wave = 0.78 + 0.22 * math.sin(avg_x * 0.032 + 0.4) * math.cos(avg_wz * 0.028 - 0.3)
        h_fog = math.exp(-max(0.0, avg_y) * 0.034) * (1.0 - math.exp(-avg_z * 0.0085)) * 0.56 * mist_wave
        fog_amt = max(0.0, min(0.92, max(base_fog, h_fog)))
        vis = 1.0 - fog_amt

        if em > 0.0:
            rr = base_col[0] * (1.0 + em * 1.18)
            gg = base_col[1] * (1.0 + em * 1.18)
            bb = base_col[2] * (1.0 + em * 1.18)
            gr = base_col[0] * (em + 0.35) * vis * 1.25
            gg_l = base_col[1] * (em + 0.35) * vis * 1.25
            gb = base_col[2] * (em + 0.35) * vis * 1.25
        else:
            ao = 0.58 + 0.42 * max(0.0, min(1.0, avg_y / 6.0))
            ndotl = abs(v_dot(n, light_dir))
            hemi = 0.24 + 0.14 * (n[1] * 0.5 + 0.5)
            shade = (hemi + 0.85 * ndotl) * ao
            rr = base_col[0] * shade + hor_r * 0.08 * ao
            gg = base_col[1] * shade + hor_g * 0.08 * ao
            bb = base_col[2] * shade + hor_b * 0.12 * ao
            gr = gg_l = gb = 0.0

        fr = fog_r * fog_amt + rr * vis
        fg = fog_g * fog_amt + gg * vis
        fb = fog_b * fog_amt + bb * vis
        inv_area = 1.0 / area
        iz0, iz1, iz2 = 1.0 / cz0, 1.0 / cz1, 1.0 / cz2
        is_glow = em > 0.22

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
                if w0 + w1 > 1.0:
                    continue
                w2 = 1.0 - w0 - w1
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

    def draw_mesh_at(mesh: PieceMesh, pos: Vec3, yaw: float = 0.0) -> None:
        ox, oy, oz = pos
        if (ox - cam_pos[0]) ** 2 + (oz - cam_pos[2]) ** 2 > (draw_dist + 40.0) ** 2:
            return
        if yaw == 0.0:
            for f in mesh.faces:
                draw_face(
                    (f.p0[0] + ox, f.p0[1] + oy, f.p0[2] + oz),
                    (f.p1[0] + ox, f.p1[1] + oy, f.p1[2] + oz),
                    (f.p2[0] + ox, f.p2[1] + oy, f.p2[2] + oz),
                    f.n, f.color, f.emissive,
                )
        else:
            cs, sn = math.cos(yaw), math.sin(yaw)
            for f in mesh.faces:
                p0 = (f.p0[0] * cs + f.p0[2] * sn + ox, f.p0[1] + oy, -f.p0[0] * sn + f.p0[2] * cs + oz)
                p1 = (f.p1[0] * cs + f.p1[2] * sn + ox, f.p1[1] + oy, -f.p1[0] * sn + f.p1[2] * cs + oz)
                p2 = (f.p2[0] * cs + f.p2[2] * sn + ox, f.p2[1] + oy, -f.p2[0] * sn + f.p2[2] * cs + oz)
                nn = (f.n[0] * cs + f.n[2] * sn, f.n[1], -f.n[0] * sn + f.n[2] * cs)
                draw_face(p0, p1, p2, nn, f.color, f.emissive)

    for f in world.bridge_mesh.faces:
        draw_face(f.p0, f.p1, f.p2, f.n, f.color, f.emissive)
    for f in world.waterfall_mesh.faces:
        draw_face(f.p0, f.p1, f.p2, f.n, f.color, f.emissive)
    for inst in world.instances:
        draw_mesh_at(world.building_pieces[inst.piece_id], inst.pos, inst.rot_y)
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

    def draw_sign_3d(sign: ShopSign) -> None:
        ox, oy, oz = sign.pos
        if (ox - cam_pos[0]) ** 2 + (oz - cam_pos[2]) ** 2 > draw_dist ** 2:
            return
        hw, hh = sign.width * 0.5, sign.height * 0.5
        cs, sn = math.cos(sign.rot_y), math.sin(sign.rot_y)
        def xf(lx: float, ly: float, lz: float) -> Vec3:
            return (lx * cs + lz * sn + ox, ly + oy, -lx * sn + lz * cs + oz)
        nrm = (sn, 0.0, cs)
        p0, p1, p2, p3 = xf(-hw, -hh, 0.0), xf(hw, -hh, 0.0), xf(hw, hh, 0.0), xf(-hw, hh, 0.0)
        draw_face(p0, p1, p2, nrm, sign.bg_color, 0.35)
        draw_face(p0, p2, p3, nrm, sign.bg_color, 0.35)
        b = 0.22
        for (ax, ay, bx, by) in [(-hw, hh - b, hw, hh), (-hw, -hh, hw, -hh + b), (-hw, -hh, -hw + b, hh), (hw - b, -hh, hw, hh)]:
            q0, q1, q2, q3 = xf(ax, ay, 0.08), xf(bx, ay, 0.08), xf(bx, by, 0.08), xf(ax, by, 0.08)
            draw_face(q0, q1, q2, nrm, sign.fg_color, 1.85)
            draw_face(q0, q2, q3, nrm, sign.fg_color, 1.85)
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
                    q0, q1, q2, q3 = xf(lx0, ly0, 0.14), xf(lx1, ly0, 0.14), xf(lx1, ly1, 0.14), xf(lx0, ly1, 0.14)
                    draw_face(q0, q1, q2, nrm, sign.fg_color, 2.25)
                    draw_face(q0, q2, q3, nrm, sign.fg_color, 2.25)

    for sign in world.signs:
        draw_sign_3d(sign)

    # 3. Smooth rippled planar wet-road mirror reflection!
    #    Copies blurred inverted glowing neon signs, windows & lamps onto wet dark asphalt.
    horizon_y = int(cy)
    refl_r = blur_glow_fn = None
    for y in range(max(horizon_y + 2, 0), height):
        dist_below = y - horizon_y
        src_y = int(horizon_y - dist_below * 0.72)
        if src_y < 1 or src_y >= height - 1:
            continue
        row = y * width
        srow = src_y * width
        srow_up = (src_y - 1) * width
        srow_dn = (src_y + 1) * width
        wave_x = int(math.sin(y * 0.34) * (1.2 + dist_below * 0.008))
        fade = min(1.0, dist_below / 55.0) * 0.32 * (0.65 + rain_intensity * 0.42)
        for x in range(width):
            idx = row + x
            if is_road_mask[idx] != 1:
                continue
            sx_i = max(1, min(width - 2, x + wave_x))
            # Soft 3-tap average avoids grainy pixel noise & gives authentic wet asphalt sheen
            sr_v = (glow_r[srow + sx_i] + glow_r[srow_up + sx_i] + glow_r[srow_dn + sx_i]) * 0.33
            sg_v = (glow_g[srow + sx_i] + glow_g[srow_up + sx_i] + glow_g[srow_dn + sx_i]) * 0.33
            sb_v = (glow_b[srow + sx_i] + glow_b[srow_up + sx_i] + glow_b[srow_dn + sx_i]) * 0.33
            if sr_v + sg_v + sb_v > 0.08:
                # Dampen reflection over bright painted zebra stripes so paint stays crisp
                base_lum = col_r[idx] * 0.3 + col_g[idx] * 0.5 + col_b[idx] * 0.2
                paint_mask = max(0.22, 1.0 - max(0.0, (base_lum - 0.38) * 2.2))
                f = fade * paint_mask
                col_r[idx] += sr_v * f
                col_g[idx] += sg_v * f
                col_b[idx] += sb_v * f
                glow_r[idx] += sr_v * f * 0.28
                glow_g[idx] += sg_v * f * 0.28
                glow_b[idx] += sb_v * f * 0.28

    # 4. Multi-depth heavy rainstorm streaks (distant mist streaks + thicker fast foreground streaks)
    rng_seed = 0x5A17C9
    streak_count = int(260 + rain_intensity * 540)
    for i in range(streak_count):
        rng_seed = (rng_seed * 1103515245 + 12345) & 0x7FFFFFFF
        rx = rng_seed % width
        rng_seed = (rng_seed * 1103515245 + 12345) & 0x7FFFFFFF
        ry = rng_seed % (height - 12)
        near = (i % 4 == 0)
        slen = 30 if near else 17
        alpha = 0.22 if near else 0.11
        for s in range(slen):
            px = rx + (s * 3) // 10
            py = ry + s
            if 0 <= px < width and 0 <= py < height:
                idx = py * width + px
                taper = 1.0 - (s / float(slen)) * 0.65
                col_r[idx] += 0.56 * alpha * taper
                col_g[idx] += 0.78 * alpha * taper
                col_b[idx] += 1.00 * alpha * taper

    # 5. Multi-radius soft bloom glow around EVERY light (signs, windows, lamps, car tail lights!)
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

    for rad, strength in ((4, 0.34), (10, 0.24), (20, 0.14)):
        br = blur_glow(glow_r, rad)
        bg = blur_glow(glow_g, rad)
        bb = blur_glow(glow_b, rad)
        for i in range(n_pix):
            col_r[i] += br[i] * strength
            col_g[i] += bg[i] * strength
            col_b[i] += bb[i] * strength

    # 6. Slight radial high-speed motion blur + moody cinematic vignette
    out_r = array("f", [0.0]) * n_pix
    out_g = array("f", [0.0]) * n_pix
    out_b = array("f", [0.0]) * n_pix
    vcx = width * 0.5
    vcy = height * 0.48
    for y in range(height):
        dy_c = (y - vcy) / vcy
        row = y * width
        for x in range(width):
            dx_c = (x - vcx) / vcx
            edge = math.sqrt(dx_c * dx_c + dy_c * dy_c) / 1.414
            vig = 1.0 - max(0.0, min(1.0, (edge - 0.34) / 0.68)) * 0.42
            sx_step = (x - vcx) * speed_blur * 0.015
            sy_step = (y - vcy) * speed_blur * 0.015
            if edge > 0.24 and speed_blur > 0.04:
                r_acc = g_acc = b_acc = 0.0
                for k, wt in ((0.0, 0.48), (1.0, 0.26), (2.0, 0.16), (3.0, 0.10)):
                    px = int(max(0, min(width - 1, x - sx_step * k)))
                    py = int(max(0, min(height - 1, y - sy_step * k)))
                    si = py * width + px
                    r_acc += col_r[si] * wt
                    g_acc += col_g[si] * wt
                    b_acc += col_b[si] * wt
                idx = row + x
                out_r[idx] = r_acc * vig * 0.96
                out_g[idx] = g_acc * vig * 0.96
                out_b[idx] = b_acc * vig * 0.96
            else:
                idx = row + x
                out_r[idx] = col_r[idx] * vig * 0.96
                out_g[idx] = col_g[idx] * vig * 0.96
                out_b[idx] = col_b[idx] * vig * 0.96

    _save_png(out_r, out_g, out_b, width, height, out_png)
    elapsed = time.perf_counter() - t0
    print(f"Rendered ULTRA {out_png} ({width}x{height}) in {elapsed:.2f}s ({1.0 / elapsed:.2f} FPS)")
    return elapsed


def main() -> None:
    os.makedirs(OUTPUT_DIR, exist_ok=True)
    world = generate_city(seed=42)

    cam_pos = (6.5, 4.6, -135.0)
    cam_target = (-20.0, 13.5, 135.0)

    before_png = os.path.join(OUTPUT_DIR, "street_glasscore_before.png")
    after_png = os.path.join(OUTPUT_DIR, "street_glasscore_after.png")
    side_by_side_png = os.path.join(OUTPUT_DIR, "before_after_comparison.png")

    t_before = render_street_view(
        world,
        cam_pos=cam_pos,
        cam_target=cam_target,
        fov_deg=56.0,
        out_png=before_png,
        width=640,
        height=360,
        sky_tint=(0.025, 0.068, 0.165),
        draw_dist=380.0,
    )
    t_after = render_street_view_ultra(
        world,
        cam_pos=cam_pos,
        cam_target=cam_target,
        fov_deg=56.0,
        out_png=after_png,
        width=640,
        height=360,
        draw_dist=380.0,
        rain_intensity=0.88,
        speed_blur=0.28,
        sky_time=18.0,
    )

    fps_before = 1.0 / t_before
    fps_after = 1.0 / t_after

    # Build crisp bitmap label banners (zero external fonts needed!)
    def make_banner(text: str, bg: Tuple[int, int, int], fg: RGB, out_p: str, w: int = 640, h: int = 38) -> None:
        cr = array("f", [bg[0] / 255.0]) * (w * h)
        cg = array("f", [bg[1] / 255.0]) * (w * h)
        cb = array("f", [bg[2] / 255.0]) * (w * h)
        _draw_text_2d(cr, cg, cb, w, h, text, 16, 12, 2, fg)
        _save_png(cr, cg, cb, w, h, out_p)

    # Ensure FONT_5X7 has '.', ':', '(', ')', '/', '|'
    FONT_5X7.setdefault(".", ["00000", "00000", "00000", "00000", "00000", "01100", "01100"])
    FONT_5X7.setdefault(":", ["00000", "01100", "01100", "00000", "01100", "01100", "00000"])
    FONT_5X7.setdefault("/", ["00001", "00010", "00100", "00100", "01000", "10000", "00000"])
    FONT_5X7.setdefault("(", ["00010", "00100", "01000", "01000", "01000", "00100", "00010"])
    FONT_5X7.setdefault(")", ["01000", "00100", "00010", "00010", "00010", "00100", "01000"])
    FONT_5X7.setdefault("S", ["01111", "10000", "10000", "01110", "00001", "00001", "11110"])
    FONT_5X7.setdefault("5", ["11111", "10000", "11110", "00001", "00001", "10001", "01110"])
    FONT_5X7.setdefault("7", ["11111", "00001", "00010", "00100", "01000", "01000", "01000"])
    FONT_5X7.setdefault("8", ["01110", "10001", "10001", "01110", "10001", "10001", "01110"])
    FONT_5X7.setdefault("9", ["01110", "10001", "10001", "01111", "00001", "00010", "01100"])

    b_left = os.path.join(OUTPUT_DIR, "_hdr_before.png")
    b_right = os.path.join(OUTPUT_DIR, "_hdr_after.png")
    make_banner(f"BEFORE - CLASSIC  {fps_before:.2f} FPS CPU", (10, 16, 36), (0.72, 0.84, 1.0), b_left)
    make_banner(f"AFTER - ULTRA FX  {fps_after:.2f} FPS CPU", (18, 10, 38), (0.0, 0.96, 1.0), b_right)

    p_left = os.path.join(OUTPUT_DIR, "_panel_before.png")
    p_right = os.path.join(OUTPUT_DIR, "_panel_after.png")
    subprocess.run(["convert", b_left, before_png, "-append", p_left], check=True)
    subprocess.run(["convert", b_right, after_png, "-append", p_right], check=True)
    subprocess.run(["convert", p_left, p_right, "+append", "-bordercolor", "#142038", "-border", "4x4", side_by_side_png], check=True)
    for tmp in (b_left, b_right, p_left, p_right):
        os.remove(tmp)

    print(f"Saved side-by-side: {side_by_side_png}")
    print(f"Measured BEFORE CPU FPS: {fps_before:.2f} ({t_before:.2f}s)")
    print(f"Measured AFTER  CPU FPS: {fps_after:.2f} ({t_after:.2f}s)")


if __name__ == "__main__":
    main()

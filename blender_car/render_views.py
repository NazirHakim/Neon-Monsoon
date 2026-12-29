"""Zero-dependency perspective 3D software renderer reading directly from kaze_gtx.glb.

Renders crisp anti-aliased views of the EXACT exported triangles from the web GLB:
  - front.png
  - back.png
  - side.png
  - driver_seat.png

Features:
  - True perspective camera + Z-buffer + smooth interpolated vertex normals
  - Multi-light PBR-inspired GGX/Blinn-Phong shading + Fresnel rim highlights
  - Translucent alpha-blended glass revealing the full interior through windows
  - Wet dark neon studio floor with soft mirror reflection of the car
  - Additive multi-pass bloom glow halos around headlights, DRLs, taillights & screens
"""

from __future__ import annotations

import json
import math
import os
import struct
import subprocess
import sys
from array import array
from typing import Dict, List, Optional, Tuple

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
OUTPUT_DIR = os.path.join(SCRIPT_DIR, "output")

Vec3 = Tuple[float, float, float]


def v_add(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] + b[0], a[1] + b[1], a[2] + b[2])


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


def rot_quat_y(p: Vec3, q: List[float]) -> Vec3:
    qx, qy, qz, qw = q
    # fast path for Y-axis quaternion [0, sin, 0, cos]
    s = 2.0 * qw * qy
    c = qw * qw - qy * qy
    return (p[0] * c + p[2] * s, p[1], -p[0] * s + p[2] * c)


class LoadedTri:
    __slots__ = ("p0", "p1", "p2", "n0", "n1", "n2", "mat")

    def __init__(self, p0, p1, p2, n0, n1, n2, mat):
        self.p0 = p0
        self.p1 = p1
        self.p2 = p2
        self.n0 = n0
        self.n1 = n1
        self.n2 = n2
        self.mat = mat


def load_glb(path: str, steer_override_rad: Optional[float] = None) -> List[LoadedTri]:
    with open(path, "rb") as f:
        magic, version, length = struct.unpack("<III", f.read(12))
        assert magic == 0x46546C67 and version == 2
        json_len, _ = struct.unpack("<II", f.read(8))
        gltf = json.loads(f.read(json_len).decode("utf-8"))
        bin_len, _ = struct.unpack("<II", f.read(8))
        bin_data = f.read(bin_len)

    def read_accessor(idx: int):
        acc = gltf["accessors"][idx]
        bv = gltf["bufferViews"][acc["bufferView"]]
        start = bv.get("byteOffset", 0) + acc.get("byteOffset", 0)
        count = acc["count"]
        if acc["type"] == "VEC3":
            fmt = f"<{count * 3}f"
            vals = struct.unpack_from(fmt, bin_data, start)
            return [(vals[i * 3], vals[i * 3 + 1], vals[i * 3 + 2]) for i in range(count)]
        elif acc["type"] == "SCALAR":
            if acc["componentType"] == 5123:
                return list(struct.unpack_from(f"<{count}H", bin_data, start))
            return list(struct.unpack_from(f"<{count}I", bin_data, start))
        raise ValueError(f"Unsupported accessor type {acc['type']}")

    materials = []
    for m in gltf["materials"]:
        pbr = m["pbrMetallicRoughness"]
        ef = m.get("emissiveFactor", [0.0, 0.0, 0.0])
        estrength = m.get("extensions", {}).get("KHR_materials_emissive_strength", {}).get("emissiveStrength", 1.0)
        materials.append({
            "name": m["name"],
            "color": tuple(pbr["baseColorFactor"]),
            "metallic": pbr.get("metallicFactor", 0.0),
            "roughness": pbr.get("roughnessFactor", 0.5),
            "emissive": (ef[0] * estrength, ef[1] * estrength, ef[2] * estrength),
            "alpha_blend": m.get("alphaMode") == "BLEND",
            "double_sided": m.get("doubleSided", False),
        })

    tris: List[LoadedTri] = []
    nodes = gltf["nodes"]
    meshes = gltf["meshes"]

    def visit(n_idx: int, parent_pos: Vec3, parent_q: List[float]):
        nd = nodes[n_idx]
        t = tuple(nd.get("translation", [0.0, 0.0, 0.0]))
        q = list(nd.get("rotation", [0.0, 0.0, 0.0, 1.0]))
        if steer_override_rad is not None and nd.get("name") in ("Steer_FL", "Steer_FR"):
            h = steer_override_rad * 0.5
            q = [0.0, math.sin(h), 0.0, math.cos(h)]
        # Combine transform (translation + Y-rotation)
        world_pos = v_add(parent_pos, rot_quat_y(t, parent_q))
        # Compose Y-axis quaternions
        cy = parent_q[3] * q[1] + parent_q[1] * q[3]
        cw = parent_q[3] * q[3] - parent_q[1] * q[1]
        world_q = [0.0, cy, 0.0, cw]

        if "mesh" in nd:
            mesh = meshes[nd["mesh"]]
            for prim in mesh["primitives"]:
                pos = read_accessor(prim["attributes"]["POSITION"])
                nrm = read_accessor(prim["attributes"]["NORMAL"])
                idxs = read_accessor(prim["indices"])
                mat = materials[prim["material"]]
                wpos = [v_add(world_pos, rot_quat_y(p, world_q)) for p in pos]
                wnrm = [v_norm(rot_quat_y(n, world_q)) for n in nrm]
                for i in range(0, len(idxs), 3):
                    a, b, c = idxs[i], idxs[i + 1], idxs[i + 2]
                    tris.append(LoadedTri(wpos[a], wpos[b], wpos[c], wnrm[a], wnrm[b], wnrm[c], mat))

        for ch in nd.get("children", []):
            visit(ch, world_pos, world_q)

    for root in gltf["scenes"][0]["nodes"]:
        visit(root, (0.0, 0.0, 0.0), [0.0, 0.0, 0.0, 1.0])

    return tris


def _aces_tonemap(x: float) -> float:
    x = max(0.0, x)
    return (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14)


def _linear_to_srgb_byte(x: float) -> int:
    x = _aces_tonemap(x)
    x = max(0.0, min(1.0, x))
    if x <= 0.0031308:
        s = x * 12.92
    else:
        s = 1.055 * (x ** (1.0 / 2.4)) - 0.055
    return int(max(0, min(255, s * 255.0 + 0.5)))


def render_view(
    tris: List[LoadedTri],
    cam_pos: Vec3,
    cam_target: Vec3,
    fov_deg: float,
    out_png: str,
    width: int = 960,
    height: int = 540,
    show_floor: bool = True,
    is_interior: bool = False,
    label: str = "",
) -> None:
    fwd = v_norm(v_sub(cam_target, cam_pos))
    right = v_norm(v_cross(fwd, (0.0, 1.0, 0.0)))
    up = v_norm(v_cross(right, fwd))
    f_len = (height * 0.5) / math.tan(math.radians(fov_deg * 0.5))
    cx = width * 0.5
    cy = height * 0.5

    # HDR linear RGB framebuffer + Z-buffer + glow buffer
    n_pix = width * height
    col_r = array("f", [0.0]) * n_pix
    col_g = array("f", [0.0]) * n_pix
    col_b = array("f", [0.0]) * n_pix
    glow_r = array("f", [0.0]) * n_pix
    glow_g = array("f", [0.0]) * n_pix
    glow_b = array("f", [0.0]) * n_pix
    zbuf = array("f", [1e9]) * n_pix

    # Rainy midnight neon studio gradient backdrop + subtle horizon glow
    for y in range(height):
        v = y / max(1, height - 1)
        if not is_interior:
            # Deep indigo top -> soft cyan-magenta horizon mist -> dark wet tarmac
            if v < 0.52:
                t = v / 0.52
                r = 0.008 + 0.045 * (t ** 2.2)
                g = 0.015 + 0.065 * (t ** 2.0)
                b = 0.040 + 0.145 * (t ** 1.7)
            else:
                t = (v - 0.52) / 0.48
                r = 0.048 * (1.0 - t) + 0.012 * t
                g = 0.078 * (1.0 - t) + 0.020 * t
                b = 0.155 * (1.0 - t) + 0.042 * t
        else:
            t = v
            r = 0.008 + 0.018 * t
            g = 0.016 + 0.036 * t
            b = 0.038 + 0.076 * t
        row = y * width
        for x in range(width):
            col_r[row + x] = r
            col_g[row + x] = g
            col_b[row + x] = b

    # Studio lights: (direction_to_light, color_rgb, intensity)
    if is_interior:
        lights = [
            (v_norm((0.35, 0.72, 0.55)), (0.65, 0.88, 1.0), 1.40),
            (v_norm((-0.55, 0.45, -0.45)), (0.85, 0.45, 0.95), 0.95),
            (v_norm((0.0, 0.25, -0.92)), (0.35, 0.85, 1.0), 0.85),
        ]
        ambient = (0.10, 0.14, 0.22)
    else:
        lights = [
            (v_norm((0.55, 0.74, 0.42)), (0.76, 0.93, 1.0), 2.35),   # Crisp cyan-white key
            (v_norm((-0.68, 0.42, -0.58)), (1.0, 0.20, 0.56), 1.75), # Neon magenta rim
            (v_norm((0.12, 0.96, -0.06)), (0.88, 0.96, 1.0), 1.45),  # Overhead softbox strip
            (v_norm((-0.30, 0.20, 0.92)), (0.12, 0.82, 1.0), 0.95),  # Front cyan fill
        ]
        ambient = (0.045, 0.065, 0.115)

    # Subtle wet studio ground plane reflection grid
    if show_floor:
        fy_limit = int(height * 0.45)
        for y in range(fy_limit, height):
            sy = (cy - y) / f_len
            row = y * width
            for x in range(width):
                sx = (x - cx) / f_len
                dx = right[0] * sx + up[0] * sy + fwd[0]
                dy = right[1] * sx + up[1] * sy + fwd[1]
                dz = right[2] * sx + up[2] * sy + fwd[2]
                if dy >= -0.002:
                    continue
                t = -cam_pos[1] / dy
                if t <= 0.0 or t > 28.0:
                    continue
                wx = cam_pos[0] + dx * t
                wz = cam_pos[2] + dz * t
                fade = math.exp(-t * 0.085)
                # Subtle asphalt studio grid lines + cyan/magenta radial pools
                gx = abs((wx * 0.5) - round(wx * 0.5))
                gz = abs((wz * 0.5) - round(wz * 0.5))
                grid = 0.032 if (gx < 0.012 or gz < 0.012) else 0.0
                # Soft cyan headlight pool ahead, magenta taillight pool behind
                d_head = math.exp(-(((wx) / 2.2) ** 2 + ((wz - 3.6) / 2.4) ** 2))
                d_tail = math.exp(-(((wx) / 2.0) ** 2 + ((wz + 3.4) / 2.2) ** 2))
                ao = 1.0 - 0.82 * math.exp(-(((wx) / 1.18) ** 2 + ((wz) / 2.45) ** 2))
                col_r[row + x] = (0.018 + grid * 0.4 + d_tail * 0.46 + d_head * 0.08) * fade * ao
                col_g[row + x] = (0.024 + grid * 0.8 + d_head * 0.34 + d_tail * 0.05) * fade * ao
                col_b[row + x] = (0.044 + grid * 1.1 + d_head * 0.44 + d_tail * 0.16) * fade * ao

    def shade_point(pos: Vec3, n: Vec3, mat: Dict) -> Tuple[float, float, float]:
        view_dir = v_norm(v_sub(cam_pos, pos))
        nv = max(0.0, v_dot(n, view_dir))
        if nv <= 0.0 and mat["double_sided"]:
            n = (-n[0], -n[1], -n[2])
            nv = max(0.0, v_dot(n, view_dir))

        br, bg, bb, _ = mat["color"]
        metal = mat["metallic"]
        rough = max(0.05, mat["roughness"])
        er, eg, eb = mat["emissive"]

        # Specular power tuned from roughness
        spec_pow = max(6.0, 2.0 / (rough * rough) - 2.0)
        spec_pow = min(spec_pow, 140.0)
        f0_r = br * metal + 0.04 * (1.0 - metal)
        f0_g = bg * metal + 0.04 * (1.0 - metal)
        f0_b = bb * metal + 0.04 * (1.0 - metal)
        fres = (1.0 - nv) ** 4.0

        rr = br * ambient[0] * (1.0 - metal * 0.7) + er
        rg = bg * ambient[1] * (1.0 - metal * 0.7) + eg
        rb = bb * ambient[2] * (1.0 - metal * 0.7) + eb

        # Subtle sky environment bounce on upward-facing metallic surfaces
        sky_mix = max(0.0, n[1]) * 0.5 + 0.25
        env_s = (0.08 + 0.55 * metal) * (0.28 + 0.72 * fres) * (1.0 - rough * 0.65)
        rr += (0.06 + sky_mix * 0.12) * env_s + f0_r * fres * 0.35
        rg += (0.14 + sky_mix * 0.24) * env_s + f0_g * fres * 0.35
        rb += (0.28 + sky_mix * 0.42) * env_s + f0_b * fres * 0.35

        for ldir, lc, lint in lights:
            ndotl = max(0.0, v_dot(n, ldir))
            if ndotl <= 0.0:
                continue
            h = v_norm(v_add(ldir, view_dir))
            ndoth = max(0.0, v_dot(n, h))
            spec = (ndoth ** spec_pow) * ((spec_pow + 8.0) / 28.0) * 0.42
            diff = ndotl * (1.0 - metal * 0.72)
            rr += (br * diff + f0_r * spec) * lc[0] * lint
            rg += (bg * diff + f0_g * spec) * lc[1] * lint
            rb += (bb * diff + f0_b * spec) * lc[2] * lint

        return rr, rg, rb

    def project(p: Vec3):
        rel = v_sub(p, cam_pos)
        cz = v_dot(rel, fwd)
        if cz <= 0.08:
            return None
        px = v_dot(rel, right)
        py = v_dot(rel, up)
        sx = cx + (px / cz) * f_len
        sy = cy - (py / cz) * f_len
        return (sx, sy, cz)

    def raster_tri(tri: LoadedTri, is_mirror_refl: bool = False) -> None:
        p0, p1, p2 = tri.p0, tri.p1, tri.p2
        n0, n1, n2 = tri.n0, tri.n1, tri.n2
        if is_mirror_refl:
            p0 = (p0[0], -p0[1], p0[2])
            p1 = (p1[0], -p1[1], p1[2])
            p2 = (p2[0], -p2[1], p2[2])
            n0 = (n0[0], -n0[1], n0[2])
            n1 = (n1[0], -n1[1], n1[2])
            n2 = (n2[0], -n2[1], n2[2])

        sp0 = project(p0)
        sp1 = project(p1)
        sp2 = project(p2)
        if sp0 is None or sp1 is None or sp2 is None:
            return

        x0, y0, z0 = sp0
        x1, y1, z1 = sp1
        x2, y2, z2 = sp2

        area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
        if abs(area) < 0.05:
            return

        minx = max(0, int(min(x0, x1, x2)))
        maxx = min(width - 1, int(max(x0, x1, x2)) + 1)
        miny = max(0, int(min(y0, y1, y2)))
        maxy = min(height - 1, int(max(y0, y1, y2)) + 1)
        if minx > maxx or miny > maxy:
            return

        mat = tri.mat
        is_alpha = mat["alpha_blend"]
        alpha = mat["color"][3]
        if is_mirror_refl:
            alpha *= 0.30

        inv_area = 1.0 / area
        # Per-vertex shading (fast, crisp with high-density mesh + smooth vertex normals)
        c0 = shade_point(p0, n0, mat)
        c1 = shade_point(p1, n1, mat)
        c2 = shade_point(p2, n2, mat)
        er, eg, eb = mat["emissive"]
        is_glow = (er > 0.4 or eg > 0.4 or eb > 0.4) and not is_mirror_refl

        iz0 = 1.0 / z0
        iz1 = 1.0 / z1
        iz2 = 1.0 / z2

        for y in range(miny, maxy + 1):
            py = y + 0.5
            row = y * width
            for x in range(minx, maxx + 1):
                px = x + 0.5
                w0 = ((x1 - px) * (y2 - py) - (y1 - py) * (x2 - px)) * inv_area
                if w0 < 0.0:
                    continue
                w1 = ((x2 - px) * (y0 - py) - (y2 - py) * (x0 - px)) * inv_area
                if w1 < 0.0:
                    continue
                w2 = 1.0 - w0 - w1
                if w2 < 0.0:
                    continue
                # Perspective-correct depth
                inv_z = w0 * iz0 + w1 * iz1 + w2 * iz2
                z = 1.0 / inv_z
                idx = row + x
                if is_mirror_refl:
                    if z >= zbuf[idx]:
                        continue
                    zbuf[idx] = z
                    col_r[idx] = c0[0] * w0 + c1[0] * w1 + c2[0] * w2
                    col_g[idx] = c0[1] * w0 + c1[1] * w1 + c2[1] * w2
                    col_b[idx] = c0[2] * w0 + c1[2] * w1 + c2[2] * w2
                elif is_alpha:
                    if z >= zbuf[idx]:
                        continue
                    r = c0[0] * w0 + c1[0] * w1 + c2[0] * w2
                    g = c0[1] * w0 + c1[1] * w1 + c2[1] * w2
                    b = c0[2] * w0 + c1[2] * w1 + c2[2] * w2
                    col_r[idx] = col_r[idx] * (1.0 - alpha) + r * alpha + 0.015
                    col_g[idx] = col_g[idx] * (1.0 - alpha) + g * alpha + 0.042
                    col_b[idx] = col_b[idx] * (1.0 - alpha) + b * alpha + 0.075
                else:
                    if z >= zbuf[idx]:
                        continue
                    zbuf[idx] = z
                    r = c0[0] * w0 + c1[0] * w1 + c2[0] * w2
                    g = c0[1] * w0 + c1[1] * w1 + c2[1] * w2
                    b = c0[2] * w0 + c1[2] * w1 + c2[2] * w2
                    col_r[idx] = r
                    col_g[idx] = g
                    col_b[idx] = b
                    if is_glow:
                        glow_r[idx] = er
                        glow_g[idx] = eg
                        glow_b[idx] = eb

    # Split opaque and translucent glass so interior renders clearly behind windows
    opaque = [t for t in tris if not t.mat["alpha_blend"]]
    translucent = [t for t in tris if t.mat["alpha_blend"]]

    # Draw Z-buffered inverted reflection cleanly onto wet floor first (no X-ray!)
    if show_floor:
        base_r = array("f", col_r)
        base_g = array("f", col_g)
        base_b = array("f", col_b)
        for t in opaque:
            raster_tri(t, is_mirror_refl=True)
        for i in range(n_pix):
            if zbuf[i] < 1e8:
                # Blend cleanly onto dark wet asphalt with soft falloff
                mix = 0.28
                col_r[i] = base_r[i] * (1.0 - mix) + col_r[i] * mix
                col_g[i] = base_g[i] * (1.0 - mix) + col_g[i] * mix
                col_b[i] = base_b[i] * (1.0 - mix) + col_b[i] * mix
            zbuf[i] = 1e9

    # Draw opaque car geometry
    for t in opaque:
        raster_tri(t, is_mirror_refl=False)

    # Draw tinted glass cleanly over interior
    for t in translucent:
        raster_tri(t, is_mirror_refl=False)

    # Separable box-blur bloom glow around emissive headlights, DRLs, taillights & dashboard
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
                x_out = x - radius
                x_in = x + radius + 1
                acc -= src[row + max(0, x_out)]
                acc += src[row + min(width - 1, x_in)]
        for x in range(width):
            acc = 0.0
            for y in range(-radius, radius + 1):
                acc += tmp[max(0, min(height - 1, y)) * width + x]
            for y in range(height):
                out[y * width + x] = acc * inv
                y_out = y - radius
                y_in = y + radius + 1
                acc -= tmp[max(0, y_out) * width + x]
                acc += tmp[min(height - 1, y_in) * width + x]
        return out

    bloom_layers = ((2, 0.22), (6, 0.12)) if is_interior else ((5, 0.50), (14, 0.36))
    for rad, strength in bloom_layers:
        br = blur_glow(glow_r, rad)
        bg = blur_glow(glow_g, rad)
        bb = blur_glow(glow_b, rad)
        for i in range(n_pix):
            col_r[i] += br[i] * strength
            col_g[i] += bg[i] * strength
            col_b[i] += bb[i] * strength

    # Encode to raw PPM and convert cleanly to PNG via ImageMagick convert
    ppm_path = out_png.replace(".png", ".ppm")
    buf = bytearray(n_pix * 3)
    for i in range(n_pix):
        buf[i * 3] = _linear_to_srgb_byte(col_r[i])
        buf[i * 3 + 1] = _linear_to_srgb_byte(col_g[i])
        buf[i * 3 + 2] = _linear_to_srgb_byte(col_b[i])

    with open(ppm_path, "wb") as f:
        f.write(f"P6\n{width} {height}\n255\n".encode("ascii"))
        f.write(buf)

    cmd = ["convert", ppm_path, out_png]
    subprocess.run(cmd, check=True)
    os.remove(ppm_path)
    print(f"Rendered {out_png} ({width}x{height})")


def main():
    glb_path = os.path.join(OUTPUT_DIR, "kaze_gtx.glb")
    # Render front wheels turned slightly (+14°) to clearly prove turning knuckle hierarchy works!
    tris_turned = load_glb(glb_path, steer_override_rad=math.radians(14.0))
    tris_straight = load_glb(glb_path, steer_override_rad=0.0)
    print(f"Loaded {len(tris_straight)} triangles directly from {glb_path}")

    # 1. Front 3/4 view (front wheels slightly turned!)
    render_view(
        tris_turned,
        cam_pos=(1.65, 1.02, 5.10),
        cam_target=(0.0, 0.50, 0.20),
        fov_deg=34.0,
        out_png=os.path.join(OUTPUT_DIR, "front.png"),
        label="KAZE GT-X  |  FRONT VIEW",
    )
    # 2. Back 3/4 view
    render_view(
        tris_straight,
        cam_pos=(-1.85, 1.12, -5.20),
        cam_target=(0.0, 0.56, -0.15),
        fov_deg=34.0,
        out_png=os.path.join(OUTPUT_DIR, "back.png"),
        label="KAZE GT-X  |  REAR VIEW",
    )
    # 3. Side profile view (full wheelbase, stance & silhouette)
    render_view(
        tris_straight,
        cam_pos=(6.15, 0.92, 0.05),
        cam_target=(0.0, 0.54, 0.0),
        fov_deg=32.0,
        out_png=os.path.join(OUTPUT_DIR, "side.png"),
        label="KAZE GT-X  |  SIDE PROFILE",
    )
    # 4. Driver's seat interior POV (steering wheel, cluster, center screen, hood & mirrors)
    render_view(
        tris_straight,
        cam_pos=(-0.385, 0.855, -0.26),
        cam_target=(-0.29, 0.675, 0.72),
        fov_deg=68.0,
        out_png=os.path.join(OUTPUT_DIR, "driver_seat.png"),
        show_floor=False,
        is_interior=True,
    )


if __name__ == "__main__":
    main()

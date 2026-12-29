"""12 reusable modular building pieces + shared city prop meshes for Neon Monsoon.

Every structure across the 1,600 m x 1,600 m city is composed by instancing these
12 building pieces (BP_01 through BP_12), plus shared low-poly instanced meshes
for traffic cars, pedestrians, streetlights, trees, neon shop signs, the
cable-stayed Neon Bay Bridge, and the cascading Waterfall Park.

Pure Python stdlib (zero external assets, zero dependencies).
"""

from __future__ import annotations

import math
from dataclasses import dataclass, field
from typing import Dict, List, Tuple

Vec3 = Tuple[float, float, float]
RGB = Tuple[float, float, float]
Tri = Tuple[int, int, int]


def v_sub(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def v_cross(a: Vec3, b: Vec3) -> Vec3:
    return (
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )


def v_norm(a: Vec3) -> Vec3:
    l = math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
    return (0.0, 1.0, 0.0) if l < 1e-9 else (a[0] / l, a[1] / l, a[2] / l)


def rot_y(p: Vec3, ang: float) -> Vec3:
    c, s = math.cos(ang), math.sin(ang)
    return (p[0] * c + p[2] * s, p[1], -p[0] * s + p[2] * c)


@dataclass
class FaceData:
    p0: Vec3
    p1: Vec3
    p2: Vec3
    n: Vec3
    color: RGB
    emissive: float = 0.0  # > 0.0 adds neon glow bloom


@dataclass
class PieceMesh:
    piece_id: str
    description: str
    faces: List[FaceData] = field(default_factory=list)

    @property
    def tri_count(self) -> int:
        return len(self.faces)

    def add_quad(self, p0: Vec3, p1: Vec3, p2: Vec3, p3: Vec3, color: RGB, emissive: float = 0.0) -> None:
        n = v_norm(v_cross(v_sub(p1, p0), v_sub(p2, p0)))
        self.faces.append(FaceData(p0, p1, p2, n, color, emissive))
        self.faces.append(FaceData(p0, p2, p3, n, color, emissive))

    def add_box(
        self,
        cx: float,
        cy: float,
        cz: float,
        sx: float,
        sy: float,
        sz: float,
        color: RGB,
        emissive: float = 0.0,
        skip_bottom: bool = False,
        skip_top: bool = False,
    ) -> None:
        hx, hy, hz = sx * 0.5, sy * 0.5, sz * 0.5
        v = [
            (cx - hx, cy - hy, cz - hz),
            (cx + hx, cy - hy, cz - hz),
            (cx + hx, cy + hy, cz - hz),
            (cx - hx, cy + hy, cz - hz),
            (cx - hx, cy - hy, cz + hz),
            (cx + hx, cy - hy, cz + hz),
            (cx + hx, cy + hy, cz + hz),
            (cx - hx, cy + hy, cz + hz),
        ]
        # -Z, +Z, -X, +X
        self.add_quad(v[0], v[3], v[2], v[1], color, emissive)
        self.add_quad(v[4], v[5], v[6], v[7], color, emissive)
        self.add_quad(v[0], v[4], v[7], v[3], color, emissive)
        self.add_quad(v[1], v[2], v[6], v[5], color, emissive)
        if not skip_top:
            self.add_quad(v[3], v[7], v[6], v[2], color, emissive)
        if not skip_bottom:
            self.add_quad(v[0], v[1], v[5], v[4], color, emissive)

    def add_window_grid(
        self,
        sx: float,
        sy: float,
        sz: float,
        rows: int,
        cols_x: int,
        cols_z: int,
        lit_color: RGB,
        dim_color: RGB,
        seed: int = 1,
        emissive_lit: float = 1.15,
    ) -> None:
        """Add recessed glowing window strips around all 4 vertical walls of a unit block."""
        def is_lit(r: int, c: int, face: int) -> bool:
            h = (r * 73 + c * 151 + face * 37 + seed * 19) & 0xFF
            return (h % 10) < 6

        y_step = sy / (rows + 0.6)
        wh = y_step * 0.56
        # Front/Back (+Z / -Z)
        for face_idx, z_sign in ((0, -1.0), (1, 1.0)):
            z = z_sign * (sz * 0.5 + 0.04)
            x_step = sx / (cols_x + 0.8)
            ww = x_step * 0.64
            for r in range(rows):
                cy = 0.35 * y_step + (r + 0.5) * y_step
                for c in range(cols_x):
                    cx = -sx * 0.5 + 0.4 * x_step + (c + 0.5) * x_step
                    lit = is_lit(r, c, face_idx)
                    col = lit_color if lit else dim_color
                    em = emissive_lit if lit else 0.0
                    p0 = (cx - ww * 0.5, cy - wh * 0.5, z)
                    p1 = (cx + ww * 0.5, cy - wh * 0.5, z)
                    p2 = (cx + ww * 0.5, cy + wh * 0.5, z)
                    p3 = (cx - ww * 0.5, cy + wh * 0.5, z)
                    if z_sign > 0:
                        self.add_quad(p0, p1, p2, p3, col, em)
                    else:
                        self.add_quad(p1, p0, p3, p2, col, em)
        # Left/Right (-X / +X)
        for face_idx, x_sign in ((2, -1.0), (3, 1.0)):
            x = x_sign * (sx * 0.5 + 0.04)
            z_step = sz / (cols_z + 0.8)
            ww = z_step * 0.64
            for r in range(rows):
                cy = 0.35 * y_step + (r + 0.5) * y_step
                for c in range(cols_z):
                    cz = -sz * 0.5 + 0.4 * z_step + (c + 0.5) * z_step
                    lit = is_lit(r, c, face_idx)
                    col = lit_color if lit else dim_color
                    em = emissive_lit if lit else 0.0
                    p0 = (x, cy - wh * 0.5, cz - ww * 0.5)
                    p1 = (x, cy - wh * 0.5, cz + ww * 0.5)
                    p2 = (x, cy + wh * 0.5, cz + ww * 0.5)
                    p3 = (x, cy + wh * 0.5, cz - ww * 0.5)
                    if x_sign > 0:
                        self.add_quad(p1, p0, p3, p2, col, em)
                    else:
                        self.add_quad(p0, p1, p2, p3, col, em)


# ---------------------------------------------------------------------------
# Build the EXACT 12 Reusable Building Pieces (BP_01 .. BP_12)
# Unit base sits at y = 0.0; normalized around footprint ~16 m - 24 m.
# ---------------------------------------------------------------------------

def build_twelve_building_pieces() -> Dict[str, PieceMesh]:
    pieces: Dict[str, PieceMesh] = {}

    # 1. Glasscore Downtown: Lobby Podium Base
    p1 = PieceMesh("BP_01_GlassTowerBase", "Wide glazed tower lobby podium with cyan canopy")
    p1.add_box(0, 4.0, 0, 22.0, 8.0, 22.0, (0.04, 0.06, 0.11), skip_bottom=True)
    # Glowing lobby storefront glass wrap
    p1.add_box(0, 2.5, 0, 22.15, 4.0, 16.0, (0.12, 0.72, 0.96), emissive=0.95, skip_bottom=True, skip_top=True)
    p1.add_box(0, 2.5, 0, 16.0, 4.0, 22.15, (0.12, 0.72, 0.96), emissive=0.95, skip_bottom=True, skip_top=True)
    # Canopy overhang rim with neon edge strip
    p1.add_box(0, 5.4, 0, 23.8, 0.65, 23.8, (0.06, 0.08, 0.14))
    p1.add_box(0, 5.45, 0, 24.0, 0.22, 24.0, (0.0, 0.94, 1.0), emissive=1.45, skip_bottom=True, skip_top=True)
    pieces[p1.piece_id] = p1

    # 2. Glasscore Downtown: Curtain-Wall Mid Module (stackable!)
    p2 = PieceMesh("BP_02_GlassTowerMid", "Curtain-wall skyscraper floor stack with lit cyan/white windows")
    p2.add_box(0, 10.0, 0, 18.0, 20.0, 18.0, (0.035, 0.055, 0.105), skip_bottom=True)
    p2.add_window_grid(18.0, 20.0, 18.0, rows=5, cols_x=4, cols_z=4,
                       lit_color=(0.35, 0.88, 1.0), dim_color=(0.02, 0.05, 0.10), seed=11, emissive_lit=1.15)
    # Corner structural fins
    for sx in (-9.15, 9.15):
        for sz in (-9.15, 9.15):
            p2.add_box(sx, 10.0, sz, 0.55, 20.0, 0.55, (0.06, 0.10, 0.18), skip_bottom=True)
    pieces[p2.piece_id] = p2

    # 3. Glasscore Downtown: Tapered Crown + Vertical Neon Fins + Beacon
    p3 = PieceMesh("BP_03_GlassTowerCrown", "Stepped tower crown with vertical glowing fins and spire")
    p3.add_box(0, 5.0, 0, 15.0, 10.0, 15.0, (0.04, 0.06, 0.12), skip_bottom=True)
    p3.add_window_grid(15.0, 10.0, 15.0, rows=2, cols_x=3, cols_z=3,
                       lit_color=(0.55, 0.94, 1.0), dim_color=(0.02, 0.06, 0.12), seed=23, emissive_lit=1.25)
    p3.add_box(0, 10.2, 0, 15.6, 0.5, 15.6, (0.0, 0.92, 1.0), emissive=1.7)
    p3.add_box(0, 12.6, 0, 10.5, 4.8, 10.5, (0.05, 0.07, 0.13), skip_bottom=True)
    # Spire beacon
    p3.add_box(0, 20.5, 0, 0.55, 11.5, 0.55, (0.18, 0.24, 0.34))
    p3.add_box(0, 26.5, 0, 1.2, 1.2, 1.2, (1.0, 0.18, 0.32), emissive=2.2)
    pieces[p3.piece_id] = p3

    # 4. Glasscore Downtown: Elevated Skybridge Span
    p4 = PieceMesh("BP_04_SkybridgeSpan", "Enclosed glass pedestrian skybridge spanning between towers")
    p4.add_box(0, 0.0, 0, 28.0, 4.2, 5.4, (0.05, 0.09, 0.16))
    p4.add_box(0, 0.2, 0, 27.6, 2.2, 5.55, (0.12, 0.82, 1.0), emissive=1.05, skip_bottom=True, skip_top=True)
    p4.add_box(0, -2.0, 0, 28.2, 0.35, 5.8, (0.0, 0.94, 1.0), emissive=1.45, skip_top=True)
    pieces[p4.piece_id] = p4

    # 5. Lantern Market: Ground Storefront + Sloped Awning
    p5 = PieceMesh("BP_05_MarketShopGround", "Ground-level market shop with warm glow & sloped awning")
    p5.add_box(0, 3.0, 0, 16.0, 6.0, 14.0, (0.06, 0.045, 0.065), skip_bottom=True)
    p5.add_box(0, 2.2, 0, 12.6, 3.4, 14.2, (1.0, 0.56, 0.18), emissive=1.05, skip_bottom=True, skip_top=True)
    p5.add_box(0, 2.2, 0, 16.2, 3.4, 10.6, (1.0, 0.22, 0.55), emissive=0.95, skip_bottom=True, skip_top=True)
    # Overhanging awning roof
    p5.add_box(0, 4.4, 0, 17.8, 0.55, 16.0, (0.28, 0.08, 0.16))
    p5.add_box(0, 4.35, 0, 18.0, 0.20, 16.2, (1.0, 0.20, 0.52), emissive=1.35, skip_bottom=True, skip_top=True)
    pieces[p5.piece_id] = p5

    # 6. Lantern Market: Mid-Rise Apartment Module with Balconies
    p6 = PieceMesh("BP_06_MarketMidUnit", "Mid-rise market block with magenta/amber lit windows & balconies")
    p6.add_box(0, 6.0, 0, 15.0, 12.0, 13.0, (0.075, 0.055, 0.082), skip_bottom=True)
    p6.add_window_grid(15.0, 12.0, 13.0, rows=3, cols_x=4, cols_z=3,
                       lit_color=(1.0, 0.68, 0.25), dim_color=(0.04, 0.03, 0.06), seed=31, emissive_lit=1.18)
    # Cantilevered balcony ledges
    for by in (3.6, 7.6):
        p6.add_box(0, by, 7.05, 13.4, 0.5, 1.3, (0.09, 0.06, 0.11))
        p6.add_box(0, by + 0.35, 7.65, 13.4, 0.16, 0.16, (1.0, 0.18, 0.56), emissive=1.2)
    pieces[p6.piece_id] = p6

    # 7. Lantern Market: Modern Eaves Cap with Roof Neon Trim
    p7 = PieceMesh("BP_07_MarketLanternRoof", "Stepped market eaves roofline with warm corner glow")
    p7.add_box(0, 1.2, 0, 16.8, 1.4, 14.8, (0.08, 0.04, 0.07))
    p7.add_box(0, 2.3, 0, 13.4, 1.1, 11.4, (0.05, 0.04, 0.06))
    p7.add_box(0, 0.8, 0, 17.0, 0.25, 15.0, (1.0, 0.68, 0.10), emissive=1.55, skip_bottom=True, skip_top=True)
    # Corner glowing lanterns hanging from eaves
    for lx in (-8.0, 8.0):
        for lz in (-7.0, 7.0):
            p7.add_box(lx, -0.5, lz, 0.9, 1.3, 0.9, (1.0, 0.24, 0.18), emissive=1.9)
    pieces[p7.piece_id] = p7

    # 8. Lantern Market: Overhead Lantern Street Arch
    p8 = PieceMesh("BP_08_AlleyArchFrame", "Steel street arch carrying glowing overhead lantern string")
    for px in (-11.5, 11.5):
        p8.add_box(px, 5.2, 0, 0.55, 10.4, 0.55, (0.08, 0.08, 0.10), skip_bottom=True)
    p8.add_box(0, 9.8, 0, 23.6, 0.45, 0.45, (0.10, 0.08, 0.10))
    # Strung glowing lanterns across the boulevard
    for i in range(7):
        lx = -8.4 + i * 2.8
        dip = (1.0 - (lx / 9.0) ** 2) * 1.1
        col = (1.0, 0.20, 0.48) if (i % 2 == 0) else (1.0, 0.66, 0.12)
        p8.add_box(lx, 9.1 - dip, 0, 0.72, 1.05, 0.72, col, emissive=1.95)
    pieces[p8.piece_id] = p8

    # 9. Harbor Docks: Corrugated Shipping Container
    p9 = PieceMesh("BP_09_DockContainer", "Stackable corrugated port shipping container")
    p9.add_box(0, 1.9, 0, 12.2, 3.8, 4.4, (0.07, 0.28, 0.22), skip_bottom=True)
    for rx in (-4.8, -2.4, 0.0, 2.4, 4.8):
        p9.add_box(rx, 1.9, 0, 0.28, 3.85, 4.52, (0.04, 0.16, 0.13), skip_bottom=True)
    p9.add_box(0, 3.55, 2.26, 11.8, 0.20, 0.08, (0.0, 0.90, 0.46), emissive=1.0)
    pieces[p9.piece_id] = p9

    # 10. Harbor Docks: Industrial Port Warehouse Hangar
    p10 = PieceMesh("BP_10_DockWarehouse", "Wide steel warehouse hangar with glowing loading bays")
    p10.add_box(0, 5.5, 0, 28.0, 11.0, 20.0, (0.055, 0.072, 0.088), skip_bottom=True)
    p10.add_box(0, 12.2, 0, 26.0, 2.4, 14.0, (0.04, 0.055, 0.07))
    # Glowing emerald clerestory & bay headers
    p10.add_box(0, 9.6, 10.12, 26.0, 0.55, 0.12, (0.0, 0.92, 0.48), emissive=1.4)
    p10.add_box(0, 9.6, -10.12, 26.0, 0.55, 0.12, (0.0, 0.92, 0.48), emissive=1.4)
    for bx in (-8.5, 0.0, 8.5):
        p10.add_box(bx, 3.1, 10.10, 5.6, 5.8, 0.10, (1.0, 0.56, 0.08), emissive=0.72, skip_bottom=True)
    pieces[p10.piece_id] = p10

    # 11. Harbor Docks: Towering Gantry Crane
    p11 = PieceMesh("BP_11_GantryCrane", "Tall harbor gantry crane with cantilevered boom & strobe tips")
    for lx in (-8.0, 8.0):
        for lz in (-5.5, 5.5):
            p11.add_box(lx, 17.0, lz, 1.8, 34.0, 1.8, (0.14, 0.24, 0.22), skip_bottom=True)
    # Upper bridge frame + long boom arm out over bay water
    p11.add_box(0, 32.0, 0, 20.0, 2.6, 14.0, (0.20, 0.34, 0.28))
    p11.add_box(0, 26.5, -10.0, 4.2, 2.4, 44.0, (0.95, 0.54, 0.08))
    p11.add_box(0, 38.0, 0, 1.6, 12.0, 1.6, (0.18, 0.30, 0.26))
    # Glowing emerald & amber hazard strobes
    p11.add_box(0, 44.6, 0, 1.8, 1.8, 1.8, (1.0, 0.56, 0.04), emissive=2.3)
    p11.add_box(0, 26.6, -32.2, 2.2, 1.2, 1.2, (0.0, 0.96, 0.52), emissive=2.0)
    p11.add_box(-8.0, 33.6, 5.5, 1.4, 0.9, 1.4, (0.0, 0.96, 0.52), emissive=1.8)
    p11.add_box(8.0, 33.6, 5.5, 1.4, 0.9, 1.4, (0.0, 0.96, 0.52), emissive=1.8)
    pieces[p11.piece_id] = p11

    # 12. Harbor Docks: Fuel Silo Storage Tank
    p12 = PieceMesh("BP_12_FuelSiloTank", "Cylindrical ribbed storage silo with glowing catwalk ring")
    segs = 12
    rad = 6.2
    h = 15.0
    for i in range(segs):
        a0 = 2.0 * math.pi * i / segs
        a1 = 2.0 * math.pi * (i + 1) / segs
        p0 = (math.cos(a0) * rad, 0.0, math.sin(a0) * rad)
        p1_v = (math.cos(a1) * rad, 0.0, math.sin(a1) * rad)
        p2_v = (math.cos(a1) * rad, h, math.sin(a1) * rad)
        p3_v = (math.cos(a0) * rad, h, math.sin(a0) * rad)
        col = (0.14, 0.17, 0.21) if (i % 2 == 0) else (0.11, 0.14, 0.18)
        p12.add_quad(p0, p1_v, p2_v, p3_v, col)
        # Top cap triangle fan via degenerate quad
        p12.add_quad((0.0, h + 0.5, 0.0), p3_v, p2_v, (0.0, h + 0.5, 0.0), (0.08, 0.11, 0.14))
        # Amber hazard ring strip
        r_b = 0.08 + rad
        q0 = (math.cos(a0) * r_b, h - 1.4, math.sin(a0) * r_b)
        q1 = (math.cos(a1) * r_b, h - 1.4, math.sin(a1) * r_b)
        q2 = (math.cos(a1) * r_b, h - 0.85, math.sin(a1) * r_b)
        q3 = (math.cos(a0) * r_b, h - 0.85, math.sin(a0) * r_b)
        p12.add_quad(q0, q1, q2, q3, (1.0, 0.58, 0.06), emissive=1.55)
    pieces[p12.piece_id] = p12

    return pieces


# ---------------------------------------------------------------------------
# Shared Instanced Props (Streetlight, Tree, Traffic Car, Pedestrian)
# ---------------------------------------------------------------------------

def build_shared_props() -> Dict[str, PieceMesh]:
    props: Dict[str, PieceMesh] = {}

    # Streetlight (pole + curved cantilever arm + glowing LED head)
    sl = PieceMesh("StreetLight", "Modern cantilevered LED streetlamp")
    sl.add_box(0.0, 4.4, 0.0, 0.26, 8.8, 0.26, (0.14, 0.17, 0.22), skip_bottom=True)
    sl.add_box(1.5, 8.7, 0.0, 3.2, 0.24, 0.26, (0.16, 0.19, 0.25))
    sl.add_box(2.85, 8.45, 0.0, 1.35, 0.22, 0.56, (0.85, 0.96, 1.0), emissive=2.1)
    props["StreetLight"] = sl

    # Tree (tapered trunk + multi-tier stylized dark emerald foliage)
    tr = PieceMesh("Tree", "Stylized neon-lit boulevard tree")
    tr.add_box(0.0, 1.8, 0.0, 0.55, 3.6, 0.55, (0.16, 0.11, 0.08), skip_bottom=True)
    tr.add_box(0.0, 4.3, 0.0, 3.6, 2.2, 3.6, (0.04, 0.26, 0.18))
    tr.add_box(0.0, 5.9, 0.0, 2.5, 1.8, 2.5, (0.05, 0.36, 0.24))
    tr.add_box(0.0, 7.1, 0.0, 1.3, 1.1, 1.3, (0.06, 0.44, 0.30))
    props["Tree"] = tr

    # Traffic Car (sleek low-poly coupe facing +Z, white headlights + red taillights)
    tc = PieceMesh("TrafficCar", "Reusable lane-following city traffic car")
    tc.add_box(0.0, 0.62, 0.0, 1.92, 0.68, 4.30, (0.16, 0.20, 0.28))
    tc.add_box(0.0, 1.14, -0.22, 1.56, 0.50, 2.15, (0.06, 0.11, 0.18))
    # Wheels
    for wx in (-0.96, 0.96):
        for wz in (-1.32, 1.32):
            tc.add_box(wx, 0.34, wz, 0.28, 0.68, 0.68, (0.03, 0.03, 0.04))
    # Glowing headlights (+Z) & crimson taillights (-Z)
    tc.add_box(-0.62, 0.64, 2.18, 0.48, 0.16, 0.08, (0.95, 0.98, 1.0), emissive=2.1)
    tc.add_box(0.62, 0.64, 2.18, 0.48, 0.16, 0.08, (0.95, 0.98, 1.0), emissive=2.1)
    tc.add_box(0.0, 0.70, -2.18, 1.62, 0.16, 0.08, (1.0, 0.10, 0.22), emissive=2.2)
    props["TrafficCar"] = tc

    # Pedestrian (stylized rainy-night sidewalk walker with coat & umbrella)
    pd = PieceMesh("Pedestrian", "Reusable sidewalk pedestrian silhouette with umbrella")
    pd.add_box(-0.14, 0.42, 0.0, 0.18, 0.84, 0.20, (0.08, 0.09, 0.12), skip_bottom=True)
    pd.add_box(0.14, 0.42, 0.0, 0.18, 0.84, 0.20, (0.08, 0.09, 0.12), skip_bottom=True)
    pd.add_box(0.0, 1.18, 0.0, 0.52, 0.72, 0.32, (0.28, 0.36, 0.52))
    pd.add_box(0.0, 1.72, 0.0, 0.30, 0.30, 0.30, (0.76, 0.64, 0.56))
    # Translucent glowing-rim rain umbrella
    pd.add_box(0.0, 2.12, 0.0, 1.18, 0.18, 1.18, (0.14, 0.78, 0.96), emissive=0.45)
    props["Pedestrian"] = pd

    return props


if __name__ == "__main__":
    bps = build_twelve_building_pieces()
    print(f"Defined {len(bps)} reusable building pieces:")
    for pid, m in bps.items():
        print(f"  {pid:24s}: {m.tri_count:4d} tris  — {m.description}")

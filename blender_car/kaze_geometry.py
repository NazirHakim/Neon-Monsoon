"""Procedural geometry kernel for the original Kaze GT-X sports car.

Pure Python (no external dependencies, no bpy required) so it runs both inside
Blender (via build_kaze_gtx_blender.py) and standalone for glTF 2.0 (.glb)
export and software preview rendering.

Coordinate convention:
  +X = right side of car (passenger side on LHD)
  +Y = up from ground plane (y = 0.0)
  +Z = forward toward front bumper
Units: meters.

Node hierarchy supports independently turning/spinning wheels:
  KazeGTX_Root
    Body, CarbonAero, Accents, Glass, LightsHead, LightsDRL, LightsTail,
    LightsInterior, Mirrors, Interior, InteriorMetal, InteriorGlow,
    SteeringWheel, BrakesStatic_FL, BrakesStatic_FR, BrakesStatic_RL,
    BrakesStatic_RR
    Steer_FL -> Wheel_FL   (pivoted at front-left hub for steering + spin)
    Steer_FR -> Wheel_FR   (pivoted at front-right hub for steering + spin)
    Wheel_RL               (pivoted at rear-left hub for spin)
    Wheel_RR               (pivoted at rear-right hub for spin)
"""

from __future__ import annotations

import math
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple

Vec3 = Tuple[float, float, float]
Tri = Tuple[int, int, int]


# ---------------------------------------------------------------------------
# Vector math helpers
# ---------------------------------------------------------------------------

def v_add(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] + b[0], a[1] + b[1], a[2] + b[2])


def v_sub(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def v_scale(a: Vec3, s: float) -> Vec3:
    return (a[0] * s, a[1] * s, a[2] * s)


def v_dot(a: Vec3, b: Vec3) -> float:
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def v_cross(a: Vec3, b: Vec3) -> Vec3:
    return (
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )


def v_len(a: Vec3) -> float:
    return math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])


def v_norm(a: Vec3) -> Vec3:
    l = v_len(a)
    if l < 1e-9:
        return (0.0, 1.0, 0.0)
    return (a[0] / l, a[1] / l, a[2] / l)


def v_lerp(a: Vec3, b: Vec3, t: float) -> Vec3:
    return (
        a[0] + (b[0] - a[0]) * t,
        a[1] + (b[1] - a[1]) * t,
        a[2] + (b[2] - a[2]) * t,
    )


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def smoothstep(edge0: float, edge1: float, x: float) -> float:
    if edge1 == edge0:
        return 0.0
    t = max(0.0, min(1.0, (x - edge0) / (edge1 - edge0)))
    return t * t * (3.0 - 2.0 * t)


def catmull_rom(p0: float, p1: float, p2: float, p3: float, t: float) -> float:
    t2 = t * t
    t3 = t2 * t
    return 0.5 * (
        (2.0 * p1)
        + (-p0 + p2) * t
        + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
        + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3
    )


def sample_curve(points: List[Tuple[float, float]], z: float) -> float:
    """Piecewise smooth Catmull-Rom interpolation of (z, val) sorted ascending."""
    if z <= points[0][0]:
        return points[0][1]
    if z >= points[-1][0]:
        return points[-1][1]
    for i in range(len(points) - 1):
        z1, v1 = points[i]
        z2, v2 = points[i + 1]
        if z1 <= z <= z2:
            t = (z - z1) / max(1e-9, z2 - z1)
            v0 = points[i - 1][1] if i > 0 else v1 - (v2 - v1)
            v3 = points[i + 2][1] if i + 2 < len(points) else v2 + (v2 - v1)
            return catmull_rom(v0, v1, v2, v3, t)
    return points[-1][1]


def rot_x(p: Vec3, angle: float) -> Vec3:
    c, s = math.cos(angle), math.sin(angle)
    return (p[0], p[1] * c - p[2] * s, p[1] * s + p[2] * c)


def rot_y(p: Vec3, angle: float) -> Vec3:
    c, s = math.cos(angle), math.sin(angle)
    return (p[0] * c + p[2] * s, p[1], -p[0] * s + p[2] * c)


def rot_z(p: Vec3, angle: float) -> Vec3:
    c, s = math.cos(angle), math.sin(angle)
    return (p[0] * c - p[1] * s, p[0] * s + p[1] * c, p[2])


# ---------------------------------------------------------------------------
# Material & Mesh Data Structures
# ---------------------------------------------------------------------------

@dataclass
class MaterialSpec:
    name: str
    base_color: Tuple[float, float, float, float]  # linear RGBA 0..1
    metallic: float = 0.0
    roughness: float = 0.5
    emissive: Tuple[float, float, float] = (0.0, 0.0, 0.0)
    alpha_blend: bool = False
    double_sided: bool = False
    clearcoat: float = 0.0


def default_materials() -> Dict[str, MaterialSpec]:
    return {
        "BodyPaint": MaterialSpec(
            name="BodyPaint",
            base_color=(0.018, 0.052, 0.145, 1.0),  # Rich deep midnight sapphire metallic
            metallic=0.84,
            roughness=0.18,
            clearcoat=1.0,
            double_sided=True,
        ),
        "CarbonAero": MaterialSpec(
            name="CarbonAero",
            base_color=(0.022, 0.025, 0.032, 1.0),  # Deep satin carbon weave
            metallic=0.25,
            roughness=0.38,
            double_sided=True,
        ),
        "AccentCyan": MaterialSpec(
            name="AccentCyan",
            base_color=(0.0, 0.88, 1.0, 1.0),
            metallic=0.2,
            roughness=0.22,
            emissive=(0.0, 1.25, 1.60),
            double_sided=True,
        ),
        "TireRubber": MaterialSpec(
            name="TireRubber",
            base_color=(0.016, 0.017, 0.020, 1.0),
            metallic=0.0,
            roughness=0.88,
        ),
        "AlloyRim": MaterialSpec(
            name="AlloyRim",
            base_color=(0.70, 0.74, 0.80, 1.0),
            metallic=0.96,
            roughness=0.18,
        ),
        "BrakeRotor": MaterialSpec(
            name="BrakeRotor",
            base_color=(0.45, 0.47, 0.50, 1.0),
            metallic=0.92,
            roughness=0.36,
        ),
        "BrakeCaliper": MaterialSpec(
            name="BrakeCaliper",
            base_color=(0.0, 0.78, 0.96, 1.0),
            metallic=0.55,
            roughness=0.28,
            emissive=(0.0, 0.14, 0.22),
        ),
        "GlassTint": MaterialSpec(
            name="GlassTint",
            base_color=(0.05, 0.11, 0.18, 0.34),
            metallic=0.10,
            roughness=0.05,
            alpha_blend=True,
            double_sided=True,
        ),
        "MirrorGlass": MaterialSpec(
            name="MirrorGlass",
            base_color=(0.86, 0.92, 0.98, 1.0),
            metallic=1.0,
            roughness=0.03,
            double_sided=True,
        ),
        "HeadlightGlow": MaterialSpec(
            name="HeadlightGlow",
            base_color=(0.94, 0.98, 1.0, 1.0),
            metallic=0.0,
            roughness=0.12,
            emissive=(2.2, 2.5, 2.9),
            double_sided=True,
        ),
        "DRLGlow": MaterialSpec(
            name="DRLGlow",
            base_color=(0.2, 0.95, 1.0, 1.0),
            metallic=0.0,
            roughness=0.1,
            emissive=(0.25, 2.0, 2.8),
            double_sided=True,
        ),
        "TaillightGlow": MaterialSpec(
            name="TaillightGlow",
            base_color=(1.0, 0.08, 0.20, 1.0),
            metallic=0.0,
            roughness=0.1,
            emissive=(2.9, 0.12, 0.38),
            double_sided=True,
        ),
        "ExhaustInner": MaterialSpec(
            name="ExhaustInner",
            base_color=(0.15, 0.20, 0.35, 1.0),
            metallic=0.85,
            roughness=0.28,
            emissive=(0.12, 0.45, 0.95),
        ),
        "Alcantara": MaterialSpec(
            name="Alcantara",
            base_color=(0.024, 0.027, 0.035, 1.0),
            metallic=0.0,
            roughness=0.92,
            double_sided=True,
        ),
        "SeatLeather": MaterialSpec(
            name="SeatLeather",
            base_color=(0.048, 0.056, 0.074, 1.0),
            metallic=0.08,
            roughness=0.52,
            double_sided=True,
        ),
        "InteriorMetal": MaterialSpec(
            name="InteriorMetal",
            base_color=(0.56, 0.62, 0.70, 1.0),
            metallic=0.92,
            roughness=0.24,
        ),
        "DashScreenGlow": MaterialSpec(
            name="DashScreenGlow",
            base_color=(0.01, 0.08, 0.16, 1.0),
            metallic=0.0,
            roughness=0.14,
            emissive=(0.12, 1.05, 1.45),
            double_sided=True,
        ),
        "DashAmberGlow": MaterialSpec(
            name="DashAmberGlow",
            base_color=(1.0, 0.42, 0.08, 1.0),
            metallic=0.0,
            roughness=0.15,
            emissive=(1.85, 0.50, 0.10),
            double_sided=True,
        ),
        "WheelWell": MaterialSpec(
            name="WheelWell",
            base_color=(0.010, 0.012, 0.016, 1.0),
            metallic=0.02,
            roughness=0.94,
            double_sided=True,
        ),
    }


@dataclass
class MeshBuilder:
    positions: List[Vec3] = field(default_factory=list)
    normals: List[Vec3] = field(default_factory=list)
    tris: List[Tri] = field(default_factory=list)

    def add_mesh(self, other: "MeshBuilder", offset: Vec3 = (0.0, 0.0, 0.0)) -> None:
        base = len(self.positions)
        if offset == (0.0, 0.0, 0.0):
            self.positions.extend(other.positions)
        else:
            ox, oy, oz = offset
            self.positions.extend([(p[0] + ox, p[1] + oy, p[2] + oz) for p in other.positions])
        self.normals.extend(other.normals)
        self.tris.extend([(t[0] + base, t[1] + base, t[2] + base) for t in other.tris])

    def add_quad_flat(
        self, p0: Vec3, p1: Vec3, p2: Vec3, p3: Vec3, flip: bool = False
    ) -> None:
        if flip:
            p1, p3 = p3, p1
        n = v_norm(v_cross(v_sub(p1, p0), v_sub(p2, p0)))
        b = len(self.positions)
        self.positions.extend([p0, p1, p2, p3])
        self.normals.extend([n, n, n, n])
        self.tris.append((b, b + 1, b + 2))
        self.tris.append((b, b + 2, b + 3))

    def add_tri_flat(self, p0: Vec3, p1: Vec3, p2: Vec3) -> None:
        n = v_norm(v_cross(v_sub(p1, p0), v_sub(p2, p0)))
        b = len(self.positions)
        self.positions.extend([p0, p1, p2])
        self.normals.extend([n, n, n])
        self.tris.append((b, b + 1, b + 2))

    def add_loft(
        self,
        rings: List[List[Vec3]],
        closed_loop: bool = False,
        cap_start: bool = False,
        cap_end: bool = False,
        flip: bool = False,
        smooth: bool = True,
    ) -> None:
        """Loft between matching vertex rings. Uses separate smooth/flat normals."""
        if len(rings) < 2:
            return
        nr = len(rings)
        nc = len(rings[0])
        if not smooth:
            for r in range(nr - 1):
                for c in range(nc if closed_loop else nc - 1):
                    c2 = (c + 1) % nc
                    self.add_quad_flat(
                        rings[r][c], rings[r][c2], rings[r + 1][c2], rings[r + 1][c], flip=flip
                    )
        else:
            base = len(self.positions)
            flat_pos: List[Vec3] = []
            for r in range(nr):
                flat_pos.extend(rings[r])
            acc_n: List[List[float]] = [[0.0, 0.0, 0.0] for _ in range(nr * nc)]
            local_tris: List[Tri] = []
            for r in range(nr - 1):
                for c in range(nc if closed_loop else nc - 1):
                    c2 = (c + 1) % nc
                    i0 = r * nc + c
                    i1 = r * nc + c2
                    i2 = (r + 1) * nc + c2
                    i3 = (r + 1) * nc + c
                    if flip:
                        t1 = (i0, i3, i2)
                        t2 = (i0, i2, i1)
                    else:
                        t1 = (i0, i1, i2)
                        t2 = (i0, i2, i3)
                    for ta, tb, tc in (t1, t2):
                        pa, pb, pc = flat_pos[ta], flat_pos[tb], flat_pos[tc]
                        fn = v_cross(v_sub(pb, pa), v_sub(pc, pa))
                        for idx in (ta, tb, tc):
                            acc_n[idx][0] += fn[0]
                            acc_n[idx][1] += fn[1]
                            acc_n[idx][2] += fn[2]
                        local_tris.append((ta + base, tb + base, tc + base))
            self.positions.extend(flat_pos)
            self.normals.extend([v_norm((n[0], n[1], n[2])) for n in acc_n])
            self.tris.extend(local_tris)

        if cap_start:
            ring = rings[0]
            center = (
                sum(p[0] for p in ring) / nc,
                sum(p[1] for p in ring) / nc,
                sum(p[2] for p in ring) / nc,
            )
            for c in range(nc if closed_loop else nc - 1):
                c2 = (c + 1) % nc
                if flip:
                    self.add_tri_flat(center, ring[c], ring[c2])
                else:
                    self.add_tri_flat(center, ring[c2], ring[c])

        if cap_end:
            ring = rings[-1]
            center = (
                sum(p[0] for p in ring) / nc,
                sum(p[1] for p in ring) / nc,
                sum(p[2] for p in ring) / nc,
            )
            for c in range(nc if closed_loop else nc - 1):
                c2 = (c + 1) % nc
                if flip:
                    self.add_tri_flat(center, ring[c2], ring[c])
                else:
                    self.add_tri_flat(center, ring[c], ring[c2])

    def add_box(
        self,
        center: Vec3,
        size: Vec3,
        rx: float = 0.0,
        ry: float = 0.0,
        rz: float = 0.0,
    ) -> None:
        hx, hy, hz = size[0] * 0.5, size[1] * 0.5, size[2] * 0.5
        corners = [
            (-hx, -hy, -hz),
            (hx, -hy, -hz),
            (hx, hy, -hz),
            (-hx, hy, -hz),
            (-hx, -hy, hz),
            (hx, -hy, hz),
            (hx, hy, hz),
            (-hx, hy, hz),
        ]
        pts: List[Vec3] = []
        for p in corners:
            q = rot_x(p, rx)
            q = rot_y(q, ry)
            q = rot_z(q, rz)
            pts.append(v_add(q, center))
        faces = [
            (0, 3, 2, 1),  # -Z
            (4, 5, 6, 7),  # +Z
            (0, 4, 7, 3),  # -X
            (1, 2, 6, 5),  # +X
            (3, 7, 6, 2),  # +Y
            (0, 1, 5, 4),  # -Y
        ]
        for a, b, c, d in faces:
            self.add_quad_flat(pts[a], pts[b], pts[c], pts[d])

    def add_cylinder_x(
        self,
        center: Vec3,
        radius: float,
        width: float,
        segments: int = 24,
        cap: bool = True,
    ) -> None:
        """Cylinder aligned along X axis (used for wheels, axles, rotors)."""
        hx = width * 0.5
        cx, cy, cz = center
        r0: List[Vec3] = []
        r1: List[Vec3] = []
        for i in range(segments):
            ang = 2.0 * math.pi * i / segments
            y = cy + math.sin(ang) * radius
            z = cz + math.cos(ang) * radius
            r0.append((cx - hx, y, z))
            r1.append((cx + hx, y, z))
        self.add_loft([r0, r1], closed_loop=True, cap_start=cap, cap_end=cap, smooth=True)

    def add_tube(
        self,
        path: List[Vec3],
        radius: float,
        segments: int = 12,
        closed_path: bool = False,
        cap: bool = False,
    ) -> None:
        """Sweep circular cross-section along a 3D polyline."""
        n = len(path)
        if n < 2:
            return
        rings: List[List[Vec3]] = []
        prev_up: Vec3 = (0.0, 1.0, 0.0)
        for i in range(n):
            if closed_path:
                tangent = v_norm(v_sub(path[(i + 1) % n], path[(i - 1) % n]))
            elif i == 0:
                tangent = v_norm(v_sub(path[1], path[0]))
            elif i == n - 1:
                tangent = v_norm(v_sub(path[-1], path[-2]))
            else:
                tangent = v_norm(v_sub(path[i + 1], path[i - 1]))
            if abs(v_dot(tangent, prev_up)) > 0.92:
                prev_up = (0.0, 0.0, 1.0)
            side = v_norm(v_cross(prev_up, tangent))
            up = v_norm(v_cross(tangent, side))
            prev_up = up
            ring: List[Vec3] = []
            for s in range(segments):
                ang = 2.0 * math.pi * s / segments
                d = v_add(v_scale(side, math.cos(ang) * radius), v_scale(up, math.sin(ang) * radius))
                ring.append(v_add(path[i], d))
            rings.append(ring)
        if closed_path:
            rings.append(rings[0])
        self.add_loft(rings, closed_loop=True, cap_start=(cap and not closed_path), cap_end=(cap and not closed_path), smooth=True)

    def mirror_x(self) -> "MeshBuilder":
        """Return a copy mirrored across X=0 with corrected winding."""
        out = MeshBuilder()
        out.positions = [(-p[0], p[1], p[2]) for p in self.positions]
        out.normals = [(-n[0], n[1], n[2]) for n in self.normals]
        out.tris = [(t[0], t[2], t[1]) for t in self.tris]
        return out

    def add_mirrored(self, local: "MeshBuilder") -> None:
        self.add_mesh(local)
        self.add_mesh(local.mirror_x())

    @property
    def tri_count(self) -> int:
        return len(self.tris)


@dataclass
class SceneNode:
    name: str
    translation: Vec3 = (0.0, 0.0, 0.0)
    rotation_y: float = 0.0  # steering yaw for front knuckles
    parent: Optional[str] = None
    primitives: Dict[str, MeshBuilder] = field(default_factory=dict)

    def get_mesh(self, material: str) -> MeshBuilder:
        if material not in self.primitives:
            self.primitives[material] = MeshBuilder()
        return self.primitives[material]


@dataclass
class CarModel:
    name: str
    materials: Dict[str, MaterialSpec]
    nodes: Dict[str, SceneNode]

    def total_triangles(self) -> int:
        total = 0
        for node in self.nodes.values():
            for mesh in node.primitives.values():
                total += mesh.tri_count
        return total

    def breakdown_triangles(self) -> Dict[str, int]:
        out: Dict[str, int] = {}
        for name, node in self.nodes.items():
            c = sum(m.tri_count for m in node.primitives.values())
            if c > 0:
                out[name] = c
        return out


# ---------------------------------------------------------------------------
# Key Dimensions (Original Low, Wide Sports Car: Kaze GT-X)
# ---------------------------------------------------------------------------

FRONT_AXLE_Z = 1.36
REAR_AXLE_Z = -1.34
FRONT_TRACK_HALF = 0.87
REAR_TRACK_HALF = 0.895
FRONT_WHEEL_R = 0.345
REAR_WHEEL_R = 0.362
FRONT_WHEEL_W = 0.275
REAR_WHEEL_W = 0.325
DRIVER_X = -0.385  # Left-hand drive

# Car length: z in [-2.27, +2.27] -> 4.54 m
# Car width:  x in [-1.035, +1.035] -> 2.07 m
# Car height: y in [0.0, 1.155] -> 1.155 m


# ---------------------------------------------------------------------------
# Body Profile Functions
# ---------------------------------------------------------------------------

_CENTER_TOP = [
    (-2.27, 0.72),
    (-2.14, 0.80),
    (-1.90, 0.84),
    (-1.42, 0.88),
    (-0.92, 0.99),
    (-0.42, 1.11),
    (-0.02, 1.155),
    (0.32, 1.135),
    (0.68, 0.92),
    (1.06, 0.745),
    (1.52, 0.655),
    (1.94, 0.545),
    (2.16, 0.445),
    (2.26, 0.34),
]

_SHOULDER_Y = [
    (-2.27, 0.70),
    (-2.05, 0.78),
    (-1.60, 0.855),
    (-1.26, 0.875),
    (-0.82, 0.815),
    (-0.22, 0.775),
    (0.45, 0.755),
    (0.96, 0.740),
    (1.36, 0.745),
    (1.74, 0.655),
    (2.04, 0.525),
    (2.26, 0.365),
]

_HALF_WIDTH_MID = [
    (-2.27, 0.87),
    (-2.10, 0.96),
    (-1.75, 1.025),
    (-1.34, 1.035),
    (-0.92, 1.005),
    (-0.38, 0.955),
    (0.32, 0.960),
    (0.86, 0.995),
    (1.36, 1.010),
    (1.76, 0.975),
    (2.08, 0.875),
    (2.26, 0.700),
]

_HALF_WIDTH_BOT = [
    (-2.27, 0.78),
    (-2.04, 0.90),
    (-1.68, 0.97),
    (-1.34, 0.99),
    (-0.88, 0.96),
    (-0.20, 0.95),
    (0.50, 0.95),
    (0.92, 0.97),
    (1.36, 0.98),
    (1.78, 0.92),
    (2.08, 0.82),
    (2.26, 0.62),
]

_SILL_Y = [
    (-2.27, 0.25),
    (-2.02, 0.19),
    (-1.72, 0.155),
    (-0.94, 0.140),
    (0.94, 0.140),
    (1.72, 0.155),
    (2.05, 0.145),
    (2.26, 0.135),
]

# Roof/greenhouse upper width (only active roughly between -1.55 and 0.98)
_GREENHOUSE_W = [
    (-1.75, 0.72),
    (-1.32, 0.68),
    (-0.78, 0.61),
    (-0.25, 0.56),
    (0.24, 0.57),
    (0.68, 0.65),
    (0.98, 0.74),
]

# Greenhouse glass roof height
_ROOF_EDGE_Y = [
    (-1.62, 0.875),
    (-1.12, 0.965),
    (-0.55, 1.075),
    (-0.04, 1.122),
    (0.31, 1.102),
    (0.70, 0.895),
    (0.98, 0.745),
]


def wheel_arch_cutout(z: float, base_sill_y: float) -> float:
    """Lift bottom sill edge cleanly over front and rear wheel arches."""
    y = base_sill_y
    # Front wheel arch
    dzf = abs(z - FRONT_AXLE_Z)
    rf = FRONT_WHEEL_R + 0.068
    if dzf < rf:
        arch_y = FRONT_WHEEL_R + math.sqrt(max(0.0, rf * rf - dzf * dzf)) * 0.94
        y = max(y, arch_y)
    # Rear wheel arch
    dzr = abs(z - REAR_AXLE_Z)
    rr = REAR_WHEEL_R + 0.068
    if dzr < rr:
        arch_y = REAR_WHEEL_R + math.sqrt(max(0.0, rr * rr - dzr * dzr)) * 0.94
        y = max(y, arch_y)
    return y


def fender_bulge(z: float) -> float:
    """Extra muscular flare right over each wheel arch."""
    bf = math.exp(-((z - FRONT_AXLE_Z) / 0.42) ** 2) * 0.032
    br = math.exp(-((z - REAR_AXLE_Z) / 0.48) ** 2) * 0.050
    return bf + br


def _build_body_shell(body: MeshBuilder, carbon: MeshBuilder, accent: MeshBuilder, well: MeshBuilder) -> None:
    """Sculpt the low, wide Kaze GT-X exterior shell with open cockpit & wheel arches."""
    # Sample Z stations finely for smooth fender curvature and clean arch cutouts
    zs: List[float] = []
    # Rear bumper to rear axle
    for i in range(60):
        zs.append(lerp(-2.26, 2.25, i / 59.0))

    # Build right half (+X) lofted from sill around flank, shoulder, hood/deck,
    # leaving the side window opening + windshield + rear window recessed for GlassTint!
    def build_lower_flank() -> None:
        rings: List[List[Vec3]] = []
        for z in zs:
            sill = wheel_arch_cutout(z, sample_curve(_SILL_Y, z))
            mid_w = sample_curve(_HALF_WIDTH_MID, z) + fender_bulge(z)
            bot_w = sample_curve(_HALF_WIDTH_BOT, z) + fender_bulge(z) * 0.5
            sh_y = sample_curve(_SHOULDER_Y, z)
            top_w = mid_w * 0.885
            # Sculpted concave side-intake channel between door and rear haunch
            intake = smoothstep(-0.78, -0.35, z) * (1.0 - smoothstep(-0.15, 0.35, z))
            door_pinch = smoothstep(-0.62, -0.10, z) * (1.0 - smoothstep(0.45, 0.88, z))
            flank_in = door_pinch * 0.052 + intake * 0.045
            # Lower edge curls slightly inward over tire clearance
            p0 = (bot_w - flank_in * 0.55, sill, z)
            p1 = (lerp(bot_w, mid_w, 0.65) - flank_in, lerp(sill, sh_y, 0.34), z)
            p2 = (mid_w - flank_in * 0.65, lerp(sill, sh_y, 0.68), z)
            p3 = (top_w, sh_y, z)
            rings.append([p0, p1, p2, p3])
        body.add_mirrored(_loft_copy(rings, flip=True, smooth=True))

    def build_front_hood() -> None:
        """Hood + front fender crown from windshield base (z=0.92) to nose (z=2.25)."""
        hood_zs = [lerp(0.92, 2.25, i / 20.0) for i in range(21)]
        rings: List[List[Vec3]] = []
        for z in hood_zs:
            cy = sample_curve(_CENTER_TOP, z)
            sy = sample_curve(_SHOULDER_Y, z)
            tw = (sample_curve(_HALF_WIDTH_MID, z) + fender_bulge(z)) * 0.885
            # Recessed aero channel down center hood
            ch_depth = 0.022 * smoothstep(1.05, 1.35, z) * (1.0 - smoothstep(1.90, 2.18, z))
            # Raised fender crest right over front wheel arch
            crest = 0.036 * math.exp(-((z - FRONT_AXLE_Z) / 0.42) ** 2)
            row: List[Vec3] = []
            for j in range(6):
                t = j / 5.0
                x = t * tw
                if t < 0.22:
                    y = cy - ch_depth * (1.0 - t / 0.22)
                else:
                    blend = smoothstep(0.22, 1.0, t)
                    y = lerp(cy, sy, blend) + math.sin(blend * math.pi) * (0.018 + crest)
                row.append((x, y, z))
            rings.append(row)
        body.add_mirrored(_loft_copy(rings, flip=False, smooth=True))

    def build_rear_deck_and_haunches() -> None:
        """Rear fender haunches and sculpted fastback deck behind cabin (z=-2.26 to -0.82)."""
        deck_zs = [lerp(-2.26, -0.82, i / 18.0) for i in range(19)]
        rings: List[List[Vec3]] = []
        for z in deck_zs:
            cy = sample_curve(_CENTER_TOP, z)
            sy = sample_curve(_SHOULDER_Y, z)
            tw = (sample_curve(_HALF_WIDTH_MID, z) + fender_bulge(z)) * 0.885
            # Muscular haunch curve above rear wheels
            haunch = 0.038 * math.exp(-((z - REAR_AXLE_Z) / 0.50) ** 2)
            # Slight center valley for engine louvres
            valley = 0.018 * smoothstep(-1.95, -1.65, z) * (1.0 - smoothstep(-1.10, -0.85, z))
            row: List[Vec3] = []
            for j in range(6):
                t = j / 5.0
                x = t * tw
                if t < 0.28:
                    y = cy - valley * (1.0 - t / 0.28)
                else:
                    blend = smoothstep(0.28, 1.0, t)
                    y = lerp(cy, sy, blend) + math.sin(blend * math.pi) * haunch
                row.append((x, y, z))
            rings.append(row)
        body.add_mirrored(_loft_copy(rings, flip=False, smooth=True))

    def build_door_belt_shelves() -> None:
        """Smooth painted beltline shelf bridging flank shoulder to door glass base."""
        door_zs = [lerp(-0.82, 0.92, i / 18.0) for i in range(19)]
        rings: List[List[Vec3]] = []
        for z in door_zs:
            sy = sample_curve(_SHOULDER_Y, z)
            tw = (sample_curve(_HALF_WIDTH_MID, z) + fender_bulge(z)) * 0.885
            gw = sample_curve(_GREENHOUSE_W, z) + 0.065
            # Tuck inward smoothly toward window slot
            p0 = (gw, sy + 0.018, z)
            p1 = (lerp(gw, tw, 0.55), sy + 0.016, z)
            p2 = (tw, sy, z)
            rings.append([p0, p1, p2])
        body.add_mirrored(_loft_copy(rings, flip=False, smooth=True))

    def build_roof_and_pillars() -> None:
        """Low sculpted roof panel + sleek A, B, and C pillars framing the glass."""
        roof_zs = [lerp(-0.66, 0.34, i / 14.0) for i in range(15)]
        rings: List[List[Vec3]] = []
        for z in roof_zs:
            cy = sample_curve(_CENTER_TOP, z)
            ry = sample_curve(_ROOF_EDGE_Y, z)
            rw = sample_curve(_GREENHOUSE_W, z)
            row: List[Vec3] = []
            for j in range(5):
                t = j / 4.0
                x = t * rw
                y = lerp(cy, ry, t * t)
                row.append((x, y, z))
            rings.append(row)
        body.add_mirrored(_loft_copy(rings, flip=False, smooth=True))

        # Carbon center roof spine sitting flush with roof curvature
        spine_rings: List[List[Vec3]] = []
        for z in roof_zs:
            cy = sample_curve(_CENTER_TOP, z) + 0.001
            spine_rings.append([(0.0, cy + 0.002, z), (0.088, cy, z)])
        carbon.add_mirrored(_loft_copy(spine_rings, flip=False, smooth=True))

        # A-pillar (swept cleanly from front fender shoulder up to roof front corner)
        a_path: List[Vec3] = []
        for i in range(10):
            t = i / 9.0
            z = lerp(0.95, 0.31, t)
            x = lerp(0.76, 0.57, t)
            y = lerp(0.755, 1.112, math.pow(t, 0.90))
            a_path.append((x, y, z))
        a_mesh = MeshBuilder()
        a_mesh.add_tube(a_path, radius=0.036, segments=8, cap=True)
        body.add_mirrored(a_mesh)

        # C-pillar / sculpted flying buttress framing the fastback rear deck
        c_rings: List[List[Vec3]] = []
        for i in range(12):
            t = i / 11.0
            z = lerp(-0.54, -1.62, t)
            outer_x = lerp(0.60, 0.78, t)
            inner_x = lerp(0.51, 0.65, t)
            top_y = lerp(1.095, 0.875, t)
            bot_y = top_y - lerp(0.055, 0.095, t)
            c_rings.append([
                (inner_x, top_y, z),
                (outer_x, top_y, z),
                (outer_x + 0.03, bot_y, z),
                (inner_x, bot_y, z),
            ])
        body.add_mirrored(_loft_copy(c_rings, closed_loop=True, cap_start=True, cap_end=True, flip=False, smooth=True))

        # Thin carbon B-pillar window divider strip
        b_mesh = MeshBuilder()
        b_mesh.add_tube([(0.695, 0.79, -0.25), (0.575, 1.07, -0.32)], radius=0.018, segments=6, cap=True)
        carbon.add_mirrored(b_mesh)

    def build_front_fascia() -> None:
        """Aggressive sculpted front bumper, twin intakes, low splitter, and dive planes."""
        # Upper nose cap between hood tip (z=2.25) and bumper center
        nose_xs = [lerp(0.0, 0.70, i / 9.0) for i in range(10)]
        top_row = []
        mid_row = []
        bot_row = []
        for x in nose_xs:
            t = x / 0.70
            z_curve = lerp(2.265, 2.09, t * t)
            top_row.append((x, lerp(0.355, 0.425, t), z_curve))
            mid_row.append((x, lerp(0.245, 0.275, t), z_curve + 0.015))
            bot_row.append((x, 0.140, z_curve - 0.04))
        body.add_mirrored(_loft_copy([top_row, mid_row], flip=False, smooth=True))
        # Dark recessed intake backing across lower fascia
        carbon.add_mirrored(_loft_copy([mid_row, bot_row], flip=False, smooth=True))

        # Sculpted bumper outer cheek bridging side flank to nose edge
        cheek_r0 = [(0.62, 0.140, 2.13), (0.68, 0.26, 2.10), (0.69, 0.41, 2.08)]
        cheek_r1 = [(0.82, 0.145, 2.07), (0.87, 0.29, 2.04), (0.83, 0.51, 2.02)]
        cheek_r2 = [(0.92, 0.155, 1.85), (0.98, 0.34, 1.84), (0.88, 0.62, 1.82)]
        body.add_mirrored(_loft_copy([cheek_r0, cheek_r1, cheek_r2], flip=True, smooth=True))

        # Wide carbon front splitter blade jutting slightly forward
        sp_r0 = [(0.0, 0.105, 2.30), (0.48, 0.105, 2.24), (0.86, 0.112, 2.11), (0.94, 0.125, 1.84)]
        sp_r1 = [(0.0, 0.138, 2.24), (0.48, 0.138, 2.18), (0.84, 0.142, 2.05), (0.92, 0.152, 1.83)]
        carbon.add_mirrored(_loft_copy([sp_r0, sp_r1], flip=False, smooth=False))
        # Cyan electric lip pinstripe along splitter leading edge
        lip_r0 = [(0.0, 0.108, 2.305), (0.48, 0.108, 2.246), (0.865, 0.115, 2.116)]
        lip_r1 = [(0.0, 0.122, 2.304), (0.48, 0.122, 2.245), (0.865, 0.129, 2.115)]
        accent.add_mirrored(_loft_copy([lip_r0, lip_r1], flip=False, smooth=False))

        # Side splitter vertical canard / dive plane
        canard = MeshBuilder()
        canard.add_quad_flat(
            (0.865, 0.12, 2.11),
            (0.94, 0.125, 1.85),
            (0.955, 0.25, 1.89),
            (0.885, 0.21, 2.08),
        )
        carbon.add_mirrored(canard)

        # Horizontal carbon intake slats
        slats = MeshBuilder()
        for y in (0.18, 0.22):
            slats.add_box((0.40, y, 2.17), (0.50, 0.012, 0.05), ry=-0.22)
        carbon.add_mirrored(slats)

        # Center hood aero vent cutout
        vent = MeshBuilder()
        vent.add_box((0.0, 0.618, 1.62), (0.46, 0.020, 0.34), rx=0.26)
        carbon.add_mesh(vent)

    def build_rear_fascia_and_wing() -> None:
        """Aggressive rear transom, 6-fin diffuser, dual titanium exhausts, twin-strut GT wing."""
        # Upper rear panel
        rx = [lerp(0.0, 0.87, i / 10.0) for i in range(11)]
        top_row = [(x, lerp(0.72, 0.70, x / 0.87), lerp(-2.275, -2.14, (x / 0.87) ** 2)) for x in rx]
        mid_row = [(x, lerp(0.49, 0.47, x / 0.87), lerp(-2.255, -2.13, (x / 0.87) ** 2)) for x in rx]
        low_row = [(x, lerp(0.28, 0.25, x / 0.87), lerp(-2.20, -2.07, (x / 0.87) ** 2)) for x in rx]
        body.add_mirrored(_loft_copy([top_row, mid_row], flip=True, smooth=True))
        carbon.add_mirrored(_loft_copy([mid_row, low_row], flip=True, smooth=True))

        # Rear diffuser floor plate & solid rectangular aero strake fins
        diff_top = [(0.0, 0.27, -2.21), (0.62, 0.27, -2.15), (0.82, 0.25, -2.04)]
        diff_bot = [(0.0, 0.145, -1.96), (0.62, 0.145, -1.94), (0.80, 0.155, -1.89)]
        carbon.add_mirrored(_loft_copy([diff_top, diff_bot], flip=False, smooth=False))
        fins = MeshBuilder()
        for fx in (0.16, 0.34, 0.56):
            fins.add_box((fx, 0.205, -2.11), (0.022, 0.135, 0.25), rx=-0.06)
        carbon.add_mirrored(fins)

        # Dual quad-style sculpted exhaust tips (left & right mirrored)
        for ex in (0.40, 0.52):
            tip = MeshBuilder()
            segs = 14
            r0 = []
            r1 = []
            for i in range(segs):
                a = 2.0 * math.pi * i / segs
                r0.append((ex + math.cos(a) * 0.044, 0.315 + math.sin(a) * 0.032, -2.06))
                r1.append((ex + math.cos(a) * 0.046, 0.315 + math.sin(a) * 0.034, -2.25))
            tip.add_loft([r0, r1], closed_loop=True, smooth=True)
            carbon.add_mirrored(tip)

        # Sculpted dark side air-intake blade vent ahead of rear haunches
        intake_blade = MeshBuilder()
        intake_blade.add_quad_flat(
            (0.950, 0.23, -0.45),
            (0.962, 0.25, -0.82),
            (0.975, 0.72, -0.86),
            (0.952, 0.67, -0.52),
        )
        intake_blade.add_quad_flat(
            (0.970, 0.23, -0.45),
            (0.972, 0.67, -0.52),
            (0.992, 0.72, -0.86),
            (0.980, 0.25, -0.82),
        )
        carbon.add_mirrored(intake_blade)
        # Diagonal cyan slash lining the leading edge of the side intake
        intake_glow = MeshBuilder()
        intake_glow.add_quad_flat(
            (0.974, 0.31, -0.50),
            (0.977, 0.31, -0.535),
            (0.980, 0.64, -0.59),
            (0.976, 0.64, -0.555),
        )
        accent.add_mirrored(intake_glow)
        # Recessed horizontal aero strakes inside side intake
        strakes = MeshBuilder()
        for sy in (0.36, 0.48, 0.60):
            strakes.add_box((0.975, sy, -0.68), (0.04, 0.016, 0.26), ry=0.06)
        carbon.add_mirrored(strakes)

        # Side skirts running cleanly between front and rear wheel arches
        skirt = MeshBuilder()
        skirt.add_quad_flat((0.955, 0.125, -0.92), (0.955, 0.125, 0.92), (0.985, 0.150, 0.92), (0.985, 0.150, -0.92))
        skirt.add_quad_flat((0.955, 0.125, -0.92), (0.86, 0.125, -0.92), (0.86, 0.125, 0.92), (0.955, 0.125, 0.92))
        carbon.add_mirrored(skirt)
        # Cyan electric rocker accent strip
        s_acc = MeshBuilder()
        s_acc.add_quad_flat((0.988, 0.148, -0.82), (0.988, 0.148, 0.80), (0.990, 0.168, 0.80), (0.990, 0.168, -0.82))
        accent.add_mirrored(s_acc)

        # Rear deck louvers (above engine bay)
        louvers = MeshBuilder()
        for i in range(5):
            z = -1.78 + i * 0.155
            y = sample_curve(_CENTER_TOP, z) + 0.008
            louvers.add_box((0.0, y, z), (0.72, 0.014, 0.068), rx=-0.19)
        carbon.add_mesh(louvers)

        # Swan-neck twin-strut floating GT rear wing (flush endplates!)
        wing_xs = [lerp(0.0, 0.94, i / 12.0) for i in range(13)]
        wing_rings: List[List[Vec3]] = []
        foil = [
            (0.0, 0.022),
            (0.08, 0.042),
            (0.18, 0.028),
            (0.28, 0.006),
            (0.18, -0.008),
            (0.05, 0.000),
        ]
        for x in wing_xs:
            t = x / 0.94
            sweep_z = -1.96 - t * 0.10
            dihedral_y = 0.995 + t * 0.032
            row: List[Vec3] = []
            for fz, fy in foil:
                row.append((x, dihedral_y + fy, sweep_z - fz))
            wing_rings.append(row)
        carbon.add_mirrored(_loft_copy(wing_rings, closed_loop=True, cap_start=False, cap_end=True, flip=False, smooth=True))

        # Sculpted wing endplates seated directly flush on airfoil tips (x = ±0.94)
        ep_z_lead = -1.96 - 0.10 + 0.04
        ep_z_trail = -1.96 - 0.10 - 0.30
        ep_y_mid = 0.995 + 0.032
        ep = MeshBuilder()
        ep.add_box((0.946, ep_y_mid + 0.018, (ep_z_lead + ep_z_trail) * 0.5), (0.018, 0.165, ep_z_lead - ep_z_trail + 0.04), rx=0.06)
        body.add_mirrored(ep)
        ep_acc = MeshBuilder()
        ep_acc.add_box((0.958, ep_y_mid + 0.018, ep_z_trail - 0.006), (0.010, 0.145, 0.022), rx=0.06)
        accent.add_mirrored(ep_acc)

        # Twin swan-neck wing struts anchored cleanly to rear deck and airfoil underside
        strut = MeshBuilder()
        strut.add_box((0.315, 0.915, -2.06), (0.028, 0.255, 0.145), rx=0.22)
        carbon.add_mirrored(strut)

    def build_underbody_and_wheel_wells() -> None:
        """Solid dark floorpan and recessed inner wheel-arch tubs (no fender poke-through)."""
        well.add_box((0.0, 0.145, 0.0), (1.72, 0.03, 4.10))
        for ax_z, rad in ((FRONT_AXLE_Z, FRONT_WHEEL_R + 0.032), (REAR_AXLE_Z, REAR_WHEEL_R + 0.032)):
            tub = MeshBuilder()
            segs = 18
            inner_x = 0.66
            outer_x = 0.90
            r_in: List[Vec3] = []
            r_out: List[Vec3] = []
            for i in range(segs + 1):
                ang = lerp(0.05, math.pi - 0.05, i / segs)
                y = rad * 0.88 + math.sin(ang) * (rad * 0.90)
                z = ax_z + math.cos(ang) * (rad * 0.98)
                r_in.append((inner_x, y, z))
                r_out.append((outer_x, y, z))
            tub.add_loft([r_in, r_out], flip=True, smooth=True)
            tub.add_quad_flat(
                (inner_x, 0.15, ax_z - rad * 0.96),
                (inner_x, 0.15, ax_z + rad * 0.96),
                (inner_x, rad * 1.72, ax_z + rad * 0.96),
                (inner_x, rad * 1.72, ax_z - rad * 0.96),
            )
            well.add_mirrored(tub)

    build_lower_flank()
    build_front_hood()
    build_rear_deck_and_haunches()
    build_door_belt_shelves()
    build_roof_and_pillars()
    build_front_fascia()
    build_rear_fascia_and_wing()
    build_underbody_and_wheel_wells()


def _loft_copy(
    rings: List[List[Vec3]],
    closed_loop: bool = False,
    cap_start: bool = False,
    cap_end: bool = False,
    flip: bool = False,
    smooth: bool = True,
) -> MeshBuilder:
    m = MeshBuilder()
    m.add_loft(rings, closed_loop=closed_loop, cap_start=cap_start, cap_end=cap_end, flip=flip, smooth=smooth)
    return m


# ---------------------------------------------------------------------------
# Glass (Wraparound Windshield, Side Windows, Rear Hatch)
# ---------------------------------------------------------------------------

def _build_glass(glass: MeshBuilder) -> None:
    # Front wraparound windshield
    ws_rings: List[List[Vec3]] = []
    for i in range(10):
        t = i / 9.0
        z_base = lerp(0.96, 0.31, t)
        y_base = lerp(0.752, 1.112, math.pow(t, 0.88))
        hw = lerp(0.74, 0.56, t)
        row: List[Vec3] = []
        for j in range(9):
            s = lerp(-1.0, 1.0, j / 8.0)
            x = s * hw
            curve_z = -0.105 * (s * s) * lerp(1.0, 0.55, t)
            curve_y = -0.024 * (s * s)
            row.append((x, y_base + curve_y, z_base + curve_z))
        ws_rings.append(row)
    glass.add_loft(ws_rings, flip=True, smooth=True)

    # Side frameless coupe glass (left & right mirrored)
    sw_rings: List[List[Vec3]] = []
    sw_zs = [lerp(-0.82, 0.88, i / 12.0) for i in range(13)]
    for z in sw_zs:
        sy = sample_curve(_SHOULDER_Y, z) + 0.015
        ry = sample_curve(_ROOF_EDGE_Y, z)
        # Keep top edge tucked inside pillar arch
        if z > 0.30:
            t = (z - 0.30) / (0.88 - 0.30)
            ry = lerp(1.095, sy + 0.03, t * t)
        elif z < -0.50:
            t = (-0.50 - z) / (-0.50 - (-0.82))
            ry = lerp(1.075, sy + 0.08, t)
        bot_x = sample_curve(_GREENHOUSE_W, z) + 0.068
        top_x = sample_curve(_GREENHOUSE_W, z) - 0.012
        sw_rings.append([
            (bot_x, sy, z),
            (lerp(bot_x, top_x, 0.52), lerp(sy, ry, 0.52), z),
            (top_x, ry, z),
        ])
    glass.add_mirrored(_loft_copy(sw_rings, flip=True, smooth=True))

    # Sloped rear fastback glass
    rw_rings: List[List[Vec3]] = []
    for i in range(8):
        t = i / 7.0
        z_base = lerp(-0.63, -1.48, t)
        y_base = lerp(1.102, 0.878, t)
        hw = lerp(0.51, 0.62, t)
        row = []
        for j in range(7):
            s = lerp(-1.0, 1.0, j / 6.0)
            row.append((s * hw, y_base - 0.018 * (s * s), z_base + 0.04 * (s * s)))
        rw_rings.append(row)
    glass.add_loft(rw_rings, flip=False, smooth=True)


# ---------------------------------------------------------------------------
# Glowing Lights (Dual-blade Headlights, DRLs, Full-width Taillight Bar, Exhaust glow)
# ---------------------------------------------------------------------------

def _build_lights(
    head: MeshBuilder,
    drl: MeshBuilder,
    tail: MeshBuilder,
    exhaust_glow: MeshBuilder,
    carbon: MeshBuilder,
) -> None:
    # Dark recessed headlight housing pocket seated cleanly along curved nose
    pocket = MeshBuilder()
    pocket.add_quad_flat((0.39, 0.40, 2.182), (0.87, 0.488, 2.005), (0.85, 0.578, 1.985), (0.42, 0.482, 2.168))
    carbon.add_mirrored(pocket)

    # Sharp cyan DRL eyebrow blade wrapping into fender
    drl_blade = MeshBuilder()
    drl_blade.add_quad_flat((0.40, 0.464, 2.192), (0.878, 0.556, 2.000), (0.872, 0.578, 1.994), (0.41, 0.486, 2.188))
    # Inner vertical fang slash
    drl_blade.add_quad_flat((0.395, 0.415, 2.202), (0.424, 0.415, 2.194), (0.424, 0.482, 2.190), (0.395, 0.480, 2.198))
    drl.add_mirrored(drl_blade)

    # Twin crisp ice-white LED projector bars clearly visible below the DRL blade
    proj = MeshBuilder()
    for (x0, x1, y0, y1, z0, z1) in [
        (0.45, 0.61, 0.422, 0.448, 2.188, 2.132),
        (0.64, 0.80, 0.456, 0.485, 2.120, 2.046),
    ]:
        proj.add_quad_flat((x0, y0, z0), (x1, y1, z1), (x1, y1 + 0.030, z1 - 0.008), (x0, y0 + 0.030, z0 - 0.008))
    head.add_mirrored(proj)

    # Rear full-width stepped glowing crimson-magenta taillight bar
    tail_xs = [lerp(0.0, 0.885, i / 12.0) for i in range(13)]
    t_bot = []
    t_top = []
    for x in tail_xs:
        t = x / 0.885
        z = lerp(-2.282, -2.148, t * t) - 0.006
        y_center = lerp(0.625, 0.615, t)
        # Blade flares sharply taller at outer haunches
        half_h = lerp(0.020, 0.044, smoothstep(0.55, 1.0, t))
        t_bot.append((x, y_center - half_h, z))
        t_top.append((x, y_center + half_h, z))
    tail.add_mirrored(_loft_copy([t_bot, t_top], flip=True, smooth=True))

    # Lower secondary glowing arrow corner accent
    t_wing = MeshBuilder()
    t_wing.add_quad_flat((0.64, 0.505, -2.215), (0.86, 0.535, -2.148), (0.86, 0.562, -2.148), (0.66, 0.525, -2.210))
    tail.add_mirrored(t_wing)

    # Center F1-style vertical rear diffuser rain/brake light blade
    tail.add_box((0.0, 0.225, -2.225), (0.042, 0.125, 0.020))

    # Titanium-blue inner glow inside exhaust tips
    for ex in (0.40, 0.52):
        eg = MeshBuilder()
        eg.add_cylinder_x((ex, 0.315, -2.205), 0.030, 0.02, segments=10, cap=True)
        # rotate cylinder axis from X to Z
        for idx, p in enumerate(eg.positions):
            eg.positions[idx] = (ex + (p[2] + 2.205), p[1], -2.205 + (p[0] - ex))
        for idx, n in enumerate(eg.normals):
            eg.normals[idx] = (n[2], n[1], n[0])
        exhaust_glow.add_mirrored(eg)


# ---------------------------------------------------------------------------
# Aerodynamic Wing Mirrors & Interior Rearview Mirror
# ---------------------------------------------------------------------------

def _build_mirrors(body: MeshBuilder, carbon: MeshBuilder, mirror_glass: MeshBuilder, drl: MeshBuilder) -> None:
    # Stalk from front door shoulder
    stalk = MeshBuilder()
    stalk.add_quad_flat((0.83, 0.72, 0.68), (0.83, 0.72, 0.58), (1.03, 0.805, 0.54), (1.03, 0.805, 0.61))
    stalk.add_quad_flat((0.83, 0.745, 0.68), (1.03, 0.822, 0.61), (1.03, 0.822, 0.54), (0.83, 0.745, 0.58))
    stalk.add_quad_flat((0.83, 0.72, 0.68), (1.03, 0.805, 0.61), (1.03, 0.822, 0.61), (0.83, 0.745, 0.68))
    carbon.add_mirrored(stalk)

    # Sculpted aerodynamic wing mirror cap (forward face painted, rear face glass)
    cap = MeshBuilder()
    cap.add_box((1.055, 0.828, 0.565), (0.165, 0.088, 0.115), ry=-0.18, rz=0.06)
    body.add_mirrored(cap)

    # Reflective silver mirror pane facing driver (-Z)
    pane = MeshBuilder()
    pane.add_quad_flat(
        (0.985, 0.794, 0.506),
        (1.125, 0.802, 0.482),
        (1.120, 0.864, 0.484),
        (0.982, 0.858, 0.508),
    )
    mirror_glass.add_mirrored(pane)

    # Thin glowing cyan turn-signal slit on forward cap edge
    sig = MeshBuilder()
    sig.add_quad_flat(
        (0.995, 0.820, 0.625),
        (1.132, 0.826, 0.598),
        (1.130, 0.839, 0.598),
        (0.994, 0.833, 0.625),
    )
    drl.add_mirrored(sig)

    # Interior center rear-view mirror mounted from windshield top header
    carbon.add_box((0.0, 1.045, 0.34), (0.025, 0.075, 0.025), rx=0.25)
    carbon.add_box((0.0, 1.005, 0.31), (0.205, 0.056, 0.026))
    mirror_glass.add_quad_flat(
        (-0.095, 0.982, 0.295),
        (0.095, 0.982, 0.295),
        (0.095, 1.028, 0.295),
        (-0.095, 1.028, 0.295),
        flip=True,
    )


# ---------------------------------------------------------------------------
# Full Detailed Interior (Seats, Dashboard, Screens, Console, Pedals, Door Cards)
# ---------------------------------------------------------------------------

def _build_interior(
    alcantara: MeshBuilder,
    leather: MeshBuilder,
    metal: MeshBuilder,
    dash_cyan: MeshBuilder,
    dash_amber: MeshBuilder,
    accent: MeshBuilder,
) -> None:
    # Cabin floor tub & rear firewall behind seats
    alcantara.add_box((0.0, 0.20, -0.02), (1.38, 0.06, 1.62))
    alcantara.add_box((0.0, 0.56, -0.78), (1.42, 0.72, 0.08))
    # Front footwell bulkhead
    alcantara.add_box((0.0, 0.50, 0.90), (1.42, 0.60, 0.10))
    # Headliner dark roof interior pad
    alcantara.add_box((0.0, 1.112, -0.14), (1.12, 0.025, 0.92))

    # Central raised transmission tunnel & sculpted center console
    alcantara.add_box((0.0, 0.35, 0.08), (0.26, 0.28, 1.48))
    # Sloped upper console bridge meeting bottom edge of center touchscreen cleanly
    bridge = MeshBuilder()
    bridge.add_quad_flat((-0.13, 0.49, -0.08), (0.13, 0.49, -0.08), (0.135, 0.635, 0.405), (-0.135, 0.635, 0.405))
    alcantara.add_mesh(bridge)
    # Brushed aluminum console trim strips + rotary dial + short drive selector
    trim = MeshBuilder()
    trim.add_box((0.125, 0.515, 0.16), (0.016, 0.022, 0.46), rx=-0.28)
    metal.add_mirrored(trim)
    metal.add_box((0.0, 0.525, 0.10), (0.055, 0.068, 0.036), rx=-0.18)
    # Angled center infotainment touchscreen (100% unobstructed above console bridge!)
    alcantara.add_box((0.0, 0.715, 0.432), (0.278, 0.166, 0.022), rx=0.22)
    dash_cyan.add_quad_flat(
        (-0.124, 0.646, 0.402),
        (0.124, 0.646, 0.402),
        (0.124, 0.782, 0.433),
        (-0.124, 0.782, 0.433),
        flip=True,
    )
    # Clean telemetry bar lines flush on center screen (zero text/logo)
    dash_amber.add_quad_flat(
        (-0.100, 0.738, 0.418),
        (-0.008, 0.738, 0.418),
        (-0.008, 0.752, 0.421),
        (-0.100, 0.752, 0.421),
        flip=True,
    )
    accent.add_quad_flat(
        (0.012, 0.698, 0.409),
        (0.100, 0.698, 0.409),
        (0.100, 0.714, 0.413),
        (0.012, 0.714, 0.413),
        flip=True,
    )
    accent.add_quad_flat(
        (-0.100, 0.668, 0.402),
        (0.065, 0.668, 0.402),
        (0.065, 0.680, 0.405),
        (-0.100, 0.680, 0.405),
        flip=True,
    )

    # Wraparound layered dashboard cowl
    dash_xs = [lerp(0.0, 0.72, i / 8.0) for i in range(9)]
    r_front = []
    r_mid = []
    r_rear = []
    r_bot = []
    for x in dash_xs:
        t = x / 0.72
        z_curve = lerp(0.86, 0.72, t * t)
        r_front.append((x, lerp(0.79, 0.76, t), z_curve))
        r_mid.append((x, lerp(0.77, 0.745, t), z_curve - 0.24))
        r_rear.append((x, lerp(0.68, 0.66, t), z_curve - 0.34))
        r_bot.append((x, 0.49, z_curve - 0.28))
    alcantara.add_mirrored(_loft_copy([r_front, r_mid, r_rear, r_bot], flip=False, smooth=True))

    # Driver instrument binnacle hood & floating curved digital cluster (fully unobstructed!)
    alcantara.add_box((DRIVER_X, 0.838, 0.51), (0.37, 0.052, 0.20), rx=0.12)
    alcantara.add_box((DRIVER_X, 0.752, 0.478), (0.335, 0.124, 0.022), rx=0.10)
    dash_cyan.add_quad_flat(
        (DRIVER_X - 0.152, 0.700, 0.456),
        (DRIVER_X + 0.152, 0.700, 0.456),
        (DRIVER_X + 0.152, 0.802, 0.467),
        (DRIVER_X - 0.152, 0.802, 0.467),
        flip=True,
    )
    # Glowing tachometer bar arc segments cleanly in front of digital cluster
    for k in range(9):
        gx = DRIVER_X - 0.116 + k * 0.029
        gy = 0.766 + math.sin(k / 8.0 * math.pi) * 0.018
        if k >= 7:
            dash_amber.add_box((gx, gy, 0.452), (0.020, 0.014, 0.008))
        else:
            accent.add_box((gx, gy, 0.452), (0.020, 0.012, 0.008))
    # Subtle lower speed bar indicator line inside gauge cluster
    accent.add_box((DRIVER_X, 0.726, 0.450), (0.145, 0.010, 0.008))

    # Ambient glowing cyan dash strip spanning passenger and driver wings
    amb = MeshBuilder()
    amb.add_box((0.36, 0.675, 0.495), (0.58, 0.010, 0.014), ry=-0.18)
    accent.add_mesh(amb)
    accent.add_box((-0.61, 0.675, 0.48), (0.14, 0.010, 0.014), ry=0.18)

    # Turbine air vents with metallic ring & subtle glow core
    for vx in (-0.61, -0.17, 0.17, 0.61):
        vz = 0.475 if abs(vx) > 0.4 else 0.505
        ring = MeshBuilder()
        ring.add_box((vx, 0.642, vz), (0.072, 0.044, 0.024))
        metal.add_mesh(ring)

    # Interior door cards with armrests and ambient cyan door strips
    door_in = MeshBuilder()
    door_in.add_box((0.72, 0.56, 0.05), (0.06, 0.48, 1.38))
    door_in.add_box((0.67, 0.53, 0.02), (0.08, 0.06, 0.85))  # Armrest
    alcantara.add_mirrored(door_in)
    d_glow = MeshBuilder()
    d_glow.add_box((0.686, 0.62, 0.08), (0.010, 0.010, 0.92))
    accent.add_mirrored(d_glow)

    # Aluminum sport footwell pedals (gas, wide brake, dead pedal)
    metal.add_box((DRIVER_X - 0.16, 0.34, 0.82), (0.06, 0.14, 0.02), rx=0.45)  # dead pedal
    metal.add_box((DRIVER_X - 0.03, 0.35, 0.80), (0.085, 0.095, 0.02), rx=0.45)  # brake
    metal.add_box((DRIVER_X + 0.09, 0.33, 0.81), (0.045, 0.145, 0.02), rx=0.45)  # gas

    # Twin sculpted bucket sport seats (LHD driver + passenger)
    for sx in (DRIVER_X, -DRIVER_X):
        _build_bucket_seat(sx, leather, alcantara, accent)


def _build_bucket_seat(sx: float, leather: MeshBuilder, alcantara: MeshBuilder, accent: MeshBuilder) -> None:
    """Sculpted racing bucket seat with side bolsters, shoulder wings, and cyan piping."""
    # Base rail frame
    alcantara.add_box((sx, 0.255, -0.18), (0.38, 0.065, 0.44))
    # Contoured seat cushion pan
    leather.add_box((sx, 0.315, -0.16), (0.38, 0.095, 0.50), rx=-0.10)
    # Thigh side bolsters (left & right)
    for side in (-1.0, 1.0):
        leather.add_box((sx + side * 0.205, 0.365, -0.15), (0.088, 0.135, 0.49), rx=-0.10, rz=side * -0.22)
    # Reclined sculpted backrest core
    leather.add_box((sx, 0.59, -0.455), (0.36, 0.52, 0.105), rx=-0.27)
    # Pronounced lateral rib bolsters & shoulder wings
    for side in (-1.0, 1.0):
        leather.add_box(
            (sx + side * 0.20, 0.57, -0.415),
            (0.092, 0.46, 0.14),
            rx=-0.27,
            ry=side * 0.32,
        )
        # Cyan contrast piping strip along inner bolster seam
        accent.add_box(
            (sx + side * 0.168, 0.585, -0.375),
            (0.012, 0.44, 0.016),
            rx=-0.27,
        )
    # Integrated racing headrest with slight forward rake
    alcantara.add_box((sx, 0.90, -0.515), (0.25, 0.175, 0.105), rx=-0.14)
    # Twin metallic harness pass-through bezel frames below headrest
    for hx in (-0.065, 0.065):
        accent.add_box((sx + hx, 0.79, -0.468), (0.056, 0.032, 0.018), rx=-0.24)


# ---------------------------------------------------------------------------
# Steering Wheel Node (Separate Pivot for Rotating With Steer Input!)
# ---------------------------------------------------------------------------

def _build_steering_wheel(node: SceneNode) -> None:
    """Flat-bottom motorsport steering wheel built centered at local origin (0,0,0).

    World position of SteeringWheel node is (DRIVER_X, 0.672, 0.305), angled toward driver.
    """
    alcantara = node.get_mesh("Alcantara")
    leather = node.get_mesh("SeatLeather")
    metal = node.get_mesh("InteriorMetal")
    accent = node.get_mesh("AccentCyan")

    # Sculpted steering rim path (flat bottom + subtle flat top, sports coupe grip)
    path: List[Vec3] = []
    segs = 36
    rx = 0.168
    ry = 0.160
    for i in range(segs):
        ang = 2.0 * math.pi * i / segs
        x = math.cos(ang) * rx
        y = math.sin(ang) * ry
        # Flat-bottom motorsport cut
        if y < -0.118:
            y = -0.118
        # Slight top flatten for cluster visibility
        if y > 0.142:
            y = 0.142
        # Slightly thicker grip zone at 9 and 3 o'clock
        path.append((x, y, 0.0))
    alcantara.add_tube(path, radius=0.0205, segments=10, closed_path=True)

    # Top-center cyan alignment marker band (12 o'clock)
    top_marker = [(math.cos(a) * rx, 0.142, 0.0) for a in (1.46, 1.57, 1.68)]
    accent.add_tube(top_marker, radius=0.022, segments=10, closed_path=False, cap=True)

    # Three brushed aluminum spokes (left, right, bottom split)
    metal.add_box((-0.088, -0.014, 0.004), (0.115, 0.028, 0.016), rz=0.09)
    metal.add_box((0.088, -0.014, 0.004), (0.115, 0.028, 0.016), rz=-0.09)
    metal.add_box((0.0, -0.068, 0.004), (0.038, 0.102, 0.016))

    # Sculpted chamfered hexagonal center airbag hub pad (ZERO logo!)
    leather.add_box((0.0, -0.008, -0.004), (0.096, 0.082, 0.042))
    alcantara.add_box((0.0, -0.008, -0.026), (0.078, 0.062, 0.010))
    accent.add_box((0.0, -0.008, -0.033), (0.048, 0.007, 0.005))

    # Dual brushed metallic paddle shifters tucked behind the spokes
    metal.add_box((-0.108, 0.026, 0.042), (0.026, 0.088, 0.009), rx=0.12, rz=-0.10)
    metal.add_box((0.108, 0.026, 0.042), (0.026, 0.088, 0.009), rx=0.12, rz=0.10)

    # Tilt entire wheel ergonomically back toward driver
    tilt = -0.34
    for mesh in node.primitives.values():
        mesh.positions = [rot_x(p, tilt) for p in mesh.positions]
        mesh.normals = [rot_x(n, tilt) for n in mesh.normals]


# ---------------------------------------------------------------------------
# Wheels, Tires, Twin-Spoke Alloy Rims, Brake Rotors & Calipers
# ---------------------------------------------------------------------------

def _build_wheel(node: SceneNode, radius: float, width: float, is_right: bool) -> None:
    """Build detailed multi-part wheel centered at local (0,0,0), axis along X."""
    tire = node.get_mesh("TireRubber")
    rim = node.get_mesh("AlloyRim")
    rotor = node.get_mesh("BrakeRotor")
    accent = node.get_mesh("AccentCyan")

    rim_r = radius * 0.68
    hw = width * 0.5
    sign = 1.0 if is_right else -1.0

    # Profiled tire cross-section revolving around X axis
    segs = 32
    profile = [
        (-hw * 0.90, rim_r),
        (-hw * 0.98, lerp(rim_r, radius, 0.52)),
        (-hw * 0.90, radius * 0.97),
        (-hw * 0.45, radius),
        (hw * 0.45, radius),
        (hw * 0.90, radius * 0.97),
        (hw * 0.98, lerp(rim_r, radius, 0.52)),
        (hw * 0.90, rim_r),
        (hw * 0.80, rim_r * 0.93),
        (-hw * 0.80, rim_r * 0.93),
    ]
    rings: List[List[Vec3]] = []
    for i in range(segs):
        ang = 2.0 * math.pi * i / segs
        cy, cz = math.sin(ang), math.cos(ang)
        rings.append([(px, cy * pr, cz * pr) for (px, pr) in profile])
    rings.append(rings[0])
    tire.add_loft(rings, closed_loop=True, flip=False, smooth=True)

    # Outer concave alloy rim barrel lip
    lip_prof = [
        (sign * hw * 0.78, rim_r * 0.99),
        (sign * hw * 0.88, rim_r * 0.99),
        (sign * hw * 0.88, rim_r * 0.90),
        (sign * hw * 0.45, rim_r * 0.84),
        (-sign * hw * 0.65, rim_r * 0.84),
    ]
    lip_rings: List[List[Vec3]] = []
    for i in range(segs):
        ang = 2.0 * math.pi * i / segs
        cy, cz = math.sin(ang), math.cos(ang)
        lip_rings.append([(px, cy * pr, cz * pr) for (px, pr) in lip_prof])
    lip_rings.append(lip_rings[0])
    rim.add_loft(lip_rings, closed_loop=False, flip=is_right, smooth=True)

    # 5 sculpted twin-spoke Y-arms (10 spokes total) for iconic sports wheel read
    for i in range(5):
        base_ang = 2.0 * math.pi * i / 5.0
        for s_off in (-0.11, 0.11):
            ang = base_ang + s_off
            p_in = (sign * hw * 0.34, math.sin(base_ang) * rim_r * 0.24, math.cos(base_ang) * rim_r * 0.24)
            p_out = (sign * hw * 0.78, math.sin(ang) * rim_r * 0.92, math.cos(ang) * rim_r * 0.92)
            # Tangent offset for crisp spoke thickness
            ty = -math.cos(ang) * 0.015
            tz = math.sin(ang) * 0.015
            d_x = sign * 0.022
            rim.add_quad_flat(
                (p_in[0] + d_x, p_in[1] - ty, p_in[2] - tz),
                (p_out[0] + d_x, p_out[1] - ty, p_out[2] - tz),
                (p_out[0] + d_x, p_out[1] + ty, p_out[2] + tz),
                (p_in[0] + d_x, p_in[1] + ty, p_in[2] + tz),
                flip=not is_right,
            )
            rim.add_quad_flat(
                (p_in[0] - d_x, p_in[1] - ty, p_in[2] - tz),
                (p_in[0] - d_x, p_in[1] + ty, p_in[2] + tz),
                (p_out[0] - d_x, p_out[1] + ty, p_out[2] + tz),
                (p_out[0] - d_x, p_out[1] - ty, p_out[2] - tz),
                flip=not is_right,
            )
            rim.add_quad_flat(
                (p_in[0] - d_x, p_in[1] + ty, p_in[2] + tz),
                (p_in[0] + d_x, p_in[1] + ty, p_in[2] + tz),
                (p_out[0] + d_x, p_out[1] + ty, p_out[2] + tz),
                (p_out[0] - d_x, p_out[1] + ty, p_out[2] + tz),
                flip=not is_right,
            )
            rim.add_quad_flat(
                (p_in[0] + d_x, p_in[1] - ty, p_in[2] - tz),
                (p_in[0] - d_x, p_in[1] - ty, p_in[2] - tz),
                (p_out[0] - d_x, p_out[1] - ty, p_out[2] - tz),
                (p_out[0] + d_x, p_out[1] - ty, p_out[2] - tz),
                flip=not is_right,
            )

    # Center-lock alloy hub cap + subtle glowing cyan ring (no logo!)
    rim.add_cylinder_x((sign * hw * 0.42, 0.0, 0.0), rim_r * 0.25, width * 0.24, segments=16, cap=True)
    accent.add_cylinder_x((sign * hw * 0.56, 0.0, 0.0), rim_r * 0.145, 0.018, segments=16, cap=True)

    # Rotating drilled brake rotor disc tucked behind the spokes
    rotor.add_cylinder_x((sign * hw * 0.08, 0.0, 0.0), rim_r * 0.72, 0.032, segments=22, cap=True)


def _build_brake_caliper(node: SceneNode, radius: float, width: float, is_right: bool, is_front: bool) -> None:
    """Brake caliper attached to the non-spinning knuckle so it stays upright when wheels spin."""
    cal = node.get_mesh("BrakeCaliper")
    sign = 1.0 if is_right else -1.0
    cz = -radius * 0.42 if is_front else radius * 0.42
    cal.add_box((sign * width * 0.10, radius * 0.14, cz), (width * 0.24, radius * 0.34, radius * 0.22))


# ---------------------------------------------------------------------------
# Full Car Assembly
# ---------------------------------------------------------------------------

def build_kaze_gtx(steer_angle_rad: float = 0.0) -> CarModel:
    """Generate the complete Kaze GT-X procedural 3D model and node hierarchy."""
    materials = default_materials()
    nodes: Dict[str, SceneNode] = {}

    root = SceneNode(name="KazeGTX_Root")
    nodes[root.name] = root

    body_node = SceneNode(name="BodyShell", parent=root.name)
    _build_body_shell(
        body_node.get_mesh("BodyPaint"),
        body_node.get_mesh("CarbonAero"),
        body_node.get_mesh("AccentCyan"),
        body_node.get_mesh("WheelWell"),
    )
    nodes[body_node.name] = body_node

    glass_node = SceneNode(name="Glass", parent=root.name)
    _build_glass(glass_node.get_mesh("GlassTint"))
    nodes[glass_node.name] = glass_node

    lights_node = SceneNode(name="Lights", parent=root.name)
    _build_lights(
        lights_node.get_mesh("HeadlightGlow"),
        lights_node.get_mesh("DRLGlow"),
        lights_node.get_mesh("TaillightGlow"),
        lights_node.get_mesh("ExhaustInner"),
        lights_node.get_mesh("CarbonAero"),
    )
    nodes[lights_node.name] = lights_node

    mirrors_node = SceneNode(name="Mirrors", parent=root.name)
    _build_mirrors(
        mirrors_node.get_mesh("BodyPaint"),
        mirrors_node.get_mesh("CarbonAero"),
        mirrors_node.get_mesh("MirrorGlass"),
        mirrors_node.get_mesh("DRLGlow"),
    )
    nodes[mirrors_node.name] = mirrors_node

    interior_node = SceneNode(name="Interior", parent=root.name)
    _build_interior(
        interior_node.get_mesh("Alcantara"),
        interior_node.get_mesh("SeatLeather"),
        interior_node.get_mesh("InteriorMetal"),
        interior_node.get_mesh("DashScreenGlow"),
        interior_node.get_mesh("DashAmberGlow"),
        interior_node.get_mesh("AccentCyan"),
    )
    # Steering column shaft connecting cleanly below gauge cluster sightline
    interior_node.get_mesh("Alcantara").add_tube(
        [(DRIVER_X, 0.642, 0.315), (DRIVER_X, 0.655, 0.56)], radius=0.034, segments=10, cap=True
    )
    nodes[interior_node.name] = interior_node

    # Separate rotating steering wheel node pivoted right in front of driver
    sw_node = SceneNode(
        name="SteeringWheel",
        translation=(DRIVER_X, 0.642, 0.305),
        parent=interior_node.name,
    )
    _build_steering_wheel(sw_node)
    nodes[sw_node.name] = sw_node

    # Front left & right steering knuckles (turn left/right around Y axis)
    steer_fl = SceneNode(
        name="Steer_FL",
        translation=(-FRONT_TRACK_HALF, FRONT_WHEEL_R, FRONT_AXLE_Z),
        rotation_y=steer_angle_rad,
        parent=root.name,
    )
    _build_brake_caliper(steer_fl, FRONT_WHEEL_R, FRONT_WHEEL_W, is_right=False, is_front=True)
    nodes[steer_fl.name] = steer_fl

    wheel_fl = SceneNode(name="Wheel_FL", parent=steer_fl.name)
    _build_wheel(wheel_fl, FRONT_WHEEL_R, FRONT_WHEEL_W, is_right=False)
    nodes[wheel_fl.name] = wheel_fl

    steer_fr = SceneNode(
        name="Steer_FR",
        translation=(FRONT_TRACK_HALF, FRONT_WHEEL_R, FRONT_AXLE_Z),
        rotation_y=steer_angle_rad,
        parent=root.name,
    )
    _build_brake_caliper(steer_fr, FRONT_WHEEL_R, FRONT_WHEEL_W, is_right=True, is_front=True)
    nodes[steer_fr.name] = steer_fr

    wheel_fr = SceneNode(name="Wheel_FR", parent=steer_fr.name)
    _build_wheel(wheel_fr, FRONT_WHEEL_R, FRONT_WHEEL_W, is_right=True)
    nodes[wheel_fr.name] = wheel_fr

    # Rear left & right fixed hubs with spinning wheel children
    hub_rl = SceneNode(
        name="Hub_RL",
        translation=(-REAR_TRACK_HALF, REAR_WHEEL_R, REAR_AXLE_Z),
        parent=root.name,
    )
    _build_brake_caliper(hub_rl, REAR_WHEEL_R, REAR_WHEEL_W, is_right=False, is_front=False)
    nodes[hub_rl.name] = hub_rl

    wheel_rl = SceneNode(name="Wheel_RL", parent=hub_rl.name)
    _build_wheel(wheel_rl, REAR_WHEEL_R, REAR_WHEEL_W, is_right=False)
    nodes[wheel_rl.name] = wheel_rl

    hub_rr = SceneNode(
        name="Hub_RR",
        translation=(REAR_TRACK_HALF, REAR_WHEEL_R, REAR_AXLE_Z),
        parent=root.name,
    )
    _build_brake_caliper(hub_rr, REAR_WHEEL_R, REAR_WHEEL_W, is_right=True, is_front=False)
    nodes[hub_rr.name] = hub_rr

    wheel_rr = SceneNode(name="Wheel_RR", parent=hub_rr.name)
    _build_wheel(wheel_rr, REAR_WHEEL_R, REAR_WHEEL_W, is_right=True)
    nodes[wheel_rr.name] = wheel_rr

    return CarModel(name="KazeGTX", materials=materials, nodes=nodes)


if __name__ == "__main__":
    model = build_kaze_gtx()
    print(f"Kaze GT-X built: {model.total_triangles()} triangles")
    for k, v in model.breakdown_triangles().items():
        print(f"  {k:16s}: {v:5d} tris")

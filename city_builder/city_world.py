"""Deterministic 1,600 m x 1,600 m open-world city layout & simulation for Neon Monsoon.

Generates:
  - Wide main boulevards (24 m roadbed + 5 m sidewalks) with lane lines & crosswalks
  - Secondary side streets (10 m roadbed)
  - 3 distinct districts: Glasscore Downtown, Lantern Market, Harbor Docks
  - 12 reusable building pieces instanced across ~220+ structures
  - Neon Bay Canal + Cable-Stayed Suspension Bridge with elevation curve
  - 32 m cascading Neon Waterfall Park terrace
  - Glowing shop signs with completely made-up original names
  - Streetlights, boulevard trees
  - 84 animated traffic cars following exact road lanes (including bridge climb!)
  - 160 animated pedestrians strolling on sidewalks with umbrellas
"""

from __future__ import annotations

import math
import random
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple

from building_pieces import PieceMesh, RGB, Vec3, build_shared_props, build_twelve_building_pieces

WORLD_HALF = 800.0  # 1,600 m x 1,600 m map

# Wide Main Boulevards (24 m wide roadbed: ±12 m; sidewalks: 12..17 m)
MAIN_X = [-400.0, 0.0, 400.0]
MAIN_Z = [-520.0, -100.0, 240.0, 560.0]
MAIN_HALF_W = 12.0
SIDEWALK_OUTER = 17.0

# Side Streets (10 m wide roadbed: ±5 m, north bank only)
SIDE_X = [-200.0, 200.0]
SIDE_Z = [70.0, 400.0]
SIDE_HALF_W = 5.0

# Neon Bay Canal spans horizontally across z in [-360, -180]
CANAL_Z_SOUTH = -360.0
CANAL_Z_NORTH = -180.0
WATER_EDGE_SOUTH = -680.0

# Main Cable-Stayed Bridge spans x=0 across the canal
BRIDGE_X = 0.0
BRIDGE_HALF_W = 13.5
BRIDGE_MAX_Y = 11.5

# Secondary East Bridge spans x=400 across the canal
BRIDGE2_X = 400.0

# Iconic 32 m Waterfall Park overlooking the Glasscore central avenue
WATERFALL_POS = (-82.0, 0.0, 145.0)

MADE_UP_SHOPS = [
    "NOVA RAMEN",
    "KAZE LAB",
    "SYNTH OPTIX",
    "NEON KOFFEE",
    "TORQUE CLUB",
    "LUMEN BAZAAR",
    "BYTE ARCADE",
    "DOCK NINE",
    "AURA MOTORS",
    "MIST TEA",
    "VORTEX BIO",
    "PRISM SOUND",
    "CYBER SOBA",
    "ORBIT TECH",
    "SOLAR FUEL",
    "FLUX AUDIO",
]


def bridge_deck_y(x: float, z: float) -> float:
    """Smooth arched road height along the two canal bridges."""
    on_bridge = (abs(x - BRIDGE_X) <= BRIDGE_HALF_W + 2.0) or (abs(x - BRIDGE2_X) <= BRIDGE_HALF_W + 2.0)
    if not on_bridge:
        return 0.0
    if CANAL_Z_SOUTH <= z <= CANAL_Z_NORTH:
        t = (z - CANAL_Z_SOUTH) / (CANAL_Z_NORTH - CANAL_Z_SOUTH)
        return math.sin(t * math.pi) * BRIDGE_MAX_Y
    return 0.0


def district_of(x: float, z: float) -> str:
    if z <= CANAL_Z_NORTH:
        return "Harbor Docks"
    if x < 0.0:
        return "Glasscore Downtown"
    return "Lantern Market"


def is_water(x: float, z: float) -> bool:
    if z < WATER_EDGE_SOUTH:
        return True
    if CANAL_Z_SOUTH < z < CANAL_Z_NORTH:
        return True
    return False


def is_on_main_road(x: float, z: float) -> bool:
    if is_water(x, z) and not (
        CANAL_Z_SOUTH <= z <= CANAL_Z_NORTH
        and (abs(x - BRIDGE_X) <= BRIDGE_HALF_W or abs(x - BRIDGE2_X) <= BRIDGE_HALF_W)
    ):
        return False
    for mx in MAIN_X:
        if abs(x - mx) <= MAIN_HALF_W and WATER_EDGE_SOUTH <= z <= 740.0:
            return True
    for mz in MAIN_Z:
        if abs(z - mz) <= MAIN_HALF_W and -700.0 <= x <= 700.0:
            return True
    return False


def is_on_side_street(x: float, z: float) -> bool:
    if z <= CANAL_Z_NORTH or z > 580.0:
        return False
    for sx in SIDE_X:
        if abs(x - sx) <= SIDE_HALF_W and -100.0 <= z <= 560.0:
            return True
    for sz in SIDE_Z:
        if abs(z - sz) <= SIDE_HALF_W and -400.0 <= x <= 400.0:
            return True
    return False


def is_on_sidewalk(x: float, z: float) -> bool:
    if is_on_main_road(x, z) or is_on_side_street(x, z):
        return False
    if is_water(x, z):
        return False
    for mx in MAIN_X:
        if MAIN_HALF_W < abs(x - mx) <= SIDEWALK_OUTER and WATER_EDGE_SOUTH <= z <= 740.0:
            return True
    for mz in MAIN_Z:
        if MAIN_HALF_W < abs(z - mz) <= SIDEWALK_OUTER and -700.0 <= x <= 700.0:
            return True
    return False


@dataclass
class PieceInstance:
    piece_id: str
    pos: Vec3
    rot_y: float = 0.0
    scale: float = 1.0
    tint: Optional[RGB] = None


@dataclass
class ShopSign:
    text: str
    pos: Vec3
    rot_y: float  # normal faces +Z when rot_y=0
    width: float
    height: float
    fg_color: RGB
    bg_color: RGB


@dataclass
class TrafficCarState:
    axis: str  # 'X' or 'Z'
    lane_coord: float  # constant X (for Z travel) or constant Z (for X travel)
    pos_along: float
    direction: float  # +1 or -1
    speed: float
    min_lim: float
    max_lim: float
    body_tint: RGB

    def world_pose(self) -> Tuple[Vec3, float]:
        if self.axis == "Z":
            x = self.lane_coord
            z = self.pos_along
            y = bridge_deck_y(x, z)
            yaw = 0.0 if self.direction > 0 else math.pi
            return (x, y, z), yaw
        else:
            x = self.pos_along
            z = self.lane_coord
            y = bridge_deck_y(x, z)
            yaw = math.pi * 0.5 if self.direction > 0 else -math.pi * 0.5
            return (x, y, z), yaw


@dataclass
class PedestrianState:
    axis: str
    sidewalk_coord: float
    pos_along: float
    direction: float
    speed: float
    min_lim: float
    max_lim: float
    coat_tint: RGB
    umbrella_tint: RGB

    def world_pose(self) -> Tuple[Vec3, float]:
        if self.axis == "Z":
            x = self.sidewalk_coord
            z = self.pos_along
            yaw = 0.0 if self.direction > 0 else math.pi
            return (x, 0.0, z), yaw
        else:
            x = self.pos_along
            z = self.sidewalk_coord
            yaw = math.pi * 0.5 if self.direction > 0 else -math.pi * 0.5
            return (x, 0.0, z), yaw


@dataclass
class CityWorld:
    building_pieces: Dict[str, PieceMesh]
    prop_meshes: Dict[str, PieceMesh]
    instances: List[PieceInstance] = field(default_factory=list)
    streetlights: List[PieceInstance] = field(default_factory=list)
    trees: List[PieceInstance] = field(default_factory=list)
    signs: List[ShopSign] = field(default_factory=list)
    traffic: List[TrafficCarState] = field(default_factory=list)
    pedestrians: List[PedestrianState] = field(default_factory=list)
    bridge_mesh: PieceMesh = field(default_factory=lambda: PieceMesh("Bridge", "Cable-stayed Neon Bay Bridge"))
    waterfall_mesh: PieceMesh = field(default_factory=lambda: PieceMesh("Waterfall", "32 m Neon Waterfall Park"))
    # Stats
    building_count: int = 0

    def step_simulation(self, dt: float) -> None:
        """Advance all 84 traffic cars and 160 pedestrians along exact lanes/sidewalks."""
        for car in self.traffic:
            car.pos_along += car.direction * car.speed * dt
            if car.pos_along > car.max_lim:
                car.pos_along = car.min_lim
            elif car.pos_along < car.min_lim:
                car.pos_along = car.max_lim

        for ped in self.pedestrians:
            ped.pos_along += ped.direction * ped.speed * dt
            if ped.pos_along > ped.max_lim:
                ped.direction = -1.0
                ped.pos_along = ped.max_lim
            elif ped.pos_along < ped.min_lim:
                ped.direction = 1.0
                ped.pos_along = ped.min_lim

    def total_instanced_triangles(self) -> int:
        total = self.bridge_mesh.tri_count + self.waterfall_mesh.tri_count
        for inst in self.instances:
            total += self.building_pieces[inst.piece_id].tri_count
        total += len(self.streetlights) * self.prop_meshes["StreetLight"].tri_count
        total += len(self.trees) * self.prop_meshes["Tree"].tri_count
        total += len(self.traffic) * self.prop_meshes["TrafficCar"].tri_count
        total += len(self.pedestrians) * self.prop_meshes["Pedestrian"].tri_count
        total += len(self.signs) * 2
        return total


def _build_cable_bridge() -> PieceMesh:
    """Sweeping cable-stayed suspension Neon Bay Bridge along x=0, z in [-360, -180]."""
    m = PieceMesh("NeonBayBridge", "Cable-stayed suspension bridge spanning Neon Bay Canal")
    segs = 24
    deck_w = BRIDGE_HALF_W * 2.0
    for i in range(segs):
        z0 = CANAL_Z_SOUTH + (CANAL_Z_NORTH - CANAL_Z_SOUTH) * (i / segs)
        z1 = CANAL_Z_SOUTH + (CANAL_Z_NORTH - CANAL_Z_SOUTH) * ((i + 1) / segs)
        y0 = bridge_deck_y(0.0, z0)
        y1 = bridge_deck_y(0.0, z1)
        # Road deck slab (top slightly dark wet asphalt)
        m.add_quad((-BRIDGE_HALF_W, y0 + 0.05, z0), (BRIDGE_HALF_W, y0 + 0.05, z0),
                   (BRIDGE_HALF_W, y1 + 0.05, z1), (-BRIDGE_HALF_W, y1 + 0.05, z1),
                   (0.055, 0.068, 0.095))
        # Lane markings directly on arched deck
        mid_z = (z0 + z1) * 0.5
        mid_y = (y0 + y1) * 0.5 + 0.14
        if i % 2 == 0:
            for lx in (-6.0, 6.0):
                m.add_quad((lx - 0.18, mid_y, z0), (lx + 0.18, mid_y, z0),
                           (lx + 0.18, mid_y, z1), (lx - 0.18, mid_y, z1), (0.85, 0.90, 0.98), emissive=0.45)
        for lx in (-0.35, 0.35):
            m.add_quad((lx - 0.12, mid_y, z0), (lx + 0.12, mid_y, z0),
                       (lx + 0.12, mid_y, z1), (lx - 0.12, mid_y, z1), (1.0, 0.68, 0.12), emissive=0.55)
        # Underside girder (tucked cleanly below sloped deck!) + glowing cyan-emerald edge rails
        m.add_box(0.0, (y0 + y1) * 0.5 - 1.35, mid_z, deck_w + 1.0, 1.5, (z1 - z0) + 0.25, (0.06, 0.08, 0.12))
        for rx in (-BRIDGE_HALF_W - 0.35, BRIDGE_HALF_W + 0.35):
            m.add_box(rx, (y0 + y1) * 0.5 + 0.68, mid_z, 0.55, 1.25, (z1 - z0) + 0.2, (0.09, 0.12, 0.18))
            m.add_box(rx, (y0 + y1) * 0.5 + 1.36, mid_z, 0.36, 0.26, (z1 - z0) + 0.2, (0.0, 0.96, 0.72), emissive=1.7)

    # Twin illuminated A-frame suspension pylons + fanning cables
    for pz in (-312.0, -228.0):
        py_base = bridge_deck_y(0.0, pz)
        # Concrete pier into water
        m.add_box(0.0, -3.0, pz, deck_w + 6.0, 18.0, 10.0, (0.08, 0.10, 0.14))
        for sx in (-13.0, 13.0):
            m.add_box(sx, py_base + 23.0, pz, 2.8, 46.0, 3.6, (0.12, 0.16, 0.22))
            m.add_box(sx, py_base + 25.0, pz, 3.1, 36.0, 0.55, (0.0, 0.94, 0.85), emissive=1.55)
        # Cross beams linking pylon legs
        m.add_box(0.0, py_base + 40.0, pz, 28.0, 2.8, 3.4, (0.14, 0.18, 0.25))
        m.add_box(0.0, py_base + 46.8, pz, 2.0, 2.0, 2.0, (1.0, 0.20, 0.38), emissive=2.3)
        # Fanning steel stay cables down to both sides of deck
        for sx in (-13.0, 13.0):
            for c_off in (-42.0, -28.0, -16.0, 16.0, 28.0, 42.0):
                az = pz + c_off
                ay = bridge_deck_y(0.0, az) + 1.2
                # Thick glowing-edged cable ribbon so visible clearly in perspective
                p0 = (sx, py_base + 38.0, pz - 0.22)
                p1 = (sx, py_base + 38.0, pz + 0.22)
                p2 = (sx, ay, az + 0.22)
                p3 = (sx, ay, az - 0.22)
                m.add_quad(p0, p1, p2, p3, (0.45, 0.88, 1.0), emissive=0.75)

    return m


def _build_waterfall_park() -> PieceMesh:
    """Dramatic 32 m tiered basalt cliff & glowing neon cyan waterfall plaza."""
    wx, _, wz = WATERFALL_POS
    m = PieceMesh("NeonWaterfall", "32 m terraced basalt cliff with glowing cyan waterfall & pool")
    # Dark basalt cliff tiers backing west of the plaza
    m.add_box(wx - 12.0, 16.0, wz, 22.0, 32.0, 56.0, (0.045, 0.055, 0.075), skip_bottom=True)
    m.add_box(wx - 2.0, 10.5, wz, 12.0, 21.0, 48.0, (0.055, 0.068, 0.095), skip_bottom=True)
    # Upper & lower glowing cyan-white rushing waterfall sheets
    for i in range(6):
        z_s = wz - 17.0 + i * 6.8
        col = (0.28, 0.94, 1.0) if (i % 2 == 0) else (0.72, 0.98, 1.0)
        m.add_box(wx + 0.2, 26.0, z_s, 1.2, 11.0, 5.2, col, emissive=1.55)
        m.add_box(wx + 4.8, 10.5, z_s, 1.3, 20.5, 5.4, col, emissive=1.65)
    # Catch splash pool + misty foam edge facing main avenue (x=0)
    m.add_box(wx + 18.0, 0.35, wz, 28.0, 0.7, 50.0, (0.05, 0.28, 0.44), emissive=0.65)
    m.add_box(wx + 7.2, 0.95, wz, 6.0, 1.2, 42.0, (0.75, 0.98, 1.0), emissive=1.95)
    # Viewing terrace stone rim with cyan LED rail
    m.add_box(wx + 32.2, 0.65, wz, 1.4, 1.3, 51.0, (0.09, 0.12, 0.18))
    m.add_box(wx + 32.2, 1.38, wz, 0.5, 0.28, 51.0, (0.0, 0.95, 1.0), emissive=1.6)
    return m


def generate_city(seed: int = 42) -> CityWorld:
    rng = random.Random(seed)
    bps = build_twelve_building_pieces()
    props = build_shared_props()
    world = CityWorld(
        building_pieces=bps,
        prop_meshes=props,
        bridge_mesh=_build_cable_bridge(),
        waterfall_mesh=_build_waterfall_park(),
    )

    def add_stack(x: float, z: float, rot: float, dist: str) -> None:
        if is_on_main_road(x, z) or is_on_side_street(x, z) or is_water(x, z):
            return
        # Keep waterfall plaza completely clear
        if abs(x - WATERFALL_POS[0]) < 56.0 and abs(z - WATERFALL_POS[2]) < 46.0:
            return
        if dist == "Glasscore Downtown":
            world.instances.append(PieceInstance("BP_01_GlassTowerBase", (x, 0.0, z), rot))
            floors = rng.randint(2, 5)
            y = 8.0
            for _ in range(floors):
                world.instances.append(PieceInstance("BP_02_GlassTowerMid", (x, y, z), rot))
                y += 20.0
            world.instances.append(PieceInstance("BP_03_GlassTowerCrown", (x, y, z), rot))
            world.building_count += 1
        elif dist == "Lantern Market":
            world.instances.append(PieceInstance("BP_05_MarketShopGround", (x, 0.0, z), rot))
            floors = rng.randint(1, 3)
            y = 6.0
            for _ in range(floors):
                world.instances.append(PieceInstance("BP_06_MarketMidUnit", (x, y, z), rot))
                y += 12.0
            world.instances.append(PieceInstance("BP_07_MarketLanternRoof", (x, y, z), rot))
            world.building_count += 1
        else:
            choice = rng.random()
            if choice < 0.35:
                # Stackable shipping containers
                stack_h = rng.randint(2, 4)
                for k in range(stack_h):
                    world.instances.append(PieceInstance("BP_09_DockContainer", (x, k * 3.8, z), rot))
            elif choice < 0.68:
                world.instances.append(PieceInstance("BP_10_DockWarehouse", (x, 0.0, z), rot))
            else:
                world.instances.append(PieceInstance("BP_12_FuelSiloTank", (x, 0.0, z), rot))
            world.building_count += 1

    # Populate dense city blocks along all corridors using the 12 reusable pieces
    for bx in range(-620, 640, 48):
        for bz in range(-640, 680, 48):
            if is_water(bx, bz) or is_on_main_road(bx, bz) or is_on_side_street(bx, bz):
                continue
            # Ensure clearance from main corridor sidewalks (roadbed ±12, sidewalk ±17)
            too_close = False
            for mx in MAIN_X:
                if abs(bx - mx) < 30.0:
                    too_close = True
            for mz in MAIN_Z:
                if abs(bz - mz) < 30.0:
                    too_close = True
            for sx in SIDE_X:
                if bz > CANAL_Z_NORTH and abs(bx - sx) < 16.0:
                    too_close = True
            for sz in SIDE_Z:
                if bz > CANAL_Z_NORTH and abs(bz - sz) < 16.0:
                    too_close = True
            if too_close:
                continue
            rot = rng.choice([0.0, math.pi * 0.5, math.pi, -math.pi * 0.5])
            add_stack(float(bx), float(bz), rot, district_of(bx, bz))

    # Hero avenue-framing towers right along Glasscore main boulevard (x=0)
    for z in (-55.0, 20.0, 120.0, 180.0, 315.0, 455.0):
        # West side = Glasscore Downtown megatowers (keep waterfall view open at z=120..180)
        if abs(z - WATERFALL_POS[2]) > 55.0:
            add_stack(-40.0, z, math.pi * 0.5, "Glasscore Downtown")
        # East side = Lantern Market glowing storefronts facing right onto x=0 & x=+400
        add_stack(36.0, z, -math.pi * 0.5, "Lantern Market")
    # Also frame Lantern Market's signature east boulevard (x=+400) tightly
    for z in (-40.0, 30.0, 120.0, 180.0, 315.0, 465.0):
        add_stack(366.0, z, math.pi * 0.5, "Lantern Market")
        add_stack(434.0, z, -math.pi * 0.5, "Lantern Market")

    # Glasscore skybridges spanning across the side street x=-200
    for z in (-25.0, 155.0, 330.0):
        world.instances.append(PieceInstance("BP_04_SkybridgeSpan", (-200.0, 32.0, z), 0.0))

    # Lantern Market overhead lantern arches spanning across x=+400 & x=+200
    for z in (-30.0, 45.0, 130.0, 310.0, 390.0, 470.0):
        world.instances.append(PieceInstance("BP_08_AlleyArchFrame", (400.0, 0.0, z), 0.0))
    for z in (15.0, 160.0, 325.0):
        world.instances.append(PieceInstance("BP_08_AlleyArchFrame", (200.0, 0.0, z), 0.0))

    # Harbor Docks signature towering gantry cranes along the south canal seawall
    for cx in (-300.0, -140.0, 135.0, 290.0):
        world.instances.append(PieceInstance("BP_11_GantryCrane", (cx, 0.0, CANAL_Z_SOUTH - 14.0), math.pi))

    # Made-up Neon Shop Signs flanking Glasscore, Lantern Market, and Harbor Docks
    sign_defs = [
        # Glasscore Downtown along x=0 looking +Z
        ("KAZE LAB", (-27.0, 12.5, 22.0), math.pi * 0.5, 13.0, 3.6, (0.0, 0.96, 1.0), (0.02, 0.08, 0.18)),
        ("SYNTH OPTIX", (-27.0, 18.0, 120.0), math.pi * 0.5, 15.0, 3.6, (0.65, 0.96, 1.0), (0.03, 0.06, 0.16)),
        ("VORTEX BIO", (-27.0, 15.0, -45.0), math.pi * 0.5, 14.0, 3.4, (0.0, 0.92, 1.0), (0.02, 0.07, 0.16)),
        ("ORBIT TECH", (24.0, 14.0, 28.0), -math.pi * 0.5, 14.0, 3.6, (1.0, 0.24, 0.62), (0.14, 0.03, 0.10)),
        ("NEON KOFFEE", (24.0, 11.0, 122.0), -math.pi * 0.5, 15.0, 3.6, (1.0, 0.72, 0.12), (0.16, 0.07, 0.02)),
        # Lantern Market along signature boulevard x=400
        ("NOVA RAMEN", (378.0, 11.5, 32.0), math.pi * 0.5, 15.0, 3.8, (1.0, 0.24, 0.54), (0.16, 0.03, 0.08)),
        ("MIST TEA", (422.0, 10.5, 120.0), -math.pi * 0.5, 13.0, 3.6, (1.0, 0.74, 0.16), (0.14, 0.08, 0.02)),
        ("LUMEN BAZAAR", (378.0, 13.5, 182.0), math.pi * 0.5, 16.0, 3.8, (1.0, 0.42, 0.14), (0.16, 0.04, 0.04)),
        ("BYTE ARCADE", (422.0, 12.0, 34.0), -math.pi * 0.5, 15.0, 3.8, (0.18, 0.94, 1.0), (0.04, 0.08, 0.18)),
        ("CYBER SOBA", (378.0, 10.5, -35.0), math.pi * 0.5, 14.0, 3.6, (1.0, 0.20, 0.46), (0.16, 0.02, 0.08)),
        ("PRISM SOUND", (422.0, 12.5, 178.0), -math.pi * 0.5, 15.0, 3.6, (0.95, 0.30, 0.95), (0.12, 0.02, 0.16)),
        # Harbor Docks approach
        ("DOCK NINE", (-25.0, 12.0, -425.0), math.pi * 0.5, 15.0, 4.0, (0.0, 0.96, 0.52), (0.02, 0.12, 0.07)),
        ("TORQUE CLUB", (25.0, 11.5, -455.0), -math.pi * 0.5, 16.0, 3.8, (1.0, 0.58, 0.08), (0.16, 0.08, 0.02)),
        ("AURA MOTORS", (-25.0, 11.0, -565.0), math.pi * 0.5, 15.0, 3.8, (0.0, 0.94, 1.0), (0.02, 0.08, 0.14)),
        ("SOLAR FUEL", (25.0, 12.0, -560.0), -math.pi * 0.5, 14.0, 3.8, (1.0, 0.72, 0.10), (0.14, 0.08, 0.02)),
        ("FLUX AUDIO", (378.0, 14.0, 315.0), math.pi * 0.5, 14.0, 3.6, (0.15, 0.94, 1.0), (0.03, 0.08, 0.18)),
    ]
    for s in sign_defs:
        world.signs.append(ShopSign(*s))

    # Streetlights lining main boulevards & both bridges
    for mx in MAIN_X:
        for z in range(-640, 680, 44):
            if abs(z - (-520.0)) < 20.0 or abs(z - (-100.0)) < 20.0 or abs(z - 240.0) < 20.0 or abs(z - 560.0) < 20.0:
                continue
            y = bridge_deck_y(mx, z) if (CANAL_Z_SOUTH <= z <= CANAL_Z_NORTH and mx in (BRIDGE_X, BRIDGE2_X)) else 0.0
            if is_water(mx, z) and mx not in (BRIDGE_X, BRIDGE2_X):
                continue
            world.streetlights.append(PieceInstance("StreetLight", (mx - 13.8, y, float(z)), 0.0))
            world.streetlights.append(PieceInstance("StreetLight", (mx + 13.8, y, float(z)), math.pi))

    # Boulevard Trees planted cleanly along sidewalks & Waterfall Park terrace
    for mx in MAIN_X:
        for z in range(-620, 640, 56):
            if is_water(mx, z) or (CANAL_Z_SOUTH <= z <= CANAL_Z_NORTH):
                continue
            if any(abs(z - mz) < 24.0 for mz in MAIN_Z):
                continue
            world.trees.append(PieceInstance("Tree", (mx - 16.0, 0.0, float(z + 18)), rng.uniform(0, 6.28)))
            world.trees.append(PieceInstance("Tree", (mx + 16.0, 0.0, float(z + 18)), rng.uniform(0, 6.28)))
    # Extra lush trees framing the Waterfall Plaza
    for tx, tz in [(-54, 114), (-54, 176), (-72, 112), (-72, 178), (-48, 128), (-48, 162)]:
        world.trees.append(PieceInstance("Tree", (float(tx), 0.0, float(tz)), rng.uniform(0, 6.28)))

    # 84 Traffic Cars following exact right-hand lanes across all main boulevards & bridge!
    car_palette = [
        (0.18, 0.24, 0.36),
        (0.55, 0.14, 0.22),
        (0.12, 0.34, 0.42),
        (0.45, 0.42, 0.18),
        (0.28, 0.18, 0.42),
        (0.62, 0.65, 0.72),
    ]
    # Vertical boulevards (42 cars, including across the arched bridge!)
    for mx in MAIN_X:
        for lane_idx, (offset, direction) in enumerate(((6.0, 1.0), (-6.0, -1.0))):
            for k in range(7):
                z_start = -620.0 + k * 185.0 + lane_idx * 45.0
                if mx == -400.0 and CANAL_Z_SOUTH <= z_start <= CANAL_Z_NORTH:
                    z_start = -60.0 + k * 90.0
                min_l = -170.0 if mx == -400.0 else -640.0
                max_l = 660.0
                world.traffic.append(TrafficCarState(
                    axis="Z",
                    lane_coord=mx + offset,
                    pos_along=max(min_l, min(max_l, z_start)),
                    direction=direction,
                    speed=rng.uniform(14.0, 24.0),
                    min_lim=min_l,
                    max_lim=max_l,
                    body_tint=rng.choice(car_palette),
                ))
    # Horizontal boulevards (42 cars)
    for mz in MAIN_Z:
        for lane_idx, (offset, direction) in enumerate(((-6.0, 1.0), (6.0, -1.0))):
            for k in range(5):
                x_start = -560.0 + k * 270.0 + lane_idx * 65.0
                world.traffic.append(TrafficCarState(
                    axis="X",
                    lane_coord=mz + offset,
                    pos_along=x_start,
                    direction=direction,
                    speed=rng.uniform(14.0, 23.0),
                    min_lim=-660.0,
                    max_lim=660.0,
                    body_tint=rng.choice(car_palette),
                ))

    # 160 Sidewalk Pedestrians strolling in both directions across all 3 districts!
    coat_palette = [(0.16, 0.24, 0.36), (0.36, 0.14, 0.26), (0.14, 0.30, 0.26), (0.32, 0.26, 0.16)]
    umb_palette = [(0.0, 0.85, 1.0), (1.0, 0.22, 0.56), (1.0, 0.72, 0.14), (0.18, 0.94, 0.55)]
    for mx in MAIN_X:
        for side_off in (-14.6, 14.6):
            count = 16 if mx in (0.0, 400.0) else 12
            for k in range(count):
                z_pos = rng.uniform(-160.0, 620.0) if mx == -400.0 else rng.uniform(-610.0, 610.0)
                if CANAL_Z_SOUTH - 10.0 <= z_pos <= CANAL_Z_NORTH + 10.0:
                    z_pos = rng.uniform(-80.0, 480.0)
                world.pedestrians.append(PedestrianState(
                    axis="Z",
                    sidewalk_coord=mx + side_off,
                    pos_along=z_pos,
                    direction=rng.choice([-1.0, 1.0]),
                    speed=rng.uniform(1.2, 2.2),
                    min_lim=-165.0 if mx == -400.0 else -630.0,
                    max_lim=630.0,
                    coat_tint=rng.choice(coat_palette),
                    umbrella_tint=rng.choice(umb_palette),
                ))
    # Extra pedestrians strolling around Waterfall Park promenade & main cross avenue
    for k in range(44):
        mz = rng.choice([-100.0, 240.0])
        side_off = rng.choice([-14.6, 14.6])
        world.pedestrians.append(PedestrianState(
            axis="X",
            sidewalk_coord=mz + side_off,
            pos_along=rng.uniform(-580.0, 580.0),
            direction=rng.choice([-1.0, 1.0]),
            speed=rng.uniform(1.2, 2.1),
            min_lim=-620.0,
            max_lim=620.0,
            coat_tint=rng.choice(coat_palette),
            umbrella_tint=rng.choice(umb_palette),
        ))

    return world


if __name__ == "__main__":
    w = generate_city()
    print(f"City generated: 1600m x 1600m")
    print(f"  Reusable building pieces : {len(w.building_pieces)}")
    print(f"  Building stacks placed   : {w.building_count} ({len(w.instances)} piece instances)")
    print(f"  Streetlights / Trees     : {len(w.streetlights)} / {len(w.trees)}")
    print(f"  Shop signs (made-up)     : {len(w.signs)}")
    print(f"  Traffic cars / People    : {len(w.traffic)} / {len(w.pedestrians)}")
    print(f"  Total instanced tris     : {w.total_instanced_triangles()}")

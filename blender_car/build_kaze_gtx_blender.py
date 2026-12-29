"""Blender script to build, render, and export the original Kaze GT-X sports car.

Usage (Blender 3.6+ or 4.x):
    blender --background --python blender_car/build_kaze_gtx_blender.py

What it creates:
  - Full sculpted low, wide sports car body with carbon aero & wheel-well liners
  - 4 independent turning & spinning wheels (Steer_FL/FR -> Wheel_FL/FR, Hub_RL/RR -> Wheel_RL/RR)
  - Separate rotating flat-bottom SteeringWheel node
  - Tinted translucent glass (windshield, side coupe glass, rear hatch)
  - Glowing emissive dual-blade headlights, DRLs, full-width rear taillight bar, exhaust glow
  - Exterior aerodynamic wing mirrors + interior rearview mirror
  - Full interior (sculpted bucket seats, layered dashboard, glowing screens, console, pedals)
  - Exports web-ready GLB: blender_car/output/kaze_gtx.glb
  - Renders 4 studio shots: front.png, back.png, side.png, driver_seat.png
"""

from __future__ import annotations

import math
import os
import sys

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if SCRIPT_DIR not in sys.path:
    sys.path.insert(0, SCRIPT_DIR)

import bpy  # type: ignore
from mathutils import Vector  # type: ignore

from kaze_geometry import DRIVER_X, MaterialSpec, build_kaze_gtx

OUTPUT_DIR = os.path.join(SCRIPT_DIR, "output")


def gltf_to_blender(p):
    """Convert glTF Y-up (+X right, +Y up, +Z front) to Blender Z-up (+X right, -Y front, +Z up)."""
    return (p[0], -p[2], p[1])


def clear_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)


def create_material(spec: MaterialSpec):
    mat = bpy.data.materials.new(name=spec.name)
    mat.use_nodes = True
    mat.use_backface_culling = not spec.double_sided
    nt = mat.node_tree
    bsdf = nt.nodes.get("Principled BSDF")
    if bsdf is None:
        bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")

    bsdf.inputs["Base Color"].default_value = spec.base_color
    bsdf.inputs["Metallic"].default_value = spec.metallic
    bsdf.inputs["Roughness"].default_value = spec.roughness

    if spec.clearcoat > 0.0 and "Coat Weight" in bsdf.inputs:
        bsdf.inputs["Coat Weight"].default_value = spec.clearcoat
        bsdf.inputs["Coat Roughness"].default_value = 0.06
    elif spec.clearcoat > 0.0 and "Clearcoat" in bsdf.inputs:
        bsdf.inputs["Clearcoat"].default_value = spec.clearcoat

    if spec.alpha_blend:
        bsdf.inputs["Alpha"].default_value = spec.base_color[3]
        if "Transmission Weight" in bsdf.inputs:
            bsdf.inputs["Transmission Weight"].default_value = 0.55
        if hasattr(mat, "blend_method"):
            mat.blend_method = "BLEND"

    er, eg, eb = spec.emissive
    strength = max(er, eg, eb)
    if strength > 0.0:
        norm_em = (er / strength, eg / strength, eb / strength, 1.0)
        if "Emission Color" in bsdf.inputs:
            bsdf.inputs["Emission Color"].default_value = norm_em
            bsdf.inputs["Emission Strength"].default_value = strength * 3.5
        elif "Emission" in bsdf.inputs:
            bsdf.inputs["Emission"].default_value = norm_em
            bsdf.inputs["Emission Strength"].default_value = strength * 3.5

    return mat


def build_blender_scene():
    clear_scene()
    model = build_kaze_gtx(steer_angle_rad=0.0)

    collection = bpy.data.collections.new("KazeGTX")
    bpy.context.scene.collection.children.link(collection)

    b_mats = {name: create_material(spec) for name, spec in model.materials.items()}
    b_objs = {}

    for node_name, node in model.nodes.items():
        if not node.primitives:
            empty = bpy.data.objects.new(node_name, None)
            empty.empty_display_type = "ARROWS"
            empty.empty_display_size = 0.18
            empty.location = gltf_to_blender(node.translation)
            empty.rotation_euler = (0.0, 0.0, node.rotation_y)
            collection.objects.link(empty)
            b_objs[node_name] = empty
            continue

        # Combine primitives for this node into one multi-material Blender mesh
        verts = []
        faces = []
        mat_indices = []
        mat_names = list(node.primitives.keys())
        for m_idx, m_name in enumerate(mat_names):
            mb = node.primitives[m_name]
            v_off = len(verts)
            verts.extend([gltf_to_blender(p) for p in mb.positions])
            for t in mb.tris:
                faces.append((t[0] + v_off, t[1] + v_off, t[2] + v_off))
                mat_indices.append(m_idx)

        mesh = bpy.data.meshes.new(node_name + "_Mesh")
        mesh.from_pydata(verts, [], faces)
        for m_name in mat_names:
            mesh.materials.append(b_mats[m_name])
        for poly, m_idx in zip(mesh.polygons, mat_indices):
            poly.material_index = m_idx
            poly.use_smooth = True
        mesh.update()

        obj = bpy.data.objects.new(node_name, mesh)
        obj.location = gltf_to_blender(node.translation)
        obj.rotation_euler = (0.0, 0.0, node.rotation_y)
        collection.objects.link(obj)
        b_objs[node_name] = obj

    # Apply hierarchy so Steer_FL/FR turn front wheels & Wheel_FL/FR/RL/RR spin cleanly
    for node_name, node in model.nodes.items():
        if node.parent and node.parent in b_objs:
            b_objs[node_name].parent = b_objs[node.parent]

    total_tris = model.total_triangles()
    print(f"[Kaze GT-X] Total triangles: {total_tris}")
    for k, v in model.breakdown_triangles().items():
        print(f"  {k:16s}: {v} tris")
    return collection, b_objs, total_tris


def setup_studio_lighting():
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_EEVEE_NEXT" if "BLENDER_EEVEE_NEXT" in [
        i.identifier for i in bpy.types.RenderSettings.bl_rna.properties["engine"].enum_items
    ] else "BLENDER_EEVEE"
    scene.render.resolution_x = 1280
    scene.render.resolution_y = 720
    scene.render.image_settings.file_format = "PNG"

    # Deep midnight navy world
    world = bpy.data.worlds.new("RainyNeonWorld")
    scene.world = world
    world.use_nodes = True
    bg = world.node_tree.nodes.get("Background")
    if bg:
        bg.inputs["Color"].default_value = (0.015, 0.025, 0.055, 1.0)
        bg.inputs["Strength"].default_value = 0.7

    # Wet glossy studio floor
    bpy.ops.mesh.primitive_plane_add(size=40.0, location=(0.0, 0.0, 0.0))
    floor = bpy.context.active_object
    floor.name = "WetAsphaltFloor"
    f_mat = bpy.data.materials.new("WetAsphalt")
    f_mat.use_nodes = True
    f_bsdf = f_mat.node_tree.nodes["Principled BSDF"]
    f_bsdf.inputs["Base Color"].default_value = (0.025, 0.032, 0.048, 1.0)
    f_bsdf.inputs["Roughness"].default_value = 0.14
    f_bsdf.inputs["Metallic"].default_value = 0.25
    floor.data.materials.append(f_mat)

    def add_area_light(name, loc, target, energy, color, size):
        ldata = bpy.data.lights.new(name=name, type="AREA")
        ldata.energy = energy
        ldata.color = color
        ldata.size = size
        lobj = bpy.data.objects.new(name=name, object_data=ldata)
        scene.collection.objects.link(lobj)
        lobj.location = loc
        direction = Vector(target) - Vector(loc)
        lobj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()

    add_area_light("KeyCyan", (4.8, -5.5, 4.2), (0, 0, 0.5), 420.0, (0.65, 0.90, 1.0), 4.0)
    add_area_light("RimMagenta", (-4.8, 5.2, 3.4), (0, 0, 0.5), 340.0, (1.0, 0.35, 0.65), 4.2)
    add_area_light("TopStrip", (0.0, 0.0, 5.8), (0, 0, 0.4), 260.0, (0.85, 0.94, 1.0), 6.0)
    add_area_light("CabinFill", (DRIVER_X + 0.18, -0.05, 1.02), (DRIVER_X, -0.55, 0.68), 32.0, (0.75, 0.92, 1.0), 0.7)


def look_at(obj, target):
    direction = Vector(target) - obj.location
    obj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()


def render_four_views():
    os.makedirs(OUTPUT_DIR, exist_ok=True)
    scene = bpy.context.scene
    cam_data = bpy.data.cameras.new("RenderCam")
    cam_obj = bpy.data.objects.new("RenderCam", cam_data)
    scene.collection.objects.link(cam_obj)
    scene.camera = cam_obj

    views = [
        ("front.png", gltf_to_blender((1.65, 1.02, 5.05)), gltf_to_blender((0.0, 0.52, 0.15)), 40.0),
        ("back.png", gltf_to_blender((-1.75, 1.08, -5.10)), gltf_to_blender((0.0, 0.56, -0.15)), 40.0),
        ("side.png", gltf_to_blender((6.15, 0.96, 0.05)), gltf_to_blender((0.0, 0.54, 0.0)), 44.0),
        ("driver_seat.png", gltf_to_blender((DRIVER_X + 0.02, 0.87, -0.20)), gltf_to_blender((DRIVER_X + 0.05, 0.68, 0.72)), 24.0),
    ]
    for filename, pos, target, lens in views:
        cam_obj.location = pos
        cam_data.lens = lens
        cam_data.clip_start = 0.05
        look_at(cam_obj, target)
        scene.render.filepath = os.path.join(OUTPUT_DIR, filename)
        bpy.ops.render.render(write_still=True)
        print(f"Rendered {scene.render.filepath}")


def export_glb():
    os.makedirs(OUTPUT_DIR, exist_ok=True)
    # Deselect floor/lights/camera and select only KazeGTX hierarchy objects
    bpy.ops.object.select_all(action="DESELECT")
    col = bpy.data.collections.get("KazeGTX")
    if col:
        for obj in col.objects:
            obj.select_set(True)
    out_path = os.path.join(OUTPUT_DIR, "kaze_gtx.glb")
    bpy.ops.export_scene.gltf(
        filepath=out_path,
        export_format="GLB",
        use_selection=True,
        export_yup=True,
        export_apply=False,
        export_normals=True,
        export_materials="EXPORT",
    )
    print(f"Exported web GLB: {out_path}")


if __name__ == "__main__":
    build_blender_scene()
    export_glb()
    setup_studio_lighting()
    render_four_views()

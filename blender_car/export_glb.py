"""Zero-dependency binary glTF 2.0 (.glb) exporter for Kaze GT-X.

Produces a fully spec-compliant GLB ready for Three.js, Babylon.js, model-viewer,
or Blender import, preserving node hierarchy for steering knuckles, spinning wheels,
and the rotating steering wheel.
"""

from __future__ import annotations

import json
import math
import os
import struct
import sys
from typing import Dict, List, Tuple

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if SCRIPT_DIR not in sys.path:
    sys.path.insert(0, SCRIPT_DIR)

from kaze_geometry import CarModel, build_kaze_gtx


def _pad4(data: bytearray, fill: bytes = b"\x00") -> None:
    rem = len(data) % 4
    if rem:
        data.extend(fill * (4 - rem))


def _quat_from_y(angle_rad: float) -> List[float]:
    half = angle_rad * 0.5
    return [0.0, math.sin(half), 0.0, math.cos(half)]


def export_car_to_glb(model: CarModel, out_path: str) -> Dict[str, int]:
    bin_buf = bytearray()
    buffer_views: List[Dict] = []
    accessors: List[Dict] = []
    materials: List[Dict] = []
    mat_index: Dict[str, int] = {}

    for name, spec in model.materials.items():
        mat_index[name] = len(materials)
        m_dict: Dict = {
            "name": spec.name,
            "pbrMetallicRoughness": {
                "baseColorFactor": [round(c, 4) for c in spec.base_color],
                "metallicFactor": round(spec.metallic, 4),
                "roughnessFactor": round(spec.roughness, 4),
            },
            "doubleSided": spec.double_sided,
        }
        if spec.alpha_blend:
            m_dict["alphaMode"] = "BLEND"
        er, eg, eb = spec.emissive
        if er > 0.0 or eg > 0.0 or eb > 0.0:
            peak = max(er, eg, eb)
            # glTF 2.0 core emissiveFactor is clamped to [0, 1]; store intensity in extension
            m_dict["emissiveFactor"] = [round(er / peak, 4), round(eg / peak, 4), round(eb / peak, 4)]
            if peak > 1.0:
                m_dict["extensions"] = {
                    "KHR_materials_emissive_strength": {"emissiveStrength": round(peak, 3)}
                }
        materials.append(m_dict)

    def add_vec3_accessor(vecs: List[Tuple[float, float, float]]) -> int:
        _pad4(bin_buf)
        offset = len(bin_buf)
        mn = [float("inf"), float("inf"), float("inf")]
        mx = [float("-inf"), float("-inf"), float("-inf")]
        for x, y, z in vecs:
            if x < mn[0]: mn[0] = x
            if y < mn[1]: mn[1] = y
            if z < mn[2]: mn[2] = z
            if x > mx[0]: mx[0] = x
            if y > mx[1]: mx[1] = y
            if z > mx[2]: mx[2] = z
            bin_buf.extend(struct.pack("<fff", x, y, z))
        bv_idx = len(buffer_views)
        buffer_views.append({
            "buffer": 0,
            "byteOffset": offset,
            "byteLength": len(bin_buf) - offset,
            "target": 34962,  # ARRAY_BUFFER
        })
        acc_idx = len(accessors)
        accessors.append({
            "bufferView": bv_idx,
            "componentType": 5126,  # FLOAT
            "count": len(vecs),
            "type": "VEC3",
            "min": [round(v, 5) for v in mn],
            "max": [round(v, 5) for v in mx],
        })
        return acc_idx

    def add_index_accessor(tris: List[Tuple[int, int, int]]) -> int:
        _pad4(bin_buf)
        offset = len(bin_buf)
        max_idx = max(max(t) for t in tris)
        if max_idx < 65535:
            comp_type = 5123  # UNSIGNED_SHORT
            for a, b, c in tris:
                bin_buf.extend(struct.pack("<HHH", a, b, c))
        else:
            comp_type = 5125  # UNSIGNED_INT
            for a, b, c in tris:
                bin_buf.extend(struct.pack("<III", a, b, c))
        _pad4(bin_buf)
        bv_idx = len(buffer_views)
        buffer_views.append({
            "buffer": 0,
            "byteOffset": offset,
            "byteLength": len(bin_buf) - offset,
            "target": 34963,  # ELEMENT_ARRAY_BUFFER
        })
        acc_idx = len(accessors)
        accessors.append({
            "bufferView": bv_idx,
            "componentType": comp_type,
            "count": len(tris) * 3,
            "type": "SCALAR",
        })
        return acc_idx

    meshes: List[Dict] = []
    nodes: List[Dict] = []
    node_idx_map: Dict[str, int] = {}
    children_map: Dict[str, List[int]] = {}
    total_tris = 0

    for name, snode in model.nodes.items():
        n_idx = len(nodes)
        node_idx_map[name] = n_idx
        nd: Dict = {"name": name}
        if snode.translation != (0.0, 0.0, 0.0):
            nd["translation"] = [round(v, 5) for v in snode.translation]
        if abs(snode.rotation_y) > 1e-6:
            nd["rotation"] = [round(v, 6) for v in _quat_from_y(snode.rotation_y)]

        if snode.primitives:
            prims = []
            for mat_name, mb in snode.primitives.items():
                if not mb.tris:
                    continue
                pos_acc = add_vec3_accessor(mb.positions)
                nrm_acc = add_vec3_accessor(mb.normals)
                idx_acc = add_index_accessor(mb.tris)
                prims.append({
                    "attributes": {"POSITION": pos_acc, "NORMAL": nrm_acc},
                    "indices": idx_acc,
                    "material": mat_index[mat_name],
                    "mode": 4,  # TRIANGLES
                })
                total_tris += mb.tri_count
            if prims:
                m_idx = len(meshes)
                meshes.append({"name": f"{name}_Mesh", "primitives": prims})
                nd["mesh"] = m_idx

        nodes.append(nd)
        if snode.parent:
            children_map.setdefault(snode.parent, []).append(n_idx)

    for parent_name, child_indices in children_map.items():
        nodes[node_idx_map[parent_name]]["children"] = child_indices

    root_indices = [node_idx_map[n] for n, sn in model.nodes.items() if sn.parent is None]
    _pad4(bin_buf)

    gltf: Dict = {
        "asset": {
            "version": "2.0",
            "generator": "Kaze GT-X Procedural Python Exporter",
        },
        "extensionsUsed": ["KHR_materials_emissive_strength"],
        "scene": 0,
        "scenes": [{"name": "KazeGTX_Scene", "nodes": root_indices}],
        "nodes": nodes,
        "meshes": meshes,
        "materials": materials,
        "bufferViews": buffer_views,
        "accessors": accessors,
        "buffers": [{"byteLength": len(bin_buf)}],
    }

    json_bytes = bytearray(json.dumps(gltf, separators=(",", ":")).encode("utf-8"))
    _pad4(json_bytes, b" ")

    total_len = 12 + 8 + len(json_bytes) + 8 + len(bin_buf)
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with open(out_path, "wb") as f:
        # GLB Header
        f.write(struct.pack("<III", 0x46546C67, 2, total_len))
        # JSON Chunk
        f.write(struct.pack("<II", len(json_bytes), 0x4E4F534A))
        f.write(json_bytes)
        # BIN Chunk
        f.write(struct.pack("<II", len(bin_buf), 0x004E4942))
        f.write(bin_buf)

    return {
        "triangles": total_tris,
        "bytes": total_len,
        "nodes": len(nodes),
        "meshes": len(meshes),
        "materials": len(materials),
    }


def read_glb_triangle_count(glb_path: str) -> Tuple[int, int]:
    """Validate GLB header/chunks and return (triangle_count, file_bytes)."""
    with open(glb_path, "rb") as f:
        magic, version, length = struct.unpack("<III", f.read(12))
        assert magic == 0x46546C67, "Invalid GLB magic"
        assert version == 2, f"Unsupported glTF version {version}"
        json_len, json_type = struct.unpack("<II", f.read(8))
        assert json_type == 0x4E4F534A
        gltf = json.loads(f.read(json_len).decode("utf-8"))
    tris = 0
    for mesh in gltf.get("meshes", []):
        for prim in mesh.get("primitives", []):
            acc = gltf["accessors"][prim["indices"]]
            tris += acc["count"] // 3
    return tris, length


if __name__ == "__main__":
    out_glb = os.path.join(SCRIPT_DIR, "output", "kaze_gtx.glb")
    model = build_kaze_gtx(steer_angle_rad=0.0)
    stats = export_car_to_glb(model, out_glb)
    verified_tris, file_bytes = read_glb_triangle_count(out_glb)
    print(f"Exported: {out_glb}")
    print(f"  File size       : {file_bytes / 1024:.1f} KB ({file_bytes} bytes)")
    print(f"  Triangles (GLB) : {verified_tris}")
    print(f"  Nodes / Meshes  : {stats['nodes']} / {stats['meshes']}")
    print(f"  Materials       : {stats['materials']}")
    print("Breakdown by node:")
    for k, v in model.breakdown_triangles().items():
        print(f"  {k:16s}: {v:5d} tris")

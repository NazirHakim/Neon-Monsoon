# Neon Monsoon – verified asset shortlist and integration notes

This is a sourcing shortlist, not a claim that these files are already imported into the Android renderer. The current renderer is a custom OpenGL ES 2.0 pipeline with a packed position/normal/color/emission vertex format; it does not yet have a general glTF 2.0 material/texture importer. Do not copy downloaded models into the app until the importer supports their materials, coordinate scale, wheel pivots and memory budget.

## Vehicles

- **Cyberpunk Sports Car (Mint)** – https://mint.gg/free-3d-models/cyberpunk-sports-car
  - CC0 1.0; free commercial use; 19,258 triangles; 1.3 MB GLB; three embedded textures.
  - The static download is a single mesh/material, so it is suitable as a visual prototype but not yet a fully articulated drivable car.
  - The source page also advertises a separate free drivable variant with independent wheel parts. Validate that exact variant and its file facts before integrating.
- **Realistic sports-car catalogue (Mint)** – https://mint.gg/free-3d-models/collection/sports-cars/realistic
  - CC0 1.0 catalogue; individual GLBs should be inspected for separate wheel meshes, interior visibility, scale and texture quality before selection.
- **Realistic vehicle catalogue (Mint)** – https://mint.gg/free-realistic-3d-car-models
  - CC0 1.0 catalogue including sports cars and SUVs. Select only models with complete interiors and separate moving parts for the final player garage.
- **Car interior dashboard (Grab3D)** – https://grab3d.com/models/vehicles/car-dashboard/
  - CC0 1.0; 2K maps; 9,754 triangles. This is a dashboard module, not a complete vehicle-specific cockpit.
- **Car interior block (Mint)** – https://mint.gg/free-3d-models/car-interior-dashboard
  - CC0 1.0; 18,572 triangles; GLB. Preview indicates a simplified generic cabin; use as a placeholder reference, not the final premium interior.

Do not use manufacturer names, badges or exact protected body designs as shipped vehicle identities. Create original vehicles in recognizable categories: luxury off-road SUV, hypercar, Italian-inspired exotic, British mid-engine supercar, and Japanese tuner.

## Environment and road materials

- **Poly Haven Asphalt 01** – https://polyhaven.com/a/asphalt_01 (CC0; base color, normal, roughness and related maps).
- **Poly Haven Asphalt Track** – https://polyhaven.com/a/asphalt_track (CC0; racing-surface material).
- **ambientCG Asphalt 025 B** – https://ambientcg.com/view?id=Asphalt025B (CC0; wet road option).
- **ambientCG Asphalt 033** – https://ambientcg.com/view?id=Asphalt033 (CC0; dark urban pavement).
- **Rain-soaked asphalt PBR** – https://3d.freegameui.net/en/materials/asphalt-wet-rain-soaked-dense-graded (CC0 1.0; 2K base color, normal, roughness, metallic and AO maps).

## World and lighting direction

Neon Monsoon should retain readable daylight and a separate night grade. Night scenes should use emissive cyan/magenta/amber signage, wet-road reflections, headlight cones, restrained bloom and fog depth; avoid turning every surface into a glowing object. Day scenes need neutral sun/sky balance and material roughness so the city still reads realistically.

The destination catalogue and race-mode metadata are now represented in `RaceSystem.kt`. These are data foundations only: the dedicated Dubai/Tokyo/London/etc. road meshes, map streaming, track layouts and menu selection still need implementation.

## Integration gates

1. Build a glTF 2.0 loader that supports GLB chunks, node transforms, indexed primitives, POSITION/NORMAL/TEXCOORD_0, PBR base-color/metallic-roughness textures, emissive textures, alpha modes and embedded images.
2. Add model-space normalization and scale validation; do not stretch cars non-uniformly.
3. Preserve named wheel nodes/pivots and animate front steering + wheel spin from physics.
4. Add LODs and texture downscaling for Android; keep a small hero-car budget and profile on a real device.
5. Add visual regression screenshots for day/night, cockpit, chase and showroom views before declaring a model integrated.

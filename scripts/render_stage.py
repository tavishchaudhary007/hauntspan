"""
Hauntspan stage renderer (Blender 4.2 LTS, Cycles).

The lighting of the Home stage is ray-traced here, offline, and blended at runtime in the app.
Scene: one pendant lamp hangs from the top centre. Its cone of warm light falls on a worn red wall
and on the age painted on it in chipped off-white. Outside the light the frame is exactly black.

    blender -b -P scripts/render_stage.py -- --preview 22 --out build/stage/preview_22.png
    blender -b -P scripts/render_stage.py -- --bake [--limit 10]   # every layer, resumable
    python scripts/pack_stage.py                                  # thresholds, packs to WebP

Layers (1440 x 1500 frame, sRGB PNG, pure black world):
  base_L.png               wall, lamp shade and the lit bulb. No digits, no haze.
  crop_{l,r}_{0-9}_L.png   one digit in the left or right slot with its shadow on the wall. A crop of the
                           frame (see layout.json).
  haze_L.png               the beam only (volume scatter), half size. Digits and wall cast shadow shafts
                           into it but are invisible to the camera.
  mask_{l,r}_{0-9}.png     the digit shape, so ghosts can hide behind the digits.
  layout.json              frame size, crop rectangles, lamp, aim and glow positions in pixels.

Scene units are metres. The camera never moves. The world is black and nothing emits light except the
bulb, so nothing is visible unless light falls on it.

Font: Inter SemiBold, squeezed narrower, SIL Open Font License 1.1 (scripts/stage/fonts/Inter-OFL-LICENSE.txt).
"""
import argparse
import json
import math
import os
import sys

import bpy
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
FONT_PATH = os.path.join(HERE, "stage", "fonts", "Inter-SemiBold.ttf")

# ---- Frame: 1440 wide, as a phone's top half ------------------------------------------------
FRAME_W = 1440
FRAME_H = 1500
HAZE_SCALE_PERCENT = 50
GRID = 16                             # crop rectangles snap to this many pixels

# ---- Layout (metres). The camera looks along +Y; X is right, Z is up ------------------------
WALL_Y = 0.03                         # the wall plane, just behind the digits
DIGIT_SIZE = 3.5                      # Inter cap height is about 0.73 em, so digits are about 2.55 m
DIGIT_XSCALE = 0.78                   # squeezed, like painted stencil numerals
DIGIT_DEPTH = 0.02                    # paint and a little relief
DIGIT_BASE_Z = 0.15
SLOT_X = 0.68                         # left slot at -SLOT_X, right slot at +SLOT_X (close together)
GLYPH_HALF_WIDTH = 0.55               # widest digit, half width after squeezing
DIGIT_TOP_Z = DIGIT_BASE_Z + 2.65

LAMP_X = 0.0
LAMP_Y = -0.7
SHADE_Z = 5.15                        # centre of the dome shade
SHADE_RIM_Z = 4.90
BULB_Z = 4.86
CORD_TOP_Z = 8.0
AIM = Vector((0.0, WALL_Y, 1.6))      # the beam is aimed at the digits

CROP_SEAM_PX = 720                    # frame centre; crops overlap this by CROP_OVERLAP_PX each side
CROP_OVERLAP_PX = 12
CROP_MARGIN_PX = 24

CAMERA_DISTANCE = 14.0
CAMERA_HEIGHT = 2.925                 # level with the frame centre, so the camera looks straight on
CAMERA_TARGET_Z = 2.925
CAMERA_FOCAL_MM = 84.0                # frame is 6.0 m wide and 6.25 m tall at the wall

# ---- Light ----------------------------------------------------------------------------------
LAMP_WARM = (1.0, 0.60, 0.28)         # warm orange
LAMP_POWER_W = 2600.0
LAMP_SPOT_RAD = math.radians(62)
LAMP_SPOT_BLEND = 0.85
LAMP_SOFT_RADIUS = 0.10
BULB_EMISSION = 70.0
HAZE_DENSITY = 0.008
HAZE_ANISOTROPY = 0.40

SAMPLES_BASE = 96
SAMPLES_CROP = 64
SAMPLES_HAZE = 64
DIGIT_PASS_INDEX = 1                  # object index used for the digit masks (ghosts hide behind digits)


def parse_args():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    p = argparse.ArgumentParser()
    p.add_argument("--preview", type=int, default=None, help="age to render at full light")
    p.add_argument("--bake", action="store_true", help="render every layer (skips files that exist)")
    p.add_argument("--only", choices=["base", "crops", "haze"], default=None)
    p.add_argument("--force", action="store_true", help="re-render files that exist")
    p.add_argument("--limit", type=int, default=None, help="render at most this many files, then stop")
    p.add_argument("--out", default="build/stage/preview.png")
    p.add_argument("--out-dir", default="build/stage/raw")
    p.add_argument("--no-haze", action="store_true", help="preview without the beam haze")
    p.add_argument("--scale", type=int, default=50, help="preview: percent of 1440x1500")
    p.add_argument("--samples", type=int, default=96, help="preview samples")
    return p.parse_args(argv)


def reset_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    return bpy.context.scene


def link(obj):
    bpy.context.scene.collection.objects.link(obj)
    return obj


# ---- Materials ------------------------------------------------------------------------------
def _noise(nt, scale, detail, roughness=0.6, coord=None, mapping=None):
    n = nt.nodes.new("ShaderNodeTexNoise")
    n.inputs["Scale"].default_value = scale
    n.inputs["Detail"].default_value = detail
    n.inputs["Roughness"].default_value = roughness
    if coord is not None:
        nt.links.new(coord, n.inputs["Vector"])
    return n


def _ramp(nt, stops):
    r = nt.nodes.new("ShaderNodeValToRGB")
    r.color_ramp.elements[0].position = stops[0][0]
    r.color_ramp.elements[0].color = stops[0][1]
    r.color_ramp.elements[1].position = stops[-1][0]
    r.color_ramp.elements[1].color = stops[-1][1]
    for pos, col in stops[1:-1]:
        e = r.color_ramp.elements.new(pos)
        e.color = col
    return r


def material_wall():
    """Old red wall: blotchy colour, darker stains, fine grit. Rough, so it only shows where lit."""
    mat = bpy.data.materials.new("red_wall")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    bsdf.inputs["Roughness"].default_value = 0.78
    bsdf.inputs["Specular IOR Level"].default_value = 0.25
    coords = nt.nodes.new("ShaderNodeTexCoord")
    obj = coords.outputs["Object"]

    blotch = _noise(nt, 6.0, 6.0, 0.65, obj)            # big patches
    stain = _noise(nt, 22.0, 8.0, 0.60, obj)
    grit = _noise(nt, 55.0, 4.0, 0.55, obj)

    colour = _ramp(nt, [
        (0.25, (0.060, 0.006, 0.004, 1.0)),
        (0.50, (0.300, 0.030, 0.016, 1.0)),
        (0.80, (0.560, 0.085, 0.040, 1.0)),
    ])
    nt.links.new(blotch.outputs["Fac"], colour.inputs["Fac"])

    stain_ramp = _ramp(nt, [(0.38, (0.25, 0.25, 0.25, 1.0)), (0.62, (1.0, 1.0, 1.0, 1.0))])
    nt.links.new(stain.outputs["Fac"], stain_ramp.inputs["Fac"])
    mix = nt.nodes.new("ShaderNodeMix")
    mix.data_type = "RGBA"
    mix.blend_type = "MULTIPLY"
    mix.inputs["Factor"].default_value = 1.0
    nt.links.new(colour.outputs["Color"], mix.inputs["A"])
    nt.links.new(stain_ramp.outputs["Color"], mix.inputs["B"])
    nt.links.new(mix.outputs["Result"], bsdf.inputs["Base Color"])

    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.35
    bump.inputs["Distance"].default_value = 0.01
    nt.links.new(grit.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def material_paint():
    """Off-white paint, chipped and worn so the red wall shows through in patches."""
    mat = bpy.data.materials.new("worn_paint")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    bsdf.inputs["Roughness"].default_value = 0.72
    bsdf.inputs["Specular IOR Level"].default_value = 0.3
    coords = nt.nodes.new("ShaderNodeTexCoord")
    obj = coords.outputs["Object"]
    wear = _noise(nt, 9.0, 8.0, 0.7, obj)
    fine = _noise(nt, 60.0, 4.0, 0.6, obj)

    paint = _ramp(nt, [
        (0.36, (0.20, 0.035, 0.020, 1.0)),    # worn through to the wall colour
        (0.50, (0.78, 0.74, 0.66, 1.0)),
        (0.75, (0.90, 0.87, 0.78, 1.0)),
    ])
    nt.links.new(wear.outputs["Fac"], paint.inputs["Fac"])
    speck = _ramp(nt, [(0.40, (0.55, 0.55, 0.55, 1.0)), (0.60, (1.0, 1.0, 1.0, 1.0))])
    nt.links.new(fine.outputs["Fac"], speck.inputs["Fac"])
    mix = nt.nodes.new("ShaderNodeMix")
    mix.data_type = "RGBA"
    mix.blend_type = "MULTIPLY"
    mix.inputs["Factor"].default_value = 1.0
    nt.links.new(paint.outputs["Color"], mix.inputs["A"])
    nt.links.new(speck.outputs["Color"], mix.inputs["B"])
    nt.links.new(mix.outputs["Result"], bsdf.inputs["Base Color"])

    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.2
    bump.inputs["Distance"].default_value = 0.01
    nt.links.new(wear.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def material_housing():
    mat = bpy.data.materials.new("lamp_shade")
    mat.use_nodes = True
    mat.use_backface_culling = False
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.045, 0.048, 0.05, 1.0)
    bsdf.inputs["Metallic"].default_value = 0.85
    bsdf.inputs["Roughness"].default_value = 0.42
    return mat


def material_bulb(strength):
    mat = bpy.data.materials.new("lamp_bulb")
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()
    emit = nt.nodes.new("ShaderNodeEmission")
    emit.inputs["Color"].default_value = (*LAMP_WARM, 1.0)
    emit.inputs["Strength"].default_value = strength
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    nt.links.new(emit.outputs["Emission"], out.inputs["Surface"])
    return mat


# ---- Objects --------------------------------------------------------------------------------
def make_wall():
    bpy.ops.mesh.primitive_plane_add(size=1.0, location=(0.0, WALL_Y, 3.0))
    obj = bpy.context.active_object
    obj.name = "wall"
    obj.scale = (16.0, 16.0, 1.0)
    obj.rotation_euler = (math.radians(90.0), 0.0, 0.0)     # faces the camera (-Y)
    obj.data.materials.append(material_wall())
    return obj


def make_digit(ch, x, paint):
    curve = bpy.data.curves.new("digit_" + ch, "FONT")
    curve.body = ch
    curve.font = bpy.data.fonts.load(FONT_PATH)
    curve.size = DIGIT_SIZE
    curve.extrude = DIGIT_DEPTH / 2.0
    curve.bevel_depth = 0.004
    curve.bevel_resolution = 2
    curve.align_x = "CENTER"
    curve.align_y = "BOTTOM_BASELINE"
    curve.materials.append(paint)
    obj = bpy.data.objects.new("digit_" + ch, curve)
    link(obj)
    obj.rotation_euler = (math.radians(90.0), 0.0, 0.0)     # stand up, face the camera (-Y)
    obj.scale = (DIGIT_XSCALE, 1.0, 1.0)
    obj.location = (x, WALL_Y - DIGIT_DEPTH / 2.0, DIGIT_BASE_Z)
    return obj


def lamp_light_position():
    return Vector((LAMP_X, LAMP_Y, SHADE_RIM_Z))


def make_lamp(name, active):
    """A pendant lamp: cord, dome shade, glowing bulb and a spot light aimed at the digits.
    The shade casts no shadow, so it never blocks its own light."""
    pos = lamp_light_position()
    direction = (AIM - pos).normalized()
    quat = direction.to_track_quat("-Z", "Y")

    light_data = bpy.data.lights.new(name + "_spot", "SPOT")
    light_data.color = LAMP_WARM
    light_data.energy = LAMP_POWER_W if active else 0.0
    light_data.spot_size = LAMP_SPOT_RAD
    light_data.spot_blend = LAMP_SPOT_BLEND
    light_data.shadow_soft_size = LAMP_SOFT_RADIUS
    light = bpy.data.objects.new(name + "_spot", light_data)
    link(light)
    light.location = pos
    light.rotation_euler = quat.to_euler()

    housing_mat = material_housing()
    bpy.ops.mesh.primitive_cone_add(
        vertices=96, radius1=0.66, radius2=0.12, depth=0.52,
        end_fill_type="NOTHING", location=(LAMP_X, LAMP_Y, SHADE_Z)
    )
    shade = bpy.context.active_object
    shade.name = name + "_shade"
    bpy.ops.object.shade_smooth()
    shade.data.materials.append(housing_mat)
    shade.visible_shadow = False

    cord_len = CORD_TOP_Z - SHADE_Z
    bpy.ops.mesh.primitive_cylinder_add(
        vertices=12, radius=0.018, depth=cord_len, location=(LAMP_X, LAMP_Y, SHADE_Z + cord_len / 2.0)
    )
    cord = bpy.context.active_object
    cord.name = name + "_cord"
    cord.data.materials.append(housing_mat)

    bpy.ops.mesh.primitive_uv_sphere_add(radius=0.10, segments=32, ring_count=16, location=(LAMP_X, LAMP_Y, BULB_Z))
    bulb = bpy.context.active_object
    bulb.name = name + "_bulb"
    bpy.ops.object.shade_smooth()
    bulb.data.materials.append(material_bulb(BULB_EMISSION if active else 0.0))
    bulb.visible_shadow = False          # the bulb must never block its own light
    bulb.visible_volume_scatter = False  # only the spot cone lights the haze, so the frame stays black outside it
    return [shade, cord, bulb]


def make_camera():
    cam_data = bpy.data.cameras.new("camera")
    cam_data.lens = CAMERA_FOCAL_MM
    cam_data.sensor_width = 36.0
    cam_data.sensor_fit = "HORIZONTAL"
    cam = bpy.data.objects.new("camera", cam_data)
    link(cam)
    cam.location = (0.0, -CAMERA_DISTANCE, CAMERA_HEIGHT)
    target = Vector((0.0, 0.0, CAMERA_TARGET_Z))
    cam.rotation_euler = (target - cam.location).normalized().to_track_quat("-Z", "Y").to_euler()
    bpy.context.scene.camera = cam
    return cam


def setup_world(with_haze):
    """Pure black world. The haze exists only in the haze layer; elsewhere there is no fog at all."""
    world = bpy.data.worlds.new("black")
    world.use_nodes = True
    nt = world.node_tree
    nt.nodes.clear()
    bg = nt.nodes.new("ShaderNodeBackground")
    bg.inputs["Color"].default_value = (0.0, 0.0, 0.0, 1.0)
    bg.inputs["Strength"].default_value = 0.0
    out = nt.nodes.new("ShaderNodeOutputWorld")
    nt.links.new(bg.outputs["Background"], out.inputs["Surface"])
    if with_haze:
        haze = nt.nodes.new("ShaderNodeVolumeScatter")
        haze.inputs["Density"].default_value = HAZE_DENSITY
        haze.inputs["Anisotropy"].default_value = HAZE_ANISOTROPY
        nt.links.new(haze.outputs["Volume"], out.inputs["Volume"])
    bpy.context.scene.world = world


def build_scene(lamp_on=True, digit=None, digits_text=None, haze=False, haze_only=False):
    """digit: (slot, number) for one crop. digits_text: both digits. haze: add the beam haze.
    haze_only: render the haze layer alone (everything else invisible)."""
    scene = reset_scene()
    setup_world(haze or haze_only)
    wall = make_wall()
    paint = material_paint()
    digit_objs = []
    if digit is not None:
        slot, number = digit
        digit_objs.append(make_digit(str(number), -SLOT_X if slot == "l" else SLOT_X, paint))
    if digits_text is not None:
        digit_objs.append(make_digit(digits_text[0], -SLOT_X, paint))
        digit_objs.append(make_digit(digits_text[1], SLOT_X, paint))
    hidden = make_lamp("lamp", lamp_on)
    cam = make_camera()
    if haze_only:
        # Only the haze is wanted. Objects become holdouts: they still cast shadows into the haze and
        # hide the haze behind them, but render black (that colour comes from the base and crop layers).
        for obj in [wall] + digit_objs + hidden:
            obj.is_holdout = True
    for obj in digit_objs:
        obj.pass_index = DIGIT_PASS_INDEX
    return scene, cam


def setup_render(scene, scale, samples, glare):
    scene.render.engine = "CYCLES"
    cy = scene.cycles
    cy.device = "CPU"
    cy.samples = samples
    cy.seed = 7
    cy.use_adaptive_sampling = True
    cy.adaptive_threshold = 0.02
    cy.use_denoising = True
    cy.denoiser = "OPENIMAGEDENOISE"
    cy.max_bounces = 4
    cy.diffuse_bounces = 2
    cy.glossy_bounces = 2
    cy.transmission_bounces = 2
    cy.volume_bounces = 0
    cy.volume_step_rate = 1.5
    cy.volume_max_steps = 512
    cy.sample_clamp_indirect = 10.0
    cy.caustics_reflective = False
    cy.caustics_refractive = False

    r = scene.render
    r.resolution_x = FRAME_W
    r.resolution_y = FRAME_H
    r.resolution_percentage = scale
    r.film_transparent = False
    r.use_border = False
    r.image_settings.file_format = "PNG"
    r.image_settings.color_mode = "RGB"
    r.image_settings.color_depth = "8"
    r.image_settings.compression = 15
    r.filter_size = 1.2

    # Plain sRGB so the app can blend predictably. No filmic tone curve, no look.
    scene.view_settings.view_transform = "Standard"
    scene.view_settings.look = "None"
    scene.view_settings.exposure = 0.0
    scene.display_settings.display_device = "sRGB"

    scene.use_nodes = True
    nt = scene.node_tree
    nt.nodes.clear()
    layers = nt.nodes.new("CompositorNodeRLayers")
    comp = nt.nodes.new("CompositorNodeComposite")
    if glare:
        # A touch of glow around the bright bulb only.
        g = nt.nodes.new("CompositorNodeGlare")
        g.glare_type = "FOG_GLOW"
        g.quality = "MEDIUM"
        g.threshold = 2.0
        g.size = 7
        nt.links.new(layers.outputs["Image"], g.inputs["Image"])
        nt.links.new(g.outputs["Image"], comp.inputs["Image"])
    else:
        nt.links.new(layers.outputs["Image"], comp.inputs["Image"])


def set_border(scene, x0, y0, x1, y1):
    """Pixel rectangle (top-left origin) of the full frame to render. Output is cropped to it."""
    r = scene.render
    r.use_border = True
    r.use_crop_to_border = True
    r.border_min_x = x0 / FRAME_W
    r.border_max_x = x1 / FRAME_W
    r.border_min_y = 1.0 - y1 / FRAME_H
    r.border_max_y = 1.0 - y0 / FRAME_H


def project_px(scene, cam, co):
    """World point -> (x, y) pixels in the 1440x1500 frame, origin top-left."""
    v = world_to_camera_view(scene, cam, Vector(co))
    return v.x * FRAME_W, (1.0 - v.y) * FRAME_H


def snap_down(v):
    return int(math.floor(v / GRID) * GRID)


def snap_up(v):
    return int(math.ceil(v / GRID) * GRID)


def compute_layout(scene, cam):
    """Pixel positions the app needs: lamp, aim, the glow ellipse (sunrise) and the crop rectangles."""
    lamp = project_px(scene, cam, (LAMP_X, LAMP_Y, BULB_Z))
    aim = project_px(scene, cam, AIM)
    mid_z = (DIGIT_BASE_Z + DIGIT_TOP_Z) / 2.0
    cx, cy_ = project_px(scene, cam, (0, WALL_Y, mid_z))
    left = project_px(scene, cam, (-(SLOT_X + GLYPH_HALF_WIDTH), WALL_Y, mid_z))
    right = project_px(scene, cam, (SLOT_X + GLYPH_HALF_WIDTH, WALL_Y, mid_z))
    top = project_px(scene, cam, (0, WALL_Y, DIGIT_TOP_Z))
    bottom = project_px(scene, cam, (0, WALL_Y, DIGIT_BASE_Z))

    y0 = max(0, snap_down(top[1] - CROP_MARGIN_PX))
    y1 = min(FRAME_H, snap_up(bottom[1] + CROP_MARGIN_PX))
    x_left = max(0, snap_down(left[0] - CROP_MARGIN_PX))
    x_right = min(FRAME_W, snap_up(right[0] + CROP_MARGIN_PX))
    return {
        "frame": [FRAME_W, FRAME_H],
        "hazeScale": HAZE_SCALE_PERCENT / 100.0,
        "lamp": list(lamp),
        "aim": list(aim),
        # The sunrise glow sits on the wall around the digits. (Key kept from the old plinth layout.)
        "plinth": {
            "cx": cx, "cy": cy_,
            "rx": (right[0] - left[0]) / 2.0 * 1.15,
            "ry": (bottom[1] - top[1]) / 2.0 * 1.25,
        },
        # Left crop runs from the left edge of the number to just past the centre line, the right crop from
        # just before it to the right edge. The right crop fades in over its overlap.
        "crops": {
            "l": [x_left, y0, CROP_SEAM_PX + CROP_OVERLAP_PX, y1],
            "r": [CROP_SEAM_PX - CROP_OVERLAP_PX, y0, x_right, y1],
        },
        "overlap": CROP_OVERLAP_PX * 2,
    }


def add_mask_output(scene, directory, stem):
    """Also write a black/white mask of the digit (object index pass) next to the crop."""
    scene.view_layers[0].use_pass_object_index = True
    nt = scene.node_tree
    layers = next(n for n in nt.nodes if n.bl_idname == "CompositorNodeRLayers")
    idmask = nt.nodes.new("CompositorNodeIDMask")
    idmask.index = DIGIT_PASS_INDEX
    idmask.use_antialiasing = True
    out = nt.nodes.new("CompositorNodeOutputFile")
    out.base_path = directory
    out.format.file_format = "PNG"
    out.format.color_mode = "BW"
    out.format.color_depth = "8"
    out.file_slots[0].path = stem + "_"
    nt.links.new(layers.outputs["IndexOB"], idmask.inputs["ID value"])
    nt.links.new(idmask.outputs["Alpha"], out.inputs[0])


def finish_mask(directory, stem):
    """File Output adds the frame number (stem_0001.png). Rename it to stem.png."""
    for name in os.listdir(directory):
        if name.startswith(stem + "_") and name.endswith(".png"):
            os.replace(os.path.join(directory, name), os.path.join(directory, stem + ".png"))


# ---- Jobs -----------------------------------------------------------------------------------
def job_preview(args):
    text = "%02d" % args.preview
    scene, _ = build_scene(digits_text=text, haze=not args.no_haze)
    setup_render(scene, args.scale, args.samples, glare=True)
    render_to(scene, os.path.abspath(args.out))


RENDER_BUDGET = None   # --limit: stop after this many renders (keeps each headless run short)


def needed(path, force):
    if RENDER_BUDGET is not None and RENDER_BUDGET <= 0:
        return False
    return force or not os.path.exists(path)


def render_to(scene, path):
    global RENDER_BUDGET
    os.makedirs(os.path.dirname(path), exist_ok=True)
    scene.render.filepath = path
    bpy.ops.render.render(write_still=True)
    if RENDER_BUDGET is not None:
        RENDER_BUDGET -= 1
    print("wrote", path, flush=True)


def job_bake(args):
    out = os.path.abspath(args.out_dir)
    os.makedirs(out, exist_ok=True)

    scene, cam = build_scene()
    setup_render(scene, 100, 1, glare=False)          # sets the 1440x1500 frame used by the projection
    bpy.context.view_layer.update()                   # camera matrix must be current before projecting
    layout = compute_layout(scene, cam)
    with open(os.path.join(out, "layout.json"), "w") as f:
        json.dump(layout, f, indent=2)
    print("layout", json.dumps(layout), flush=True)

    if args.only in (None, "base"):
        path = os.path.join(out, "base_L.png")
        if needed(path, args.force):
            scene, _ = build_scene()
            setup_render(scene, 100, SAMPLES_BASE, glare=True)
            render_to(scene, path)

    if args.only in (None, "crops"):
        for slot in ("l", "r"):
            x0, y0, x1, y1 = layout["crops"][slot]
            for number in range(10):
                path = os.path.join(out, "crop_%s_%d_L.png" % (slot, number))
                mask_stem = "mask_%s_%d" % (slot, number)
                want_mask = needed(os.path.join(out, mask_stem + ".png"), args.force)
                if needed(path, args.force) or want_mask:
                    scene, _ = build_scene(digit=(slot, number))
                    setup_render(scene, 100, SAMPLES_CROP, glare=False)
                    set_border(scene, x0, y0, x1, y1)
                    if want_mask:
                        add_mask_output(scene, out, mask_stem)
                    render_to(scene, path)
                    if want_mask:
                        finish_mask(out, mask_stem)

    if args.only in (None, "haze"):
        path = os.path.join(out, "haze_L.png")
        if needed(path, args.force):
            scene, _ = build_scene(haze_only=True)
            setup_render(scene, HAZE_SCALE_PERCENT, SAMPLES_HAZE, glare=False)
            render_to(scene, path)


def main():
    global RENDER_BUDGET
    args = parse_args()
    RENDER_BUDGET = args.limit
    if args.bake:
        job_bake(args)
    else:
        args.preview = 22 if args.preview is None else args.preview
        job_preview(args)


if __name__ == "__main__":
    main()

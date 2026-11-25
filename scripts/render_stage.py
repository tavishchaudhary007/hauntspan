"""
Hauntspan stage renderer (Blender 4.2 LTS, Cycles).

The lighting of the Home stage is ray-traced here, offline, and blended at runtime in the app.

    blender -b -P scripts/render_stage.py -- --preview 21 --out build/stage/preview_21.png
    blender -b -P scripts/render_stage.py -- --bake            # every layer, resumable
    python scripts/pack_stage.py                               # corrects, thresholds, packs to WebP

Layers (1440 x 1500 frame, sRGB PNG, pure black background, one lamp lit per render):
  base_{L,R}.png            plinth, lamp housings and the lit bulb. No digits, no haze.
  crop_{l,r}_{0-9}_{L,R}.png  one digit in the left or right slot with its shadow and its reflection on
                            the plinth. Rendered as a crop of the frame (see layout.json).
  haze_{L,R}.png            the beam only (volume scatter), half size. Digits and plinth cast shadow
                            shafts into it but are invisible to the camera.
  layout.json               frame size, crop rectangles, lamp, aim and plinth positions in pixels.

Scene units are metres. The camera never moves. The world is black and nothing emits light except the
two bulbs, so nothing is visible unless light falls on it.

Font: Inter SemiBold, SIL Open Font License 1.1 (scripts/stage/fonts/Inter-OFL-LICENSE.txt).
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

# ---- Layout (metres) ------------------------------------------------------------------------
PLINTH_RADIUS = 2.04
PLINTH_HEIGHT = 0.5
DIGIT_SIZE = 2.9                      # Inter cap height is about 0.73 em, so digits are about 2.1 m
DIGIT_DEPTH = 0.30
DIGIT_BEVEL = 0.03
SLOT_X = 0.95                         # left slot at -SLOT_X, right slot at +SLOT_X
LAMP_X = 2.75
LAMP_Y = -0.4
LAMP_Z = 4.5
AIM = Vector((0.0, 0.0, 0.95))        # both beams meet on the digits
CROP_TOP_Z = 2.75                     # above the tallest digit
CROP_SEAM_PX = 720                    # frame centre; crops overlap this by CROP_OVERLAP_PX each side
CROP_OVERLAP_PX = 48
CROP_MARGIN_PX = 24

CAMERA_DISTANCE = 14.0
CAMERA_HEIGHT = 2.8
CAMERA_TARGET_Z = 1.63               # puts the plinth top at 76% of the frame height
CAMERA_FOCAL_MM = 84.0

# ---- Light ----------------------------------------------------------------------------------
LAMP_WARM = (1.0, 0.62, 0.30)         # desaturated warm orange
LAMP_POWER_W = 6500.0
LAMP_SPOT_RAD = math.radians(37)
LAMP_SPOT_BLEND = 0.40
LAMP_SOFT_RADIUS = 0.14
BULB_EMISSION = 90.0
HAZE_DENSITY = 0.007
HAZE_ANISOTROPY = 0.35

SAMPLES_BASE = 96
SAMPLES_CROP = 64
SAMPLES_HAZE = 64
DIGIT_PASS_INDEX = 1                  # object index used for the digit masks (ghosts hide behind digits)


def parse_args():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    p = argparse.ArgumentParser()
    p.add_argument("--preview", type=int, default=None, help="age to render, both lamps on")
    p.add_argument("--bake", action="store_true", help="render every layer (skips files that exist)")
    p.add_argument("--only", choices=["base", "crops", "haze"], default=None)
    p.add_argument("--force", action="store_true", help="re-render files that exist")
    p.add_argument("--limit", type=int, default=None, help="render at most this many files, then stop")
    p.add_argument("--out", default="build/stage/preview.png")
    p.add_argument("--out-dir", default="build/stage/raw")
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
def material_brushed_metal():
    mat = bpy.data.materials.new("brushed_dark_metal")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.30, 0.31, 0.33, 1.0)
    bsdf.inputs["Metallic"].default_value = 0.8
    bsdf.inputs["Roughness"].default_value = 0.42
    bsdf.inputs["Anisotropic"].default_value = 0.5

    coords = nt.nodes.new("ShaderNodeTexCoord")
    mapping = nt.nodes.new("ShaderNodeMapping")
    mapping.inputs["Scale"].default_value = (3.0, 170.0, 3.0)   # long streaks along the digit width
    noise = nt.nodes.new("ShaderNodeTexNoise")
    noise.inputs["Scale"].default_value = 1.0
    noise.inputs["Detail"].default_value = 4.0
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.10
    bump.inputs["Distance"].default_value = 0.02
    nt.links.new(coords.outputs["Object"], mapping.inputs["Vector"])
    nt.links.new(mapping.outputs["Vector"], noise.inputs["Vector"])
    nt.links.new(noise.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def material_black_gloss():
    """Glossy black, with just enough diffuse that the lit pool shows where the beams land."""
    mat = bpy.data.materials.new("plinth_black_gloss")
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.040, 0.038, 0.040, 1.0)
    bsdf.inputs["Metallic"].default_value = 0.0
    bsdf.inputs["Roughness"].default_value = 0.20
    bsdf.inputs["Specular IOR Level"].default_value = 0.9
    bsdf.inputs["Coat Weight"].default_value = 0.6
    bsdf.inputs["Coat Roughness"].default_value = 0.035
    return mat


def material_housing():
    mat = bpy.data.materials.new("lamp_housing")
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.05, 0.055, 0.06, 1.0)
    bsdf.inputs["Metallic"].default_value = 0.9
    bsdf.inputs["Roughness"].default_value = 0.38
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
def make_plinth():
    bpy.ops.mesh.primitive_cylinder_add(
        vertices=128, radius=PLINTH_RADIUS, depth=PLINTH_HEIGHT,
        location=(0, 0, -PLINTH_HEIGHT / 2.0),
    )
    obj = bpy.context.active_object
    obj.name = "plinth"
    bev = obj.modifiers.new("bevel", "BEVEL")
    bev.width = 0.05
    bev.segments = 4
    bpy.ops.object.shade_smooth()
    obj.data.materials.append(material_black_gloss())
    return obj


def make_digit(ch, x, metal):
    curve = bpy.data.curves.new("digit_" + ch, "FONT")
    curve.body = ch
    curve.font = bpy.data.fonts.load(FONT_PATH)
    curve.size = DIGIT_SIZE
    curve.extrude = DIGIT_DEPTH / 2.0
    curve.bevel_depth = DIGIT_BEVEL
    curve.bevel_resolution = 4
    curve.align_x = "CENTER"
    curve.align_y = "BOTTOM_BASELINE"
    curve.materials.append(metal)
    obj = bpy.data.objects.new("digit_" + ch, curve)
    link(obj)
    obj.rotation_euler = (math.radians(90.0), 0.0, 0.0)   # stand up, face the camera (-Y)
    obj.location = (x, 0.0, DIGIT_BEVEL)
    return obj


def lamp_position(side):
    return Vector((side * LAMP_X, LAMP_Y, LAMP_Z))


def make_lamp(side, name, active):
    """A lamp housing with a glowing bulb and a spot light, angled to the aim point.
    An inactive lamp keeps its housing but gives no light, so each render is lit by one lamp only."""
    pos = lamp_position(side)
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

    bpy.ops.mesh.primitive_cone_add(vertices=64, radius1=0.44, radius2=0.15, depth=0.58)
    housing = bpy.context.active_object
    housing.name = name + "_housing"
    housing.location = pos - direction * 0.30
    housing.rotation_euler = quat.to_euler()
    bpy.ops.object.shade_smooth()
    housing.data.materials.append(material_housing())

    bpy.ops.mesh.primitive_uv_sphere_add(radius=0.11, segments=32, ring_count=16, location=pos - direction * 0.02)
    bulb = bpy.context.active_object
    bulb.name = name + "_bulb"
    bpy.ops.object.shade_smooth()
    bulb.data.materials.append(material_bulb(BULB_EMISSION if active else 0.0))
    bulb.visible_shadow = False        # the bulb must never block its own light
    bulb.visible_volume_scatter = False  # only the spot cone lights the haze, so the frame stays black outside it
    return housing, bulb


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


def build_scene(lamps=("L", "R"), digit=None, digits_text=None, haze=False, haze_only=False):
    """lamps: which lamps give light. digit: (slot, number) for one crop. digits_text: both digits.
    haze: add the beam haze. haze_only: render the haze layer alone (everything else invisible)."""
    scene = reset_scene()
    setup_world(haze or haze_only)
    plinth = make_plinth()
    metal = material_brushed_metal()
    digit_objs = []
    if digit is not None:
        slot, number = digit
        digit_objs.append(make_digit(str(number), -SLOT_X if slot == "l" else SLOT_X, metal))
    if digits_text is not None:
        digit_objs.append(make_digit(digits_text[0], -SLOT_X, metal))
        digit_objs.append(make_digit(digits_text[1], SLOT_X, metal))
    hidden = []
    for side, tag in ((-1, "L"), (+1, "R")):
        housing, bulb = make_lamp(side, "lamp_" + tag, tag in lamps)
        hidden += [housing, bulb]
    cam = make_camera()
    if haze_only:
        # Only the haze is wanted. Objects become holdouts: they still cast shadows into the haze and
        # hide the haze behind them, but render black (that colour comes from the base and crop layers).
        for obj in [plinth] + digit_objs + hidden:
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
    cy.max_bounces = 6
    cy.diffuse_bounces = 2
    cy.glossy_bounces = 4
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
        # A touch of glow around the bright bulbs only.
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
    """Pixel positions the app needs: lamps, aim, plinth ellipse and the crop rectangles."""
    lamp_l = project_px(scene, cam, lamp_position(-1))
    lamp_r = project_px(scene, cam, lamp_position(+1))
    aim = project_px(scene, cam, AIM)
    cx, cy_ = project_px(scene, cam, (0, 0, 0))
    left = project_px(scene, cam, (-PLINTH_RADIUS, 0, 0))
    right = project_px(scene, cam, (PLINTH_RADIUS, 0, 0))
    front = project_px(scene, cam, (0, -PLINTH_RADIUS, 0))
    back = project_px(scene, cam, (0, PLINTH_RADIUS, 0))
    rim_bottom = project_px(scene, cam, (0, -PLINTH_RADIUS, -PLINTH_HEIGHT))
    top = project_px(scene, cam, (0, 0, CROP_TOP_Z))

    y0 = max(0, snap_down(top[1] - CROP_MARGIN_PX))
    y1 = min(FRAME_H, snap_up(rim_bottom[1] + CROP_MARGIN_PX))
    x_left = max(0, snap_down(left[0] - CROP_MARGIN_PX))
    x_right = min(FRAME_W, snap_up(right[0] + CROP_MARGIN_PX))
    return {
        "frame": [FRAME_W, FRAME_H],
        "hazeScale": HAZE_SCALE_PERCENT / 100.0,
        "lampLeft": list(lamp_l),
        "lampRight": list(lamp_r),
        "aim": list(aim),
        "plinth": {
            "cx": cx, "cy": cy_,
            "rx": (right[0] - left[0]) / 2.0,
            "ry": (front[1] - back[1]) / 2.0,
        },
        # Left crop runs from the plinth's left edge to just past the centre line, the right crop from
        # just before it to the plinth's right edge. The right crop fades in over its overlap.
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
    scene, _ = build_scene(lamps=("L", "R"), digits_text=text, haze=True)
    setup_render(scene, args.scale, args.samples, glare=True)
    render_to(scene, os.path.abspath(args.out))


def needed(path, force):
    global RENDER_BUDGET
    if RENDER_BUDGET is not None and RENDER_BUDGET <= 0:
        return False
    return force or not os.path.exists(path)


RENDER_BUDGET = None   # --limit: stop after this many renders (keeps each headless run short)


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

    scene, cam = build_scene(lamps=("L", "R"))
    setup_render(scene, 100, 1, glare=False)          # sets the 1440x1500 frame used by the projection
    bpy.context.view_layer.update()                   # camera matrix must be current before projecting
    layout = compute_layout(scene, cam)
    with open(os.path.join(out, "layout.json"), "w") as f:
        json.dump(layout, f, indent=2)
    print("layout", json.dumps(layout), flush=True)

    if args.only in (None, "base"):
        for tag in ("L", "R"):
            path = os.path.join(out, "base_%s.png" % tag)
            if needed(path, args.force):
                scene, _ = build_scene(lamps=(tag,))
                setup_render(scene, 100, SAMPLES_BASE, glare=True)
                render_to(scene, path)

    if args.only in (None, "crops"):
        for slot in ("l", "r"):
            x0, y0, x1, y1 = layout["crops"][slot]
            for number in range(10):
                for tag in ("L", "R"):
                    path = os.path.join(out, "crop_%s_%d_%s.png" % (slot, number, tag))
                    mask_stem = "mask_%s_%d" % (slot, number)
                    want_mask = tag == "L" and needed(os.path.join(out, mask_stem + ".png"), args.force)
                    if needed(path, args.force) or want_mask:
                        scene, _ = build_scene(lamps=(tag,), digit=(slot, number))
                        setup_render(scene, 100, SAMPLES_CROP, glare=False)
                        set_border(scene, x0, y0, x1, y1)
                        if want_mask:
                            add_mask_output(scene, out, mask_stem)
                        render_to(scene, path)
                        if want_mask:
                            finish_mask(out, mask_stem)

    if args.only in (None, "haze"):
        for tag in ("L", "R"):
            path = os.path.join(out, "haze_%s.png" % tag)
            if needed(path, args.force):
                scene, _ = build_scene(lamps=(tag,), haze_only=True)
                setup_render(scene, HAZE_SCALE_PERCENT, SAMPLES_HAZE, glare=False)
                render_to(scene, path)


def main():
    global RENDER_BUDGET
    args = parse_args()
    RENDER_BUDGET = args.limit
    if args.bake:
        job_bake(args)
    else:
        args.preview = 21 if args.preview is None else args.preview
        job_preview(args)


if __name__ == "__main__":
    main()

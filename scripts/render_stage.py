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
    p.add_argument("--scene", choices=["lamps", "pumpkin"], default="lamps")
    p.add_argument("--left", type=float, default=1.0, help="pumpkin scene: left candle level 0-1")
    p.add_argument("--right", type=float, default=1.0, help="pumpkin scene: right candle level 0-1")
    p.add_argument("--digits", default="0123456789", help="pumpkin bake: which digits to bake")
    p.add_argument("--bake-scale", type=int, default=100, help="pumpkin bake: percent of 1440x1500")
    p.add_argument("--bake-samples", type=int, default=96, help="pumpkin bake: samples per layer")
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


def setup_render(scene, scale, samples, glare, desat=1.0):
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
    final = nt.nodes.new("CompositorNodeComposite")
    src = layers.outputs["Image"]
    if glare:
        # A touch of glow around the bright bulbs only.
        g = nt.nodes.new("CompositorNodeGlare")
        g.glare_type = "FOG_GLOW"
        g.quality = "MEDIUM"
        g.threshold = 2.0
        g.size = 7
        nt.links.new(src, g.inputs["Image"])
        src = g.outputs["Image"]
    if desat != 1.0:
        # Grade in the bake, not at runtime: mix the image with its own grey (0.7 = 30% desaturated).
        # The Hue/Sat node shifted orange to pink here, so it is not used.
        # The mix runs in gamma space: in linear light, greying orange turns it salmon-pink.
        enc = nt.nodes.new("CompositorNodeGamma")
        enc.inputs["Gamma"].default_value = 1.0 / 2.2
        nt.links.new(src, enc.inputs["Image"])
        grey = nt.nodes.new("CompositorNodeRGBToBW")
        nt.links.new(enc.outputs[0], grey.inputs[0])
        mix = nt.nodes.new("CompositorNodeMixRGB")
        mix.blend_type = "MIX"
        mix.inputs[0].default_value = 1.0 - desat
        nt.links.new(enc.outputs[0], mix.inputs[1])
        nt.links.new(grey.outputs[0], mix.inputs[2])
        dec = nt.nodes.new("CompositorNodeGamma")
        dec.inputs["Gamma"].default_value = 2.2
        nt.links.new(mix.outputs[0], dec.inputs["Image"])
        src = dec.outputs[0]
    nt.links.new(src, final.inputs["Image"])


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


# ---- Pumpkin scene (AC-12) ------------------------------------------------------------------
# A levitating carved pumpkin on old wet stone, two candles, an inner glow. Layers are named so more
# elements can be added: add a make_*() function and call it from build_pumpkin_scene().
PUMPKIN_R = 1.2
PUMPKIN_Z = 1.45                      # centre height; the bottom floats about 0.4 m above the stone
PUMPKIN_DESAT = 0.70                  # about 30% desaturation, done in the compositor
CARVE_SIZE = 1.35
CARVE_SLOT_X = 0.50
CARVE_DEPTH = 0.35                    # half the cutter thickness
SHELL_THICKNESS = 0.10
CANDLE_X = 2.1
CANDLE_Y = -1.6
CANDLE_H = 0.8
CANDLE_COLOR = (1.0, 0.56, 0.24)
CANDLE_POWER_W = 50.0
FLAME_EMISSION = 40.0
GLOW_COLOR = (1.0, 0.40, 0.06)
GLOW_POWER_W = 70.0
COLD_FILL_COLOR = (0.45, 0.80, 1.0)
COLD_FILL_POWER_W = 35.0
STONE_RADIUS = 3.4
LEVEL_FLOOR = 0.04                    # a snuffed candle keeps this much


def _ramp(nt, stops):
    node = nt.nodes.new("ShaderNodeValToRGB")
    ramp = node.color_ramp
    while len(ramp.elements) > len(stops):
        ramp.elements.remove(ramp.elements[-1])
    while len(ramp.elements) < len(stops):
        ramp.elements.new(0.5)
    for el, (pos, col) in zip(ramp.elements, stops):
        el.position = pos
        el.color = col
    return node


def material_pumpkin():
    mat = bpy.data.materials.new("pumpkin_rotting")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    coords = nt.nodes.new("ShaderNodeTexCoord")
    noise = nt.nodes.new("ShaderNodeTexNoise")
    noise.inputs["Scale"].default_value = 2.6
    noise.inputs["Detail"].default_value = 8.0
    noise.inputs["Roughness"].default_value = 0.6
    nt.links.new(coords.outputs["Object"], noise.inputs["Vector"])
    # dark mould and rot in patches, burnt orange skin elsewhere
    colour = _ramp(nt, [
        (0.00, (0.020, 0.024, 0.014, 1)),
        (0.40, (0.030, 0.030, 0.016, 1)),
        (0.52, (0.70, 0.14, 0.004, 1)),
        (1.00, (0.90, 0.24, 0.01, 1)),
    ])
    nt.links.new(noise.outputs["Fac"], colour.inputs["Fac"])
    nt.links.new(colour.outputs["Color"], bsdf.inputs["Base Color"])
    rough = _ramp(nt, [(0.0, (0.80, 0.80, 0.80, 1)), (0.5, (0.45, 0.45, 0.45, 1)), (1.0, (0.35, 0.35, 0.35, 1))])
    nt.links.new(noise.outputs["Fac"], rough.inputs["Fac"])
    nt.links.new(rough.outputs["Color"], bsdf.inputs["Roughness"])
    skin = nt.nodes.new("ShaderNodeTexNoise")
    skin.inputs["Scale"].default_value = 45.0
    skin.inputs["Detail"].default_value = 6.0
    nt.links.new(coords.outputs["Object"], skin.inputs["Vector"])
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.35
    bump.inputs["Distance"].default_value = 0.02
    nt.links.new(skin.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    bsdf.inputs["Subsurface Weight"].default_value = 0.0
    bsdf.inputs["Subsurface Radius"].default_value = (1.0, 0.3, 0.1)
    return mat


def material_stem():
    mat = bpy.data.materials.new("pumpkin_stem")
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.10, 0.09, 0.04, 1)
    bsdf.inputs["Roughness"].default_value = 0.8
    return mat


def material_wet_stone():
    mat = bpy.data.materials.new("old_wet_stone")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    coords = nt.nodes.new("ShaderNodeTexCoord")
    vor = nt.nodes.new("ShaderNodeTexVoronoi")
    vor.feature = "DISTANCE_TO_EDGE"
    vor.inputs["Scale"].default_value = 1.1
    nt.links.new(coords.outputs["Object"], vor.inputs["Vector"])
    crack = _ramp(nt, [(0.0, (0, 0, 0, 1)), (0.04, (1, 1, 1, 1))])      # 0 in a crack, 1 on a slab
    nt.links.new(vor.outputs["Distance"], crack.inputs["Fac"])
    grain = nt.nodes.new("ShaderNodeTexNoise")
    grain.inputs["Scale"].default_value = 9.0
    grain.inputs["Detail"].default_value = 8.0
    nt.links.new(coords.outputs["Object"], grain.inputs["Vector"])
    tone = _ramp(nt, [(0.0, (0.012, 0.013, 0.015, 1)), (1.0, (0.060, 0.062, 0.066, 1))])
    nt.links.new(grain.outputs["Fac"], tone.inputs["Fac"])
    mix = nt.nodes.new("ShaderNodeMix")
    mix.data_type = "RGBA"
    mix.inputs[6].default_value = (0.002, 0.002, 0.003, 1)               # crack colour
    nt.links.new(crack.outputs["Color"], mix.inputs[0])
    nt.links.new(tone.outputs["Color"], mix.inputs[7])
    nt.links.new(mix.outputs[2], bsdf.inputs["Base Color"])
    wet = _ramp(nt, [(0.0, (0.55, 0.55, 0.55, 1)), (1.0, (0.22, 0.22, 0.22, 1))])
    nt.links.new(grain.outputs["Fac"], wet.inputs["Fac"])
    nt.links.new(wet.outputs["Color"], bsdf.inputs["Roughness"])
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.6
    bump.inputs["Distance"].default_value = 0.05
    nt.links.new(crack.outputs["Color"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def material_wax():
    mat = bpy.data.materials.new("candle_wax")
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.40, 0.36, 0.28, 1)
    bsdf.inputs["Roughness"].default_value = 0.5
    bsdf.inputs["Subsurface Weight"].default_value = 0.3
    return mat


def material_flame(strength):
    mat = bpy.data.materials.new("candle_flame")
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()
    emit = nt.nodes.new("ShaderNodeEmission")
    emit.inputs["Color"].default_value = (*CANDLE_COLOR, 1.0)
    emit.inputs["Strength"].default_value = strength
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    nt.links.new(emit.outputs["Emission"], out.inputs["Surface"])
    return mat


def make_pumpkin_body():
    """Ridged, slightly sagging pumpkin shell with a stem. Returns the shell object."""
    bpy.ops.mesh.primitive_uv_sphere_add(segments=128, ring_count=64, radius=1.0)
    obj = bpy.context.active_object
    obj.name = "pumpkin"
    for v in obj.data.vertices:
        x, y, z = v.co
        phi = math.atan2(y, x)
        rho = math.hypot(x, y)
        ridge = 1.0 + 0.055 * math.cos(12.0 * phi) * rho + 0.03 * math.sin(2.3 * z + 1.0)
        if z > 0.8:
            z -= 0.18 * ((z - 0.8) / 0.2) ** 2          # stem dimple
        if z < -0.7:
            z = -0.7 + (z + 0.7) * 0.55                 # sagging, flattened underside
        v.co = (x * ridge * PUMPKIN_R, y * ridge * PUMPKIN_R * 0.95, z * PUMPKIN_R * 0.86)
    obj.location = (0.0, 0.0, PUMPKIN_Z)
    bpy.ops.object.shade_smooth()
    obj.data.materials.append(material_pumpkin())
    shell = obj.modifiers.new("shell", "SOLIDIFY")
    shell.thickness = SHELL_THICKNESS
    shell.offset = -1.0

    top = PUMPKIN_Z + PUMPKIN_R * 0.86 * 0.82
    bpy.ops.mesh.primitive_cone_add(vertices=24, radius1=0.15, radius2=0.09, depth=0.38,
                                    location=(0.03, 0.0, top + 0.12), rotation=(math.radians(10), 0, math.radians(20)))
    stem = bpy.context.active_object
    stem.name = "pumpkin_stem"
    bpy.ops.object.shade_smooth()
    stem.data.materials.append(material_stem())
    return obj


def carve_age(pumpkin, text):
    """Cut the two digits through the front of the shell. The cutters stay in the scene, hidden."""
    font = bpy.data.fonts.load(FONT_PATH)
    for i, ch in enumerate(text):
        curve = bpy.data.curves.new("carve_" + ch + str(i), "FONT")
        curve.body = ch
        curve.font = font
        curve.size = CARVE_SIZE
        curve.extrude = CARVE_DEPTH
        curve.align_x = "CENTER"
        curve.align_y = "CENTER"
        cutter = bpy.data.objects.new("carve_%d" % i, curve)
        link(cutter)
        cutter.rotation_euler = (math.radians(90.0), 0.0, 0.0)
        cutter.location = ((-CARVE_SLOT_X if i == 0 else CARVE_SLOT_X), -1.0, PUMPKIN_Z + 0.05)
        bpy.context.view_layer.objects.active = cutter
        cutter.select_set(True)
        bpy.ops.object.convert(target="MESH")
        cutter.hide_render = True
        mod = pumpkin.modifiers.new("carve_%d" % i, "BOOLEAN")
        mod.operation = "DIFFERENCE"
        mod.solver = "EXACT"
        mod.object = cutter


def make_candle(side, name, level):
    x = side * CANDLE_X
    bpy.ops.mesh.primitive_cylinder_add(vertices=48, radius=0.14, depth=CANDLE_H, location=(x, CANDLE_Y, CANDLE_H / 2.0))
    wax = bpy.context.active_object
    wax.name = name + "_wax"
    bpy.ops.object.shade_smooth()
    wax.data.materials.append(material_wax())
    flame_z = CANDLE_H + 0.12
    bpy.ops.mesh.primitive_uv_sphere_add(radius=1.0, segments=24, ring_count=16, location=(x, CANDLE_Y, flame_z))
    flame = bpy.context.active_object
    flame.name = name + "_flame"
    flame.scale = (0.045, 0.045, 0.12)
    flame.data.materials.append(material_flame(FLAME_EMISSION * max(level, LEVEL_FLOOR)))
    flame.visible_shadow = False
    data = bpy.data.lights.new(name + "_light", "POINT")
    data.color = CANDLE_COLOR
    data.energy = CANDLE_POWER_W * max(level, LEVEL_FLOOR)
    data.shadow_soft_size = 0.04
    light = bpy.data.objects.new(name + "_light", data)
    link(light)
    light.location = (x, CANDLE_Y, flame_z)


def make_inner_glow(level):
    data = bpy.data.lights.new("inner_glow", "POINT")
    data.color = GLOW_COLOR
    data.energy = GLOW_POWER_W * max(level, LEVEL_FLOOR)
    data.shadow_soft_size = 0.1
    light = bpy.data.objects.new("inner_glow", data)
    link(light)
    light.location = (0.0, -0.1, PUMPKIN_Z)


def make_stone():
    bpy.ops.mesh.primitive_cylinder_add(vertices=128, radius=STONE_RADIUS, depth=0.4, location=(0, 0, -0.2))
    obj = bpy.context.active_object
    obj.name = "stone"
    bpy.ops.object.shade_smooth()
    obj.data.materials.append(material_wet_stone())
    return obj


def make_low_fog():
    """Patchy fog that pools low over the stone. A volume box with noise-driven density."""
    bpy.ops.mesh.primitive_cube_add(size=2.0, location=(0, 0, 0.45))
    box = bpy.context.active_object
    box.name = "low_fog"
    box.scale = (3.6, 3.0, 0.45)
    mat = bpy.data.materials.new("low_fog")
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()
    coords = nt.nodes.new("ShaderNodeTexCoord")
    noise = nt.nodes.new("ShaderNodeTexNoise")
    noise.inputs["Scale"].default_value = 1.8
    noise.inputs["Detail"].default_value = 4.0
    nt.links.new(coords.outputs["Object"], noise.inputs["Vector"])
    patch = _ramp(nt, [(0.45, (0, 0, 0, 1)), (0.75, (1, 1, 1, 1))])
    nt.links.new(noise.outputs["Fac"], patch.inputs["Fac"])
    scale = nt.nodes.new("ShaderNodeMath")
    scale.operation = "MULTIPLY"
    scale.inputs[1].default_value = 0.30
    sepz = nt.nodes.new("ShaderNodeSeparateXYZ")
    nt.links.new(coords.outputs["Object"], sepz.inputs["Vector"])
    fall = _ramp(nt, [(0.0, (1, 1, 1, 1)), (1.0, (0, 0, 0, 1))])   # thick at the floor, none at the top
    remap = nt.nodes.new("ShaderNodeMapRange")
    remap.inputs["From Min"].default_value = -1.0
    nt.links.new(sepz.outputs["Z"], remap.inputs["Value"])
    nt.links.new(remap.outputs["Result"], fall.inputs["Fac"])
    both = nt.nodes.new("ShaderNodeMath")
    both.operation = "MULTIPLY"
    nt.links.new(patch.outputs["Color"], both.inputs[0])
    nt.links.new(fall.outputs["Color"], both.inputs[1])
    nt.links.new(both.outputs["Value"], scale.inputs[0])
    vol = nt.nodes.new("ShaderNodeVolumeScatter")
    vol.inputs["Anisotropy"].default_value = 0.3
    nt.links.new(scale.outputs["Value"], vol.inputs["Density"])
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    nt.links.new(vol.outputs["Volume"], out.inputs["Volume"])
    box.data.materials.append(mat)
    return box


def make_cold_fill():
    """A faint cyan spot on the pumpkin so shadows near lit areas fall to cold cyan-black."""
    data = bpy.data.lights.new("cold_fill", "SPOT")
    data.color = COLD_FILL_COLOR
    data.energy = COLD_FILL_POWER_W
    data.spot_size = math.radians(34)
    data.spot_blend = 1.0
    data.shadow_soft_size = 1.0
    light = bpy.data.objects.new("cold_fill", data)
    link(light)
    light.location = (0.0, -8.0, 5.0)
    aim = Vector((0.0, 0.0, PUMPKIN_Z)) - light.location
    light.rotation_euler = aim.normalized().to_track_quat("-Z", "Y").to_euler()


def build_rotten_pumpkin_scene(age_text, left_level, right_level):
    """left_level and right_level are the candle flicker levels (0-1). The inner glow follows their average."""
    scene = reset_scene()
    setup_world(False)
    make_stone()
    pumpkin = make_pumpkin_body()
    carve_age(pumpkin, age_text)
    make_candle(-1, "candle_L", left_level)
    make_candle(+1, "candle_R", right_level)
    make_inner_glow((left_level + right_level) / 2.0)
    make_cold_fill()
    fog = make_low_fog()
    # Keep the fog under the floating pumpkin: where the box cut through it, it drew a hard line.
    fog.location = (0.0, -1.0, 0.11)
    fog.scale = (5.5, 4.0, 0.10)
    cam = make_camera()
    return scene, cam


# ---- Carved jack-o-lantern, studio look (AC-12) ---------------------------------------------
# Matches the user's reference picture: glossy orange pumpkin on a mauve floor, dark purple backdrop,
# "21" carved through the wall and lit from inside. Scene scale is about 7x real size (2.1 m radius
# stands for a 30 cm pumpkin). Light groups: inner_glow (driven by the bad-night flicker), key, fill.
# More elements later: add a make_*() and call it in build_pumpkin_scene().
PK_FONT_PATH = os.path.join(HERE, "stage", "fonts", "Nunito-Black.ttf")   # OFL, rounded bold
CLEAN_R = 2.1
CLEAN_ZSCALE = 0.93                   # slightly wider than tall
CLEAN_RIDGES = 16
CLEAN_RIDGE_DEPTH = 0.085             # deep, even ribs
CLEAN_SHELL = 0.18                    # about 2.5 cm at real scale
CLEAN_CUT_BEVEL = 0.025
CLEAN_CARVE_SIZE = 3.25
CLEAN_CARVE_GAP = 0.06
CLEAN_CARVE_Y = -1.8
CLEAN_CARVE_SHIFT_X = 0.0
CLEAN_CARVE_LIFT = 0.0
CLEAN_CARVE_DEPTH = 0.6
CORE_INSET = 0.17                     # the glowing core is this much thinner than the cut, so the cut colour shows as a border
CORE_Y = -1.72                        # just behind the inside of the wall
CORE_STRENGTH = 2.6                   # bright, with bloom, like pk_clean8
PUMPKIN_LIFT = 0.0                    # levitation switched off: the pumpkin rests on the floor
CANDLE_TEMP_K = 1900.0
INNER_POWER_W = 40.0
KEY_POWER_W = 1900.0
FILL_POWER_W = 700.0
CLEAN_DESAT = 1.0                     # no horror grade for this look
PK_CAMERA = dict(distance=11.2, height=2.6, target=1.98, focal=80.0)
SKIN_MID = (0.55, 0.075, 0.0)       # linear; renders near #BC4406
SKIN_EDGE = (0.30, 0.034, 0.0)
FLESH = (1.0, 0.70, 0.08)
BACKDROP_TOP = (0.022, 0.0093, 0.027)     # #29182E
BACKDROP_LOW = (0.040, 0.016, 0.034)
FLOOR = (0.075, 0.028, 0.042)             # near #492A34 once lit


def pumpkin_z():
    """Centre height, so the bottom touches the floor (plus the switched-off lift)."""
    return CLEAN_R * CLEAN_ZSCALE * 0.97 + PUMPKIN_LIFT


def blackbody_light(name, kind, power, temp_k):
    data = bpy.data.lights.new(name, kind)
    data.energy = power
    data.use_nodes = True
    nt = data.node_tree
    bb = nt.nodes.new("ShaderNodeBlackbody")
    bb.inputs["Temperature"].default_value = temp_k
    nt.links.new(bb.outputs["Color"], nt.nodes.get("Emission").inputs["Color"])
    obj = bpy.data.objects.new(name, data)
    link(obj)
    return obj


def material_pumpkin_skin():
    mat = bpy.data.materials.new("pumpkin_skin")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    coords = nt.nodes.new("ShaderNodeTexCoord")
    noise = nt.nodes.new("ShaderNodeTexNoise")
    noise.inputs["Scale"].default_value = 1.4
    noise.inputs["Detail"].default_value = 2.0
    nt.links.new(coords.outputs["Object"], noise.inputs["Vector"])
    ramp = _ramp(nt, [(0.3, (*SKIN_EDGE, 1)), (0.7, (*SKIN_MID, 1))])
    nt.links.new(noise.outputs["Fac"], ramp.inputs["Fac"])
    ao = nt.nodes.new("ShaderNodeAmbientOcclusion")      # deeper colour in the grooves
    ao.inputs["Distance"].default_value = 0.35
    nt.links.new(ramp.outputs["Color"], ao.inputs["Color"])
    nt.links.new(ao.outputs["Color"], bsdf.inputs["Base Color"])
    bsdf.inputs["Roughness"].default_value = 0.40
    bsdf.inputs["Subsurface Weight"].default_value = 0.12   # glows around the cuts
    bsdf.inputs["Subsurface Radius"].default_value = (1.0, 0.25, 0.05)
    bsdf.inputs["Subsurface Scale"].default_value = 0.06
    skin = nt.nodes.new("ShaderNodeTexNoise")
    skin.inputs["Scale"].default_value = 70.0
    skin.inputs["Detail"].default_value = 3.0
    nt.links.new(coords.outputs["Object"], skin.inputs["Vector"])
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.04
    bump.inputs["Distance"].default_value = 0.01
    nt.links.new(skin.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def material_flesh():
    """Inside of the shell and the cut walls: pale yellow-orange, a little rough. Not emissive."""
    mat = bpy.data.materials.new("pumpkin_flesh")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    coords = nt.nodes.new("ShaderNodeTexCoord")
    noise = nt.nodes.new("ShaderNodeTexNoise")
    noise.inputs["Scale"].default_value = 30.0
    noise.inputs["Detail"].default_value = 4.0
    nt.links.new(coords.outputs["Object"], noise.inputs["Vector"])
    ramp = _ramp(nt, [(0.0, (FLESH[0], FLESH[1] * 0.85, FLESH[2], 1)), (1.0, (*FLESH, 1))])
    nt.links.new(noise.outputs["Fac"], ramp.inputs["Fac"])
    nt.links.new(ramp.outputs["Color"], bsdf.inputs["Base Color"])
    bsdf.inputs["Roughness"].default_value = 0.6
    return mat


def material_stem_fibrous():
    mat = bpy.data.materials.new("pumpkin_stem")
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    coords = nt.nodes.new("ShaderNodeTexCoord")
    mapping = nt.nodes.new("ShaderNodeMapping")
    mapping.inputs["Scale"].default_value = (16.0, 16.0, 1.0)   # long fibres along the stem
    nt.links.new(coords.outputs["Object"], mapping.inputs["Vector"])
    fib = nt.nodes.new("ShaderNodeTexNoise")
    fib.inputs["Scale"].default_value = 5.0
    fib.inputs["Detail"].default_value = 10.0
    nt.links.new(mapping.outputs["Vector"], fib.inputs["Vector"])
    ramp = _ramp(nt, [(0.0, (0.05, 0.018, 0.004, 1)), (1.0, (0.20, 0.075, 0.018, 1))])
    nt.links.new(fib.outputs["Fac"], ramp.inputs["Fac"])
    nt.links.new(ramp.outputs["Color"], bsdf.inputs["Base Color"])
    bsdf.inputs["Roughness"].default_value = 0.55
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = 0.6
    bump.inputs["Distance"].default_value = 0.03
    nt.links.new(fib.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])
    return mat


def make_pumpkin_shell():
    """Hollow, evenly ribbed pumpkin (Solidify shell) with a thick stem leaning right."""
    cz = pumpkin_z()
    bpy.ops.mesh.primitive_uv_sphere_add(segments=192, ring_count=96, radius=1.0)
    obj = bpy.context.active_object
    obj.name = "pumpkin"
    for v in obj.data.vertices:
        x, y, z = v.co
        phi = math.atan2(y, x)
        rho = math.hypot(x, y)
        groove = (1.0 - abs(math.cos(CLEAN_RIDGES * 0.5 * phi))) ** 1.1
        ridge = 1.0 - CLEAN_RIDGE_DEPTH * rho * groove
        if z > 0.75:
            z -= 0.20 * ((z - 0.75) / 0.25) ** 2         # stem dimple
        if z < -0.75:
            z += 0.07 * ((-0.75 - z) / 0.25) ** 2        # flatter base
        v.co = (x * ridge * CLEAN_R, y * ridge * CLEAN_R, z * CLEAN_R * CLEAN_ZSCALE)
    obj.location = (0.0, 0.0, cz)
    bpy.ops.object.shade_smooth()
    obj.data.materials.append(material_pumpkin_skin())
    obj.data.materials.append(material_flesh())
    shell = obj.modifiers.new("shell", "SOLIDIFY")
    shell.thickness = CLEAN_SHELL
    shell.offset = -1.0
    shell.material_offset = 1
    shell.material_offset_rim = 1

    top = cz + CLEAN_R * CLEAN_ZSCALE * 0.75
    cd = bpy.data.curves.new("stem", "CURVE")
    cd.dimensions = "3D"
    sp = cd.splines.new("BEZIER")
    sp.bezier_points.add(3)
    pts = [(0, 0, 0), (0.02, 0.0, 0.40), (0.18, 0.0, 0.78), (0.52, 0.0, 0.98)]
    for bp, co, rad in zip(sp.bezier_points, pts, (1.45, 1.0, 0.85, 0.75)):
        bp.co = co
        bp.radius = rad
        bp.handle_left_type = "AUTO"
        bp.handle_right_type = "AUTO"
    cd.bevel_depth = 0.36
    cd.bevel_resolution = 8
    cd.use_fill_caps = True
    cd.materials.append(material_stem_fibrous())
    stem = bpy.data.objects.new("pumpkin_stem", cd)
    link(stem)
    stem.location = (0.0, 0.0, top - 0.15)
    return obj


def material_core_glow(color, strength, opacity):
    """One see-through glow layer. Stacked layers add up, so the glow fades softly toward the border."""
    mat = bpy.data.materials.new("digit_core_glow")
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()
    emit = nt.nodes.new("ShaderNodeEmission")
    emit.inputs["Color"].default_value = (*color, 1.0)
    emit.inputs["Strength"].default_value = strength
    clear = nt.nodes.new("ShaderNodeBsdfTransparent")
    # Add, not mix: each layer only adds light and dims nothing behind it.
    emit.inputs["Strength"].default_value = strength * opacity
    mix = nt.nodes.new("ShaderNodeAddShader")
    nt.links.new(clear.outputs["BSDF"], mix.inputs[0])
    nt.links.new(emit.outputs["Emission"], mix.inputs[1])
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    return mat


# Glow layers, outside to inside: (inset from the cut edge in m, colour, strength). The outer ones are
# close to the cut's own orange, the inner ones hot pale yellow, so the digit fades from the border inward.
def _core_layers(count=9, inner=0.17):
    """Evenly spaced layers, outside to inside. The colour runs from the cut's own orange to hot
    yellow and the strength rises, so the digit fades smoothly from its border into a bright core."""
    layers = []
    for n in range(count):
        k = n / (count - 1)
        inset = 0.015 + (inner - 0.015) * k
        color = (1.0, 0.56 + 0.30 * k, 0.02 + 0.16 * k * k)
        layers.append((inset, color, 0.25 + 1.6 * k * k))
    return tuple(layers)


CORE_LAYERS = _core_layers()
CORE_OPACITY = 0.30


def make_digit_core(ch, font, x, cz, level):
    """Stacked, thinner copies of the digit just behind the cut, glowing. Part of the inner glow group."""
    for n, (inset, color, strength) in enumerate(CORE_LAYERS):
        curve = bpy.data.curves.new("core_%s_%d" % (ch, n), "FONT")
        curve.body = ch
        curve.font = font
        curve.size = CLEAN_CARVE_SIZE
        curve.offset = -inset
        curve.align_x = "CENTER"
        curve.align_y = "CENTER"
        curve.materials.append(material_core_glow(color, strength * max(level, LEVEL_FLOOR), CORE_OPACITY))
        core = bpy.data.objects.new("core_%s_%d" % (ch, n), curve)
        link(core)
        core.rotation_euler = (math.radians(90.0), 0.0, 0.0)
        core.location = (x, CORE_Y + 0.005 * n, cz)     # inner layers sit a touch further back
        core.visible_shadow = False          # the inside light still reaches the cut walls
        core.pass_index = DIGIT_PASS_INDEX   # digit masks (ghosts hide behind digits; crop blend region)
        core.visible_diffuse = False         # it does not light the border, so the border keeps its colour
        core.visible_glossy = False
        core.visible_transmission = False


_DIGIT_EXTENTS = None


def digit_extents():
    """Local x extent of each digit 0-9 at carving size, read once from the font."""
    global _DIGIT_EXTENTS
    if _DIGIT_EXTENTS is None:
        font = bpy.data.fonts.load(PK_FONT_PATH)
        ext = {}
        for d in "0123456789":
            curve = bpy.data.curves.new("measure_" + d, "FONT")
            curve.body = d
            curve.font = font
            curve.size = CLEAN_CARVE_SIZE
            curve.align_x = "CENTER"
            curve.align_y = "CENTER"
            obj = bpy.data.objects.new("measure_" + d, curve)
            link(obj)
            bpy.context.view_layer.update()
            xs = [c[0] for c in obj.bound_box]
            ext[d] = (min(xs), max(xs))
            bpy.data.objects.remove(obj)
        _DIGIT_EXTENTS = ext
    return _DIGIT_EXTENTS


def slot_x(slot, ch):
    """Object x for digit ch in slot "l" or "r": edges sit CLEAN_CARVE_GAP / 2 from the middle."""
    lo, hi = digit_extents()[ch]
    half = CLEAN_CARVE_GAP / 2.0
    return (-half - hi) if slot == "l" else (half - lo)


def carve_digits(pumpkin, text, level=1.0):
    """text is the age ("21"), or a dict {"l": "2"} / {"r": "1"} for a single-slot bake crop."""
    slots = text if isinstance(text, dict) else {"l": text[0], "r": text[1]}
    if not slots:
        return
    """Cut each digit through the real wall with its own boolean. Cut walls take the flesh material."""
    cz = pumpkin_z()
    bpy.ops.object.select_all(action="DESELECT")
    bpy.context.view_layer.objects.active = pumpkin
    pumpkin.select_set(True)
    bpy.ops.object.modifier_apply(modifier="shell")
    font = bpy.data.fonts.load(PK_FONT_PATH)
    flesh = material_flesh()
    cutters = []
    for i, (slot, ch) in enumerate(sorted(slots.items())):
        curve = bpy.data.curves.new("carve_%s%d" % (ch, i), "FONT")
        curve.body = ch
        curve.font = font
        curve.size = CLEAN_CARVE_SIZE
        curve.extrude = CLEAN_CARVE_DEPTH
        curve.align_x = "CENTER"
        curve.align_y = "CENTER"
        cutter = bpy.data.objects.new("carve_%d" % i, curve)
        link(cutter)
        cutter["ch"] = ch
        cutter["slot"] = slot
        cutter.rotation_euler = (math.radians(90.0), 0.0, 0.0)
        bpy.ops.object.select_all(action="DESELECT")
        bpy.context.view_layer.objects.active = cutter
        cutter.select_set(True)
        bpy.ops.object.convert(target="MESH")
        # Glyph outlines overlap, which makes the EXACT boolean drop the whole pumpkin.
        # A voxel remesh turns the cutter into one clean closed solid.
        rem = cutter.modifiers.new("remesh", "REMESH")
        rem.mode = "VOXEL"
        rem.voxel_size = 0.012
        bpy.ops.object.modifier_apply(modifier=rem.name)
        cutter.data.materials.clear()
        cutter.data.materials.append(flesh)
        xs = [v.co.x for v in cutter.data.vertices]
        cutters.append((cutter, min(xs), max(xs)))
    for cutter, lo, hi in cutters:
        cutter.location = (slot_x(cutter["slot"], cutter["ch"]) + CLEAN_CARVE_SHIFT_X, CLEAN_CARVE_Y, cz + CLEAN_CARVE_LIFT)
        make_digit_core(cutter["ch"], font, cutter.location.x, cz + CLEAN_CARVE_LIFT, level)
        cutter.hide_render = True
        mod = pumpkin.modifiers.new(cutter.name, "BOOLEAN")
        mod.operation = "DIFFERENCE"
        mod.solver = "EXACT"
        mod.object = cutter
        mod.material_mode = "TRANSFER"
    # No Bevel modifier: on the boolean edges it left bright specks. The voxel-remeshed cutter
    # already rounds the cut edges by about one voxel (CLEAN_CUT_BEVEL is kept for later).


def setup_backdrop():
    """Smooth dark purple, a little lighter low down. Lights the scene only faintly."""
    world = bpy.data.worlds.new("purple")
    world.use_nodes = True
    nt = world.node_tree
    nt.nodes.clear()
    coords = nt.nodes.new("ShaderNodeTexCoord")
    sep = nt.nodes.new("ShaderNodeSeparateXYZ")
    nt.links.new(coords.outputs["Window"], sep.inputs["Vector"])
    ramp = _ramp(nt, [(0.25, (*BACKDROP_LOW, 1)), (1.0, (*BACKDROP_TOP, 1))])
    nt.links.new(sep.outputs["Y"], ramp.inputs["Fac"])
    bg = nt.nodes.new("ShaderNodeBackground")
    nt.links.new(ramp.outputs["Color"], bg.inputs["Color"])
    path = nt.nodes.new("ShaderNodeLightPath")
    mix = nt.nodes.new("ShaderNodeMixShader")            # camera sees the gradient; lighting is faint
    dim = nt.nodes.new("ShaderNodeBackground")
    dim.inputs["Color"].default_value = (*BACKDROP_LOW, 1)
    dim.inputs["Strength"].default_value = 0.6
    nt.links.new(path.outputs["Is Camera Ray"], mix.inputs[0])
    nt.links.new(dim.outputs["Background"], mix.inputs[1])
    nt.links.new(bg.outputs["Background"], mix.inputs[2])
    out = nt.nodes.new("ShaderNodeOutputWorld")
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    bpy.context.scene.world = world


def make_mauve_floor_obj():
    """Mauve floor that fades into the backdrop with distance, giving a soft horizon."""
    bpy.ops.mesh.primitive_plane_add(size=60.0, location=(0, 0, 0))
    obj = bpy.context.active_object
    obj.name = "floor"
    mat = bpy.data.materials.new("floor_mauve")
    mat.use_nodes = True
    nt = mat.node_tree
    nt.nodes.clear()
    coords = nt.nodes.new("ShaderNodeTexCoord")
    sep = nt.nodes.new("ShaderNodeSeparateXYZ")
    nt.links.new(coords.outputs["Object"], sep.inputs["Vector"])
    fade = nt.nodes.new("ShaderNodeMapRange")              # fades out behind the pumpkin (+Y)
    fade.inputs["From Min"].default_value = 1.5
    fade.inputs["From Max"].default_value = 9.0
    fade.inputs["To Min"].default_value = 1.0
    fade.inputs["To Max"].default_value = 0.0
    nt.links.new(sep.outputs["Y"], fade.inputs["Value"])
    bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")
    bsdf.inputs["Base Color"].default_value = (*FLOOR, 1)
    bsdf.inputs["Roughness"].default_value = 0.45
    clear = nt.nodes.new("ShaderNodeBsdfTransparent")
    mix = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(fade.outputs["Result"], mix.inputs[0])
    nt.links.new(clear.outputs["BSDF"], mix.inputs[1])
    nt.links.new(bsdf.outputs["BSDF"], mix.inputs[2])
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    obj.data.materials.append(mat)
    return obj


def make_inner_candle(level):
    light = blackbody_light("inner_glow", "POINT", INNER_POWER_W * max(level, LEVEL_FLOOR), CANDLE_TEMP_K)
    light.data.shadow_soft_size = 0.25
    light.location = (0.0, 0.2, pumpkin_z() - 0.35)
    # The carving's light spilling forward onto the floor. Scales with the glow, like the inside light.
    pool = blackbody_light("inner_glow_pool", "SPOT", 2400.0 * max(level, LEVEL_FLOOR), CANDLE_TEMP_K)
    pool.data.spot_size = math.radians(70)
    pool.data.spot_blend = 1.0
    pool.data.shadow_soft_size = 1.2
    pool.location = (0.0, -2.3, pumpkin_z() - 0.1)
    pool.rotation_euler = (Vector((0.0, -2.9, 0.0)) - pool.location).normalized().to_track_quat("-Z", "Y").to_euler()


def make_studio_lights():
    cz = pumpkin_z()
    for name, color, power, size, pos in (
            ("key", (1.0, 0.93, 0.88), KEY_POWER_W, 5.0, (-6.5, -9.0, 8.0)),   # front upper left
            ("fill", (1.0, 0.92, 0.85), FILL_POWER_W, 6.0, (8.0, -7.0, 3.0))):
        data = bpy.data.lights.new(name, "AREA")
        data.color = color
        data.energy = power
        data.size = size
        o = bpy.data.objects.new(name, data)
        link(o)
        o.location = pos
        o.rotation_euler = (Vector((0, 0, cz)) - o.location).normalized().to_track_quat("-Z", "Y").to_euler()


def build_pumpkin_scene(age_text, left_level=1.0, right_level=1.0, glow_level=None, layer=None):
    """glow_level is the bad-night flicker level for the inner glow. left/right are kept for the
    old call sites (the candles are gone); without glow_level the glow uses their average."""
    global CAMERA_DISTANCE, CAMERA_HEIGHT, CAMERA_TARGET_Z, CAMERA_FOCAL_MM
    CAMERA_DISTANCE = PK_CAMERA["distance"]
    CAMERA_HEIGHT = PK_CAMERA["height"]
    CAMERA_TARGET_Z = PK_CAMERA["target"]
    CAMERA_FOCAL_MM = PK_CAMERA["focal"]
    glow = (left_level + right_level) / 2.0 if glow_level is None else glow_level
    scene = reset_scene()
    setup_backdrop()
    floor = make_mauve_floor_obj()
    pumpkin = make_pumpkin_shell()
    if age_text:
        carve_digits(pumpkin, age_text, glow)
    make_inner_candle(glow)
    make_studio_lights()
    cam = make_camera()
    stem = bpy.data.objects.get("pumpkin_stem")
    if layer == "floor":            # floor and backdrop; the pumpkin is unseen but casts its shadow
        pumpkin.visible_camera = False
        stem.visible_camera = False
        for core in [o for o in bpy.data.objects if o.name.startswith("core_")]:
            core.visible_camera = False     # the glowing digit layers belong to the pumpkin, not the floor
    elif layer == "floor_open":     # floor and backdrop with no pumpkin at all (for the shadow layer)
        pumpkin.hide_render = True
        stem.hide_render = True
    elif layer == "body":           # pumpkin alone (transparent frame, set in the bake); the floor still bounces light
        floor.visible_camera = False
    return scene, cam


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
    if args.scene == "pumpkin":
        scene, _ = build_pumpkin_scene(text, args.left, args.right)
        setup_render(scene, args.scale, args.samples, glare=True, desat=CLEAN_DESAT)
        # Standard, not AgX: AgX turned the hot carving salmon-pink and could not reach the
        # reference's saturated yellow (#FDCA17). Standard clips orange to yellow like a photo.
        scene.view_settings.view_transform = "Standard"
        render_to(scene, os.path.abspath(args.out))
        return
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


def job_bake_pumpkin(args):
    """Pumpkin stage layers (AC-12). Each layer is rendered twice: "full" (all lights) and "studio"
    (inner glow off). pack_pumpkin.py turns full - studio into the glow layer, so studio + glow is
    exactly the full render, and the app scales the glow by the bad-night flicker.

      floor_{full,studio}.png      backdrop and floor; the unseen pumpkin casts its contact shadow
      floor_open.png               the same with no pumpkin (studio); pack divides it out as the shadow
      body_{full,studio}.png       the uncarved pumpkin and stem alone, with alpha (this layer bobs)
      crop_{l,r}_{0-9}_{full,studio}.png  the pumpkin with one digit carved, cropped to its slot
      mask_{l,r}_{0-9}.png         where that digit glows (for the crop blend and for the ghosts)
      layout.json                  frame, scale, crop rectangles, pumpkin box, slot positions
    The pumpkin rests on the floor (PUMPKIN_LIFT = 0); the bob is a runtime offset of body + crops.
    """
    global LEVEL_FLOOR
    LEVEL_FLOOR = 0.0                                  # studio passes need the glow fully off
    out = os.path.abspath(args.out_dir)
    os.makedirs(out, exist_ok=True)
    scale, samples = args.bake_scale, args.bake_samples

    scene, cam = build_pumpkin_scene(None, glow_level=1.0)
    setup_render(scene, 100, 1, glare=False)
    bpy.context.view_layer.update()
    cz = pumpkin_z()
    margin = 0.30                                      # room for the cut walls, skin glow and bloom
    front_y = -CLEAN_R
    half_h = CLEAN_CARVE_SIZE * 0.42 + margin
    crops = {}
    for slot in ("l", "r"):
        xs = [slot_x(slot, d) + e for d in "0123456789" for e in digit_extents()[d]]
        pts = [project_px(scene, cam, (x, front_y, cz + CLEAN_CARVE_LIFT + dz))
               for x in (min(xs) - margin, max(xs) + margin) for dz in (-half_h, half_h)]
        x0 = max(0, snap_down(min(p[0] for p in pts)))
        x1 = min(FRAME_W, snap_up(max(p[0] for p in pts)))
        y0 = max(0, snap_down(min(p[1] for p in pts)))
        y1 = min(FRAME_H, snap_up(max(p[1] for p in pts)))
        crops[slot] = [x0, y0, x1, y1]
    mid = project_px(scene, cam, (0.0, front_y, cz))
    layout = {
        "scene": "pumpkin",
        "frame": [FRAME_W, FRAME_H],
        "scale": scale / 100.0,
        "crops": crops,
        "middleX": mid[0],
        "pumpkinCentre": list(project_px(scene, cam, (0.0, 0.0, cz))),
        "pumpkinRadiusPx": project_px(scene, cam, (CLEAN_R, 0.0, cz))[0] - project_px(scene, cam, (0.0, 0.0, cz))[0],
        "pxPerMetre": project_px(scene, cam, (1.0, front_y, cz))[0] - mid[0],
    }
    with open(os.path.join(out, "layout.json"), "w") as f:
        json.dump(layout, f, indent=2)
    print("layout", json.dumps(layout), flush=True)

    def bake(path, age, glow, layer, border=None, mask_stem=None):
        if not needed(path, args.force):
            return
        scene, _ = build_pumpkin_scene(age, glow_level=glow, layer=layer)
        setup_render(scene, scale, samples, glare=True, desat=CLEAN_DESAT)
        scene.view_settings.view_transform = "Standard"
        if layer == "body":                     # setup_render turns transparency off, so set it here
            scene.render.film_transparent = True
            scene.render.image_settings.color_mode = "RGBA"
        if border:
            set_border(scene, *border)
        if mask_stem:
            add_mask_output(scene, out, mask_stem)
        render_to(scene, path)
        if mask_stem:
            finish_mask(out, mask_stem)

    for kind, glow in (("full", 1.0), ("studio", 0.0)):
        # The floor sees the inside light through the holes. "88" stands in for any age: the unseen
        # pumpkin is carved so the glow pool has the light spilling out of the carving.
        bake(os.path.join(out, "floor_%s.png" % kind), "88", glow, "floor")
        bake(os.path.join(out, "body_%s.png" % kind), None, glow, "body")
    bake(os.path.join(out, "floor_open.png"), None, 0.0, "floor_open")
    for slot in ("l", "r"):
        for d in args.digits:
            for kind, glow in (("full", 1.0), ("studio", 0.0)):
                stem = "mask_%s_%s" % (slot, d)
                want_mask = kind == "full" and (args.force or not os.path.exists(os.path.join(out, stem + ".png")))
                bake(os.path.join(out, "crop_%s_%s_%s.png" % (slot, d, kind)), {slot: d}, glow, "body",
                     border=crops[slot], mask_stem=stem if want_mask else None)


def main():
    global RENDER_BUDGET
    args = parse_args()
    RENDER_BUDGET = args.limit
    if args.bake and args.scene == "pumpkin":
        job_bake_pumpkin(args)
    elif args.bake:
        job_bake(args)
    else:
        args.preview = 21 if args.preview is None else args.preview
        job_preview(args)


if __name__ == "__main__":
    main()

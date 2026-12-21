"""
Renders Livio's 3D app art with Blender (tested with Blender 5.3, Cycles on the CPU) and writes it straight into
app/src/main/res:

  - mipmap-*dpi/ic_launcher_art.png   the launcher icon's foreground (a TV with a glossy amber play button and the red
                                      "on air" light), one size per screen density
  - drawable-xxxhdpi/splash_icon.png  the same TV for the splash screen, the launch screen and the QR share card
  - drawable-xxxhdpi/tab_*.png        the phone's bottom tab icons: Sport (ball), Israeli TV (retro TV),
                                      Favorites (star), All (four tiles)
  - drawable-xxxhdpi/empty_*.png      pictures over the channel list when it's empty: no channels (TV with a plus),
                                      no search results (magnifier), no favorites (star), no sport (ball on grass),
                                      no Israeli channels (satellite dish)
  - drawable-xxxhdpi/error_stream.png the player's "Can't play this stream" card (a pulled-out plug and a spark)

Run from the repo root:
  "C:\\Program Files\\Blender Foundation\\Blender 5.3\\blender.exe" -b --factory-startup --python design/blender/render_assets.py
Add "-- tabs", "-- logo" or "-- empty" after the script to render only one group.

Everything is built from code, so a change of colour or shape is a change here and a re-run, with no .blend to keep.
"""
import math
import os
import sys

import bmesh
import bpy
from mathutils import Vector

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RES = os.path.join(ROOT, "app", "src", "main", "res")
ONLY = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []

# The app's colours (Theme.kt), as linear RGB for Blender
def srgb(hex_):
    def lin(c):
        c = c / 255
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
    return (lin(int(hex_[0:2], 16)), lin(int(hex_[2:4], 16)), lin(int(hex_[4:6], 16)), 1.0)

AMBER = srgb("FF9F1C")
ON_AIR = srgb("FF4D4D")
GRAPHITE = srgb("242C31")
INK = srgb("0E1113")
CHALK = srgb("ECEFF1")
SKY = srgb("4FB3D9")


# ---------- scene ----------

def reset():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    sc.cycles.device = "CPU"
    sc.cycles.samples = 128
    sc.cycles.use_denoising = True
    sc.render.film_transparent = True
    sc.render.image_settings.file_format = "PNG"
    sc.render.image_settings.color_mode = "RGBA"
    sc.render.image_settings.compression = 100
    # Standard, not AgX: the amber and red must come out as the app's own colours
    sc.view_settings.view_transform = "Standard"
    sc.view_settings.look = "None"
    world = bpy.data.worlds.new("World")
    world.use_nodes = True
    world.node_tree.nodes["Background"].inputs[0].default_value = (0.05, 0.055, 0.06, 1)
    world.node_tree.nodes["Background"].inputs[1].default_value = 1.0
    sc.world = world
    return sc


def aim(obj, target=Vector((0, 0, 0))):
    obj.rotation_euler = (target - obj.location).to_track_quat("-Z", "Y").to_euler()


def studio(scale=1.0):
    """Soft key light from the upper left, a dimmer fill from the right and a rim from behind: the same on every asset."""
    for name, loc, energy, size in (
        ("Key", (-3.2, -4.5, 4.6), 900, 4.0),
        ("Fill", (4.5, -3.0, 0.8), 260, 3.0),
        ("Rim", (1.0, 4.5, 3.5), 700, 3.0),
        ("Top", (0.0, -0.5, 6.0), 250, 5.0),
    ):
        data = bpy.data.lights.new(name, "AREA")
        data.energy = energy * scale * scale
        data.size = size * scale
        light = bpy.data.objects.new(name, data)
        light.location = Vector(loc) * scale
        bpy.context.collection.objects.link(light)
        aim(light)


def camera(view=(-0.38, -1.0, 0.42)):
    data = bpy.data.cameras.new("Cam")
    data.type = "ORTHO"
    cam = bpy.data.objects.new("Cam", data)
    bpy.context.collection.objects.link(cam)
    cam.location = Vector(view).normalized() * 20
    aim(cam)
    bpy.context.scene.camera = cam
    return cam


def frame(cam, fill, aspect=1.0):
    """Centres everything in the picture and sizes it so its longer side covers [fill] of the frame."""
    bpy.context.view_layer.update()
    deps = bpy.context.evaluated_depsgraph_get()
    inv = cam.matrix_world.inverted()
    xs, ys = [], []
    for obj in bpy.context.scene.objects:
        if obj.type != "MESH":
            continue
        ev = obj.evaluated_get(deps)
        mesh = ev.to_mesh()
        for v in mesh.vertices:
            p = inv @ (ev.matrix_world @ v.co)
            xs.append(p.x)
            ys.append(p.y)
        ev.to_mesh_clear()
    cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
    cam.location = cam.matrix_world @ Vector((cx, cy, 0))
    # [aspect] = width / height of the picture: a wide picture has room for a wide scene
    cam.data.ortho_scale = max(max(xs) - min(xs), (max(ys) - min(ys)) * aspect) / fill


def render(path, px, py=None):
    sc = bpy.context.scene
    sc.render.resolution_x = px
    sc.render.resolution_y = py or px
    sc.render.resolution_percentage = 100
    sc.render.filepath = path
    os.makedirs(os.path.dirname(path), exist_ok=True)
    bpy.ops.render.render(write_still=True)
    print("wrote", os.path.relpath(path, ROOT), f"{px}px")


# ---------- materials ----------

def material(name, color, rough=0.35, metal=0.0, coat=0.0, emit=None, emit_strength=0.0):
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = color
    bsdf.inputs["Roughness"].default_value = rough
    bsdf.inputs["Metallic"].default_value = metal
    bsdf.inputs["Coat Weight"].default_value = coat
    bsdf.inputs["Coat Roughness"].default_value = 0.05
    if emit is not None:
        bsdf.inputs["Emission Color"].default_value = emit
        bsdf.inputs["Emission Strength"].default_value = emit_strength
    return mat


def amber_plastic():
    return material("Amber", AMBER, rough=0.28, coat=1.0, emit=AMBER, emit_strength=0.12)


# ---------- shapes ----------

def finish(obj, mats, bevel=0.0, segments=5, subsurf=0):
    for m in mats:
        obj.data.materials.append(m)
    obj.data.shade_smooth()
    if bevel:
        mod = obj.modifiers.new("Bevel", "BEVEL")
        mod.width = bevel
        mod.segments = segments
        mod.limit_method = "ANGLE"
        mod.harden_normals = True
    if subsurf:
        mod = obj.modifiers.new("Subsurf", "SUBSURF")
        mod.levels = mod.render_levels = subsurf
    return obj


def link(name, bm):
    mesh = bpy.data.meshes.new(name)
    bm.to_mesh(mesh)
    bm.free()
    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    return obj


def box(name, size, loc=(0, 0, 0), mats=(), bevel=0.1, segments=6):
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    for v in bm.verts:
        v.co = Vector((v.co.x * size[0], v.co.y * size[1], v.co.z * size[2]))
    obj = link(name, bm)
    obj.location = loc
    return finish(obj, mats, bevel=bevel, segments=segments)


def slab(name, outline, depth, corner, mats, bevel=0.06, loc=(0, 0, 0)):
    """A flat shape drawn in the X–Z plane (facing the camera, -Y), its corners rounded by [corner], pushed back by
    [depth] and its edges rounded by [bevel]."""
    bm = bmesh.new()
    verts = [bm.verts.new((x, 0, z)) for x, z in outline]
    face = bm.faces.new(verts)
    if corner:
        bmesh.ops.bevel(bm, geom=list(face.verts), offset=corner, offset_type="OFFSET", segments=8,
                        profile=0.5, affect="VERTICES", clamp_overlap=True)
    bm.faces.ensure_lookup_table()
    face = max(bm.faces, key=lambda f: len(f.verts))
    ext = bmesh.ops.extrude_face_region(bm, geom=[face])
    for v in (e for e in ext["geom"] if isinstance(e, bmesh.types.BMVert)):
        v.co.y += depth
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    obj = link(name, bm)
    obj.location = loc
    return finish(obj, mats, bevel=bevel, segments=6)


def sphere(name, radius, loc, mats):
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=48, v_segments=24, radius=radius)
    obj = link(name, bm)
    obj.location = loc
    return finish(obj, mats)


def cylinder(name, radius, depth, loc, mats, rot=(0, 0, 0)):
    bm = bmesh.new()
    bmesh.ops.create_cone(bm, cap_ends=True, segments=32, radius1=radius, radius2=radius, depth=depth)
    obj = link(name, bm)
    obj.location = loc
    obj.rotation_euler = rot
    return finish(obj, mats, bevel=min(radius, depth) * 0.3, segments=3)


def triangle(size):
    """A play triangle pointing right, centred on its visual middle."""
    h = size
    w = size * math.sqrt(3) / 2
    return [(-w / 3, h / 2), (w * 2 / 3, 0), (-w / 3, -h / 2)]


def star(outer, inner, points=5):
    pts = []
    for i in range(points * 2):
        r = outer if i % 2 == 0 else inner
        a = math.pi / 2 + i * math.pi / points
        pts.append((r * math.cos(a), r * math.sin(a)))
    return pts[::-1]   # clockwise seen from the front, like the other outlines


# ---------- assets ----------

def build_logo():
    """The TV: graphite body, dark glass screen, glossy amber play button, red on-air light, a short stand."""
    body = material("Body", srgb("323C42"), rough=0.4, coat=0.6)
    glass = material("Glass", INK, rough=0.08, coat=1.0, emit=srgb("1E2A33"), emit_strength=0.6)
    stand = material("Stand", srgb("3A444A"), rough=0.35, metal=0.6)
    red = material("OnAir", ON_AIR, rough=0.2, coat=1.0, emit=ON_AIR, emit_strength=1.4)

    box("Body", (2.4, 0.36, 1.6), mats=[body], bevel=0.16)
    box("Screen", (2.06, 0.06, 1.26), loc=(0, -0.17, 0), mats=[glass], bevel=0.1)
    slab("Play", triangle(0.86), 0.2, 0.09, [amber_plastic()], bevel=0.06, loc=(0.03, -0.42, 0))
    sphere("Light", 0.15, (0.96, -0.24, 0.6), [red])
    box("Neck", (0.28, 0.2, 0.34), loc=(0, 0.02, -0.95), mats=[stand], bevel=0.05)
    box("Foot", (1.1, 0.5, 0.1), loc=(0, 0.02, -1.13), mats=[stand], bevel=0.045)


def build_ball():
    """A football: a truncated icosahedron (black pentagons, white hexagons) blown up into a sphere."""
    bm = bmesh.new()
    bmesh.ops.create_icosphere(bm, subdivisions=1, radius=1.0)
    bmesh.ops.bevel(bm, geom=list(bm.verts), offset=33.33, offset_type="PERCENT", segments=1,
                    affect="VERTICES", clamp_overlap=False)
    for f in bm.faces:
        f.material_index = 1 if len(f.verts) == 5 else 0
    obj = link("Ball", bm)
    finish(obj, [material("White", CHALK, rough=0.32, coat=0.8), material("Black", srgb("1A1F22"), rough=0.55, coat=0.25)],
           subsurf=3)
    cast = obj.modifiers.new("Round", "CAST")
    cast.factor = 1.0
    obj.rotation_euler = (math.radians(20), math.radians(10), math.radians(-15))


def build_tv():
    """A retro TV in on-air red with a glowing screen and two antennas."""
    body = material("Red", ON_AIR, rough=0.3, coat=1.0)
    glass = material("Glass", INK, rough=0.1, coat=1.0, emit=SKY, emit_strength=0.55)
    dark = material("Dark", GRAPHITE, rough=0.35, metal=0.5)
    box("Body", (2.2, 1.0, 1.6), mats=[body], bevel=0.3, segments=8)
    box("Screen", (1.5, 0.1, 1.08), loc=(-0.22, -0.48, 0), mats=[glass], bevel=0.18, segments=8)
    sphere("Knob1", 0.12, (0.8, -0.5, 0.25), [dark])
    sphere("Knob2", 0.12, (0.8, -0.5, -0.15), [dark])
    for side in (-1, 1):
        a = math.radians(28) * side
        cylinder(f"Ant{side}", 0.05, 0.9, (0.42 * side, 0, 1.15), [dark], rot=(0, a, 0))
        sphere(f"Tip{side}", 0.1, (0.42 * side + math.sin(a) * 0.45, 0, 1.15 + math.cos(a) * 0.45), [amber_plastic()])
    for side in (-1, 1):
        box(f"Leg{side}", (0.22, 0.3, 0.22), loc=(0.68 * side, 0, -0.88), mats=[dark], bevel=0.06)


def build_star():
    slab("Star", star(1.0, 0.46), 0.42, 0.06, [amber_plastic()], bevel=0.14)
    bpy.data.objects["Star"].rotation_euler = (0, 0, math.radians(-8))


def build_tiles():
    """Four rounded tiles, each in one of the app's colours."""
    colours = (AMBER, ON_AIR, SKY, CHALK)
    for i, (x, z) in enumerate(((-0.55, 0.55), (0.55, 0.55), (-0.55, -0.55), (0.55, -0.55))):
        box(f"Tile{i}", (0.9, 0.3, 0.9), loc=(x, 0, z), mats=[material(f"T{i}", colours[i], rough=0.3, coat=1.0)],
            bevel=0.16, segments=6)


# ---------- empty and error pictures ----------

GRASS = srgb("34A853")


def glass_lens():
    """Pale sky-blue and glossy: real glass would show the empty background through it and look black."""
    return material("Lens", srgb("CDEFFC"), rough=0.05, coat=1.0, emit=srgb("9FD9F0"), emit_strength=0.35)


def torus(name, major, minor, loc, mats, rot=(0, 0, 0)):
    bpy.ops.mesh.primitive_torus_add(major_radius=major, minor_radius=minor, major_segments=64, minor_segments=24,
                                     location=loc, rotation=rot)
    obj = bpy.context.active_object
    obj.name = name
    return finish(obj, mats)


def plus(arm, half):
    a, b = arm, half
    return [(-b, a), (b, a), (b, b), (a, b), (a, -b), (b, -b), (b, -a), (-b, -a), (-b, -b), (-a, -b), (-a, b), (-b, b)]


def build_empty_channels():
    """The red retro TV with an amber plus on its screen: add your first channel."""
    build_tv()
    slab("Plus", plus(0.36, 0.12), 0.16, 0.0, [amber_plastic()], bevel=0.05, loc=(-0.22, -0.66, 0))


def build_empty_search():
    """An amber magnifier with a glass lens and a red handle."""
    torus("Ring", 0.7, 0.14, (0, 0, 0), [amber_plastic()], rot=(math.radians(90), 0, 0))
    cylinder("Lens", 0.66, 0.06, (0, 0, 0), [glass_lens()], rot=(math.radians(90), 0, 0))
    d = Vector((math.sin(math.radians(135)), 0, math.cos(math.radians(135))))
    cylinder("Handle", 0.16, 1.0, d * 1.35, [material("Handle", ON_AIR, rough=0.3, coat=1.0)], rot=(0, math.radians(135), 0))
    sphere("Cap", 0.17, d * 1.86, [material("Cap", GRAPHITE, rough=0.35, coat=0.5)])


def build_empty_favorites():
    """The amber star with three small sparkles around it."""
    slab("Star", star(1.0, 0.46), 0.36, 0.0, [amber_plastic()], bevel=0.08)
    bpy.data.objects["Star"].rotation_euler = (0, 0, math.radians(-8))
    red = material("SparkleRed", ON_AIR, rough=0.25, coat=1.0)
    sky = material("SparkleSky", SKY, rough=0.25, coat=1.0)
    for i, (x, z, r, m) in enumerate(((1.15, 0.85, 0.28, red), (-1.2, 0.6, 0.2, sky), (1.05, -0.85, 0.18, sky))):
        slab(f"Sparkle{i}", star(r, r * 0.3, points=4), 0.1, 0.0, [m], bevel=0.03, loc=(x, -0.1, z))


def build_empty_sport():
    """The football resting on a round patch of grass."""
    build_ball()
    ball = bpy.data.objects["Ball"]
    ball.scale = (0.8, 0.8, 0.8)
    ball.location = (0, 0, -0.06)
    cylinder("Grass", 1.4, 0.24, (0, 0, -0.82), [material("Grass", GRASS, rough=0.5, coat=0.3)])
    cylinder("Soil", 1.36, 0.16, (0, 0, -1.0), [material("Soil", srgb("8A5A3C"), rough=0.6)])


def build_empty_israel():
    """A sky-blue satellite dish on a stand with an amber receiver: no channels coming in yet."""
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=64, v_segments=32, radius=1.0)
    bmesh.ops.bisect_plane(bm, geom=bm.verts[:] + bm.edges[:] + bm.faces[:], plane_co=(0, 0, 0.0), plane_no=(0, 0, 1),
                           clear_outer=True)
    for v in bm.verts:
        v.co.z *= 0.55
    dish = link("Dish", bm)
    finish(dish, [material("DishSky", SKY, rough=0.3, coat=1.0)])
    solid = dish.modifiers.new("Solid", "SOLIDIFY")
    solid.thickness = 0.1
    solid.offset = 1.0
    rim = torus("Rim", 1.0, 0.07, (0, 0, 0), [material("RimWhite", CHALK, rough=0.3, coat=1.0)])
    rim.parent = dish
    dish.location = (0, 0, 0.35)
    dish.rotation_euler = (math.radians(38), 0, math.radians(-40))
    bpy.context.view_layer.update()
    n = (dish.matrix_world.to_3x3() @ Vector((0, 0, 1))).normalized()
    centre = Vector(dish.location)
    dark = material("Arm", GRAPHITE, rough=0.35, metal=0.5)
    cylinder("Arm", 0.06, 1.3, centre + n * 0.13, [material("ArmLight", CHALK, rough=0.3, coat=1.0)], rot=n.to_track_quat("Z", "Y").to_euler())
    sphere("Feed", 0.14, centre + n * 0.78, [amber_plastic()])
    # The pole meets the back of the bowl, out of sight behind it
    back = centre - n * 0.6
    cylinder("Pole", 0.1, 1.15 + back.z, (back.x, back.y, (back.z - 1.15) / 2), [dark])
    box("Base", (1.0, 0.8, 0.22), loc=(back.x, back.y, -1.1), mats=[material("Base", ON_AIR, rough=0.3, coat=1.0)], bevel=0.09)


def bolt():
    return [(0.12, 0.62), (-0.34, -0.04), (-0.02, -0.04), (-0.16, -0.62), (0.34, 0.1), (0.02, 0.1)]


def build_error_stream():
    """A white plug pulled out of a sky-blue socket, with an amber spark between them."""
    cable = material("Cable", srgb("4A555C"), rough=0.4, coat=0.4)
    metal = material("Prong", srgb("C9CED2"), rough=0.2, metal=1.0)
    hole = material("Hole", INK, rough=0.6)
    box("Plug", (0.8, 0.7, 0.72), loc=(-1.0, 0, 0), mats=[material("PlugWhite", CHALK, rough=0.3, coat=1.0)], bevel=0.14)
    for i, z in enumerate((-0.16, 0.16)):
        box(f"Prong{i}", (0.34, 0.1, 0.1), loc=(-0.45, 0, z), mats=[metal], bevel=0.03)
    cylinder("CableL", 0.12, 1.0, (-1.85, 0, 0), [cable], rot=(0, math.radians(90), 0))
    box("Socket", (0.8, 0.78, 0.9), loc=(1.0, 0, 0), mats=[material("SocketSky", SKY, rough=0.3, coat=1.0)], bevel=0.16)
    for i, z in enumerate((-0.16, 0.16)):
        cylinder(f"Hole{i}", 0.07, 0.06, (0.6, 0, z), [hole], rot=(0, math.radians(90), 0))
    cylinder("CableR", 0.12, 1.0, (1.85, 0, 0), [cable], rot=(0, math.radians(90), 0))
    slab("Spark", bolt(), 0.12, 0.02, [material("Spark", AMBER, rough=0.25, coat=1.0, emit=AMBER, emit_strength=0.6)],
         bevel=0.03, loc=(0.0, -0.2, 0.62))


# ---------- run ----------

DENSITIES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}

if not ONLY or "logo" in ONLY:
    reset()
    build_logo()
    studio()
    cam = camera((-0.42, -1.0, 0.3))
    # Android shows only the middle of these layers: a circle 66 of 108 wide on the launcher, 72 of 108 on the
    # splash. At 0.47 the whole TV, corners included, stays inside both.
    frame(cam, 0.47)
    for name, px in DENSITIES.items():
        render(os.path.join(RES, f"mipmap-{name}", "ic_launcher_art.png"), px)
    render(os.path.join(RES, "drawable-xxxhdpi", "splash_icon.png"), 432)

if not ONLY or "tabs" in ONLY:
    # 128 px = the tab bar's 32 dp at xxxhdpi; Android scales it down for other screens
    for name, build, view in (
        ("tab_sport", build_ball, (-0.3, -1.0, 0.35)),
        ("tab_tv", build_tv, (-0.45, -1.0, 0.3)),
        ("tab_favorites", build_star, (-0.35, -1.0, 0.3)),
        ("tab_all", build_tiles, (-0.45, -1.0, 0.45)),
    ):
        reset()
        build()
        studio()
        cam = camera(view)
        frame(cam, 0.9)
        render(os.path.join(RES, "drawable-xxxhdpi", f"{name}.png"), 128)

if not ONLY or "empty" in ONLY:
    # 384 px high, at xxxhdpi: the empty list draws them 120 dp, the error card its 2:1 plug 96 dp high
    for name, build, view, aspect in (
        ("empty_channels", build_empty_channels, (-0.45, -1.0, 0.3), 1),
        ("empty_search", build_empty_search, (-0.3, -1.0, 0.3), 1),
        ("empty_favorites", build_empty_favorites, (-0.3, -1.0, 0.3), 1),
        ("empty_sport", build_empty_sport, (-0.35, -1.0, 0.45), 1),
        ("empty_israel", build_empty_israel, (-0.45, -1.0, 0.3), 1),
        ("error_stream", build_error_stream, (-0.25, -1.0, 0.3), 2),   # wide: shown across the top of the card
    ):
        reset()
        build()
        studio()
        cam = camera(view)
        frame(cam, 0.88, aspect)
        render(os.path.join(RES, "drawable-xxxhdpi", f"{name}.png"), 384 * aspect, 384)

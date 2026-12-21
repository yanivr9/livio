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
  - drawable-xxxhdpi/ic3d_*.png       every other icon in the app: menus, settings, toolbars, the player and dialogs

Run from the repo root:
  "C:\\Program Files\\Blender Foundation\\Blender 5.3\\blender.exe" -b --factory-startup --python design/blender/render_assets.py
Add "-- tabs", "-- logo", "-- empty" or "-- icons" after the script to render only one group.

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
        # Text counts; a hidden cutter (a boolean's tool) doesn't
        if obj.type not in ("MESH", "FONT") or obj.hide_render:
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


# ---------- icons ----------
# Every other icon in the app (the ☰ and ⋮ menus, settings, toolbars, the player, dialogs) as ic3d_*.png. Controls
# (back, close, ⋮, ☰, arrows) are glossy steel grey, which shows on both the dark and the light theme.

STEEL = srgb("78909C")
MOON = srgb("FFD166")


def steel():
    return material("Steel", STEEL, rough=0.22, coat=1.0)


def gloss(name, colour, emit=0.0):
    return material(name, colour, rough=0.28, coat=1.0, emit=colour if emit else None, emit_strength=emit)


def ink():
    return material("Ink", INK, rough=0.35, coat=0.6)


def turn(obj, degrees):
    """Turns a flat shape on screen, anticlockwise. Shapes face the camera (-Y), so this is a turn about Y."""
    obj.rotation_euler = (0, -math.radians(degrees), 0)
    return obj


def polar(r, degrees, c=(0, 0)):
    return (c[0] + r * math.cos(math.radians(degrees)), c[1] + r * math.sin(math.radians(degrees)))


def arc(r, a0, a1, n, c=(0, 0)):
    return [polar(r, a0 + (a1 - a0) * k / n, c) for k in range(n + 1)]


def ribbon(name, outer, inner, depth, mats, bevel=0.05, closed=True, loc=(0, 0, 0)):
    """A flat band between two outlines with as many points each (a ring when closed), pushed back by [depth]."""
    bm = bmesh.new()
    o = [bm.verts.new((x, 0, z)) for x, z in outer]
    i = [bm.verts.new((x, 0, z)) for x, z in inner]
    n = len(o)
    for k in range(n if closed else n - 1):
        j = (k + 1) % n
        bm.faces.new((o[k], o[j], i[j], i[k]))
    ext = bmesh.ops.extrude_face_region(bm, geom=list(bm.faces))
    for v in (e for e in ext["geom"] if isinstance(e, bmesh.types.BMVert)):
        v.co.y += depth
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    obj = link(name, bm)
    obj.location = loc
    return finish(obj, mats, bevel=bevel, segments=4)


def band(name, r, w, a0, a1, depth, mats, c=(0, 0), bevel=0.05, loc=(0, 0, 0)):
    """A piece of a ring, [w] wide, from angle [a0] to [a1] (degrees, anticlockwise from the right)."""
    closed = abs(a1 - a0) >= 360
    n = 64 if closed else max(8, int(abs(a1 - a0) / 5))
    outer, inner = arc(r + w / 2, a0, a1, n, c), arc(r - w / 2, a0, a1, n, c)
    if closed:
        outer, inner = outer[:-1], inner[:-1]
    return ribbon(name, outer, inner, depth, mats, bevel, closed, loc)


def stroke(pts, t):
    """The outline of a line [t] thick through [pts], with mitred corners and square ends."""
    def normal(a, b):
        dx, dz = b[0] - a[0], b[1] - a[1]
        length = math.hypot(dx, dz)
        return (-dz / length, dx / length)
    left, right = [], []
    for k, p in enumerate(pts):
        if k == 0 or k == len(pts) - 1:
            nx, nz = normal(pts[0], pts[1]) if k == 0 else normal(pts[-2], pts[-1])
            m = 1.0
        else:
            n1, n2 = normal(pts[k - 1], p), normal(p, pts[k + 1])
            bx, bz = n1[0] + n2[0], n1[1] + n2[1]
            bl = math.hypot(bx, bz)
            nx, nz = bx / bl, bz / bl
            m = 1 / max(0.3, nx * n1[0] + nz * n1[1])
        h = t / 2 * m
        left.append((p[0] + nx * h, p[1] + nz * h))
        right.append((p[0] - nx * h, p[1] - nz * h))
    return left + right[::-1]


def rounded_rect(w, h, r, n=6):
    pts = []
    for cx, cz, a in ((w / 2 - r, h / 2 - r, 0), (-w / 2 + r, h / 2 - r, 90), (-w / 2 + r, -h / 2 + r, 180), (w / 2 - r, -h / 2 + r, 270)):
        pts += arc(r, a, a + 90, n, (cx, cz))
    return pts


def arrow(length=2.0, shaft=0.56, head=1.6, head_len=0.85):
    """An arrow pointing left."""
    l = length / 2
    b = -l + head_len
    return [(-l, 0), (b, head / 2), (b, shaft / 2), (l, shaft / 2), (l, -shaft / 2), (b, -shaft / 2), (b, -head / 2)]


def lens(w, h, n=16):
    """An eye shape [2w] wide and [2h] high, its top and bottom arcs of one circle."""
    big = (w * w + h * h) / (2 * h)
    c = big - h
    top = [(x, math.sqrt(big * big - x * x) - c) for x in (-w + 2 * w * k / n for k in range(n + 1))]
    return top + [(x, -z) for x, z in reversed(top[1:-1])]


def coin(name, r, depth, loc, mats):
    """A disc facing the camera."""
    return cylinder(name, r, depth, loc, mats, rot=(math.radians(90), 0, 0))


def device(w, h, x=0.0, z=0.0):
    """A graphite screen (TV or phone) with glowing sky-blue glass."""
    body = material("Body", srgb("323C42"), rough=0.4, coat=0.6)
    glass = material("Glass", INK, rough=0.1, coat=1.0, emit=SKY, emit_strength=0.55)
    box("Body", (w, 0.3, h), loc=(x, 0, z), mats=[body], bevel=min(w, h) * 0.08)
    box("Screen", (w - 0.24, 0.06, h - 0.24), loc=(x, -0.15, z), mats=[glass], bevel=0.05)


def text(body, size, loc, mats, depth=0.06):
    cu = bpy.data.curves.new(body, "FONT")
    bold = "C:/Windows/Fonts/arialbd.ttf"
    if os.path.exists(bold):
        cu.font = bpy.data.fonts.load(bold)
    cu.body = body
    cu.size = size
    cu.extrude = depth
    cu.bevel_depth = 0.015
    cu.align_x = "CENTER"
    cu.align_y = "CENTER"
    for m in mats:
        cu.materials.append(m)
    obj = bpy.data.objects.new(body, cu)
    bpy.context.collection.objects.link(obj)
    obj.location = loc
    obj.rotation_euler = (math.radians(90), 0, 0)
    return obj


def icon_star_off():
    """Not a favorite: a hollow steel star."""
    ribbon("Star", star(1.0, 0.48), star(0.6, 0.27), 0.36, [steel()], bevel=0.06)


def icon_arrow_back():
    slab("Arrow", arrow(), 0.36, 0.08, [steel()], bevel=0.08)


def icon_chevron():
    slab("Chevron", stroke([(-0.45, 0.9), (0.45, 0), (-0.45, -0.9)], 0.5), 0.36, 0.06, [steel()], bevel=0.08)


def icon_close():
    red = gloss("Red", ON_AIR)
    for i, pts in enumerate((((-0.8, 0.8), (0.8, -0.8)), ((-0.8, -0.8), (0.8, 0.8)))):
        slab(f"Bar{i}", stroke(pts, 0.46), 0.36, 0.08, [red], bevel=0.08, loc=(0, -0.02 * i, 0))


def icon_cast():
    """A screen with amber cast waves in its corner."""
    device(2.4, 1.7)
    amber = amber_plastic()
    c = (-1.0, -0.65)
    sphere("Dot", 0.17, (c[0], -0.38, c[1]), [amber])
    for i, r in enumerate((0.55, 0.95)):
        band(f"Wave{i}", r, 0.2, 0, 90, 0.16, [amber], c=c, loc=(0, -0.4, 0))


def icon_more():
    s = steel()
    for i, z in enumerate((-0.75, 0, 0.75)):
        sphere(f"Dot{i}", 0.3, (0, 0, z), [s])


def icon_menu():
    s = steel()
    for i, z in enumerate((-0.7, 0, 0.7)):
        box(f"Bar{i}", (2.0, 0.32, 0.36), loc=(0, 0, z), mats=[s], bevel=0.14)


def icon_add():
    slab("Plus", plus(0.95, 0.27), 0.4, 0.06, [amber_plastic()], bevel=0.1)


def icon_add_light():
    """The plus on amber buttons, where an amber plus would disappear: glossy white."""
    slab("Plus", plus(0.95, 0.27), 0.4, 0.06, [material("White", CHALK, rough=0.25, coat=1.0)], bevel=0.1)


def icon_check():
    slab("Check", stroke([(-0.85, 0.05), (-0.28, -0.55), (0.85, 0.6)], 0.42), 0.38, 0.06, [gloss("Green", GRASS)], bevel=0.09)


def icon_play():
    slab("Play", triangle(1.8), 0.42, 0.12, [amber_plastic()], bevel=0.1)


def icon_drop_down():
    turn(slab("Tri", triangle(1.6), 0.4, 0.12, [steel()], bevel=0.1), -90)


def icon_update():
    """A phone with an amber arrow coming down onto it."""
    device(1.15, 2.0)
    turn(slab("Arrow", arrow(1.25, 0.3, 0.9, 0.5), 0.2, 0.04, [amber_plastic()], bevel=0.05, loc=(0, -0.42, 0)), 90)


def icon_refresh():
    sky = gloss("Sky", SKY)
    band("Loop", 0.8, 0.28, 60, 330, 0.34, [sky])
    x, z = polar(0.8, 330)
    turn(slab("Head", triangle(0.78), 0.34, 0.05, [sky], bevel=0.06, loc=(x, 0, z)), 60)


def icon_hq():
    box("Badge", (2.2, 0.36, 1.45), mats=[amber_plastic()], bevel=0.2)
    text("HQ", 1.0, (0, -0.2, -0.02), [ink()])


def icon_playlist(extra):
    s = steel()
    for i, (z, w) in enumerate(((0.75, 2.0), (0.15, 2.0), (-0.45, 1.15))):
        box(f"Line{i}", (w, 0.3, 0.32), loc=(-1.0 + w / 2, 0, z), mats=[s], bevel=0.12)
    if extra == "play":
        slab("Play", triangle(0.95), 0.3, 0.06, [amber_plastic()], bevel=0.07, loc=(0.75, -0.1, -0.55))
    else:
        slab("Plus", plus(0.48, 0.14), 0.3, 0.04, [amber_plastic()], bevel=0.06, loc=(0.7, -0.1, -0.5))


def icon_view_list():
    sky, s = gloss("Sky", SKY), steel()
    for i, z in enumerate((0.7, 0, -0.7)):
        box(f"Dot{i}", (0.44, 0.36, 0.44), loc=(-0.8, 0, z), mats=[sky], bevel=0.1)
        box(f"Bar{i}", (1.3, 0.3, 0.34), loc=(0.3, 0, z), mats=[s], bevel=0.12)


def icon_eye(off=False):
    slab("Rim", lens(1.12, 0.74), 0.2, 0.04, [steel()], bevel=0.05, loc=(0, 0.1, 0))
    slab("White", lens(1.0, 0.6), 0.22, 0.04, [material("White", CHALK, rough=0.3, coat=1.0)], bevel=0.08)
    coin("Iris", 0.42, 0.12, (0, -0.07, 0), [gloss("Iris", SKY)])
    coin("Pupil", 0.2, 0.06, (0, -0.14, 0), [ink()])
    sphere("Glint", 0.07, (0.12, -0.2, 0.12), [material("Glint", CHALK, rough=0.1, emit=CHALK, emit_strength=1.0)])
    if off:
        slab("Slash", stroke([(-0.95, 0.85), (0.95, -0.85)], 0.24), 0.16, 0.04, [gloss("Red", ON_AIR)], bevel=0.05, loc=(0, -0.32, 0))


def icon_unfold():
    s = steel()
    slab("Up", stroke([(-0.75, 0.3), (0, 1.0), (0.75, 0.3)], 0.32), 0.34, 0.04, [s], bevel=0.07)
    slab("Down", stroke([(-0.75, -0.3), (0, -1.0), (0.75, -0.3)], 0.32), 0.34, 0.04, [s], bevel=0.07)


def icon_signal():
    sky = gloss("Sky", SKY)
    for i, h in enumerate((0.7, 1.25, 1.8)):
        box(f"Bar{i}", (0.44, 0.36, h), loc=(-0.6 + 0.6 * i, 0, -0.9 + h / 2), mats=[sky], bevel=0.1)


def icon_settings():
    """A steel gear."""
    outer, inner = [], []
    for k in range(8):
        for da, r in ((-17, 0.76), (-9, 1.0), (9, 1.0), (17, 0.76)):
            outer.append(polar(r, k * 45 + da))
            inner.append(polar(0.34, k * 45 + da))
    ribbon("Gear", outer[::-1], inner[::-1], 0.38, [material("Gear", STEEL, rough=0.25, metal=0.4, coat=1.0)], bevel=0.05)


def icon_qr():
    box("Card", (2.0, 0.24, 2.0), mats=[material("Card", CHALK, rough=0.3, coat=1.0)], bevel=0.16)
    dark = ink()
    for i, (x, z) in enumerate(((-0.52, 0.52), (0.52, 0.52), (-0.52, -0.52))):
        ribbon(f"Finder{i}", rounded_rect(0.66, 0.66, 0.1), rounded_rect(0.38, 0.38, 0.03), 0.08, [dark], bevel=0.02, loc=(x, -0.18, z))
        box(f"Eye{i}", (0.2, 0.1, 0.2), loc=(x, -0.14, z), mats=[dark], bevel=0.03)
    for i, (x, z) in enumerate(((0.15, 0.1), (0.4, -0.2), (0.7, -0.45), (0.15, -0.45), (0.7, -0.05), (0.4, 0.2), (-0.1, -0.15), (0.15, -0.75), (0.7, -0.75))):
        box(f"Bit{i}", (0.2, 0.1, 0.2), loc=(x, -0.14, z), mats=[dark], bevel=0.03)


def icon_pip():
    device(2.4, 1.7)
    box("Small", (1.0, 0.16, 0.7), loc=(0.5, -0.3, -0.35), mats=[amber_plastic()], bevel=0.08)


def icon_phone_link():
    device(1.05, 1.9, x=-0.45)
    amber = amber_plastic()
    for i, r in enumerate((0.85, 1.25)):
        band(f"Wave{i}", r, 0.2, -38, 38, 0.24, [amber], c=(-0.45, 0))


def icon_link():
    """Two chain links, one sky blue and one amber."""
    for i, (x, z, m) in enumerate(((-0.42, -0.42, gloss("Sky", SKY)), (0.42, 0.42, amber_plastic()))):
        turn(ribbon(f"Link{i}", rounded_rect(1.8, 0.9, 0.45, 8), rounded_rect(1.3, 0.4, 0.2, 8), 0.3, [m], bevel=0.06,
                    loc=(x, -0.04 * i, z)), 45)


def icon_language():
    """A sky-blue globe with white lines of latitude and longitude."""
    sphere("Globe", 1.0, (0, 0, 0), [gloss("Sky", SKY, emit=0.1)])
    chalk = material("Lines", CHALK, rough=0.3, coat=1.0)
    torus("Equator", 1.0, 0.05, (0, 0, 0), [chalk])
    for i, z in enumerate((-0.5, 0.5)):
        torus(f"Lat{i}", math.sqrt(1 - z * z), 0.045, (0, 0, z), [chalk])
    for i, yaw in enumerate((0, 50, -50)):
        torus(f"Lon{i}", 1.0, 0.045, (0, 0, 0), [chalk], rot=(math.radians(90), 0, math.radians(yaw)))


def icon_info():
    coin("Coin", 1.0, 0.36, (0, 0, 0), [gloss("Sky", SKY)])
    white = material("White", CHALK, rough=0.3, coat=1.0)
    box("Stem", (0.28, 0.2, 0.8), loc=(0, -0.2, -0.2), mats=[white], bevel=0.1)
    sphere("Dot", 0.18, (0, -0.2, 0.45), [white])


def icon_history():
    """A clock with a sky-blue arrow going back round it."""
    coin("Face", 0.78, 0.2, (0, 0.05, 0), [material("Face", CHALK, rough=0.3, coat=1.0)])
    sky = gloss("Sky", SKY)
    band("Loop", 0.92, 0.2, 200, 520, 0.3, [sky], loc=(0, -0.1, 0))
    x, z = polar(0.92, 160)
    turn(slab("Head", triangle(0.62), 0.3, 0.04, [sky], bevel=0.05, loc=(x, -0.1, z)), 250)
    dark = ink()
    box("Hour", (0.12, 0.1, 0.46), loc=(0, -0.1, 0.2), mats=[dark], bevel=0.04)
    hx, hz = polar(0.2, -30)
    turn(box("Minute", (0.12, 0.1, 0.42), loc=(hx, -0.1, hz), mats=[dark], bevel=0.04), -120)
    sphere("Hub", 0.09, (0, -0.15, 0), [dark])


def icon_moon():
    """The dark theme: a glossy yellow crescent and a small sky-blue sparkle."""
    moon = coin("Moon", 1.0, 0.4, (0, 0, 0), [gloss("Moon", MOON, emit=0.15)])
    moon.modifiers.remove(moon.modifiers["Bevel"])
    cutter = coin("Cut", 0.8, 1.2, (0.5, 0, 0.34), [])
    cutter.hide_render = True
    cut = moon.modifiers.new("Cut", "BOOLEAN")
    cut.operation = "DIFFERENCE"
    cut.object = cutter
    bevel = moon.modifiers.new("Bevel", "BEVEL")
    bevel.width = 0.08
    bevel.segments = 4
    bevel.limit_method = "ANGLE"
    slab("Sparkle", star(0.3, 0.09, points=4), 0.1, 0.0, [gloss("Sparkle", SKY)], bevel=0.03, loc=(0.72, -0.1, 0.62))


def icon_bug():
    """A ladybug."""
    red, dark = gloss("Red", ON_AIR), ink()
    body = sphere("Body", 1.0, (0, 0, -0.15), [red])
    body.scale = (0.85, 0.5, 1.0)
    head = sphere("Head", 0.45, (0, 0.1, 0.82), [dark])
    head.scale = (1.0, 0.6, 0.75)
    for i, (x, z, r) in enumerate(((-0.4, 0.15, 0.17), (0.4, 0.15, 0.17), (-0.38, -0.5, 0.15), (0.38, -0.5, 0.15), (0, -0.85, 0.12))):
        y = -0.5 * math.sqrt(max(0.0, 1 - (x / 0.85) ** 2 - ((z + 0.15) / 1.0) ** 2))
        spot = sphere(f"Spot{i}", r, (x, y + 0.02, z), [dark])
        spot.scale = (1.0, 0.45, 1.0)
    for side in (-1, 1):
        for j, z in enumerate((0.25, -0.2, -0.65)):
            cylinder(f"Leg{side}{j}", 0.06, 0.5, (side * 0.92, 0.15, z), [dark], rot=(0, math.radians(90 - side * 12 * (j - 1)), 0))
        cylinder(f"Feeler{side}", 0.045, 0.5, (side * 0.28, 0.1, 1.25), [dark], rot=(0, math.radians(side * 30), 0))


def icon_volume():
    slab("Speaker", [(-1.0, 0.32), (-0.55, 0.32), (-0.05, 0.8), (-0.05, -0.8), (-0.55, -0.32), (-1.0, -0.32)], 0.4, 0.08,
         [steel()], bevel=0.08)
    amber = amber_plastic()
    for i, r in enumerate((0.45, 0.85)):
        band(f"Wave{i}", r, 0.18, -45, 45, 0.3, [amber], c=(-0.05, 0))


ICONS = (
    ("ic3d_star_off", icon_star_off),
    ("ic3d_arrow_back", icon_arrow_back),
    ("ic3d_chevron", icon_chevron),
    ("ic3d_close", icon_close),
    ("ic3d_search", build_empty_search),
    ("ic3d_live_tv", build_logo),
    ("ic3d_cast", icon_cast),
    ("ic3d_more", icon_more),
    ("ic3d_menu", icon_menu),
    ("ic3d_add", icon_add),
    ("ic3d_add_light", icon_add_light),
    ("ic3d_check", icon_check),
    ("ic3d_play", icon_play),
    ("ic3d_drop_down", icon_drop_down),
    ("ic3d_update", icon_update),
    ("ic3d_refresh", icon_refresh),
    ("ic3d_hq", icon_hq),
    ("ic3d_playlist_play", lambda: icon_playlist("play")),
    ("ic3d_playlist_add", lambda: icon_playlist("add")),
    ("ic3d_view_list", icon_view_list),
    ("ic3d_eye", icon_eye),
    ("ic3d_eye_off", lambda: icon_eye(off=True)),
    ("ic3d_unfold", icon_unfold),
    ("ic3d_signal", icon_signal),
    ("ic3d_settings", icon_settings),
    ("ic3d_qr", icon_qr),
    ("ic3d_pip", icon_pip),
    ("ic3d_phone_link", icon_phone_link),
    ("ic3d_link", icon_link),
    ("ic3d_language", icon_language),
    ("ic3d_info", icon_info),
    ("ic3d_history", icon_history),
    ("ic3d_moon", icon_moon),
    ("ic3d_bug", icon_bug),
    ("ic3d_volume", icon_volume),
)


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

if not ONLY or "icons" in ONLY:
    # 192 px = 48 dp at xxxhdpi: sharp at every size the app draws them (16 to 48 dp). "-- icons ic3d_cast ..." renders
    # only the ones named.
    wanted = [a for a in ONLY if a.startswith("ic3d_")]
    for name, build in ICONS:
        if wanted and name not in wanted:
            continue
        reset()
        bpy.context.scene.cycles.samples = 64
        build()
        studio()
        cam = camera((-0.22, -1.0, 0.24))
        frame(cam, 0.9)
        # The update screen draws its icon 64 dp: 256 px
        render(os.path.join(RES, "drawable-xxxhdpi", f"{name}.png"), 256 if name == "ic3d_update" else 192)

"""Make the lantern station and final bier used by the side-view carry game."""
import math
import os
import sys
import bpy
from mathutils import Vector

OUT = sys.argv[sys.argv.index('--')+1] if '--' in sys.argv else '/tmp/duo-carry-art'
os.makedirs(OUT, exist_ok=True)

def mat(name, color, metal=0, emit=0):
    m = bpy.data.materials.new(name)
    m.diffuse_color = (*color, 1)
    m.use_nodes = True
    bs = m.node_tree.nodes.get('Principled BSDF')
    bs.inputs['Base Color'].default_value = (*color, 1)
    bs.inputs['Roughness'].default_value = .59
    bs.inputs['Metallic'].default_value = metal
    bs.inputs['Emission Color'].default_value = (*color, 1)
    bs.inputs['Emission Strength'].default_value = emit
    return m

def finish(obj, material, bevel):
    obj.data.materials.append(material)
    if bevel:
        m = obj.modifiers.new('Soft edges', 'BEVEL')
        m.width, m.segments = bevel, 3
        obj.modifiers.new('Weighted normals', 'WEIGHTED_NORMAL')
    return obj

def cube(loc, size, material, bevel=.035):
    bpy.ops.mesh.primitive_cube_add(size=1, location=loc)
    obj = bpy.context.object
    obj.dimensions = size
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    return finish(obj, material, bevel)

def cone(loc, radius, tip, depth, material, verts=8):
    bpy.ops.mesh.primitive_cone_add(vertices=verts, radius1=radius, radius2=tip, depth=depth, location=loc)
    return finish(bpy.context.object, material, .018)

def aim(obj, point):
    obj.rotation_euler = (Vector(point) - obj.location).to_track_quat('-Z', 'Y').to_euler()

def add_light(location, color, power, size, target):
    bpy.ops.object.light_add(type='AREA', location=location)
    lamp = bpy.context.object
    lamp.data.color, lamp.data.energy, lamp.data.shape, lamp.data.size = color, power, 'DISK', size
    aim(lamp, target)

def render(name, target, scale, size):
    scene = bpy.context.scene
    bpy.ops.object.camera_add(location=Vector(target) + Vector((3.0, -8.0, 3.9)))
    scene.camera = bpy.context.object
    aim(scene.camera, target)
    scene.camera.data.type, scene.camera.data.ortho_scale = 'ORTHO', scale
    add_light((-3,-4,6), (1,.75,.52), 350, 4, target)
    add_light((3,3,4), (.39,.62,1), 480, 3, target)
    scene.render.engine = 'CYCLES'
    scene.cycles.samples, scene.cycles.use_denoising = 48, False
    scene.render.threads_mode, scene.render.threads = 'FIXED', 3
    scene.world = bpy.data.worlds.new('Ambient')
    scene.world.color = (.22,.22,.22)
    scene.view_settings.view_transform = 'AgX'
    scene.render.film_transparent = True
    scene.render.resolution_x, scene.render.resolution_y = size
    scene.render.resolution_percentage = 100
    scene.render.image_settings.file_format = 'PNG'
    scene.render.image_settings.color_mode = 'RGBA'
    scene.render.filepath = os.path.join(OUT, name + '.png')
    bpy.ops.render.render(write_still=True)

bpy.ops.wm.read_factory_settings(use_empty=True)
stone = mat('Slate', (.13,.17,.24))
trim = mat('Pale stone', (.29,.36,.43))
metal = mat('Aged metal', (.37,.22,.09), .47)
light = mat('Blue-green wick glass', (.065,.72,.62), emit=1.45)
cube((0,0,.10), (1.13,.76,.2), stone)
cube((0,0,.26), (.83,.6,.16), trim)
cone((0,0,.58), .245,.18,.56, stone)
cone((0,0,.87), .39,.33,.13, metal)
cone((0,0,1.15), .24,.24,.43, light, 6)
for angle in range(0,360,60):
    a=math.radians(angle)
    cone((.24*math.cos(a),.24*math.sin(a),1.13), .027,.027,.52, metal)
cone((0,0,1.47), .39,.105,.31, metal)
cone((0,0,1.7), .09,.025,.17, light, 6)
render('supply', (0,0,.88), 2.15, (360,360))

bpy.ops.wm.read_factory_settings(use_empty=True)
stone=mat('Warm slate', (.23,.21,.27))
dark=mat('Carved dark slate', (.105,.108,.16))
gold=mat('Brass inlay', (.47,.29,.1), .34)
under=mat('Recessed top', (.165,.115,.14))
cube((0,0,.09), (3.2,1.02,.18), dark)
for x in [-1.18,-.4,.4,1.18]:
    cube((x,0,.33), (.47,.70,.42), stone)
    cube((x,-.37,.35), (.16,.035,.19), gold, .012)
cube((0,0,.56), (3.25,.96,.13), dark)
cube((0,0,.67), (3.42,1.06,.14), stone)
cube((0,0,.746), (2.94,.67,.025), under, .02)
for y in [-.47,.47]:
    cube((0,y,.743), (3.21,.035,.022), gold, .007)
for x in [-1.52,1.52]:
    cube((x,0,.743), (.046,.9,.022), gold, .007)
render('bier', (0,0,.44), 3.94, (520,255))

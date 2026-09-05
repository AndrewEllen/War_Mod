"""Check exported geometry for the reported rotor and coplanar-face regressions."""
import itertools
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
MODELS = ROOT / 'src/main/resources/assets/war_mod/models/block'
rotor = json.loads((Path(__file__).parent / 'civil_defence/rotor.json').read_text())


def bounds_key(a, b):
    return tuple(round(v, 5) for v in a + b)


shapes = {bounds_key(c['from'], c['to']) for c in rotor}
for cube in rotor:
    a, b = cube['from'], cube['to']
    # Quarter turn about the renderer's shaft centre (y=9, z=8).
    assert bounds_key([a[0], 17-b[2], a[1]-1], [b[0], 17-a[2], b[1]-1]) in shapes
    assert bounds_key([16-b[0], a[1], a[2]], [16-a[0], b[1], b[2]]) in shapes
print('PASS: exact fourfold rotor symmetry and mirrored ends')

base = json.loads((MODELS / 'air_raid_siren_base.json').read_text())['elements']
radius = max(math.hypot(y-9, z-8) for c in rotor
             for y in [c['from'][1], c['to'][1]] for z in [c['from'][2], c['to'][2]])
housing = [c for c in base if c['name'].startswith('stator')]
clearance = min(math.hypot(max(c['from'][1]-9, 9-c['to'][1], 0),
                           max(c['from'][2]-8, 8-c['to'][2], 0)) for c in housing)-radius
assert clearance > 0, 'Rotor can strike its housing'
print(f'PASS: full-rotation housing clearance {clearance:.4f} model units')

axes = {'west': (0, False), 'east': (0, True), 'down': (1, False),
        'up': (1, True), 'north': (2, False), 'south': (2, True)}
planes = {}
for cube in base:
    for face in cube['faces']:
        axis, positive = axes[face]
        others = [i for i in range(3) if i != axis]
        plane = (axis, round((cube['to'] if positive else cube['from'])[axis], 5))
        rectangle = [cube['from'][i] for i in others] + [cube['to'][i] for i in others]
        planes.setdefault(plane, []).append((cube['name'], rectangle))
for plane, faces in planes.items():
    for (name_a, a), (name_b, b) in itertools.combinations(faces, 2):
        overlaps = (min(a[2], b[2])-max(a[0], b[0]) > 1e-6
                    and min(a[3], b[3])-max(a[1], b[1]) > 1e-6)
        assert not overlaps, (plane, name_a, name_b)
print('PASS: no overlapping coplanar housing faces')

light = json.loads((MODELS / 'red_cage_light.json').read_text())['elements']
cross = [c for c in light if c['name'].startswith('top_cross')]
assert len(cross) == 3 and all(c['from'][1] == 11.2 and c['to'][1] == 11.64 for c in cross)
sender = json.loads((MODELS / 'wireless_redstone_sender.json').read_text())['elements']
assert not any(c['name'] == 'antenna_crossbar' for c in sender)
print('PASS: flush cage cross and straight transmitter antenna')

# Check runtime blockstate rotations against the actual exported mounting base.
light_states = json.loads((MODELS.parent.parent / 'blockstates/red_cage_light.json').read_text())['variants']
radio_states = json.loads((MODELS.parent.parent / 'blockstates/wireless_redstone.json').read_text())['multipart']
assert len(light_states) == 24 and len(radio_states) == 48

def check_base_mount(face, facing, model):
    elements = json.loads((MODELS / (model['model'].split('/')[-1]+'.json')).read_text())['elements']
    base = next(c for c in elements if c['name'] in ('flat_stone_base', 'mounting_flange'))
    for x,z in itertools.product((base['from'][0],base['to'][0]), (base['from'][2],base['to'][2])):
        point = [x-8,-8,z-8]
        rx,ry = math.radians(-model['x']),math.radians(-model['y'])
        x,y,z = point
        y,z = y*math.cos(rx)-z*math.sin(rx),y*math.sin(rx)+z*math.cos(rx)
        x,z = x*math.cos(ry)+z*math.sin(ry),-x*math.sin(ry)+z*math.cos(ry)
        x,y,z = x+8,y+8,z+8
        distance = y if face=='floor' else 16-y if face=='ceiling' else {'north':16-z,'south':z,'east':x,'west':16-x}[facing]
        assert abs(distance)<1e-6, (face,facing,model,point)

for state,model in light_states.items():
    props = dict(s.split('=') for s in state.split(','))
    check_base_mount(props['face'],props['facing'],model)
for part in radio_states:
    check_base_mount(part['when']['face'],part['when']['facing'],part['apply'])
print('PASS: every light and radio model base lies flush on its selected supporting face')

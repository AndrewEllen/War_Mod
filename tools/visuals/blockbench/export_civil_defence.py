"""Export the saved Blockbench rotor to the mod's custom geometry renderer."""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
rotor = json.loads((Path(__file__).parent / 'civil_defence/rotor.json').read_text())
rows = []
masks = []
for cube in rotor:
    values = cube['from'] + cube['to'] + cube['uv']
    rows.append('        {' + ', '.join(f'{v:.5f}F' for v in values) + '}')
    masks.append(str(sum(1 << i for i, visible in enumerate(cube['faces']) if visible)))
source = '''package com.andye.warmod.civildefence.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;

/** Generated from the rotor group in civil_defence/air_raid_siren.bbmodel. */
final class SirenRotorMesh {
    private static final float[][] CUBES = {
ROWS
    };
    private static final int[] VISIBLE_FACES = {MASKS};
    private static final int[][] FACES = {
        {1,0,3,2, 0,0,-1}, {4,5,6,7, 0,0,1},
        {0,4,7,3, -1,0,0}, {5,1,2,6, 1,0,0},
        {3,7,6,2, 0,1,0}, {0,1,5,4, 0,-1,0}
    };
    private static final float[][][] VERTICES = vertices();
    private SirenRotorMesh() { }
    private static float[][][] vertices() {
        float[][][] vertices = new float[CUBES.length][][];
        for (int i=0; i<CUBES.length; i++) {
            float[] c = CUBES[i];
            vertices[i] = new float[][] {{c[0],c[1],c[2]}, {c[3],c[1],c[2]}, {c[3],c[4],c[2]}, {c[0],c[4],c[2]},
                {c[0],c[1],c[5]}, {c[3],c[1],c[5]}, {c[3],c[4],c[5]}, {c[0],c[4],c[5]}};
        }
        return vertices;
    }
    static void render(PoseStack.Pose pose, VertexConsumer buffer, int light) {
        for (int index=0; index<CUBES.length; index++) {
            float[] c = CUBES[index];
            float[][] p = VERTICES[index];
            for (int face = 0; face < FACES.length; face++) {
                if ((VISIBLE_FACES[index] & (1 << face)) == 0) continue;
                int[] f = FACES[face];
                for (int i = 0; i < 4; i++) {
                float[] v = p[f[i]];
                float u = (i == 0 || i == 3 ? c[6] : c[8]) / 128;
                float t = (i < 2 ? c[9] : c[7]) / 128;
                buffer.addVertex(pose, (v[0]-8)/16, (v[1]-9)/16, (v[2]-8)/16)
                    .setColor(255,255,255,255).setUv(u,t).setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(light).setNormal(pose, f[4], f[5], f[6]);
                }
            }
        }
    }
}
'''.replace('ROWS', ',\n'.join(rows)).replace('MASKS', ', '.join(masks))
target = ROOT / 'src/client/java/com/andye/warmod/civildefence/client/SirenRotorMesh.java'
target.write_text(source)
assets = ROOT / 'src/main/resources/assets/war_mod'
data = ROOT / 'src/main/resources/data'
def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False)+'\n', encoding='utf-8')

rotations = {'north': 0, 'east': 90, 'south': 180, 'west': 270}
mounts = {'floor': 0, 'wall': 90, 'ceiling': 180}
write(assets/'blockstates/red_cage_light.json', {'variants': {
    f'face={face},facing={facing},lit={str(lit).lower()}': {
        'model': 'war_mod:block/red_cage_light'+('_on' if lit else ''), 'x': x, 'y': y}
    for face,x in mounts.items() for facing,y in rotations.items() for lit in (False,True)}})
write(assets/'blockstates/air_raid_siren.json', {'variants': {f'facing={f}': {'model': 'war_mod:block/air_raid_siren_base', 'y': y} for f,y in rotations.items()}})
wireless = []
for mode in ('sender', 'receiver'):
    off = json.loads((assets/f'models/block/wireless_redstone_{mode}.json').read_text())
    for element in off['elements']:
        if element['name'].startswith('redstone_'):
            for face in element['faces'].values():
                face['uv'] = [v+4 if i%2==0 else v for i,v in enumerate(face['uv'])]
    write(assets/f'models/block/wireless_redstone_{mode}_on.json', off)
    for face,x in mounts.items():
        for facing,y in rotations.items():
            for powered in (False,True):
                wireless.append({'when': {'receiver': str(mode=='receiver').lower(), 'face': face, 'facing': facing,
                    'power': '|'.join(map(str, range(1,16))) if powered else '0'},
                    'apply': {'model': f'war_mod:block/wireless_redstone_{mode}'+('_on' if powered else ''), 'x': x, 'y': y}})
write(assets/'blockstates/wireless_redstone.json', {'multipart': wireless})
recipes = {
    'red_cage_light': (['III','IGI','CRC'], {'I':'minecraft:iron_bars','G':'minecraft:red_stained_glass','C':'minecraft:copper_ingot','R':'minecraft:redstone'},2),
    'air_raid_siren': (['III','CRC','ISI'], {'I':'minecraft:iron_ingot','C':'minecraft:copper_ingot','R':'minecraft:redstone','S':'minecraft:stone'},1),
    'wireless_redstone': ([' C ','RQR','SSS'], {'C':'minecraft:copper_ingot','R':'minecraft:redstone','Q':'minecraft:quartz','S':'minecraft:stone'},2)
}
for name,(pattern,key,count) in recipes.items():
    model = 'wireless_redstone_sender' if name=='wireless_redstone' else name
    write(assets/f'items/{name}.json', {'model': {'type':'minecraft:model','model':f'war_mod:block/{model}'}})
    write(data/f'war_mod/recipe/{name}.json', {'type':'minecraft:crafting_shaped','category':'redstone','pattern':pattern,'key':key,'result':{'id':f'war_mod:{name}','count':count}})
    write(data/f'war_mod/loot_table/blocks/{name}.json', {'type':'minecraft:block','pools':[{'rolls':1,'entries':[{'type':'minecraft:item','name':f'war_mod:{name}'}],'conditions':[{'condition':'minecraft:survives_explosion'}]}]})
langpath = assets/'lang/en_us.json'
lang = json.loads(langpath.read_text(encoding='utf-8'))
for key,value in {'red_cage_light':'Red Cage Light','air_raid_siren':'Air Raid Siren','wireless_redstone':'Wireless Redstone'}.items(): lang[f'block.war_mod.{key}']=value
lang['subtitles.war_mod.air_raid_siren']='Air raid siren wails'
write(langpath,lang)
tags = data/'minecraft/tags/block/mineable/pickaxe.json'
tag = json.loads(tags.read_text())
for name in recipes:
    if f'war_mod:{name}' not in tag['values']: tag['values'].append(f'war_mod:{name}')
write(tags,tag)
print(f'Exported {len(rotor)} rotor cuboids, blockstates, recipes, loot and items.')


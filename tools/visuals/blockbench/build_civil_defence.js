// Run in Blockbench through its MCP risky_eval tool. Each invocation builds
// the named model in a NEW java_block project, leaving other projects intact.
(function () {
    const fs = require('fs');
    const root = 'D:/Minecraft Modding/War_Mod';
    const name = globalThis.civilDefenceModel || 'air_raid_siren';
    const out = root + '/tools/visuals/blockbench/civil_defence';
    fs.mkdirSync(out, {recursive: true});
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 128;
    const ctx = canvas.getContext('2d');
    const palette = ['#7b8990','#323c42','#abb7ba','#ad873f','#660c16','#f62a38','#233d40','#d9452a','#33c3ba','#111a20','#aaa9a6','#edc775','#ff7780','#8c2630','#bdc7c6','#526068'];
    let seed = 74291;
    function random() { seed = (Math.imul(seed,1664525)+1013904223)>>>0; return seed/4294967296; }
    palette.forEach((color,i) => {
        const ox=(i%4)*32, oy=Math.floor(i/4)*32;
        const rgb=color.match(/[a-f0-9]{2}/g).map(x=>parseInt(x,16));
        for(let y=0;y<32;y++) for(let x=0;x<32;x++) {
            let v=(random()-.5)*12 + (y%4===0?4:0);
            if(x===0||y===0) v+=19;
            if(x===31||y===31) v-=24;
            if((i===4||i===5||i===12||i===13)) v+=(x%8<2?16:0);
            ctx.fillStyle=`rgb(${rgb.map(c=>Math.max(0,Math.min(255,c+v))).join(',')})`;
            ctx.fillRect(ox+x,oy+y,1,1);
        }
        if(i===10) {
            for(let y=2;y<30;y+=4)for(let x=2;x<30;x+=4) {
                const grey=140+Math.floor(random()*60);
                ctx.fillStyle=`rgb(${grey},${grey},${grey-3})`;
                ctx.fillRect(ox+x,oy+y,3+Math.floor(random()*3),2+Math.floor(random()*3));
            }
        }
        if(i<4||i===15) {
            ctx.fillStyle='rgba(221,232,230,.25)';
            for(let n=0;n<9;n++)ctx.fillRect(ox+2+Math.floor(random()*25),oy+2+Math.floor(random()*27),2+Math.floor(random()*4),1);
        }
    });
    Project.texture_width=Project.texture_height=128;
    const tex = new Texture({name:'civil_defence.png',id:'0',namespace:'war_mod',folder:'block'}).fromDataURL(canvas.toDataURL()).add(false);
    tex.particle=true;
    const groups = {};
    function group(n,origin=[8,0,8]) { const g=new Group({name:n,origin}).init(); groups[n]=g; return g; }
    group('fixed'); group('rotor',[8,9,8]);
    function cube(n,a,b,t=0,g='fixed') {
        const c=new Cube({name:n,from:a,to:b,autouv:0}).addTo(groups[g]).init();
        const u=(t%4)*32,v=Math.floor(t/4)*32;
        Object.values(c.faces).forEach(f=>{f.texture=tex.uuid;f.uv=[u+1,v+1,u+31,v+31];});
        return c;
    }
    function ring(n,x0,x1,r,inner,t,g='fixed') {
        for(let y=-Math.ceil(r);y<Math.ceil(r);y++)for(let z=-Math.ceil(r);z<Math.ceil(r);z++) {
            const d=(y+.5)**2+(z+.5)**2;
            if(d<=r*r&&d>=inner*inner) cube(n+'_'+y+'_'+z,[x0,9+y,8+z],[x1,10+y,9+z],t,g);
        }
    }
    if(name==='air_raid_siren') {
        cube('bolted_foundation',[1,0,3],[15,1,13],1);
        cube('cast_plinth',[4,1,4],[12,2,12],0);
        cube('motor_foot',[6,2,6],[10,6,10],15);
        for(const x of [2,13])for(const z of [4,11]) cube('foundation_hex_bolt',[x,1,z],[x+1,1.65,z+1],2);
        ring('stepped_motor',5,11,3.5,0,0);
        cube('junction_box',[6,12,6],[10,14,10],0);
        cube('junction_lid',[5.75,14,5.75],[10.25,14.5,10.25],2);
        cube('serial_plate',[6.25,8,4.4],[9.75,10,4.55],3);
        for(const x of [6.5,9]) cube('plate_rivet',[x,8.3,4.3],[x+.3,8.6,4.5],2);
        cube('rating_stripe',[7,9.2,4.29],[9.2,9.4,4.4],1);
        for(const side of [0,1]) {
            const x=side?11:1;
            ring('stator_inner_rim',x,x+.65,5,3.7,2);
            ring('stator_outer_rim',x+3.35,x+4,5,3.7,0);
            ring('stator_centre_band',x+1.65,x+2.3,5,3.7,15);
            // Square vent ribs bridge the rims, leaving actual openings.
            for(const [y,z] of [[-4,-2],[-4,1],[3,-2],[3,1],[-2,-5],[1,-5],[-2,4],[1,4],[-3,-4],[2,3],[-3,3],[2,-4]])
                for(const [a,b] of [[.65,1.65],[2.3,3.35]])
                    cube('stator_vent_bridge',[x+a,9+y,8+z],[x+b,10+y,9+z],0);
            cube('rotor_hub_core',[x+.8,8,7],[x+3.2,10,9],2,'rotor');
            // Four identical shoulders and blades around the exact (y=9,z=8) shaft centre.
            for(const [y,z,dy,dz] of [[-1.5,-.5,.5,1],[1,-.5,.5,1],[-.5,-1.5,1,.5],[-.5,1,1,.5]])
                cube('rotor_hub_step',[x+.8,9+y,8+z],[x+3.2,9+y+dy,8+z+dz],2,'rotor');
            for(const [y,z,dy,dz] of [[-3,-.5,1.5,1],[1.5,-.5,1.5,1],[-.5,-3,1,1.5],[-.5,1.5,1,1.5]])
                cube('rotor_vane',[x+.95,9+y,8+z],[x+3.05,9+y+dy,8+z+dz],3,'rotor');
            cube('rotor_axle_cap',[side?14.9:.6,8.5,7.5],[side?15.4:1.1,9.5,8.5],1,'rotor');
        }
        cube('rotor_shaft',[1.1,8.7,7.7],[14.9,9.3,8.3],1,'rotor');
    } else if(name==='red_cage_light') {
        cube('mounting_flange',[3,0,3],[13,1,13],1);
        cube('cast_base',[4,1,4],[12,3,12],15);
        cube('red_prismatic_lens',[5,3,5],[11,13,11],4);
        cube('lens_shoulder',[5.5,13,5.5],[10.5,14,10.5],4);
        for(const x of [4.35,11]) for(const z of [4.35,11]) cube('square_cage_upright',[x,2.7,z],[x+.65,14.5,z+.65],1);
        for(const y of [3,6.5,10,14]) {
            cube('cage_front',[4.2,y,4.2],[11.8,y+.55,4.85],1);
            cube('cage_back',[4.2,y,11.15],[11.8,y+.55,11.8],1);
            cube('cage_left',[4.2,y,4.85],[4.85,y+.55,11.15],1);
            cube('cage_right',[11.15,y,4.85],[11.8,y+.55,11.15],1);
        }
        cube('top_cross_spine',[7.6,14,4.85],[8.4,14.55,11.15],1);
        cube('top_cross_left',[4.85,14,7.6],[7.6,14.55,8.4],1);
        cube('top_cross_right',[8.4,14,7.6],[11.15,14.55,8.4],1);
        cube('power_indicator',[7.25,1.6,3.8],[8.75,2.5,4.05],4);
        for(const x of [3.4,11.6])for(const z of [3.4,11.6])cube('mounting_bolt',[x,1,z],[x+1,1.5,z+1],2);
    } else {
        cube('flat_stone_base',[0,0,0],[16,2,16],10);
        cube('frequency_display',[4.5,3.35,4.5],[8,3.55,6.5],9);
        for(let x=5;x<8;x++)cube('display_digit',[x,3.55,5],[x+.35,3.6,6],8);
        cube('mode_indicator',[10,3.35,5],[11,3.6,6],name.endsWith('receiver')?8:7);
        cube('insulated_mount',[7,3.35,8],[9,4.5,10],1);
        if(name.endsWith('receiver')) {
            cube('dish_stem',[7.5,4.5,8.5],[8.5,6,9.5],2);
            cube('dish_back',[6,6,9.5],[10,10,10.25],0);
            cube('dish_recess',[6,6,9.1],[10,10,9.5],1);
            cube('dish_left_lip',[5,6,8],[6,10,10],2);
            cube('dish_right_lip',[10,6,8],[11,10,10],2);
            cube('dish_top_lip',[6,10,8],[10,11,10],2);
            cube('dish_bottom_lip',[6,5,8],[10,6,10],2);
            cube('dish_feed',[7.6,7.6,6.5],[8.4,8.4,9.5],3);
        } else {
            cube('antenna_lower',[7.65,4.5,8.65],[8.35,8,9.35],2);
            cube('antenna_whip',[7.8,8,8.8],[8.2,13,9.2],2);
            cube('antenna_tip',[7.6,12.8,8.6],[8.4,13.5,9.4],7);
        }
        for(const c of groups.fixed.children)if(c.name!=='flat_stone_base') { c.from[1]-=1.35; c.to[1]-=1.35; }
        cube('redstone_trace',[7.5,2,2],[8.5,2.08,14],4);
        cube('redstone_trace_cross',[2,2,7.5],[14,2.08,8.5],4);
        for(const x of [3,12]) {
            cube('indicator_post',[x,2,10],[x+1,3.5,11],3);
            cube('redstone_indicator',[x-.2,3.5,9.8],[x+1.2,4.5,11.2],4);
        }
    }
    if(name==='red_cage_light') for(const c of groups.fixed.children) {
        c.from[1]=Math.round(c.from[1]*.8*10000)/10000;
        c.to[1]=Math.round(c.to[1]*.8*10000)/10000;
    }
    // Omit buried/contact faces, including faces covered by several adjacent voxels.
    // This keeps the stepped housing watertight without coincident internal quads.
    const faceAxes = {west:[0,-1],east:[0,1],down:[1,-1],up:[1,1],north:[2,-1],south:[2,1]};
    for(const g of Object.values(groups)) for(const c of g.children) for(const [face,[axis,sign]] of Object.entries(faceAxes)) {
        const plane=sign>0?c.to[axis]:c.from[axis], axes=[0,1,2].filter(i=>i!==axis);
        let visible=[[c.from[axes[0]],c.from[axes[1]],c.to[axes[0]],c.to[axes[1]]]];
        for(const other of g.children) {
            if(other===c || (sign>0 ? other.from[axis]>plane+1e-6 || other.to[axis]<=plane+1e-6 : other.to[axis]<plane-1e-6 || other.from[axis]>=plane-1e-6)) continue;
            const cover=[other.from[axes[0]],other.from[axes[1]],other.to[axes[0]],other.to[axes[1]]];
            visible=visible.flatMap(r=>{
                const a=Math.max(r[0],cover[0]),b=Math.max(r[1],cover[1]),d=Math.min(r[2],cover[2]),e=Math.min(r[3],cover[3]);
                if(d-a<=1e-6||e-b<=1e-6)return [r];
                return [[r[0],r[1],a,r[3]],[d,r[1],r[2],r[3]],[a,r[1],d,b],[a,e,d,r[3]]].filter(s=>s[2]-s[0]>1e-6&&s[3]-s[1]>1e-6);
            });
            if(!visible.length)break;
        }
        if(!visible.length)c.faces[face].texture=null;
    }
    Canvas.updateAll();
    const texturePath=root+'/src/main/resources/assets/war_mod/textures/block/civil_defence.png';
    fs.mkdirSync(require('path').dirname(texturePath),{recursive:true});
    fs.writeFileSync(texturePath,Buffer.from(canvas.toDataURL().split(',')[1],'base64'));
    const clientTexture=texturePath.replace('/main/','/client/');
    fs.mkdirSync(require('path').dirname(clientTexture),{recursive:true}); fs.copyFileSync(texturePath,clientTexture);
    function model(elements) {
        const data=JSON.parse(Codecs.java_block.compile());
        data.textures={'0':'war_mod:block/civil_defence',particle:'war_mod:block/civil_defence'};
        data.elements=data.elements.filter(e=>elements.has(e.name));
        data.display={gui:{rotation:[25,225,0],translation:[0,0,0],scale:[.85,.85,.85]},ground:{translation:[0,3,0],scale:[.5,.5,.5]},fixed:{rotation:[0,180,0],scale:[.8,.8,.8]},thirdperson_righthand:{rotation:[75,45,0],translation:[0,2.5,0],scale:[.375,.375,.375]}};
        return data;
    }
    function write(n,data){ const p=root+'/src/main/resources/assets/war_mod/models/block/'+n+'.json';fs.mkdirSync(require('path').dirname(p),{recursive:true});fs.writeFileSync(p,JSON.stringify(data,null,2)+'\n'); }
    const all=new Set(Cube.all.map(c=>c.name));
    write(name,model(all));
    if(name==='air_raid_siren') {
        write(name+'_base',model(new Set(groups.fixed.children.map(c=>c.name))));
        // Export exact Blockbench cuboids for the existing custom-geometry renderer pattern.
        fs.writeFileSync(out+'/rotor.json',JSON.stringify(groups.rotor.children.map(c=>({from:c.from,to:c.to,uv:c.faces.north.uv,
            faces:['north','south','west','east','up','down'].map(f=>c.faces[f].texture!==null)})),null,2));
    }
    if(name==='red_cage_light') {
        const lit=model(all);
        for(const e of lit.elements)if(e.name.includes('lens')||e.name==='power_indicator')for(const f of Object.values(e.faces)){ f.uv=f.uv.map((n,i)=>i%2===0?n+4:n); }
        write(name+'_on',lit);
    }
    fs.writeFileSync(out+'/'+name+'.bbmodel',Codecs.project.compile());
    return JSON.stringify({name,cubes:Cube.all.length,textures:Texture.all.length,exported:true});
})();

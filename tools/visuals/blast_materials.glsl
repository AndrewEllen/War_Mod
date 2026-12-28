#if defined PROGRAM_GBUFFERS_ENTITIES_TRANSLUCENT
    // Other translucent entities still use the normal Photon layer.
    warModLayer = vec4(0.0);
    warModRange = vec4(0.0);
    if (uv.x > 7.98 && uv.x <= 61.01 && mod(uv.x+0.02,4.0) <= 1.04) {
        int tag = int(floor((uv.x + 0.25) / 4.0));
        float band = floor((uv.y+0.1)*0.5);
        vec2 p = 2.0 * (uv - vec2(float(tag)*4.0,2.0*band)) - 1.0;
        vec3 physical = (position_scene - gbufferModelViewInverse[3].xyz) * exp2(band/64.0);
        float rangeToParticle = length(physical);
        vec3 ray = physical / max(0.001,rangeToParticle);
        float visibility = 1.0;
#ifdef LOD_MOD_ACTIVE
        // Compare against the distance of the real terrain and water, not the
        // compressed mesh. The two renderers use different projection matrices.
        ivec2 at = ivec2(gl_FragCoord.xy);
        float lodZ = min(texelFetch(lod_depth_tex_solid,at,0).x,texelFetch(lod_depth_tex,at,0).x);
        if (lodZ < 1.0) {
            float ground = length(screen_to_view_space(vec3(coord,lodZ),true,true));
            float margin = clamp(ground*0.014,2.0,30.0);
            visibility *= smoothstep(-margin,margin,ground-rangeToParticle);
        }
#endif
        if (visibility < 0.001) discard;
#if defined WORLD_OVERWORLD
        // A glow on the lens is screen-space. For everything in the world
        // compare the real fragment range against Photon's first cloud hit.
        if (tag != 4) {
            vec4 clouds = texelFetch(colortex18,ivec2(gl_FragCoord.xy),0);
            float behind = smoothstep(0.0, max(2.0,0.008*clouds.x),rangeToParticle-clouds.x);
            visibility *= mix(1.0, smoothstep(0.12,1.0,clouds.y),behind);
#if defined BLOCKY_CLOUDS && defined BLOCKY_CLOUDS_LAYER_2
            behind = smoothstep(0.0, max(2.0,0.008*clouds.z),rangeToParticle-clouds.z);
            visibility *= mix(1.0, smoothstep(0.12,1.0,clouds.w),behind);
#endif
            if (visibility < 0.001) discard;
        }
#endif
        float rr = dot(p,p);
        vec3 tintLinear = tint.rgb * tint.rgb;
        float a = clamp(tint.a,0.0,1.0)*visibility;
        vec3 c;
        if (tag == 6 || tag == 7) {
            float edge = tag == 7 ? p.y*p.y : rr;
            float noise = textureLod(gtexture,0.5+0.5*p,0.0).a;
            a *= (1.0-smoothstep(0.05,1.0,edge)) * (tag == 7 ? 0.65+0.21*noise : 0.24+0.35*noise);
            c = mix(vec3(0.135,0.152,0.184),vec3(1.38,1.42,1.51),smoothstep(-0.13,0.31,sun_dir.y));
            c *= tag == 7 ? 0.90 + 0.18*noise : 0.79 + 0.36*noise;
            c += vec3(1.27,0.60,0.24)*warModBlast.w*
                (0.20+0.80*max(dot(ray,blastDirection()),0.0));
        } else if (tag == 12) {
            // Ground roll shares the world-depth pass with the exhaust. Only
            // the freshly emitted core catches warm light from the engine.
            float noise = textureLod(gtexture,0.5+0.5*p,0.0).a;
            a *= (1.0-smoothstep(0.14,0.99,rr))*(0.16+0.36*noise);
            c = mix(vec3(0.04,0.05,0.075),vec3(0.38,0.40,0.44),smoothstep(-0.13,0.31,sun_dir.y));
            c *= 0.66+0.42*noise-0.16*p.y;
            c += vec3(0.45,0.17,0.034)*smoothstep(0.04,0.125,tint.r-tint.b)*(0.32+0.68*noise);
        } else if (tag == 11) {
            float downstream = 0.5+0.5*p.y;
            float edge = abs(p.x);
            float heat = exp(-4.8*edge*edge - 2.8*downstream);
            a *= (1.0-smoothstep(0.05,0.96,edge))*(1.0-smoothstep(0.06,0.94,downstream));
            c = mix(vec3(3.0,0.48,0.11),vec3(13.0,10.9,7.6),smoothstep(0.03,0.69,heat));
        } else if (tag == 15) {
            // Grazing rays pick up the edges of the thin condensation sheet.
            float axial = clamp(0.5+0.5*p.x,0.0,1.0);
            vec3 normal = cross(dFdx(position_scene),dFdy(position_scene));
            float grazing = abs(dot(normal / max(length(normal),1e-10),ray));
            float edge = 1.0-smoothstep(0.02,0.24,grazing);
            float roll = 0.8+0.2*cos(12.0*axial+2.0*sin(3.14159*p.y));
            a *= (0.13+0.76*edge)*pow(axial,2.2)*roll;
            c = mix(vec3(0.48,0.72,0.86), vec3(0.64,1.52,2.7),pow(axial,5.0));
        } else if (tag == 9 || tag == 10) {
            // The condensation sheet is thin and bright at grazing angles.
            // Keep the noise continuous around the circumference.
            float axial = 0.5 + 0.5*p.x;
            float noise = textureLod(gtexture,vec2(axial,0.5+0.4*sin(3.14159*p.y)),0.0).a;
            if (tag == 9) {
                a *= smoothstep(0.0,0.35,axial)*(1.0-smoothstep(0.82,1.0,axial))*(0.42+0.87*noise);
            } else {
                a *= 1.4*smoothstep(0.0,0.24,axial)*(1.0-smoothstep(0.7,1.0,axial));
            }
            c = mix(vec3(0.32,0.42,0.61),vec3(1.7,1.96,2.1),smoothstep(-0.13,0.31,sun_dir.y));
        } else if (tag == 13) {
            if (rr >= 1.0) discard;
            // A white point on the coast. Only the tip heats on descent.
            a *= exp(-4.4*rr);
            c = tintLinear * (5.0 + 11.0*exp(-7.0*rr));
        } else if (tag == 14) {
            float aft = clamp(0.5+0.5*p.x,0.0,1.0);
            float rim = pow(1.0-aft,5.0);
            c = tintLinear * (0.49 + 7.6*rim);
            a *= 0.73 + 0.22*rim;
        } else if (tag == 8) {
            if (rr >= 1.0) discard;
            a *= exp(-5.5*rr);
            c = vec3(29.0,18.0,7.2);
        } else if (tag == 4) {
            // A valley or lake is below the horizon even when no solid
            // terrain was written in the vanilla depth buffer.
            float horizon = warModBlast.w > 0.0 ? normalize(warModBlast.xyz + vec3(0,0.1,0)).y : -1.0;
            a *= smoothstep(horizon-0.032,horizon+0.004,ray.y);
            float flare = exp(-7.3 * rr) * (1.0 - smoothstep(0.66,1.0,rr));
            a *= flare;
            c = vec3(115.0,85.0,47.0) * (0.45+0.55*flare);
        } else if (tag == 5) {
            float grazing = abs(dot(normalize(tint.rgb * 2.0 - 1.0), normalize(position_scene - gbufferModelViewInverse[3].xyz)));
            float ring = smoothstep(0.0,0.085,grazing)*(1.0-smoothstep(0.08,0.55,grazing));
            a *= 0.26 * ring * smoothstep(1.0,9.0,length(position_scene));
            c = vec3(0.79,0.82,0.88) + vec3(1.3,0.57,0.28) * warModBlast.w;
        } else {
            if (rr > 0.99) discard;
            vec2 tile = (floor(p*15.0)+0.5)/15.0;
            float cloudlet = textureLod(gtexture,0.5+0.5*tile,0.0).a;
            float fall = tag == 3 ? mix(rr,dot(tile,tile),0.16) : dot(tile,tile);
            a = min(1.0,a*1.46) * (0.48 + 0.52*cloudlet) * (1.0 - smoothstep(0.22,0.95,fall));
            if (a < 0.024) discard;
            if (tag==2) {
                float warmth = smoothstep(0.09,0.65,tint.r-tint.b);
                float hot = warmth * smoothstep(0.40,0.96,tint.r);
                float heightMix = smoothstep(60.0,285.0,position_scene.y + cameraPosition.y);
                vec3 shade = mix(vec3(0.29,0.23,0.24),vec3(0.45,0.48,0.62),heightMix);
                float rim = (0.5 - 0.27*tile.x + 0.22*tile.y) * (0.55 + heightMix);
                vec3 sunset = vec3(1.15,0.60,0.27) * rim;
                c = (tintLinear * (shade + sunset) * 0.93 + vec3(0.011,0.012,0.018)) * (0.73 + 0.4*cloudlet);
                c += vec3(1.0,0.75,0.42)*tintLinear*hot*(1.8 + 22.0*tintLinear.g) * (1.0 + 1.15*warModBlast.w);
            } else {
                // Fade spray into the scene at contact with a bank or treetop.
                float solidDepth = texelFetch(depthtex1, ivec2(gl_FragCoord.xy), 0).x;
                if (solidDepth < 1.0) {
                    vec3 solid = view_to_scene_space(screen_to_view_space(vec3(coord,solidDepth),true));
                    a *= smoothstep(0.0,5.0,distance(solid,position_scene));
                }
                a *= 0.55;
                c = mix(vec3(0.81,0.55,0.36),vec3(0.61,0.67,0.72),
                    smoothstep(0.01,0.09,tint.b-tint.r)) * tintLinear + vec3(0.045,0.037,0.04);
                c = mix(c,c.r * vec3(2.6,1.7,1.25),warModBlast.w);
            }
        }
        if (a < (tag == 4 ? 0.00012 : tag >= 5 ? 0.003 : 0.024)) discard;
        fragment_color = vec4(0.0);
        warModLayer = vec4(c*a,a);
        warModRange = vec4(min(rangeToParticle,8192.0)*a,0.0,0.0,a);
        return;
    }
#endif

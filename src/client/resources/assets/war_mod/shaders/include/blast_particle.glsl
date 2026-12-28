float rr = dot(p,p);
vec3 tintLinear = tint.rgb * tint.rgb;
float a = clamp(tint.a,0.0,1.0)*visibility;
vec3 c;
if (tag == 6 || tag == 7) {
    float edge = tag == 7 ? p.y*p.y : rr;
    float noise = textureLod(warModNoise,0.5+0.5*p,0.0).a;
    a *= (1.0-smoothstep(0.05,1.0,edge)) * (tag == 7 ? 0.65+0.21*noise : 0.24+0.35*noise);
    c = mix(vec3(0.135,0.152,0.184),vec3(1.38,1.42,1.51),smoothstep(-0.13,0.31,sun_dir.y));
    c *= tag == 7 ? 0.90 + 0.18*noise : 0.79 + 0.36*noise;
    c += vec3(1.27,0.60,0.24)*warModBlast.w*
        (0.20+0.80*max(dot(ray,blastDirection()),0.0));
} else if (tag == 12) {
    // Ground roll shares the world-depth pass with the exhaust. Only
    // the freshly emitted core catches warm light from the engine.
    float noise = textureLod(warModNoise,0.5+0.5*p,0.0).a;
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
    float noise = textureLod(warModNoise,vec2(axial,0.5+0.4*sin(3.14159*p.y)),0.0).a;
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
    float grazing = abs(dot(normalize(tint.rgb * 2.0 - 1.0), ray));
    float ring = smoothstep(0.0,0.085,grazing)*(1.0-smoothstep(0.08,0.55,grazing));
    a *= 0.26 * ring * smoothstep(1.0,9.0,length(position_scene));
    c = vec3(0.79,0.82,0.88) + vec3(1.3,0.57,0.28) * warModBlast.w;
} else {
    if (rr > 0.99) discard;
    vec2 tile = (floor(p*15.0)+0.5)/15.0;
    float cloudlet = textureLod(warModNoise,0.5+0.5*tile,0.0).a;
    float fall = dot(tile,tile);
    if (tag == 3) {
        // Sample two fixed octaves in local space. The CPU mirrors the UV
        // per lobe, keeping the folds stable as the temperature falls.
        vec2 cell = (floor(p * 9.0) + 0.5) / 9.0;
        float fold = textureLod(warModNoise, 0.42 + 0.23 * cell, 0.0).a;
        float fine = textureLod(warModNoise, 0.57 - 0.33 * tile.yx, 0.0).a;
        float relief = clamp(1.1 * (fold - 0.48) + 0.62 * (fine - 0.34), -0.45, 0.45);
        fall = mix(rr, fall, 0.23) + relief * (0.68 - 0.60 * rr);
        cloudlet *= 1.0 - 0.68 * relief;
    }
    a = min(1.0,a*1.46) * (0.48 + 0.52*cloudlet) * (1.0 - smoothstep(0.22,0.95,fall));
    if (a < (tag == 3 ? 0.006 : 0.024)) discard;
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
#ifndef WAR_MOD_PORTABLE
        float solidDepth = texelFetch(depthtex1, ivec2(gl_FragCoord.xy), 0).x;
        if (solidDepth < 1.0) {
#ifdef WAR_MOD_COMPLEMENTARY
            vec3 solid = ViewToPlayer(ScreenToView(vec3(screenPos.xy, solidDepth)));
#else
            vec3 solid = view_to_scene_space(screen_to_view_space(vec3(coord,solidDepth),true));
#endif
            a *= smoothstep(0.0,5.0,distance(solid,position_scene));
        }
#endif
        // Incoming RGB already carries the temperature of this part of
        // the bank. Preserve neutral ash and cold mist in the shaded folds.
        float daylight = smoothstep(-0.13, 0.31, sun_dir.y);
        float heat = smoothstep(0.085, 0.53, tint.r - tint.b);
        float rim = 0.4 + 0.6 * smoothstep(0.05, 0.83, fall);
        float shade = 0.68 + 0.45 * cloudlet - 0.16 * p.y;
        a *= 0.59;
        c = tintLinear * (0.36 + 0.47 * daylight) * shade + vec3(0.009,0.011,0.016);
        c += vec3(1.52, 0.84, 0.32) * (heat * tint.r * rim * shade);
        c += vec3(1.26, 0.71, 0.37) * warModBlast.w * (0.18 + 0.62 * tint.r) * shade;
    }
}
if (a < (tag == 4 ? 0.00012 : tag >= 5 ? 0.003 : tag == 3 ? 0.006 : 0.024)) discard;

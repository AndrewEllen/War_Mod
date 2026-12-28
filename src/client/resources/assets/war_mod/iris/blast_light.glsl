// xyz is the source relative to the camera. w is the age and range attenuated pulse.
uniform vec4 warModBlast;
vec3 blastDirection() {
    // The rising luminous volume stays low on the horizon.
    return normalize(warModBlast.xyz + vec3(0.0, 22.0, 0.0));
}

#if defined WORLD_OVERWORLD || defined OVERWORLD
#ifdef WAR_MOD_DEFERRED
// Integrate visibility toward the light across the opaque depth buffer. The
// shafts follow silhouettes and camera motion. No fixed screen-space rays.
float blastShafts(vec2 pixel, vec3 dir) {
    vec4 clip = gbufferProjection * gbufferModelView * vec4(dir,0.0);
    if (clip.w <= 0.05) return 1.0;
    vec2 origin = 0.5 + 0.5 * clip.xy / clip.w;
    vec2 extent = abs(origin - 0.5);
    float weight = 1.0 - smoothstep(0.45,0.65,max(extent.x,extent.y));
    if (weight <= 0.0) return 1.0;
#ifdef WAR_MOD_COMPLEMENTARY
    const float pixelScale = 1.0;
#else
    float pixelScale = taau_render_scale;
#endif
    float visibility = 0.0;
    float jitter = fract(52.982 * fract(dot(gl_FragCoord.xy, vec2(0.06711,0.005838))));
    for (int i = 0; i < 12; i++) {
        vec2 probe = mix(pixel,origin,(float(i)+jitter)/12.0);
        float z = textureLod(depthtex1,clamp(probe,0.0,1.0)*pixelScale,0.0).x;
        visibility += step(0.999999,z);
    }
    return mix(1.0,visibility/12.0,weight);
}

vec3 blastSky(vec3 ray, float cloudTransmittance) {
    if (warModBlast.w <= 0.0) return vec3(0.0);
    vec3 dir = blastDirection();
    float facing = max(dot(ray,dir),0.0);
    float nearLight = pow(facing,7.0);
    float horizon = exp(-3.6*abs(ray.y));
    float scatter = 0.34 + 0.66*pow(facing,2.0);
    float shafts = 1.0;
#ifdef WAR_MOD_COMPLEMENTARY
    if (nearLight > 0.01) shafts = blastShafts(texCoord,dir);
#else
    if (nearLight > 0.01) shafts = blastShafts(uv,dir);
#endif
    // Rose twilight at the zenith, amber haze on the horizon. Keep the
    // silhouettes of the clouds, with a bright edge facing the blast.
    vec3 sky = mix(vec3(0.12,0.082,0.20),vec3(1.26,0.39,0.12),horizon)*scatter;
    sky += vec3(2.8,1.36,0.54)*nearLight*(0.15+0.85*shafts);
    float trans = clamp(cloudTransmittance,0.0,1.0);
    float edge = 4.0*trans*(1.0-trans);
    vec3 cloud = vec3(0.19,0.082,0.105)*(0.42+facing)
        + vec3(1.60,0.57,0.20)*(0.13+0.87*edge)*nearLight;
    return warModBlast.w * mix(cloud,sky,trans);
}

vec3 blastSurface(vec3 position, vec3 normal, vec3 albedo, float skyLight) {
    if (warModBlast.w <= 0.0) return vec3(0.0);
    vec3 dir = normalize(warModBlast.xyz - position + vec3(0.0,36.0,0.0));
    float diffuse = max(dot(dir,normal),0.0);
    float ambient = 0.055 + 0.14*max(normal.y,0.0);
    float openSky = smoothstep(0.24,0.98,skyLight);
    return vec3(2.35,1.14,0.54)*albedo*openSky*warModBlast.w*(ambient+diffuse);
}
#endif

#if defined PROGRAM_GBUFFERS_WATER || defined WAR_MOD_DISTANT_WATER || defined WAR_MOD_WATER
vec3 blastReflection(vec3 ray, vec3 normal, float skyLight) {
    if (warModBlast.w <= 0.0 || isEyeInWater == 1) return vec3(0.0);
    vec3 reflected = reflect(ray,normal);
    float facing = max(dot(reflected,blastDirection()),0.0);
    float visibility = smoothstep(0.25,0.96,skyLight)*warModBlast.w;
    float fresnel = 0.065 + 0.935*pow(1.0-abs(clamp(dot(ray,normal),-1.0,1.0)),4.0);
    return visibility*fresnel*(vec3(0.48,0.16,0.090)*(0.25+0.75*pow(facing,5.0))
        + vec3(2.75,1.21,0.37)*pow(facing,56.0) + vec3(9.2,5.7,2.5)*pow(facing,510.0));
}
#endif
#endif

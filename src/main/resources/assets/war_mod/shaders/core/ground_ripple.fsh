#version 330

uniform sampler2D WorldColor;
uniform sampler2D WorldDepth;
uniform sampler2D SurfaceHeight;
struct Wave {
    vec4 front;
    vec4 flex; // height, width, optical strength, reserved
};
struct Heat {
    vec4 center;
    vec4 parameters; // strength, phase, reserved
};
layout(std140) uniform WaveInfo {
    mat4 clip;
    mat4 inverseClip;
    Wave waves[4];
    vec4 waterFront; // relative origin and signed radius
    vec4 patchOrigin; // camera XZ in patch, camera Y, nearest plane relative Y
    vec4 pulse; // signed pressure speed, reach, amplitude, settling duration
    vec4 blastLight; // camera-relative world position and strength for other packs
    vec4 wasteland; // x = inside the fallout biome, blended at the border
    Heat sources[2];
};
in vec2 texCoord;
out vec4 fragColor;

// A shader pack can store the water surface or the bottom in WorldDepth.
// Intersect the ray with the nearest loaded fluid plane, then check the actual
// block at the intersection. Reject land, foreground objects and dry columns.
bool waterHit(vec3 pos, out vec3 hit) {
    hit = vec3(0.0);
    if (pos.y >= -0.001 || patchOrigin.w >= 0.0) return false;
    hit = pos * (patchOrigin.w / pos.y);
    vec2 cell = hit.xz + patchOrigin.xy;
    if (any(lessThan(cell, vec2(0))) || any(greaterThanEqual(cell, vec2(textureSize(SurfaceHeight, 0))))) return false;
    float h = texelFetch(SurfaceHeight, ivec2(cell), 0).r - patchOrigin.z;
    if (abs(h - patchOrigin.w) > 0.18 || pos.y > h + 0.18) return false;
    return true;
}

// Other packs have already composited and exposed their scene. Add warm
// scatter in display space without prescribing their sky colour or their fog.
vec3 relight(vec3 color, vec3 ray, bool sky, bool water) {
    if (blastLight.w <= 0.0) return color;
    vec3 source = normalize(blastLight.xyz + vec3(0, 22, 0));
    float facing = max(0.0, dot(source, ray));
    float horizon = exp(-3.6 * abs(ray.y));
    vec3 warm = vec3(1.0, 0.44, 0.19);
    vec3 glow = mix(warm, vec3(1.0, 0.85, 0.56), pow(facing, 32.0));
    float scatter = 0.14 + horizon * (0.28 + 0.65 * facing) + 1.5 * pow(facing, 9.0);
    if (!sky) scatter *= 0.20 + 0.38 * color.g;
    if (water) {
        float mirror = max(0.0, dot(source, ray * vec3(1,-1,1)));
        // Keep the highlights where the pack already has ripples.
        float shimmer = 0.62 + 3.4 * color.b + 0.17 * sin(77.0 * ray.y + 21.0 * ray.x);
        scatter += (pow(mirror, 32.0) + 3.0 * pow(mirror, 180.0)) * shimmer;
    }
    return 1.0 - (1.0 - color) * exp(-glow * (scatter * blastLight.w));
}

bool disturbWater(vec3 hit) {
    vec3 delta = hit - waterFront.xyz;
    float range = length(delta);
    float elapsed = (waterFront.w - range) / pulse.x;
    if (elapsed < 0.0 || elapsed >= pulse.w || range >= pulse.y) return false;
    float weight = pulse.z * smoothstep(0.0, 1.0, elapsed)
        * (1.0 - smoothstep(6.0, pulse.w, elapsed))
        * (1.0 - smoothstep(28.0, 39.0, length(hit)))
        * (1.0 - smoothstep(0.90, 1.0, range / pulse.y));
    if (weight < 0.001) return false;

    // The pressure arrives quickly. Shorter circular waves lag and interfere
    // as the wake settles. All phases are anchored in world space.
    float r = sign(pulse.x) * range;
    vec2 p = delta.xz;
    float chop = sin(dot(p, vec2(1.31, 1.72)) + elapsed * 0.17)
               + sin(dot(p, vec2(-2.77, 0.91)) - elapsed * 0.25);
    float phase = 2.72 * r - elapsed * 0.64 + 0.48 * chop;
    float secondary = 5.21 * r - elapsed * 0.83 + 0.94 * chop;
    float slope = sin(phase) + 0.45 * sin(secondary) + 0.26 * chop;
    float swell = sin(1.05 * r - 0.32 * elapsed + 0.12 * chop);
    vec2 shift = vec2(0.006 * chop + 0.004 * swell, 0.014 * slope + 0.008 * swell)
               * weight / (1.0 + 0.075 * length(hit));
    vec2 uv = clamp(texCoord + shift, vec2(0.001), vec2(0.999));
    float d = texture(WorldDepth, uv).r;
#ifndef ZERO_ONE_NDC
    d = d * 2.0 - 1.0;
#endif
    vec4 ray = inverseClip * vec4(uv * 2.0 - 1.0, d, 1.0);
    vec3 other;
    if (ray.w <= 0.0 || !waterHit(ray.xyz / ray.w, other)) uv = texCoord;
    vec4 color = texture(WorldColor, uv);
    float foam = smoothstep(0.94, 1.68, slope) * (0.6 + 0.2 * chop);
    float glint = smoothstep(0.78, 1.0, cos(phase + 0.7)) * (0.58 + 0.2 * chop);
    color.rgb *= 1.0 + weight * (0.26 * slope + 0.17 * swell);
    color.rgb += weight * (0.16 * glint + 0.38 * foam) * vec3(0.81, 0.92, 1.0);
    color.rgb = relight(color.rgb, normalize(hit), false, true);
    fragColor = color;
    return true;
}

// Evaluate a ray against the moving sphere in camera-relative world
// coordinates. At grazing incidence the path through compressed air is
// longest. Two opposing gradients bend the image around the leading edge.
vec2 refractRim(vec3 ray, float distanceToScene, vec4 front, float strength) {
    float along = dot(ray, front.xyz);
    if (strength <= 0.0 || along <= 0.0) return vec2(0);
    vec3 radial = ray * along - front.xyz;
    float miss = length(radial);
    float width = max(0.045 * front.w, 0.008 * along);
    float t = (miss - front.w) / width;
    if (t < -2.0 || t > 1.0) return vec2(0);
    float contact = along - sqrt(max(0.0, front.w * front.w - miss * miss));
    float behind = smoothstep(contact, contact + width, distanceToScene);
    float crest = 1.0 - smoothstep(0.0, 1.0, abs(t));
    float trough = 1.0 - smoothstep(0.0, 1.0, abs(t + 1.0));
    vec4 clipRay = clip * vec4(ray, 0);
    vec4 normal = clip * vec4(radial / max(0.01, miss), 0);
    vec2 axis = normal.xy - clipRay.xy * (normal.w / clipRay.w);
    float falloff = smoothstep(0.03, 0.28, front.w / along);
    return axis / max(length(axis), 0.01) * vec2(clip[0][0] / clip[1][1], 1)
         * (0.0048 * strength * behind * falloff * (crest - 0.58 * trough));
}

// Follow the rising hot air in world space. Test depth before evaluating the
// turbulence so a wall in front of the plume stays sharp.
vec2 heatShift(vec3 ray, float sceneRange, Heat heat) {
    float along = dot(ray, heat.center.xyz);
    float radius = heat.center.w;
    if (along <= 0.0 || sceneRange < along - radius) return vec2(0);
    vec3 local = (along * ray - heat.center.xyz) / radius;
    float r2 = dot(local, local);
    if (r2 >= 1.0) return vec2(0);
    float behind = smoothstep(along - 0.16 * radius, along + 0.12 * radius, sceneRange);
    float t = heat.parameters.y;
    vec2 p = vec2(local.x * 0.87 + local.z * 0.51, local.y);
    float curl = sin(dot(local.xz, vec2(9.2, -12.3)) + 7.0 * p.y - t * 1.7);
    float rise = p.y * 33.0 - 5.6 * t + 2.4 * curl;
    vec2 bend = vec2(sin(rise + 15.0 * p.x), cos(rise * 0.61 - 10.0 * p.x));
    bend += 0.46 * vec2(cos(rise * 1.86 + curl), sin(rise * 1.34 + 18.0 * p.x));
    float pixels = min(3.1, 0.027 * radius * float(textureSize(WorldColor, 0).y) / along);
    return bend * (pixels * heat.parameters.x * behind * (1.0 - r2) * (1.0 - r2))
        / vec2(textureSize(WorldColor, 0));
}

void main() {
    float rawDepth = texture(WorldDepth, texCoord).r;
    bool sky = rawDepth <= 0.000001;
    // Reconstruct a finite direction even when the reverse-Z far plane is infinite.
    float depth = sky ? 0.5 : rawDepth;
#ifndef ZERO_ONE_NDC
    depth = depth * 2.0 - 1.0;
#endif
    vec4 ray = inverseClip * vec4(texCoord * 2.0 - 1.0, depth, 1.0);
    if (ray.w <= 0.0) discard;
    vec3 pos = ray.xyz / ray.w;
    vec3 hit = vec3(0.0);
    bool water = !sky && waterHit(pos, hit);
    if (water && pulse.z > 0.0 && disturbWater(hit)) return;
    vec3 direction = normalize(pos);
    float range = sky ? 1e8 : length(pos);
    vec2 shift = vec2(0);
    for (int i = 0; i < 2; ++i) {
        if (sources[i].center.w <= 0.0) break;
        shift += heatShift(direction, range, sources[i]);
    }
    float bend = 0.0, light = 0.0;
    for (int i = 0; i < 4; ++i) {
        vec4 front = waves[i].front, flex = waves[i].flex;
        if (front.w <= 0.0) break;
        shift += refractRim(direction, range, front, flex.z);
        if (sky || flex.x <= 0.0) continue;
        vec3 relative = pos - front.xyz;
        float lag = (front.w - length(relative)) / flex.y;
        if (lag < -1.0 || lag > 3.1 || abs(relative.y) > 120.0) continue;
        float crest = 1.0 - smoothstep(0.0, 0.95, abs(lag));
        float trough = 1.0 - smoothstep(0.0, 0.97, abs(lag - 1.0));
        float echo = 1.0 - smoothstep(0.0, 1.0, abs(lag - 2.05));
        float ground = 1.0 - smoothstep(34.0, 120.0, abs(relative.y));
        float weight = ground * smoothstep(2.0, 13.0, range);
        bend += flex.x * weight * (crest - 0.48 * trough + 0.16 * echo);
        light += weight * (0.105 * crest - 0.13 * trough + 0.03 * echo);
    }
    if (wasteland.x <= 0.0 && blastLight.w <= 0.0 && dot(shift, shift) < 1e-12 && abs(bend) < 0.00001) discard;
    vec4 sampleClip = clip * vec4(pos - vec3(0, bend, 0), 1);
    vec2 offset = clamp(sampleClip.xy / sampleClip.w * 0.5 + 0.5 - texCoord, vec2(-0.043), vec2(0.043));
    vec2 uv = clamp(texCoord + offset + shift, vec2(0.001), vec2(0.999));
    float depth2 = texture(WorldDepth, uv).r;
    float edge = abs(depth2 - rawDepth) / max(max(rawDepth, depth2), 0.000001);
    uv = mix(uv, texCoord, smoothstep(0.27, 0.85, edge));
    vec4 scene = texture(WorldColor, uv);
    // Shallow highlights help the ridge read on low contrast textures.
    scene.rgb *= 1.0 + clamp(light, -0.22, 0.19);
    scene.rgb = relight(scene.rgb, direction, sky, water);
    // Haze uses the composited scene, so pack-specific exposure and bright flashes survive.
    if (wasteland.x > 0.0) {
        float horizon = exp(-3.2 * abs(direction.y));
        float fog = (0.10 + 0.22 * horizon) * (1.0 - exp(-max(0.0, range - 9.0) / 94.0));
        float luma = dot(scene.rgb, vec3(0.2126, 0.7152, 0.0722));
        vec3 ash = vec3(1.0, 0.91, 0.79) * (0.245 + 0.56 * luma);
        scene.rgb = mix(scene.rgb, ash, fog * wasteland.x * (1.0 - smoothstep(0.6, 1.0, luma)));
    }
    fragColor = scene;
}

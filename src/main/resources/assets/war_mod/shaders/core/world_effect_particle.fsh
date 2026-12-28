#version 330
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

// Tileable gas detail advects upwards without reversing or snapping at a loop.
float hash(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}
float fireNoise(vec2 p) {
    vec2 grid = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(mod(grid, 8.0)), hash(mod(grid + vec2(1, 0), 8.0)), f.x),
        mix(hash(mod(grid + vec2(0, 1), 8.0)), hash(mod(grid + vec2(1, 1), 8.0)), f.x), f.y);
}
vec3 heatColour(float heat) {
    if (heat < 0.30) return mix(vec3(0.25, 0.012, 0.002), vec3(0.95, 0.055, 0.004), heat / 0.30);
    if (heat < 0.58) return mix(vec3(0.95, 0.055, 0.004), vec3(1.0, 0.26, 0.012), (heat - 0.30) / 0.28);
    if (heat < 0.82) return mix(vec3(1.0, 0.26, 0.012), vec3(1.0, 0.72, 0.10), (heat - 0.58) / 0.24);
    return mix(vec3(1.0, 0.72, 0.10), vec3(1.0, 0.97, 0.62), clamp((heat - 0.82) / 0.18, 0.0, 1.0));
}

void main() {
    int material = int(floor(texCoord0.x * 0.5));
    float shape = material == 0 ? 0.0 : floor(texCoord0.y * 0.5);
    vec2 uv = vec2(texCoord0.x - float(material) * 2.0, texCoord0.y - shape * 2.0);
    vec2 local = uv * 2.0 - 1.0;
    vec4 color;
    if (material == 4) {
        // Resolve in the same translucent layer as smoke. A saturated optical
        // core masks the particles beneath it and a soft halo preserves terrain.
        float rr = dot(local, local);
        if (rr >= 1.0) discard;
        float core = 1.0 - smoothstep(0.042, 0.26, rr);
        float halo = exp(-3.7 * rr) * (1.0 - smoothstep(0.58, 1.0, rr));
        float opacity = vertexColor.a * min(1.0, 0.72 * core + 0.62 * halo);
        if (opacity < 0.001) discard;
        vec3 radiance = mix(vec3(1.0, 0.73, 0.34), vec3(1.0, 1.0, 0.986),
                            min(1.0, core + halo * 0.24));
        fragColor = vec4(radiance, opacity) * ColorModulator;
        return;
    }
    if (material == 0) {
        // The incandescent core emits its own light. Cool ash retains environment shading.
        vec4 noise = texture(Sampler0, uv);
        float phase = dot(vertexColor.rgb, vec3(7.0, 11.0, 17.0));
        float roll = sin(local.x * 7.0 + phase + sin(local.y * 5.0)) * 0.065
            + sin(local.y * 9.0 - phase) * 0.035;
        float edge = 1.0 - smoothstep(0.36, 1.0, length(local) + roll);
        float hot = smoothstep(0.15, 0.65, vertexColor.r - vertexColor.b)
            * smoothstep(0.60, 0.98, vertexColor.r);
        float density = edge * (0.83 + 0.17 * noise.r);
        color = vec4(vertexColor.rgb * (0.83 + 0.27 * noise.r),
            min(1.0, vertexColor.a * density * 1.16)) * ColorModulator;
        color.rgb += hot * vec3(1.0, 0.68, 0.22) * (0.22 + 0.76 * vertexColor.g) * edge;
        if (color.a < 0.008) discard;
        float environment = linear_fog_value(sphericalVertexDistance,
            FogEnvironmentalStart, FogEnvironmentalEnd);
        float range = linear_fog_value(cylindricalVertexDistance, 2800.0, 5000.0);
        float fog = max(range, environment * (FogEnvironmentalEnd > 128.0 ? 0.32 : 1.0));
        fragColor = vec4(mix(color.rgb, FogColor.rgb, fog * FogColor.a * (1.0 - hot * 0.74)), color.a);
        return;
    }
    if (material == 1) {
        // Fuel, irregular rolling lobes and fine curled tongues are distinct
        // families. Their silhouettes are seeded, rather than one flame PNG.
        float family = mod(shape, 4.0);
        float seed = floor(shape * 0.25);
        // Keep a Minecraft-sized grid but advect gas through it. A periodic
        // noise domain and circular phase make wraparound continuous.
        float pixels = family < 0.5 ? 10.0 : 14.0;
        uv = (floor(uv * pixels) + 0.5) / pixels;
        vec2 p = uv * 2.0 - 1.0;
        float rise = 1.0 - uv.y;
        float phase = vertexColor.b * 6.2831853;
        vec2 flow = uv * vec2(3.0, 3.5) + vec2(seed * 0.731, seed * 0.937 + vertexColor.b * 8.0);
        float coarse = fireNoise(flow);
        float detail = fireNoise(flow * 2.0 + 3.7);
        float twist = sin(phase + seed + rise * 5.8) * sin(3.14159 * rise);
        float x = p.x - (coarse - 0.5) * 0.24;
        float width;
        float edge;
        if (family < 0.5) {
            // The bed burns across the surface even as individual tongues detach.
            width = 0.94 - rise * 0.23 + (coarse - 0.5) * 0.16;
            edge = length(vec2(x / width, (p.y - 0.05) / (0.79 + detail * 0.16))) + twist * 0.065;
        } else if (family < 1.5) {
            x += twist * (0.23 + vertexColor.g * 0.17);
            float taper = smoothstep(0.20, 1.0, rise);
            width = 0.18 + 0.61 * (1.0 - taper) + (coarse - 0.5) * 0.22;
            float fork = max(0.0, 1.0 - abs(x - 0.14) * 5.5) * smoothstep(0.42, 0.9, rise);
            edge = length(vec2(x / width, p.y * 0.97)) + fork * 0.65;
        } else {
            x += twist * 0.46;
            width = 0.12 + sin(rise * 3.14159) * (0.28 + 0.23 * coarse);
            edge = length(vec2(x / width, p.y * 1.08));
        }
        edge += (detail - 0.5) * 0.16;
        float opacity = 1.0 - smoothstep(0.64, 1.0, edge);
        if (opacity < 0.008) discard;
        float heat = clamp(0.26 + vertexColor.r * 0.66
            + (0.55 - rise) * 0.26 + (detail - 0.5) * 0.20
            - smoothstep(0.35, 0.95, edge) * 0.36, 0.0, 1.0);
        color = vec4(heatColour(heat) * (1.0 + coarse * 0.13),
            vertexColor.a * opacity) * ColorModulator;
    } else if (material == 2) {
        uv = (floor(uv * 24.0) + 0.5) / 24.0;
        vec4 smoke = texture(Sampler0, uv);
        vec2 p = local;
        float grain = fireNoise(uv * 6.0 + vec2(shape * 0.71, shape * 1.13));
        vec2 offset = vec2(sin(shape * 3.7), cos(shape * 3.7)) * 0.26;
        float billow = min(length(p) * 1.31,
            min(length(p - offset) * 1.70, length(p + offset.yx) * 1.86));
        float rim = 1.0 - smoothstep(0.34, 1.0, billow + (grain - 0.5) * 0.25);
        rim *= 1.0 - smoothstep(0.50, 0.92, dot(p, p));
        float lighting = 0.55 + (1.0 - uv.y) * 0.27 + smoke.r * 0.35 + grain * 0.19;
        color = vec4(vertexColor.rgb * lighting,
            vertexColor.a * (0.84 + smoke.a * 0.16) * rim) * ColorModulator;
    } else {
        vec2 pixel = (floor(uv * 4.0) + 0.5) * 0.5 - 1.0;
        float glow = 1.0 - smoothstep(0.10, 0.85, dot(pixel, pixel));
        color = vec4(vertexColor.rgb, vertexColor.a * glow) * ColorModulator;
    }
    if (color.a < 0.015) discard;
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance,
        FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart,
        FogRenderDistanceEnd, FogColor);
}

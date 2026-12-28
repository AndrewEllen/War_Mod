#version 330
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec4 vertexColor;
#if !defined(EMISSIVE) && !defined(NATIVE_PARTICLE)
in vec4 lightMapColor;
#endif
in vec2 texCoord0;
out vec4 fragColor;

void main() {
    vec2 local = texCoord0 * 2.0 - 1.0;
    vec4 noise = texture(Sampler0, texCoord0);
    float phase = dot(vertexColor.rgb, vec3(7.0, 11.0, 17.0));
    float roll = sin(local.x * 7.0 + phase + sin(local.y * 5.0)) * 0.065
        + sin(local.y * 9.0 - phase) * 0.035;
    float edge = 1.0 - smoothstep(0.36, 1.0, length(local) + roll);
    float density = edge * (0.68 + 0.32 * noise.r);
    vec4 color = vec4(vertexColor.rgb * (0.83 + 0.27 * noise.r),
        vertexColor.a * density) * ColorModulator;
#if !defined(EMISSIVE) && !defined(NATIVE_PARTICLE)
    color *= lightMapColor;
#endif
    if (color.a < 0.008) discard;
#ifdef LOCAL_FOG
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance,
        FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart,
        FogRenderDistanceEnd, FogColor);
#else
    // Keep the atmospheric cloud visible above distant terrain. Environmental
    // fog still applies, while the mod's own visual range supplies distance fade.
    float environment = linear_fog_value(sphericalVertexDistance,
        FogEnvironmentalStart, FogEnvironmentalEnd);
    float range = linear_fog_value(cylindricalVertexDistance, 2800.0, 5000.0);
    // Atmospheric haze should soften the cloud, not erase its structure. Short
    // fog ranges (water, blindness, lava) retain their full environmental effect.
    float fog = max(range, environment * (FogEnvironmentalEnd > 128.0 ? 0.32 : 1.0));
    fragColor = vec4(mix(color.rgb, FogColor.rgb, fog * FogColor.a), color.a);
#endif
}

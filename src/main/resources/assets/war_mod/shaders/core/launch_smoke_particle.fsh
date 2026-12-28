#version 330
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

void main() {
    vec4 smoke = texture(Sampler0, texCoord0);
    // A dense launch cloud can put dozens of lobes along one ray. Feather
    // each edge before blending and keep the small warm vent distinct.
    vec2 p = 2.0 * texCoord0 - 1.0;
    float density = (1.0 - smoothstep(0.08, 0.96, dot(p, p))) * (0.19 + 0.19 * smoke.r);
    float heat = smoothstep(0.04, 0.125, vertexColor.r - vertexColor.b);
    vec3 steam = mix(vec3(0.55,0.59,0.68),vec3(0.93,0.69,0.44),heat);
    vec4 color = vec4(steam * (0.81 + 0.18*smoke.r - 0.12*p.y), smoke.a * density)
        * vertexColor * ColorModulator;
    // Vanilla's 0.1 alpha cutoff makes faint incoming/outgoing LOD cohorts
    // pop. Keep the same smoke sprite but preserve its gradual optical fade.
    if (color.a < 0.003) discard;
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance,
        FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart,
        FogRenderDistanceEnd, FogColor);
}

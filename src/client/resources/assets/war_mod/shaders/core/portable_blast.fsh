#version 330

layout(std140) uniform BlastInfo {
    mat4 clip;
    vec4 warModBlast;
    vec4 environment; // camera height, vertical sun component
};

uniform sampler2D warModNoise;
in vec3 position_scene;
in vec2 uv;
in vec4 tint;
out vec4 fragColor;

vec3 blastDirection() {
    return normalize(warModBlast.xyz + vec3(0, 22, 0));
}

#define WAR_MOD_PORTABLE
void main() {
    int tag = int(floor((uv.x + 0.25) / 4.0));
    float band = floor((uv.y + 0.1) * 0.5);
    vec2 p = 2.0 * (uv - vec2(float(tag)*4.0, 2.0*band)) - 1.0;
    vec3 ray = normalize(position_scene);
    float visibility = 1.0;
    vec3 sun_dir = vec3(0, environment.y, 0);
    vec3 cameraPosition = vec3(0, environment.x, 0);
    #moj_import <war_mod:blast_particle.glsl>

    // The pack has already applied its exposure and tone curve here.
    vec3 mapped = sqrt(1.0 - exp(-max(c, vec3(0.0)) * 1.35));
    if (tag == 4 || tag == 8 || tag == 13) a *= sqrt(max(1.0, c.r));
    fragColor = vec4(mapped, clamp(a, 0.0, 1.0));
}

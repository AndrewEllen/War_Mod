#version 330
uniform sampler2D Sampler0;
in vec3 viewPosition;
in vec3 viewNormal;
in vec2 shellUv;
in vec4 shellColor;
out vec4 fragColor;

void main() {
    // A thin scattering layer only catches the light near its tangent.
    // Fade both sides of the rim and the near clip as it crosses the eye.
    float angle = abs(dot(normalize(viewPosition), normalize(viewNormal)));
    float ring = smoothstep(0.0, 0.095, angle) * (1.0 - smoothstep(0.08, 0.62, angle));
    float distanceFade = smoothstep(0.1, 6.0, length(viewPosition));
    float grain = texture(Sampler0, shellUv).a;
    float opacity = shellColor.a * ring * distanceFade * (0.15 + 0.32 * grain);
    if (opacity < 0.001) discard;
    fragColor = vec4(shellColor.rgb, opacity);
}

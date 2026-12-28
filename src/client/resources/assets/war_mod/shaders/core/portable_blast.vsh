#version 330

layout(std140) uniform BlastInfo {
    mat4 clip;
    vec4 warModBlast;
    vec4 environment; // camera height, vertical sun component
};

in vec3 Position;
in vec2 UV0;
in vec4 Color;
out vec3 position_scene;
out vec2 uv;
out vec4 tint;

void main() {
    position_scene = Position;
    uv = UV0;
    tint = Color;
    gl_Position = clip * vec4(Position, 1.0);
}

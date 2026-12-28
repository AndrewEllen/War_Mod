#version 330
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in vec3 Normal;
out vec3 viewPosition;
out vec3 viewNormal;
out vec2 shellUv;
out vec4 shellColor;

void main() {
    vec4 eye = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * eye;
    viewPosition = eye.xyz;
    viewNormal = mat3(ModelViewMat) * Normal;
    shellUv = UV0;
    shellColor = Color;
}

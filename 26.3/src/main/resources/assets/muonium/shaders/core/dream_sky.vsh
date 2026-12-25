#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(location = 0) out vec3 ray;
layout(location = 1) flat out vec2 motion;
layout(location = 2) flat out vec4 params;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // RenderPearl uses reversed depth. Only blend where there is no nearer world geometry.
    gl_Position.z = 0.0;
    ray = Position;
    motion = UV0;
    params = Color;
}

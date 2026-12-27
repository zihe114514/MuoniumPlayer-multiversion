#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
#ifdef COLOR_BEFORE_TEXTURE
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
#else
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
#endif
};

#ifdef PLANE
layout(location = 0) in vec2 Position;
#else
layout(location = 0) in vec3 Position;
#endif
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in uvec4 Material;

layout(location = 0) out vec2 st;
layout(location = 1) out vec4 color;
layout(location = 2) flat out int kind;
layout(location = 3) flat out vec3 light;
layout(location = 4) out vec3 reveal;

void main() {
#ifdef PLANE
    gl_Position = ModelViewMat * vec4(Position, 0.0, 1.0);
#else
    gl_Position = ModelViewMat * vec4(Position, 1.0);
#endif
    st = UV0;
    color = Color;
    kind = int(Material.x);
    light = vec3(Material.wzy) / 255.0;
    reveal = vec3((vec2(Material.yz) - 128.0) / 8.0, float(Material.w) / 12.0);
}

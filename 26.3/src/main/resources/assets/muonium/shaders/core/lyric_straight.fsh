#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

void main() {
    // Skia TOP_LEFT and Minecraft texture row zero coincide on Vulkan.
    ivec4 q = ivec4(floor(texelFetch(InSampler, ivec2(gl_FragCoord.xy), 0) * 255.0 + 0.5));
    ivec3 rgb = q.rgb;
    if (q.a > 0 && q.a < 255) rgb = min(ivec3(255), (rgb * 255 + q.a / 2) / q.a);
    fragColor = vec4(vec3(rgb), float(q.a)) / 255.0;
}

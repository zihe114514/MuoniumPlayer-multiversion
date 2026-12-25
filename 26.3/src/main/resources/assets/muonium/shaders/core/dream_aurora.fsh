#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

void main() {
    float u = texCoord0.x;
    float v = texCoord0.y;
    // Periodic sampling keeps the whole curtain seamless across the world azimuth.
    float bend = sin(13.0 * u + 1.25 * sin(7.0 * u));
    float x = u + 0.031 * bend + 0.05 * v * sin(5.0 * u);
    float ripple = sin(31.0 * x + 0.8 * bend);
    float h = v - 0.235 - 0.045 * bend - 0.012 * ripple;
    float streak = 0.5 + 0.5 * sin(109.0 * x + 2.4 * sin(43.0 * x));
    float threads = 0.5 + 0.5 * sin(491.0 * x + 4.7 * sin(97.0 * x) + 2.7 * ripple);
    float shafts = 0.29 + 0.21 * ripple + 0.38 * streak + 0.28 * threads * streak;
    float rim = exp(-abs(h) * 52.0);
    float veil = smoothstep(-0.058, 0.022, h) * exp(-max(h, 0.0) * (3.8 - 1.5 * bend - ripple));
    float haze = 0.16 * exp(-abs(h) * 6.0);
    float light = haze + 0.42 * rim + veil * (0.19 + 0.91 * shafts);
    light *= smoothstep(0.0, 0.14, v) * (1.0 - smoothstep(0.68, 1.0, v));
    vec3 color = mix(vertexColor.rgb, vec3(0.82, 1.0, 0.98), rim * 0.19);
    fragColor = vec4(color, vertexColor.a * light);
}

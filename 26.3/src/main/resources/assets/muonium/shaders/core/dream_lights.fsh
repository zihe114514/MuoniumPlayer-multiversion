#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

void main() {
    // Each half is a separate quad hinged along u = 0.
    if (texCoord0.x > 5.0) {
        bool wing = texCoord0.x < 8.0;
        float u = texCoord0.x - (wing ? 6.0 : 9.0);
        float v = texCoord0.y;
        float d;
        if (wing) {
            float upper = length(vec2(u - 0.45, (v - 0.88 * u) * 1.34)) - 0.45;
            float lower = length(vec2(u - 0.32, (v + 0.86 * u) * 1.15)) - 0.32;
            d = min(upper, lower);
        } else {
            d = length(vec2(u * 2.2, v + 0.18 * exp(-u * 11.0))) - (0.68 + v * 0.18);
        }
        float rim = exp(-abs(d) * 23.0);
        vec3 color = mix(vertexColor.rgb, vec3(1.0), rim);
        float alpha = (1.0 - smoothstep(-0.034, 0.034, d)) * (0.68 + rim) + rim * 0.28;
        fragColor = vec4(color, vertexColor.a * alpha);
        return;
    }
    bool star = texCoord0.x > 1.5;
    vec2 p = abs(texCoord0 - vec2(star ? 3.0 : 0.0, 0.0));
    float r2 = dot(p, p);
    float core = exp(-r2 * (star ? 155.0 : 110.0));
    float glow = (star ? 0.21 : 0.42) * exp(-r2 * 7.0);
    float rays = 0.0;
    if (star) {
        rays = exp(-min(p.x, p.y) * 48.0 - max(p.x * 1.25, p.y) * 3.2);
    }
    float light = (1.5 * core + glow + rays) * (1.0 - smoothstep(0.62, 1.0, r2));
    fragColor = vec4(mix(vertexColor.rgb, vec3(1.0), core * 0.76), vertexColor.a * light);
}

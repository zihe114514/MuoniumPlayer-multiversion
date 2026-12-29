#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Page0;
uniform sampler2D Page1;
uniform sampler2D Page2;
uniform sampler2D Page3;
#ifndef LYRIC_FOUR_PAGES
uniform sampler2D Page4;
uniform sampler2D Page5;
uniform sampler2D Page6;
uniform sampler2D Page7;
uniform sampler2D Page8;
uniform sampler2D Page9;
uniform sampler2D Page10;
#endif

layout(location = 0) in vec2 st;
layout(location = 1) in vec4 color;
layout(location = 2) flat in int kind;
layout(location = 3) flat in vec3 light;
layout(location = 4) in vec3 reveal;
layout(location = 0) out vec4 result;

vec4 glyph() {
    switch (kind & 15) {
        case 0: return texture(Page0, st);
        case 1: return texture(Page1, st);
        case 2: return texture(Page2, st);
#ifdef LYRIC_FOUR_PAGES
        default: return texture(Page3, st);
#else
        case 3: return texture(Page3, st);
        case 4: return texture(Page4, st);
        case 5: return texture(Page5, st);
        case 6: return texture(Page6, st);
        case 7: return texture(Page7, st);
        case 8: return texture(Page8, st);
        case 9: return texture(Page9, st);
        default: return texture(Page10, st);
#endif
    }
}

void main() {
    if (kind >= 112) {
        float d = abs(st.x * 2.0 - 1.0);
        float aa = max(fwidth(st.x) * 2.0, .0001);
        float edge = clamp((st.y - d) / aa + .5, 0.0, 1.0);
        float a = color.a * min(edge, 2.0 * st.y / aa);
        result = vec4(color.rgb * a, a);
        return;
    }
    vec4 source = glyph();
    if (kind >= 80) {
        float a = source.r * color.a;
        if (kind >= 96) a *= clamp((1.0 - length(reveal.xy) / max(reveal.z, .001)) / .34, 0.0, 1.0);
        result = vec4(color.rgb * a, a);
    } else if (kind >= 64) {
        result = source * vec4(color.rgb * color.a, color.a);
    } else if (kind >= 48) {
        float gray = dot(light, vec3(.299, .587, .114));
        vec3 glow = light * (source.r / .75) - (source.g / 32.0) * gray + source.b / 6.0;
        result = vec4(max(glow, vec3(0)) * color.rgb * (.5 * color.a), 0.0);
    } else {
        vec4 src = source * color;
#ifdef LINEAR_LIGHT
        src.rgb = pow(src.rgb, vec3(2.2)) * 1.65;
#else
        if (kind < 16 && src.a < .1) discard;
#endif
        result = vec4(src.rgb * src.a, (kind & 16) != 0 ? 0.0 : src.a);
    }
}

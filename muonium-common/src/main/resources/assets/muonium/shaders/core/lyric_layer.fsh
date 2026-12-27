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

uniform sampler2D Page0;
#ifdef HALO
uniform sampler2D Page1;
#endif

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 result;

#if defined(DOWN) || defined(UP)
vec3 tap(vec2 delta) {
#ifdef DOWN
    vec2 pixel = gl_FragCoord.xy * 2.0;
#else
    vec2 pixel = gl_FragCoord.xy * .5;
#endif
    return texture(Page0, (pixel + delta * ModelViewMat[0].x) / vec2(textureSize(Page0, 0))).rgb;
}
void main() {
    vec3 corners = tap(vec2(-1,-1)) + tap(vec2(1,-1)) + tap(vec2(1,1)) + tap(vec2(-1,1));
    result = vec4(tap(vec2(0)) * .5 + corners * .125, 0.0);
}
#else
void main() {
    ivec2 at = ivec2(gl_FragCoord.xy) - ivec2(ModelViewMat[0].xy);
    ivec2 size = textureSize(Page0, 0);
    if (any(lessThan(at, ivec2(0))) || any(greaterThanEqual(at, size))) discard;
    vec4 src = texelFetch(Page0, at, 0);
#ifdef HALO
    vec3 glow = texture(Page1, (vec2(at) + .5) / vec2(size)).rgb;
    vec4 tint = ModelViewMat[1];
    glow = mix(glow, tint.rgb * max(glow.r, max(glow.g, glow.b)), tint.a);
    vec3 hdr = max(vec3(0), src.rgb / max(src.a, .0001));
    vec3 base = pow(hdr / (1.0 + .4 * hdr), vec3(1.0 / 2.2)) * src.a;
    result = vec4(base + sqrt(max(glow, vec3(0))) * ModelViewMat[0].z, src.a);
#else
    result = src * ModelViewMat[0].z;
#endif
}
#endif

#version 330
#extension GL_ARB_separate_shader_objects : require

// Top-left, physical canvas coordinates. A record occupies 14 vec4s in std140.
layout(std140) uniform Trails {
    vec4 grid;
    vec4 paths[896];
};
layout(std140) uniform Tiles {
    uvec4 masks[1024];
};
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

// Integrate each quarter of the pixel separately at bends and crossing segments.
// The projected pixel square has a trapezoidal density with quadratic CDF tails.
vec4 area(vec2 v, float d2) {
    float d = sqrt(d2);
    if (d > 6.56) return vec4(0.0);
    if (d <= 0.19) return vec4(1.0);
    vec2 n = abs(v) / d;
    float major = max(n.x, n.y);
    float minor = min(n.x, n.y);
    vec4 s = (vec4(6.2, 4.0, 2.6, 0.9) - d) * 2.0;
    vec4 edge = max(vec4(0.5 * (major + minor)) - abs(s), vec4(0.0));
    vec4 tail = edge * edge / max(2.0 * major * minor, 1e-8);
    vec4 linear = 0.5 - abs(s) / major;
    vec4 outside = mix(tail, linear, lessThanEqual(abs(s), vec4(0.5 * (major - minor))));
    return mix(outside, 1.0 - outside, greaterThanEqual(s, vec4(0.0)));
}

vec4 stroke(vec4 dst, int base, vec2 p) {
    vec4 bounds = paths[base + 13];
    if (any(lessThan(p, bounds.xy)) || any(greaterThan(p, bounds.zw))) return dst;
    vec2 a = paths[base].xy;
    vec2 axis = paths[base + 10].xy - a;
    float t = clamp(dot(p - a, axis) / dot(axis, axis), 0.0, 1.0);
    if (t == 0.0) return dst;
    vec4 px = p.x + vec4(-0.25, 0.25, -0.25, 0.25);
    vec4 py = p.y + vec4(-0.25, -0.25, 0.25, 0.25);
    vec4 cx = vec4(0.0), cy = vec4(0.0);
    vec4 d2 = vec4(49.0);
    for (int i = 0; i < 20; ++i) {
        vec4 pair = paths[base + (i + 1) / 2];
        vec2 b = (i & 1) == 0 ? pair.zw : pair.xy;
        vec4 dx = px - a.x;
        vec4 dy = py - a.y;
        vec2 seg = b - a;
        vec4 u = clamp((dx * seg.x + dy * seg.y) / max(dot(seg, seg), 1e-12), 0.0, 1.0);
        dx -= seg.x * u;
        dy -= seg.y * u;
        vec4 dd = dx * dx + dy * dy;
        bvec4 closer = lessThan(dd, d2);
        cx = mix(cx, dx, closer);
        cy = mix(cy, dy, closer);
        d2 = min(dd, d2);
        a = b;
    }
    if (all(greaterThanEqual(d2, vec4(49.0)))) return dst;
    vec4 coverage = vec4(0.0);
    for (int j = 0; j < 4; ++j) coverage += area(vec2(cx[j], cy[j]), d2[j]);
    vec4 ink = paths[base + 11];
    vec4 alpha = coverage * 0.25 * paths[base + 12] * (ink.a * t);
    // Each layer used a separate RGBA8 attachment blend in the path renderer.
    for (int i = 0; i < 4; ++i) {
        vec4 src = vec4(ink.rgb, 1.0) * alpha[i];
        dst = floor((src + dst * (1.0 - src.a)) * 255.0 + 0.5) / 255.0;
    }
    return dst;
}

void main() {
    ivec2 cell = (ivec2(gl_FragCoord.xy) - ivec2(grid.xy)) >> int(grid.z);
    int index = cell.y * int(grid.w) + cell.x;
    uvec4 pair = masks[index >> 1];
    uvec2 bits = (index & 1) == 0 ? pair.xy : pair.zw;
    vec4 dst = vec4(0.0);
    for (int halfIndex = 0; halfIndex < 2; ++halfIndex) {
        uint remaining = bits[halfIndex];
        while (remaining != 0u) {
            // The client also validates optional pipelines on GL 3.3. Every isolated
            // bit is an exact power of two, including bit 31, so its exponent is its index.
            uint bit = remaining & (0u - remaining);
            int path = 32 * halfIndex + (floatBitsToInt(float(bit)) >> 23) - 127;
            dst = stroke(dst, path * 14, gl_FragCoord.xy);
            remaining &= remaining - 1u;
        }
    }
    ivec4 q = ivec4(floor(dst * 255.0 + 0.5));
    if (q.a == 0) {
        fragColor = vec4(0.0);
    } else {
        ivec3 rgb = min(ivec3(255), (q.rgb * 255 + q.a / 2) / q.a);
        fragColor = vec4(vec3(rgb), float(q.a)) / 255.0;
    }
}

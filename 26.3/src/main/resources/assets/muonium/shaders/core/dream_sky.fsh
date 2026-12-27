#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec3 ray;
layout(location = 1) flat in vec2 motion;
layout(location = 2) flat in vec4 params;
layout(location = 0) out vec4 fragColor;

float glow(float distanceToLine, float width) {
    float d = abs(distanceToLine);
    return 0.90 * (1.0 - smoothstep(width * 0.4, width * 1.5, d))
            + 0.52 * exp(-85.0 * d) + 0.22 * exp(-19.0 * d);
}

void main() {
    vec3 dir = normalize(ray);
    float altitude = dir.y;
    // Java uses world depth for the silhouette, even below the eye-level horizon.
#ifdef YOUSA_JAVA_DOME
    float y = max(altitude, 0.0);
    float skyAlpha = 1.0;
#else
    float y = altitude;
    if (y < -0.08) discard;
    float skyAlpha = 0.93 * smoothstep(-0.025, 0.073, y);
#endif
    int packedTheme = int(params.r * 255.0 + 0.5);
    int theme = packedTheme / 64;
    float backdrop = float(packedTheme % 64) / 63.0;
    float ringScale = params.b * 2.55;
    float energy = params.g;
    float t = motion.x;
    float pulse = motion.y;
    vec3 horizon, crown, accent, mist;
    if (theme == 0) {
        horizon = vec3(0.30, 0.61, 0.73);
        crown = vec3(0.045, 0.072, 0.22);
        accent = vec3(0.37, 0.97, 1.0);
        mist = vec3(0.18, 0.40, 0.65);
    } else if (theme == 1) {
        horizon = vec3(0.79, 0.44, 0.72);
        crown = vec3(0.14, 0.085, 0.30);
        accent = vec3(0.90, 0.73, 1.0);
        mist = vec3(0.53, 0.26, 0.60);
    } else {
        horizon = vec3(1.0, 0.64, 0.56);
        crown = vec3(0.26, 0.115, 0.34);
        accent = vec3(1.0, 0.76, 0.84);
        mist = vec3(0.85, 0.35, 0.59);
    }

    // Soft, drifting layers sampled in world directions, continuous across cube faces.
    float swirl = sin(dot(dir, vec3(4.0, 7.0, -5.0)) + t * 0.12);
    float cloud = sin(dot(dir, vec3(-8.0, 5.0, 5.0)) + 1.8 * swirl - t * 0.18);
    float wisp = sin(dot(dir, vec3(9.0, -13.0, 4.0)) + 1.4 * cloud + t * 0.14);
    vec3 sky = mix(horizon, crown, smoothstep(-0.2, 0.64, y));
    sky += mist * (0.16 + 0.08 * cloud + 0.055 * swirl + 0.04 * wisp)
            * (0.9 + 0.35 * energy) * (1.0 - smoothstep(0.86, 1.0, y));

    vec3 background = sky;
    float a = dot(dir.xz,dir.xz) < 1e-10 ? 0.0 : atan(dir.z, dir.x);
    if (altitude > -0.08 && y < 0.55) {
        // Two travelling crests. Keep the horizon calm and leave the sky above for the lyrics.
        float wave = 0.105 + 0.041 * sin(5.0 * a + t * 0.56) + 0.014 * sin(9.0 * a - t * 0.32);
        float echo = 0.132 + 0.039 * sin(4.0 * a - t * 0.41 + 1.2);
        float width = max(0.0017, fwidth(y) * 0.85);
        sky += accent * (glow(altitude - wave, width) * (0.46 + 0.22 * pulse)
                + glow(altitude - echo, width * 0.8) * 0.27);
    }
    if (y > 0.60) {
        float r = length(dir.xz) / (y * ringScale);
        float lobes = theme == 0 ? 3.0 : (theme == 1 ? 6.0 : 5.0);
        float amp = theme == 0 ? 0.024 : 0.061;
        float edge = 0.558 + (amp + 0.012 * pulse) * sin(lobes * a + t * 0.38)
                + 0.012 * sin(2.0 * lobes * a - t * 0.32) + 0.014 * energy;
        float width = max(0.0026, fwidth(r) * 0.85);
        float ring = glow(r - edge, width);
        ring += 0.32 * glow(r - edge - 0.02 - 0.012 * sin(4.0 * a + t * 0.52), width * 0.54);
        ring += 0.24 * glow(r - (0.316 + 0.012 * pulse), width * 0.50);
        sky += accent * ring * (0.76 + 0.20 * pulse);
        sky += mist * 0.35 * exp(-9.0 * abs(r - edge));
    }
    // Keep the bright strokes when the player wants to see the shader pack's own sky.
    vec3 strokes = max(sky - background, vec3(0.0));
    float coverage = max(backdrop, min(1.0, max(strokes.r, max(strokes.g, strokes.b))));
    fragColor = vec4((background * backdrop + strokes) / max(0.001, coverage),
                     coverage * params.a * skyAlpha);
}

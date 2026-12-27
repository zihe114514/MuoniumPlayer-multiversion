package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.settings.HudConfig;
import java.util.List;

/**
 * Draws a line in the 「花信」 style ({@link BlossomMotion}): under every row a vine grows with the singing,
 * a flower opens behind each word and its colour spreads through the letter. Flowers, leaves and wings are
 * quads of {@link BlossomSprites}; the host composites the sealed picture on the world plane.
 */
final class BlossomRenderer {
    static final int WHITE = 0xFFFFFF, GOLD = 0xFFE29A;
    private static final float SIZE = WorldLyricsState.LYRIC_SIZE;
    /** Distance between the rows of one line, each with its vine. */
    private static final float ROW_PITCH = 18.5f;
    /** The vine below the middle of the letters. */
    private static final float VINE = 7.3f;
    private static final int MAX_POINTS = 160, MAX_ROW = 160, CURL = 24, BRANCH = 14;

    static final float[] XS = new float[MAX_POINTS], YS = new float[MAX_POINTS];
    static final int[] INK = new int[MAX_POINTS];
    private static final int[] VINE_MIDDLE = new int[MAX_POINTS], VINE_LIGHT = new int[MAX_POINTS];
    private static final float[] CURL_ANGLE = new float[CURL];
    static {
        for (int i = 1; i < CURL; i++) {
            CURL_ANGLE[i] = (float) (1.25 - 10.2 * Math.pow(i / (CURL - 1f), 1.55));
        }
    }
    private static final float[] LEFT = new float[MAX_ROW], WIDE = new float[MAX_ROW], CX = new float[MAX_ROW], START = new float[MAX_ROW], ROW_Y = new float[16];
    private static final float[] TOP = new float[MAX_ROW], BOTTOM = new float[MAX_ROW], PLACE = new float[3];
    private static final int[] ROW = new int[MAX_ROW], RGB = new int[MAX_ROW];
    private static final boolean[] IDEOGRAPH = new boolean[MAX_ROW];
    private static final float[] ROUTE_X = new float[MAX_ROW + 2], ROUTE_AT = new float[MAX_ROW + 2];

    /** The row being drawn. */
    private static int count, route;
    private static float home, left, right, tip, elapsed, exitMs, exitTotal, opacity, night, centerY, phase;
    /** Time of everything that sways, in seconds. */
    static float seconds;

    /** The colours of one place. */
    static int high, half, low, blush, pink, rose, deep, leaf, leafDark, stem, stemDark, stemLight;

    private BlossomRenderer() {
    }

    /** @param plain  no lyric colour is chosen (「原色」): pink blossom
     *  @param exit   time since the line began to leave, negative while it is current */
    static void draw(BlossomPainter host, WorldLyricsState.LyricGlyphs line, WorldLyricsState.PixelWidthOf widths,
                     WorldLyricsSettings settings, int inkRgb, boolean plain, float dark, float rowAlpha, float exit, float exitTotalMs) {
        List<WorldLyricsState.LyricGlyph> glyphs = line.glyphs;
        elapsed = line.huiguangElapsedMs;
        exitMs = exit;
        exitTotal = exitTotalMs;
        night = dark;
        centerY = SIZE * .5f;
        seconds = (elapsed + Math.max(0f, exit)) / 1000f;

        int rows = 0, mains = 0;
        for (WorldLyricsState.LyricGlyph g : glyphs) {
            if (g.k < 0) continue;
            mains++;
            if (rows == 0 || Math.abs(ROW_Y[rows - 1] - g.y) > 0.5f) {
                if (rows == ROW_Y.length) break;
                ROW_Y[rows++] = g.y;
            }
        }
        if (mains == 0) return;
        float spread = ROW_PITCH - WorldLyricsState.LINE_H;
        float density = 1f;

        int order = 0, at = 0;
        for (int r = 0; r < rows; r++) {
            int n = 0, from = at;
            while (at < glyphs.size() && glyphs.get(at).k >= 0 && Math.abs(glyphs.get(at).y - ROW_Y[r]) <= 0.5f && n < MAX_ROW) {
                WorldLyricsState.LyricGlyph g = glyphs.get(at);
                LEFT[n] = g.x;
                WIDE[n] = widths.charWidth(g.c);
                CX[n] = g.x + WIDE[n] * 0.5f;
                START[n] = line.appearAt(at);
                RGB[n] = g.gradient ? g.rgbOverride & 0xFFFFFF : plain ? -1 : inkRgb & 0xFFFFFF;
                // From the CJK radicals on; a wide Latin letter is still a letter.
                IDEOGRAPH[n] = g.c >= 0x2E80;
                extent(n);
                ROW[n++] = at++;
            }
            if (n == 0) break;
            count = n;
            home = ROW_Y[r] + centerY + (r - (rows - 1) * 0.5f) * spread;
            opacity = glyphs.get(from).alpha;
            phase = r * 2.2f + Math.floorMod(line.seed, 61);
            left = LEFT[0] - 4.8f;
            right = LEFT[n - 1] + WIDE[n - 1] + 4.8f;
            route = BlossomMotion.route(ROUTE_X, ROUTE_AT, LEFT, START, n, left, right);
            tip = BlossomMotion.tip(ROUTE_X, ROUTE_AT, route, elapsed);
            float shown = opacity * BlossomMotion.smooth(BlossomMotion.clamp01(elapsed / 420f));
            for (int i = 0; i < n; i++) bloom(host, i, order + i);
            for (int i = 0; i < n; i++) if (branches(i)) branch(host, i);
            vine(host, shown, density);
            for (int i = 0; i < n; i++) glyph(host, settings, glyphs.get(ROW[i]), i, order + i);
            leaves(host, shown, density);
            for (int i = 0; i < n; i++) if (branches(i)) shoulder(host, i, order + i, density);
            if (HudConfig.worldLyricsBlossomPetals) {
                if (exitMs < 0f) drift(host, shown);
                else for (int i = 0; i < n; i++) scatter(host, i, order + i);
            }
            tipLight(host, shown);
            if (HudConfig.worldLyricsBlossomButterfly) butterfly(host, order == 0, at >= mains);
            order += n;
        }

        float down = (rows - 1) * spread * 0.5f + 5.5f;
        if (mains >= glyphs.size()) return;
        if (settings.translationEffects) {
            BlossomTranslation.draw(host, line, widths, settings, inkRgb, plain, dark, elapsed, exit, exitTotalMs, centerY, down);
            return;
        }
        host.subtitles(line, mains, inkRgb, plain, dark, exit >= 0f ? rowAlpha : 1f, down);
    }

    static void simpleTranslation(BlossomPainter host, WorldLyricsState.LyricGlyphs line, int first,
                                  WorldLyricsSettings settings, int inkRgb, boolean plain, float alpha, float down) {
        for (int i = first; i < line.glyphs.size(); i++) {
            translation(host, settings, line.glyphs.get(i), inkRgb, plain, alpha, down);
        }
    }

    /** 给字形上下各留半个设计像素用于描边。 */
    private static void extent(int i) {
        TOP[i] = centerY - SIZE * .55f;
        BOTTOM[i] = centerY + SIZE * .55f;
    }

    private static boolean wide(int i) {
        return IDEOGRAPH[i];
    }

    /** A branch climbs beside every Chinese character, and beside every fourth letter. */
    private static boolean branches(int i) {
        return wide(i) || i % 4 == 1 && TOP[i] < centerY;
    }

    // ------------------------------------------------------------------ colours

    private static int lastRgb;
    private static float lastNight = Float.NaN;

    static void colors(int rgb, float night) {
        if (lastRgb == rgb && lastNight == night) return;
        lastRgb = rgb;
        lastNight = night;
        boolean plain = rgb < 0;
        float day = 1f - night;
        if (plain) {
            high = WHITE;
            half = mix(0xFFEAF1, 0xFFC9DC, day);
            low = mix(0xFF7DAA, 0xDE3F7D, day);
            blush = 0xFFE3EC;
            pink = 0xFFB0CB;
            rose = mix(0xFF7FAA, 0xF0568D, day * 0.6f);
            deep = 0xC9447C;
        } else {
            high = mix(rgb, WHITE, 0.62f);
            half = mix(rgb, WHITE, 0.26f * (1f - 0.5f * day));
            low = mix(rgb, 0x000000, 0.06f + 0.12f * day);
            blush = mix(rgb, WHITE, 0.78f);
            pink = mix(rgb, WHITE, 0.44f);
            rose = mix(rgb, WHITE, 0.10f);
            deep = mix(rgb, 0x2A0F2C, 0.36f);
        }
        leaf = green(0x8FD68A, rgb);
        leafDark = green(0x3F8F5E, rgb);
        stem = green(0x6DB873, rgb);
        stemDark = green(0x24573F, rgb);
        stemLight = green(0xC4EBBB, rgb);
    }

    private static int green(int own, int rgb) {
        return rgb < 0 ? own : mix(own, rgb, 0.14f);
    }

    /** The colour of the word nearest to a place. */
    private static void colorsAt(float x) {
        int i = 0;
        while (i < count - 1 && x > (CX[i] + CX[i + 1]) * 0.5f) i++;
        colors(RGB[i], night);
    }

    // ------------------------------------------------------------------ the vine

    // 同一根枝、同一枚花瓣的种子逐帧重用。只在渲染线程访问，按完整 float 位匹配。
    private static final float[] SEEDS = new float[4096], RANDOM = new float[4096];

    static float random(float seed) {
        int slot = (Float.floatToRawIntBits(seed) * 0x9E3779B9) >>> 20;
        if (SEEDS[slot] != seed || seed == 0) {
            SEEDS[slot] = seed;
            RANDOM[slot] = BlossomMotion.random(seed);
        }
        return RANDOM[slot];
    }

    private static float stem(float x) {
        return home + VINE + 0.85f * (float) Math.sin(x * 0.126f + phase) + 0.36f * (float) Math.sin(x * 0.338f + phase * 1.7f)
                + 0.18f * (float) Math.sin(x * 0.086f - seconds * 2.3f);
    }

    static float breeze(float x, float seed) {
        return 0.6f * (float) Math.sin(x * 0.079f - seconds * 2.9f + seed) + 0.4f * (float) Math.sin(x * 0.166f - seconds * 5.2f + seed * 2f);
    }

    private static float passes(float x) {
        return BlossomMotion.passes(ROUTE_X, ROUTE_AT, route, x);
    }

    /** Time since the tip passed, not before it really is past. */
    private static float since(float x) {
        return tip <= x ? -1f : elapsed - passes(x);
    }

    private static float near(float x) {
        return BlossomMotion.smooth(BlossomMotion.clamp01((tip - x) / 2.2f));
    }

    private static float gone(float x) {
        return BlossomMotion.gone(exitMs, exitTotal, (x - left) / Math.max(1f, right - left));
    }

    private static void vine(BlossomPainter host, float shown, float density) {
        if (shown <= 0.02f || tip <= left + 0.2f) return;
        // Light under the part that has just grown.
        for (int k = 0; k < 7; k++) {
            float x = tip - k * 4.2f;
            if (x < left) break;
            colorsAt(x);
            host.drawHalo(x, stem(x), 8f, argb(leaf, shown * (0.22f - 0.026f * k) * (1f - gone(x))));
        }
        if (density > 0.02f) {
            float pitch = 13.4f / density;
            int n = (int) ((right - left) / pitch);
            for (int k = 0; k <= n; k++) {
                float x = left + 5.5f + k * pitch + 3f * (random(k * 3.1f + phase) - 0.5f);
                if (x < right - 2f) tendril(host, x, k % 2 == 0 ? -1f : 1f, 2.6f + 1.1f * random(k * 7.7f + phase), shown, k);
            }
        }
        tendril(host, right - 1.1f, -1f, 3.7f, shown, 40);
        tendril(host, left + 0.6f, 1f, 3f, shown, 41);
        int n = Math.max(2, Math.min(MAX_POINTS, (int) ((tip - left) / 1.3f) + 2));
        for (int i = 0; i < n; i++) {
            float x = left + (tip - left) * i / (n - 1f), away = gone(x);
            colorsAt(x);
            float body = 0.35f + 0.65f * BlossomMotion.smooth(BlossomMotion.clamp01((tip - x) / 18f));
            float fresh = exitMs >= 0f ? 0f : (float) Math.exp(-(tip - x) / 14f);
            float start = shown * BlossomMotion.clamp01((x - left) / 4f);
            float fade = 1f - BlossomMotion.smooth(away);
            XS[i] = x;
            YS[i] = stem(x) - 2f * away * away;
            INK[i] = argb(stemDark, start * (0.8f * body) * fade);
            VINE_MIDDLE[i] = argb(mix(stem, GOLD, 0.55f * fresh), start * (0.45f + 0.55f * body) * fade);
            VINE_LIGHT[i] = argb(mix(stemLight, WHITE, fresh), start * 0.7f * fade);
        }
        host.drawStrip(XS, YS, INK, n, 0.50f);
        host.drawStrip(XS, YS, VINE_MIDDLE, n, 0.34f);
        for (int i = 0; i < n; i++) YS[i] -= 0.11f;
        host.drawStrip(XS, YS, VINE_LIGHT, n, 0.12f);
    }

    /** A stalk that closes into a spiral. */
    private static void tendril(BlossomPainter host, float x, float side, float size, float shown, int seed) {
        float age = since(x);
        if (age <= 0f) return;
        float p = BlossomMotion.smooth(BlossomMotion.clamp01((age - 120f) / 900f)), away = gone(x);
        float alpha = shown * (1f - BlossomMotion.smooth(away));
        if (p <= 0.02f || alpha <= 0.02f) return;
        colorsAt(x);
        float px = x, py = stem(x), sway = breeze(x, seed);
        int n = Math.max(2, Math.round((CURL - 1) * p) + 1);
        for (int i = 0; i < n; i++) {
            float u = i / (CURL - 1f);
            if (i > 0) {
                float angle = CURL_ANGLE[i] + 0.05f * sway, step = size * 0.21f * (1.15f - 0.95f * u);
                px += (float) Math.cos(angle) * step;
                py += side * (float) Math.sin(angle) * step;
            }
            XS[i] = px;
            YS[i] = py;
            INK[i] = argb(stemDark, alpha * 0.6f);
        }
        host.drawStrip(XS, YS, INK, n, 0.30f);
        for (int i = 0; i < n; i++) INK[i] = argb(mix(stem, leaf, 0.6f), alpha * (1f - 0.25f * i / CURL));
        host.drawStrip(XS, YS, INK, n, 0.17f);
        if (p < 1f) host.drawHalo(px, py, 1.6f, argb(GOLD, alpha * 0.7f * (1f - p)));
    }

    private static void leaves(BlossomPainter host, float shown, float density) {
        if (shown <= 0.02f) return;
        if (density > 0.02f) {
            float pitch = 2.9f / density;
            int n = (int) ((right - left) / pitch);
            for (int k = 0; k < n; k++) {
                float x = left + 1.9f + k * pitch + 1.2f * (random(k * 2.3f + phase) - 0.5f);
                float age = since(x) - 60f - 120f * random(k * 4.7f);
                if (age <= 0f) continue;
                float away = gone(x);
                if (away >= 1f) continue;
                float side = k % 2 == 0 ? -1f : 1f, p = BlossomMotion.unfold(age / 750f) * near(x);
                colorsAt(x);
                float turn = 90f + side * (38f + 26f * random(k * 8.1f)) * (0.35f + 0.65f * p) + 7f * breeze(x, k) + 260f * away * (random(k * 2.2f) - 0.3f);
                leaf(host, x + away * away * (17f + 12f * random(k)), stem(x) + side * 0.2f - away * (4f + 10f * random(k * 1.3f)) * (0.3f + away),
                        (1.5f + 1.25f * random(k * 5.9f + phase)) * p, turn, (float) Math.exp(-age * 0.0015f),
                        shown * (1f - BlossomMotion.smooth(BlossomMotion.clamp01((away - 0.35f) / 0.65f))));
            }
            pitch = 10.3f / density;
            n = (int) ((right - left) / pitch);
            for (int k = 0; k <= n; k++) {
                float x = left + 4.2f + k * pitch + 3.3f * (random(k * 6.1f + phase) - 0.5f);
                float age = since(x) - 320f;
                if (age <= 0f || x > right - 2.2f) continue;
                float away = gone(x);
                if (away >= 1f) continue;
                float up = (1.25f + 0.55f * random(k * 3.9f)) * BlossomMotion.settle(BlossomMotion.clamp01(age / 500f));
                float sway = 0.2f * breeze(x, k * 2f), alpha = shown * (1f - BlossomMotion.smooth(away));
                colorsAt(x);
                flower(host, x + sway + 8f * away * away, stem(x) + up - 5.5f * away * away, 1.2f + 0.42f * random(k * 1.9f), age - 120f,
                        k * 33f + 4f * breeze(x, k) + 120f * away, alpha, k % 3 == 1);
            }
        }
        if (!HudConfig.worldLyricsBlossomPetals || exitMs >= 0f) return;
        // Pollen rising from the part that has just grown.
        int grains = Math.min(70, (int) ((right - left) / 1.8f));
        for (int k = 0; k < grains; k++) {
            float x = left + (right - left) * random(k * 1.37f + phase), age = since(x) - 100f * random(k * 2.9f);
            if (age <= 0f || age >= 1900f) continue;
            float a = age / 1900f, r = random(k * 5.3f);
            host.drawHalo(x + 1.6f * (float) Math.sin(a * 5.9f + k) + 2.2f * a, stem(x) - 0.8f - (4f + 9.5f * r) * (1f - (1f - a) * (1f - a)), 1.1f + 0.7f * r,
                    argb(mix(WHITE, GOLD, 0.4f + 0.6f * a), shown * 0.95f * (float) Math.sin(Math.PI * Math.sqrt(a))));
        }
    }

    private static void tipLight(BlossomPainter host, float shown) {
        float last = ROUTE_AT[route - 1];
        float on = shown * BlossomMotion.smooth(BlossomMotion.clamp01((tip - left) / 4f)) * (1f - BlossomMotion.smooth(BlossomMotion.clamp01((elapsed - last + 150f) / 500f)));
        if (on <= 0.02f || exitMs >= 0f) return;
        colorsAt(tip);
        float y = stem(tip);
        host.drawHalo(tip, y, 11.5f, argb(pink, 0.30f * on));
        host.drawHalo(tip, y, 4.1f, argb(GOLD, 0.8f * on));
        sprite(host, BlossomSprites.BUD, true, tip - 0.2f, y, 0.5f, 1f, 2.1f, 2.1f, 66f + 8f * breeze(tip, 0f), argb(blush, 0.98f * on), argb(rose, 0.98f * on));
        host.drawStar(tip + 0.6f, y - 0.3f, 3.2f + 0.6f * (float) Math.sin(seconds * 14f), seconds * 20f, argb(WHITE, 0.85f * on));
    }

    // ------------------------------------------------------------------ the words

    /** The flower that opens behind a word as it is sung. */
    private static void bloom(BlossomPainter host, int i, int order) {
        float age = elapsed - START[i] + 80f;
        if (age <= 0f) return;
        boolean wide = wide(i);
        float away = gone(CX[i]);
        float strength = opacity * (wide ? 0.74f : 0.34f) * BlossomMotion.bloom(age, wide ? 0.30f : 0.03f) * (1f - BlossomMotion.smooth(away)) * (0.75f + 0.25f * night);
        if (strength < 0.016f) return;
        colors(RGB[i], night);
        float r = (wide ? 8.9f : 4.7f) * (1f + 0.02f * (float) Math.sin(seconds * 3.4f + order)), y = home;
        float open = BlossomMotion.settle(BlossomMotion.clamp01(age / 850f));
        float turn = 28f * (1f - open) + order * 47f + 2f * breeze(CX[i], 1f) + 14f * away;
        host.drawHalo(CX[i], y, r * 2.6f, argb(rose, 0.34f * strength));
        if (age >= 1000f) {
            // Fully open: one quad a layer.
            sprite(host, BlossomSprites.BLOOM, false, CX[i], y, 0.5f, 0.5f, r * 2.04f, r * 2.04f, turn, argb(pink, strength * 0.62f), argb(pink, strength * 0.62f));
            sprite(host, BlossomSprites.BLOOM, false, CX[i], y, 0.5f, 0.5f, r * 1.26f, r * 1.26f, 36f - turn, argb(blush, strength * 0.5f), argb(blush, strength * 0.5f));
            return;
        }
        for (int layer = 0; layer < 2; layer++) {
            float own = r * (layer == 0 ? 1f : 0.62f);
            for (int n = 0; n < 5; n++) {
                // Petals come one after the other.
                float p = BlossomMotion.settle(BlossomMotion.clamp01((age - n * 35f - layer * 60f) / 750f));
                if (p <= 0f) continue;
                float length = own * (0.4f + 0.6f * p), angle = turn * (layer == 0 ? 1f : -1f) + n * 72f + layer * 36f;
                float alpha = strength * (layer == 0 ? 0.62f : 0.5f) * BlossomMotion.clamp01(p * 3f);
                sprite(host, BlossomSprites.PETAL, false, CX[i], y, 0.5f, 1f, length * (0.45f + 0.55f * p), length, angle,
                        argb(layer == 0 ? pink : blush, alpha), argb(layer == 0 ? mix(rose, pink, 0.4f) : pink, alpha));
            }
        }
    }

    private static void glyph(BlossomPainter host, WorldLyricsSettings settings, WorldLyricsState.LyricGlyph g, int i, int order) {
        boolean wide = wide(i);
        float in = BlossomMotion.smooth(BlossomMotion.entry(elapsed, order, START[i]));
        float away = gone(CX[i]), age = elapsed - START[i], sung = BlossomMotion.sung(age, wide);
        float alpha = opacity * in * (1f - BlossomMotion.smooth(BlossomMotion.clamp01((away - 0.12f) / 0.75f)));
        if (alpha <= 0.02f) return;
        float lift = exitMs >= 0f ? 0f : BlossomMotion.lift(age);
        float cx = CX[i] + 4.7f * away * away, cy = home + 0.7f * (1f - in) - 0.45f * sung - 0.55f * lift - 2.2f * away * away;
        float rot = sung * 1.3f * breeze(CX[i], 3f) + 9f * away * away, scale = 1f + 0.055f * lift;
        float gx = cx - WIDE[i] * 0.5f, gy = cy - centerY;
        colors(RGB[i], night);
        boolean glow = settings.glowEnabled && settings.glowStrength > 0.02f;
        int glowRgb = glow ? RGB[i] < 0 ? rose : WorldLyricsRenderer.resolveGlowColor(settings, half, g.keywordRgb, g.rgbOverride) : 0;
        int paper = mix(0x8B6F86, 0xD9C6DA, night);

        // Not yet sung: pale, like a word pressed into paper. It stays until the colour has covered it.
        float pale = alpha * (1f - BlossomMotion.smooth(BlossomMotion.clamp01((sung - 0.55f) / 0.45f)));
        if (pale > 0.02f) {
            host.drawSmoothGlyph(g.c, gx, gy, SIZE, paper, pale * (0.42f + 0.16f * (1f - night)), rot, scale, 0f, false, 0, false);
            host.drawOutlineGlyph(g.c, gx, gy, mix(paper, WHITE, 0.5f * night), pale * 0.32f, rot, scale);
        }
        if (sung <= 0.001f) return;
        float body = BlossomMotion.smooth(BlossomMotion.clamp01((sung - 0.3f) / 0.7f));
        if (body > 0.02f) {
            host.drawSmoothGlyph(g.c, gx, gy, SIZE, half, alpha * body * 0.6f, rot, scale,
                    (0.40f + 0.50f * night) * (1f + 0.6f * lift), glow, glowRgb, false);
        }
        float top = TOP[i], bottom = BOTTOM[i];
        // 一次渐变着色代替把每个正在点亮的字切成 36 个小四边形。
        host.bloomGlyph(g.c, gx, gy, rot, scale, sung, alpha, high, half, low);
        float edge = alpha * body * (1f - night) * 0.75f;
        if (edge > 0.04f) host.drawOutlineGlyph(g.c, gx, gy, RGB[i] < 0 ? 0x8C1F52 : mix(RGB[i], 0x1A0A1E, 0.6f), edge, rot, scale);
        else if (night > 0.6f) host.drawOutlineGlyph(g.c, gx, gy, WHITE, alpha * body * 0.22f, rot, scale);
        // Light that runs through with the wind.
        float run = (frac(seconds / 2.7f - cx / 208f) * 3f - 1f) * (WIDE[i] + 8f);
        if (sung >= 0.999f && run > -1.5f && run < WIDE[i] + 1.5f) {
            for (int k = -1; k <= 1; k++) {
                int light = argb(WHITE, alpha * (k == 0 ? 0.42f : 0.20f));
                host.drawGlyphPart(g.c, gx, gy, light, light & 0xFFFFFF | (light >>> 25) << 24, rot, scale, run + k * 0.9f - 0.45f, top, run + k * 0.9f + 0.45f, bottom);
            }
        }
    }

    private static void shoulderAt(int i) {
        PLACE[0] = CX[i] + WIDE[i] * 0.5f - 0.3f;
        float down = wide(i) ? i % 2 == 0 ? 0.3f : 1.8f : -1f;
        PLACE[1] = home - centerY + TOP[i] + down + 0.7f * random(i * 3.3f + phase);
    }

    private static float branchAge(int i) {
        float root = CX[i] - WIDE[i] * 0.16f;
        return tip <= root ? -1f : elapsed - Math.max(START[i] - 50f, passes(root) + 30f);
    }

    // All samples of a branch use the same animated control points, including its leaves.
    private static final BranchCurve[] CURVES = new BranchCurve[MAX_ROW];
    static {
        for (int i = 0; i < CURVES.length; i++) CURVES[i] = new BranchCurve();
    }
    private static final class BranchCurve {
        float x0, y0, x1, y1, x2, y2, x3, y3, age, away, alpha;
        boolean ready;

        void prepare(int i) {
            x0 = CX[i] - WIDE[i] * 0.16f;
            y0 = stem(x0);
            x1 = CX[i] + WIDE[i] * 0.66f;
            y1 = y0 - 3.6f;
            float sway = 0.22f * breeze(CX[i], i);
            shoulderAt(i);
            x2 = PLACE[0] + (wide(i) ? 2.2f : 1.4f) + sway;
            y2 = PLACE[1] + 4.2f;
            x3 = PLACE[0] + sway;
            y3 = PLACE[1];
        }

        void sample(float u) {
            float v = 1f - u;
            PLACE[0] = v * v * v * x0 + 3f * v * v * u * x1 + 3f * v * u * u * x2 + u * u * u * x3;
            PLACE[1] = v * v * v * y0 + 3f * v * v * u * y1 + 3f * v * u * u * y2 + u * u * u * y3;
        }
    }

    /** Climbs from the vine to the shoulder of a word. */
    private static void branch(BlossomPainter host, int i) {
        BranchCurve curve = CURVES[i];
        curve.ready = false;
        curve.age = branchAge(i);
        curve.away = gone(CX[i]);
        float p = BlossomMotion.smooth(BlossomMotion.clamp01(curve.age / 620f));
        float alpha = curve.alpha = opacity * (1f - BlossomMotion.smooth(curve.away));
        if (p <= 0.01f || alpha <= 0.02f) return;
        colors(RGB[i], night);
        curve.prepare(i);
        curve.ready = true;
        for (int k = 0; k < BRANCH; k++) {
            curve.sample(p * k / (BRANCH - 1f));
            XS[k] = PLACE[0];
            YS[k] = PLACE[1];
            INK[k] = argb(stemDark, alpha * 0.7f);
        }
        host.drawStrip(XS, YS, INK, BRANCH, 0.34f);
        for (int k = 0; k < BRANCH; k++) INK[k] = argb(mix(stem, stemLight, 0.25f), alpha);
        host.drawStrip(XS, YS, INK, BRANCH, 0.20f);
    }

    /** Leaves along the branch, the flowers at its end, and petals that come loose. */
    private static void shoulder(BlossomPainter host, int i, int order, float density) {
        BranchCurve curve = CURVES[i];
        float age = curve.age, away = curve.away, alpha = curve.alpha;
        if (age <= 0f || alpha <= 0.02f) return;
        colors(RGB[i], night);
        int leaves = density <= 0.02f ? 0 : wide(i) ? 4 : 2;
        if (leaves > 0 && !curve.ready) curve.prepare(i);
        for (int k = 0; k < leaves; k++) {
            float u = 0.28f + k * (wide(i) ? 0.19f : 0.34f), p = BlossomMotion.unfold((age - 620f * u - 50f) / 550f);
            if (p <= 0.01f) continue;
            curve.sample(u);
            leaf(host, PLACE[0] + 11f * away * away, PLACE[1] - 5.5f * away * away, (1f + 0.55f * random(order + k * 2.1f)) * p,
                    (k % 2 == 0 ? 98f : 28f) + 6f * breeze(CX[i], k) + 150f * away, (float) Math.exp(-age * 0.0013f), alpha);
        }
        float open = age - 420f;
        if (open <= 0f) return;
        shoulderAt(i);
        boolean wide = wide(i);
        float x = PLACE[0] + 0.22f * breeze(CX[i], i) + 12f * away * away, y = PLACE[1] - 0.4f - 7f * away * away;
        float r = (wide ? 1.6f : 1.2f) + 0.35f * random(order * 4.4f + phase), turn = order * 41f + 5f * breeze(CX[i], i) + 160f * away;
        if (wide) flower(host, x - 1.7f, y + 1.1f, r * 0.62f, open - 180f, order * 73f - 5f * breeze(CX[i], i) + 160f * away, alpha, order % 3 != 2);
        flower(host, x, y, r, open, turn, alpha, order % 3 == 2);
        if (exitMs >= 0f) return;
        if (open < 700f) {
            float e = (float) Math.sin(Math.PI * open / 700f);
            host.drawStar(x + 0.3f, y - 0.4f, 4.4f * e, open * 0.06f, argb(WHITE, alpha * e));
        }
        if (!HudConfig.worldLyricsBlossomPetals) return;
        for (int k = 0; k < 2; k++) {
            float a = (open - 500f - k * 1100f - 600f * random(order * 2.7f + k)) / 1700f;
            if (a <= 0f || a >= 1f) continue;
            flying(host, x + 8.3f * a * a + 1.4f * (float) Math.sin(a * 7f + order), y + 1.4f + 10f * a, 0.8f, a * 420f + order * 50f, a * 9f + k,
                    alpha * 0.95f * (float) Math.sin(Math.PI * Math.pow(a, 0.6)));
        }
    }

    // ------------------------------------------------------------------ on the wind

    /** At the end of a line the wind takes the words apart into petals. */
    private static void scatter(BlossomPainter host, int i, int order) {
        float start = 0.36f * (CX[i] - left) / Math.max(1f, right - left);
        float since = exitMs / exitTotal - start;
        if (since <= 0f || since > 0.76f || elapsed < START[i]) return;
        colors(RGB[i], night);
        int petals = wide(i) ? 16 : 5;
        for (int n = 0; n < petals; n++) {
            float r = random(order * 3.7f + n * 1.9f + phase), r2 = random(order * 7.1f + n * 5.3f);
            float a = (since - 0.12f * r) / (0.5f + 0.14f * r2);
            if (a <= 0f || a >= 1f) continue;
            float r3 = random(order * 1.3f + n * 8.9f);
            float px = WIDE[i] * r2, py = TOP[i] + (BOTTOM[i] - TOP[i]) * r;

            float x = LEFT[i] + px + (9f + 24f * r2) * a * a + 9f * a * r3 + 2f * (float) Math.sin(a * 6f + n);
            float y = home - centerY + py - (4f + 11f * r3) * a + 3.4f * (float) Math.sin(a * 4.4f + r * 6f) + 5f * a * a * (r - 0.4f);
            flying(host, x, y, (0.62f + 0.5f * r3) * BlossomMotion.smooth(BlossomMotion.clamp01(a * 5f)), a * (300f + 300f * r) * (n % 2 == 0 ? 1f : -1f) + n * 40f, a * 11f + n,
                    opacity * (1f - BlossomMotion.smooth(BlossomMotion.clamp01((a - 0.45f) / 0.55f))));
        }
    }

    /** A few petals pass by while the line is there. */
    private static void drift(BlossomPainter host, float shown) {
        if (exitMs >= 0f) return;
        for (int n = 0; n < 8; n++) {
            float r = random(n * 2.9f + phase), r2 = random(n * 6.7f + phase), a = frac(seconds / (6.5f + 3f * r) + r2);
            float x = left - 8f + (right - left + 16f) * a;
            colorsAt(x);
            flying(host, x, home - 14f + 24f * r + 8f * a + 2.4f * (float) Math.sin(a * 13f + n), 0.5f + 0.3f * r2, a * 720f * (n % 2 == 0 ? 1f : -1f) + n * 60f, a * 25f,
                    shown * 0.5f * (float) Math.sin(Math.PI * a));
        }
    }

    private static void butterfly(BlossomPainter host, boolean first, boolean last) {
        float over = ROUTE_AT[route - 1];
        // It belongs to the row that is sung, and stays a moment after the last one.
        float in = BlossomMotion.smooth(BlossomMotion.clamp01((elapsed - Math.max(0f, ROUTE_AT[0])) / 600f));
        float out = BlossomMotion.smooth(BlossomMotion.clamp01((elapsed - over - (last ? 900f : -100f)) / (last ? 800f : 450f)));
        float on = opacity * in * (1f - out) * (exitMs >= 0f ? 1f - BlossomMotion.clamp01(exitMs / (exitTotal * 0.5f)) : 1f);
        if (on <= 0.02f) return;
        // Following a smoothed tip at some distance hides the last unevenness of the singing.
        float lead = 0f, sum = 0f;
        for (int n = -3; n <= 3; n++) {
            float w = 1f + (float) Math.cos(Math.PI * n / 4);
            lead += w * BlossomMotion.tip(ROUTE_X, ROUTE_AT, route, elapsed + n * 120f);
            sum += w;
        }
        float away = last ? BlossomMotion.smooth(BlossomMotion.clamp01((elapsed - over - 400f) / 1400f)) : 0f, s = seconds;
        float x = lead / sum + 3f + 1.8f * (float) Math.sin(s * 2.3f) + 16f * away - 8f * (1f - in);
        float y = home - 9.6f + 1.6f * (float) Math.sin(s * 3.4f + 1f) + 0.7f * (float) Math.sin(s * 7.1f) - 9f * away - 2.5f * (1f - in);
        colorsAt(x);
        int upper = RGB[0] < 0 ? 0xD9C8FF : mix(0xD9C8FF, rose, 0.45f), lower = RGB[0] < 0 ? 0xFFB9DA : mix(0xFFD0E4, rose, 0.5f);
        float open = 0.30f + 0.70f * Math.abs((float) Math.sin(s * 21f)), lean = 24f + 10f * (float) Math.cos(s * 3.4f + 1f);
        host.drawHalo(x, y, 9.5f, argb(upper, 0.30f * on));
        float size = 3.3f, c = (float) Math.cos(Math.toRadians(lean)), n = (float) Math.sin(Math.toRadians(lean));
        for (int side = -1; side <= 1; side += 2) {
            // The wing's square stands on the body; folded, it is narrower.
            wing(host, x, y, side * size * open, size, c, n, argb(upper, on), argb(lower, on));
        }
        XS[0] = x + 0.9f * n;
        YS[0] = y - 0.9f * c;
        XS[1] = x - 1.2f * n;
        YS[1] = y + 1.2f * c;
        INK[0] = INK[1] = argb(0x3B2A55, on);
        host.drawStrip(XS, YS, INK, 2, 0.22f);
        if (!HudConfig.worldLyricsBlossomPetals) return;
        for (int k = 0; k < 9; k++) {
            float a = frac(s / 1.1f + random(k * 3.3f));
            host.drawHalo(x - 6.4f * a - 0.7f + 1.1f * (float) Math.sin(k * 2.4f), y + 1.1f + 3.6f * a + 0.8f * (float) Math.sin(s * 5f + k), 0.9f, argb(upper, 0.8f * on * (1f - a)));
        }
    }

    private static void wing(BlossomPainter host, float x, float y, float w, float h, float c, float s, int top, int bottom) {
        float t = -h * 0.5f, b = h * 0.5f;
        float ax = x - t * s, ay = y + t * c, bx = x - b * s, by = y + b * c;
        float gx = x + w * c - b * s, gy = y + w * s + b * c, dx = x + w * c - t * s, dy = y + w * s + t * c;
        int wing = BlossomSprites.WING;
        host.sprite(wing, ax, ay, bx, by, gx, gy, dx, dy, top, bottom);
    }

    // ------------------------------------------------------------------ things

    /**
     * A sprite of a size, turned about its point ({@code ax}, {@code ay}) (shares of its square), which
     * lies at ({@code x}, {@code y}); coloured from its top to its bottom.
     */
    static void sprite(BlossomPainter host, int sprite, boolean front, float x, float y, float ax, float ay, float w, float h, float rot, int top, int bottom) {
        quad(host, sprite, x, y, ax, ay, w, h, rot, top, bottom);
    }

    static void quad(BlossomPainter host, int sprite, float x, float y, float ax, float ay, float w, float h, float rot, int top, int bottom) {
        if ((top >>> 24) + (bottom >>> 24) < 8 || w < 0.02f || h < 0.02f) return;
        float c = (float) Math.cos(Math.toRadians(rot)), s = (float) Math.sin(Math.toRadians(rot));
        rotated(host, sprite, x, y, ax, ay, w, h, c, s, top, bottom);
    }

    private static void rotated(BlossomPainter host, int sprite, float x, float y, float ax, float ay,
                                float w, float h, float c, float s, int top, int bottom) {
        float l = -ax * w, r = l + w, t = -ay * h, b = t + h;
        host.sprite(sprite, x + l * c - t * s, y + l * s + t * c, x + l * c - b * s, y + l * s + b * c,
                x + r * c - b * s, y + r * s + b * c, x + r * c - t * s, y + r * s + t * c, top, bottom);
    }

    /** @param turn 0 = pointing up, clockwise; {@code fresh} 1 … 0 as it ages */
    static void leaf(BlossomPainter host, float x, float y, float size, float turn, float fresh, float alpha) {
        if (size < 0.08f) return;
        sprite(host, BlossomSprites.LEAF, true, x, y, 0.5f, 1f, size, size, turn, argb(mix(leaf, GOLD, 0.45f * fresh), alpha), argb(mix(leaf, leafDark, 0.35f), alpha));
    }

    static void flower(BlossomPainter host, float x, float y, float r, float age, float turn, float alpha, boolean pale) {
        if (age <= 0f || alpha <= 0.02f) return;
        float open = BlossomMotion.unfold(age / 800f), shown = BlossomMotion.clamp01(open), side = r * 2.04f * (0.25f + 0.75f * open);
        float angle = turn + 40f * (1f - shown);
        host.drawHalo(x, y, r * 4.2f, argb(rose, 0.24f * alpha * shown));
        int edge = argb(pale ? mix(blush, WHITE, 0.5f) : mix(pink, rose, 0.25f), alpha);
        int core = argb(pale ? rose : deep, alpha * 0.8f), heart = argb(GOLD, alpha);
        float c = (float) Math.cos(Math.toRadians(angle)), s = (float) Math.sin(Math.toRadians(angle));
        if ((edge >>> 24) >= 4 && side >= .02f)
            rotated(host, BlossomSprites.FLOWER, x, y, .5f, .5f, side, side, c, s, edge, edge);
        if ((core >>> 24) >= 4 && side >= .02f)
            rotated(host, BlossomSprites.CORE, x, y, .5f, .5f, side, side, c, s, core, core);
        float inner = side * .42f;
        if ((heart >>> 24) >= 4 && inner >= .02f)
            rotated(host, BlossomSprites.HEART, x, y, .5f, .5f, inner, inner, c, s, heart, heart);
    }

    /** A loose petal, tumbling. */
    static void flying(BlossomPainter host, float x, float y, float r, float turn, float tumble, float alpha) {
        if (alpha <= 0.02f || r < 0.06f) return;
        float face = (float) Math.cos(tumble);
        sprite(host, BlossomSprites.PETAL_SMALL, true, x, y, 0.5f, 0.5f, r * 1.4f * (0.22f + 0.78f * Math.abs(face)), r * 1.4f, turn,
                argb(face > 0f ? blush : pink, alpha), argb(face > 0f ? mix(rose, pink, 0.3f) : rose, alpha));
    }

    private static void translation(BlossomPainter host, WorldLyricsSettings settings, WorldLyricsState.LyricGlyph g, int inkRgb, boolean plain, float alpha, float down) {
        colors(g.gradient ? g.rgbOverride & 0xFFFFFF : plain ? -1 : inkRgb & 0xFFFFFF, night);
        int rgb = plain && !g.gradient ? half : g.gradient ? g.rgbOverride & 0xFFFFFF : inkRgb & 0xFFFFFF;
        boolean glow = settings.glowEnabled && settings.glowStrength > 0.02f;
        host.drawSmoothGlyph(g.c, g.x, g.y + down, SIZE, rgb, g.alpha * alpha, g.rot, g.pop, 0.45f + 0.55f * night, glow,
                glow ? plain && !g.gradient ? rose : WorldLyricsRenderer.resolveGlowColor(settings, rgb, 0, g.rgbOverride) : 0, false);
    }

    static int argb(int rgb, float alpha) {
        return Math.round(BlossomMotion.clamp01(alpha) * 255f) << 24 | rgb & 0xFFFFFF;
    }

    static float frac(float v) {
        return v - (float) Math.floor(v);
    }

    static int mix(int a, int b, float k) {
        float t = BlossomMotion.clamp01(k);
        int r = Math.round((a >> 16 & 255) + ((b >> 16 & 255) - (a >> 16 & 255)) * t);
        int g = Math.round((a >> 8 & 255) + ((b >> 8 & 255) - (a >> 8 & 255)) * t);
        int l = Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
        return r << 16 | g << 8 | l;
    }
}

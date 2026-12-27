package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.settings.HudConfig;
import java.util.List;

/**
 * The translation under a line in the 「花信」 style: letters that take their colour with the singing over a
 * garland hung in swags, with small flowers where it is held up, lilies of the valley in the swags and a
 * curled flourish at each end. Stateless, and taken by the same wind as the line above it.
 */
final class BlossomTranslation {
    private static final float SWAG = 10.4f, SAG = 1.5f, HANG = 5.5f, LEAF = 1.55f, BELL = 1.6f;
    private static final float SING_MIN_MS = 300f, SING_MAX_MS = 900f;
    private static final int CURL = 26;
    private static final int[] HIGHLIGHT = new int[BlossomRenderer.INK.length];

    private static float left, right, y, head, shown, elapsed, exitMs, exitTotal, night;
    private static int swags;

    private BlossomTranslation() {
    }

    /** @param down how far below its layout position the translation lies */
    static void draw(BlossomPainter host, WorldLyricsState.LyricGlyphs line, WorldLyricsState.PixelWidthOf widths,
                     WorldLyricsSettings settings, int inkRgb, boolean plain, float dark, float elapsedMs, float exit,
                     float exitTotalMs, float centerY, float down) {
        List<WorldLyricsState.LyricGlyph> glyphs = line.glyphs;
        elapsed = elapsedMs;
        exitMs = exit;
        // Gone before the next line needs its place.
        exitTotal = exitTotalMs * 0.7f;
        if (exitMs >= exitTotal) return;
        night = dark;
        int from = 0;
        while (from < glyphs.size() && glyphs.get(from).k >= 0) from++;
        int order = 0;
        while (from < glyphs.size()) {
            int to = from + 1;
            while (to < glyphs.size() && Math.abs(glyphs.get(to).y - glyphs.get(from).y) <= 0.5f) to++;
            row(host, line, widths, settings, inkRgb, plain, centerY, down, from, to, order, to >= glyphs.size());
            order += to - from;
            from = to;
        }
    }

    private static float sing(WorldLyricsState.LyricGlyphs line, int i) {
        float next = i + 1 < line.glyphs.size() ? line.appearAt(i + 1) : Float.NaN;
        return Float.isNaN(next) ? 450f : Math.max(SING_MIN_MS, Math.min(SING_MAX_MS, next - line.appearAt(i)));
    }

    private static void row(BlossomPainter host, WorldLyricsState.LyricGlyphs line, WorldLyricsState.PixelWidthOf widths,
                            WorldLyricsSettings settings, int inkRgb, boolean plain, float centerY, float down, int from, int to, int order,
                            boolean last) {
        List<WorldLyricsState.LyricGlyph> glyphs = line.glyphs;
        float l = Float.MAX_VALUE, r = -Float.MAX_VALUE, opacity = glyphs.get(from).alpha, cy = glyphs.get(from).y + down + centerY;
        for (int i = from; i < to; i++) {
            WorldLyricsState.LyricGlyph g = glyphs.get(i);
            float w = widths.charWidth(g.c), cx = g.x + w * 0.5f, half = w * g.pop * 0.5f;
            l = Math.min(l, cx - half);
            r = Math.max(r, cx + half);
        }
        left = l - 2f;
        right = r + 2f;
        y = cy + HANG;
        swags = Math.max(2, Math.round((right - left) / SWAG));
        shown = opacity * BlossomMotion.smooth(BlossomMotion.clamp01((elapsed - 120f) / 400f));
        // The garland is hung ahead of the words, whatever their pace.
        head = left + (right - left) * BlossomMotion.smooth(BlossomMotion.clamp01((elapsed - 150f) / hung()));
        // Between two rows of a long translation there is no room for one.
        if (last && shown > 0.02f) garland(host, colorOf(glyphs.get(from), inkRgb, plain), glyphs, from, to, widths, inkRgb, plain);
        for (int i = from; i < to; i++) glyph(host, line, widths, settings, inkRgb, plain, centerY, cy, i, order + i - from);
    }

    private static float hung() {
        return Math.max(900f, Math.min(2200f, (right - left) * 16f));
    }

    private static int colorOf(WorldLyricsState.LyricGlyph g, int inkRgb, boolean plain) {
        return g.gradient ? g.rgbOverride & 0xFFFFFF : plain ? -1 : inkRgb & 0xFFFFFF;
    }

    private static float gone(float x) {
        return BlossomMotion.gone(exitMs, exitTotal, (x - left) / Math.max(1f, right - left));
    }

    // ------------------------------------------------------------------ the garland

    private static float swag(float x) {
        float u = (x - left) / (right - left) * swags;
        u -= (float) Math.floor(u);
        return y + SAG * 4f * u * (1f - u) + 0.12f * BlossomRenderer.breeze(x, 5f);
    }

    /** Time since the garland was hung at a place. */
    private static float since(float x) {
        float u = BlossomMotion.clamp01((x - left) / (right - left));
        // Where smooth(v) = u.
        float v = 0.5f - (float) Math.sin(Math.asin(1f - 2f * u) / 3.0);
        return elapsed - 150f - hung() * v;
    }

    private static void colorsAt(float x, List<WorldLyricsState.LyricGlyph> glyphs, int from, int to, int inkRgb, boolean plain) {
        int i = from;
        while (i + 1 < to && glyphs.get(i + 1).x <= x) i++;
        BlossomRenderer.colors(colorOf(glyphs.get(i), inkRgb, plain), night);
    }

    private static void garland(BlossomPainter host, int first, List<WorldLyricsState.LyricGlyph> glyphs, int from, int to,
                                WorldLyricsState.PixelWidthOf widths, int inkRgb, boolean plain) {
        float[] xs = BlossomRenderer.XS, ys = BlossomRenderer.YS;
        int[] ink = BlossomRenderer.INK;
        BlossomRenderer.colors(first, night);
        int n = Math.max(2, Math.min(xs.length, (int) ((head - left) / 0.8f) + 2));
        int light = BlossomRenderer.mix(BlossomRenderer.stem, BlossomRenderer.leaf, 0.5f);
        for (int i = 0; i < n; i++) {
            float x = left + (head - left) * i / (n - 1f), away = gone(x);
            xs[i] = x;
            ys[i] = swag(Math.min(x, right - 0.01f)) - 1.4f * away;
            float opacity = 1f - BlossomMotion.smooth(away);
            ink[i] = BlossomRenderer.argb(BlossomRenderer.stemDark, shown * 0.7f * opacity);
            HIGHLIGHT[i] = BlossomRenderer.argb(light, shown * 0.98f * opacity);
        }
        host.drawStrip(xs, ys, ink, n, 0.30f);
        host.drawStrip(xs, ys, HIGHLIGHT, n, 0.16f);
        flourish(host, -1f);
        flourish(host, 1f);
        float density = 1f;
        int leaves = density <= 0.02f ? 0 : (int) ((right - left) / LEAF * Math.min(1f, density));
        for (int k = 0; k < leaves; k++) {
            float x = left + (right - left) * (k + 0.5f) / leaves, age = since(x);
            if (age <= 0f) break;
            float away = gone(x);
            if (away >= 1f) continue;
            colorsAt(x, glyphs, from, to, inkRgb, plain);
            BlossomRenderer.leaf(host, x + 12f * away * away, swag(x) - 5.5f * away * away, (0.78f + 0.3f * BlossomRenderer.random(k * 3.3f)) * BlossomMotion.unfold(age / 600f),
                    90f + (k % 2 == 0 ? -52f : 46f) + 8f * BlossomRenderer.breeze(x, k) + 200f * away, (float) Math.exp(-age * 0.001f),
                    shown * (1f - BlossomMotion.smooth(away)));
        }
        for (int k = 0; k < swags; k++) {
            float at = left + (right - left) * k / swags;
            // Lilies of the valley in the middle of each swag.
            for (int b = -1; b <= 1; b++) {
                float x = at + (right - left) / swags * (0.5f + b * 0.2f), age = since(x) - 250f - 60f * (b + 1);
                if (age <= 0f) continue;
                float away = gone(x);
                if (away >= 1f) continue;
                float alpha = shown * (1f - BlossomMotion.smooth(away)), drop = (b == 0 ? 1.8f : 1.1f) * BlossomMotion.settle(BlossomMotion.clamp01(age / 600f));
                float ring = 20f * (float) (Math.exp(-age * 0.0015) * Math.sin(age * 0.009));
                float turn = 9f * BlossomRenderer.breeze(x, 7f + b) + ring + 60f * away, c = (float) Math.cos(Math.toRadians(turn)), s = (float) Math.sin(Math.toRadians(turn));
                float px = x + 9.5f * away * away, py = swag(x) - 4f * away * away;
                colorsAt(x, glyphs, from, to, inkRgb, plain);
                xs[0] = px;
                ys[0] = py;
                xs[1] = px - drop * s;
                ys[1] = py + drop * c;
                ink[0] = ink[1] = BlossomRenderer.argb(BlossomRenderer.stem, alpha * 0.9f);
                host.drawStrip(xs, ys, ink, 2, 0.11f);
                float size = BELL * (b == 0 ? 0.92f : 0.76f) * BlossomMotion.unfold((age - 200f) / 600f);
                host.drawHalo(xs[1], ys[1] + 0.5f, 2.6f, BlossomRenderer.argb(BlossomRenderer.blush, alpha * 0.22f));
                BlossomRenderer.sprite(host, BlossomSprites.BELL, true, xs[1], ys[1], 0.5f, 0.02f, size, size, turn,
                        BlossomRenderer.argb(WHITE_BELL, alpha), BlossomRenderer.argb(BlossomRenderer.blush, alpha));
            }
        }
        for (int k = 0; k <= swags; k++) {
            float x = left + (right - left) * k / swags, age = since(x) - 100f, away = gone(x);
            if (age <= 0f) break;
            if (away >= 1f) continue;
            colorsAt(x, glyphs, from, to, inkRgb, plain);
            BlossomRenderer.flower(host, x + 9.5f * away * away, y + 0.12f * BlossomRenderer.breeze(x, 5f) - 0.1f - 4f * away * away, 0.95f, age, k * 31f + 140f * away,
                    shown * (1f - BlossomMotion.smooth(away)), k % 2 == 0);
        }
        float on = shown * BlossomMotion.clamp01((head - left) / 2f) * BlossomMotion.clamp01((right - head) / 3f);
        if (on > 0.02f && exitMs < 0f) host.drawHalo(head, swag(head), 3.4f, BlossomRenderer.argb(BlossomRenderer.GOLD, on * 0.85f));
    }

    private static final int WHITE_BELL = 0xFFFFFF;

    /** Two curls at an end of the garland. */
    private static void flourish(BlossomPainter host, float side) {
        float x = side < 0f ? left : right, p = BlossomMotion.smooth(BlossomMotion.clamp01((side < 0f ? elapsed - 200f : since(right)) / 950f));
        float alpha = shown * (1f - BlossomMotion.smooth(gone(x)));
        if (p <= 0.02f || alpha <= 0.02f) return;
        float[] xs = BlossomRenderer.XS, ys = BlossomRenderer.YS;
        int[] ink = BlossomRenderer.INK;
        for (int curl = 0; curl < 2; curl++) {
            float px = x, py = y, size = curl == 0 ? 3.5f : 1.95f;
            int n = Math.max(2, Math.round((CURL - 1) * p) + 1);
            for (int i = 0; i < n; i++) {
                float u = i / (CURL - 1f);
                if (i > 0) {
                    float angle = curl == 0 ? 0.5f - 8.2f * u * u : -0.5f + 7.6f * u * u, step = size * 0.25f * (1.05f - 0.8f * u);
                    px += side * (float) Math.cos(angle) * step;
                    py += (float) Math.sin(angle) * step * 0.9f;
                }
                xs[i] = px;
                ys[i] = py;
                ink[i] = BlossomRenderer.argb(BlossomRenderer.stemDark, alpha * 0.6f);
            }
            host.drawStrip(xs, ys, ink, n, 0.28f);
            for (int i = 0; i < n; i++) ink[i] = BlossomRenderer.argb(BlossomRenderer.mix(BlossomRenderer.stem, BlossomRenderer.leaf, 0.6f), alpha);
            host.drawStrip(xs, ys, ink, n, 0.16f);
        }
    }

    // ------------------------------------------------------------------ the words

    private static void glyph(BlossomPainter host, WorldLyricsState.LyricGlyphs line, WorldLyricsState.PixelWidthOf widths,
                              WorldLyricsSettings settings, int inkRgb, boolean plainLine, float centerY, float rowY, int i, int order) {
        WorldLyricsState.LyricGlyph g = line.glyphs.get(i);
        boolean plain = plainLine && !g.gradient;
        float start = line.appearAt(i), sing = sing(line, i), age = elapsed - start;
        float p = BlossomMotion.smooth(BlossomMotion.clamp01((age + 120f) / (sing + 200f)));
        float width = widths.charWidth(g.c), x = g.x + width * 0.5f, away = gone(x);
        float in = BlossomMotion.smooth(BlossomMotion.entry(elapsed, order, start));
        float alpha = g.alpha * in * (1f - BlossomMotion.smooth(away));
        if (alpha <= 0.02f) return;
        float flash = exitMs >= 0f ? 0f : (float) Math.sin(Math.PI * BlossomMotion.clamp01((age + 120f) / 850f));
        float cx = x + 3.6f * away * away, cy = rowY - 0.22f * flash - 1.7f * away * away + 0.08f * BlossomRenderer.breeze(x, 2f) + 0.5f * (1f - in);
        float rot = 1.2f * BlossomRenderer.breeze(x, 4f) * p + 8f * away * away, size = WorldLyricsState.LYRIC_SIZE, gx = cx - width * 0.5f, gy = cy - centerY;
        BlossomRenderer.colors(colorOf(g, inkRgb, plainLine), night);
        boolean glow = settings.glowEnabled && settings.glowStrength > 0.02f;
        int paper = BlossomRenderer.mix(0x8B6F86, 0xD9C6DA, night);
        if (p < 0.999f) host.drawSmoothGlyph(g.c, gx, gy, size, paper,
                alpha * (0.40f + 0.16f * (1f - night)) * (1f - p), rot, g.pop, 0f, false, 0, p > 0.01f);
        if (p > 0.01f) {
            int half = BlossomRenderer.half;
            host.drawSmoothGlyph(g.c, gx, gy, size, half, alpha * p, rot, g.pop, (0.32f + 0.42f * night) * (1f + 0.6f * flash), glow,
                    glow ? plain ? BlossomRenderer.rose : WorldLyricsRenderer.resolveGlowColor(settings, half, 0, g.rgbOverride) : 0, true);
            host.drawGlyphPart(g.c, gx, gy, BlossomRenderer.argb(BlossomRenderer.high, alpha * p), BlossomRenderer.argb(half, alpha * p * 0.2f), rot, g.pop, -1f, centerY - size * 0.5f, width + 1f, centerY);
            host.drawGlyphPart(g.c, gx, gy, BlossomRenderer.argb(BlossomRenderer.low, 0f), BlossomRenderer.argb(BlossomRenderer.low, alpha * p * 0.85f), rot, g.pop, -1f, centerY, width + 1f, centerY + size * 0.5f);
            float edge = alpha * p * (1f - night) * 0.65f;
            if (edge > 0.04f) host.drawOutlineGlyph(g.c, gx, gy, plain ? 0x8C1F52 : BlossomRenderer.mix(BlossomRenderer.low, 0x1A0A1E, 0.6f), edge, rot, g.pop);
        }
        if (!HudConfig.worldLyricsBlossomPetals) return;
        if (exitMs < 0f && age > 0f && age < 900f) {
            // A pinch of pollen as each letter takes its colour.
            float a = age / 900f;
            for (int k = 0; k < 2; k++) {
                float r = BlossomRenderer.random(order * 3.1f + k * 7.3f);
                host.drawHalo(x + (r - 0.5f) * 2.8f, rowY - 0.4f - 3.4f * (1f - (1f - a) * (1f - a)) * (0.5f + r), 0.95f,
                        BlossomRenderer.argb(BlossomRenderer.mix(0xFFFFFF, BlossomRenderer.GOLD, 0.6f), alpha * 0.85f * (1f - a)));
            }
        }
        if (away > 0f && away < 1f && order % 2 == 0) {
            BlossomRenderer.flying(host, x + 20f * away * away + 4f * away, rowY - 1f - 5.5f * away + 1.6f * (float) Math.sin(away * 6f + order), 0.6f, away * 380f + order * 30f,
                    away * 9f, g.alpha * (1f - BlossomMotion.smooth(BlossomMotion.clamp01((away - 0.4f) / 0.6f))));
        }
    }
}

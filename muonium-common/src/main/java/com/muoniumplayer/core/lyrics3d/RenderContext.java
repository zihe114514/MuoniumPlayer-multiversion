package com.muoniumplayer.core.lyrics3d;

import static com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.*;

/**
 * Render-thread scratch for a single synchronous world submission. Never retained by a row,
 * an atlas job or a presentation thread. Only immutable palette snapshots survive begin().
 */
final class RenderContext {
    int inkRgb, baseGlow;
    int[] palette, coverLut;
    boolean smooth, sonnet, huiguang, cadenza, blossom, bloom, glow, cellGlow;
    float night, ambient, dimOpacity, dimGlow, flyingGlow;
    LyricKeywordTable keywords = LyricKeywordTable.EMPTY;

    private boolean sampled;
    private int[] shadedLut;
    private int shadedInk = -1, shadedGlow;
    private float shadedNight = -1;
    // Slot zero is the solid color. The following slots match the cover LUT directly.
    private final int[] lights = new int[33], unlit = new int[33], translations = new int[33];

    void begin(WorldLyricsSettings settings) {
        smooth = settings.styleModern;
        sonnet = smooth && settings.sonnet;
        huiguang = smooth && settings.huiguang && !sonnet;
        cadenza = smooth && settings.cadenza && !sonnet && !huiguang;
        blossom = smooth && settings.blossom && !sonnet && !huiguang && !cadenza;
        bloom = settings.glowMode() == WorldLyricsState.GLOW_BLOOM;
        glow = settings.glowEnabled && settings.glowStrength > .02f;
        cellGlow = glow && !bloom;
        palette = settings.coverPalette();
        coverLut = settings.coverColorGradient ? coverGradientLut(palette) : null;
        // A solid cover color still takes precedence when the user disables the gradient.
        inkRgb = palette != null ? palette[0] & 0xffffff
                : settings.colorCustom ? settings.colorRgb : WorldLyricsState.TEXT_RGB;
        keywords = huiguang && coverLut == null ? settings.keywords() : LyricKeywordTable.EMPTY;
        sampled = false;
    }

    /** A hidden frame, a long interlude or a full Sonnet canvas needs no world light lookup. */
    void light(WorldLyricsSettings settings, Host host) {
        if (sampled) return;
        float light = Math.max(0f, Math.min(1f, host.worldLightLevel()));
        shade(settings, inkRgb, Math.round((1f - light) * 4f) / 4f);
        if (host instanceof LyricScene scene) scene.ambient(ambient);
    }

    void shade(WorldLyricsSettings settings, int ink, float darkness) {
        sampled = true;
        inkRgb = ink;
        night = darkness;
        ambient = ambientGlow(darkness);
        dimOpacity = 1f + .45f * darkness;
        dimGlow = .06f * darkness;
        flyingGlow = 1.25f * ambient;
        int fixedGlow = settings.glowColorMode == 0 ? -1 : settings.glowColorRgb & 0xffffff;
        if (shadedLut != coverLut || shadedInk != ink || shadedGlow != fixedGlow || shadedNight != night) {
            int count = coverLut == null ? 0 : coverLut.length;
            for (int i = 0; i <= count; i++) {
                int rgb = i == 0 ? ink : coverLut[i-1];
                lights[i] = resolveGlowColor(settings, rgb, 0, 0);
                unlit[i] = huiguangUnlitInk(rgb, night);
                translations[i] = translationInk(rgb, night);
            }
            shadedInk = ink;
            shadedGlow = fixedGlow;
            shadedNight = night;
            shadedLut = coverLut;
        }
        baseGlow = lights[0];
    }

    int lightColor(WorldLyricsSettings settings, WorldLyricsState.LyricGlyph glyph, int rgb) {
        if (glyph.keywordRgb != 0 || rgb != glyph.ink(inkRgb))
            return resolveGlowColor(settings, rgb, glyph.keywordRgb, glyph.rgbOverride);
        return lights[glyph.gradient ? glyph.colorSlot : 0];
    }

    int dimColor(WorldLyricsState.LyricGlyph glyph, boolean plainTranslation) {
        return (plainTranslation ? translations : unlit)[glyph.gradient ? glyph.colorSlot : 0];
    }

    void release() {
        palette = coverLut = shadedLut = null;
        keywords = LyricKeywordTable.EMPTY;
        sampled = false;
        shadedInk = -1;
    }
}

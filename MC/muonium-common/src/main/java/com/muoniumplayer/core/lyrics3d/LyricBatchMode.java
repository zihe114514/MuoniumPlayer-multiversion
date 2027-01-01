package com.muoniumplayer.core.lyrics3d;

/** Shared eligibility for ordinary world passes. Each host must separately verify its own target. */
public enum LyricBatchMode {
    CLASSIC, HDR, FLOWER;

    public static final boolean ENABLED = enabled("batch");
    private static final boolean RIBBONS = enabled("ribbon") && Integer.getInteger("muonium.lyrics3d.trailFps", 0) <= 0;
    private static final boolean LOCAL_HDR = enabled("hdr");
    private static final boolean BASIS = enabled("glowBasis");
    private static final boolean VERTEX_GLOW = enabled("vertexGlow");
    private static final boolean FLOWERS = enabled("flowerMesh");

    private static boolean enabled(String option) {
        return !"false".equalsIgnoreCase(System.getProperty("muonium.lyrics3d." + option));
    }

    public static LyricBatchMode select(WorldLyricsSettings s) {
        if (!ENABLED || !s.styleModern || s.sonnet || s.huiguang && !RIBBONS) return null;
        if (s.blossom && !s.cadenza && !s.huiguang) return FLOWERS ? FLOWER : null;
        if (s.glowMode() == WorldLyricsState.GLOW_BLOOM && s.glowEnabled && s.glowStrength > .02f)
            return LOCAL_HDR ? HDR : null;
        return CLASSIC;
    }

    public static void enableLighting(WorldLyricsSettings settings) {
        settings.useVertexGlow(VERTEX_GLOW);
        settings.useGlowBasis(BASIS);
    }
}

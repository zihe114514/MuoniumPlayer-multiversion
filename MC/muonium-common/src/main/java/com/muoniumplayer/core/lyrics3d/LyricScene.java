package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.TextGlow;

import static com.muoniumplayer.core.lyrics3d.LyricDrawList.*;

/**
 * Direct world pass for modern text, Cadenza and Huiguang. The host still owns timing,
 * camera access, atlas storage and all GPU resources. No callback keeps a mutable glyph.
 */
public final class LyricScene implements WorldLyricsRenderer.Host, WorldLyricsRenderer.RibbonHost {
    @FunctionalInterface
    public interface Pages {
        int texture(Object page);
    }

    public static final int SHEET_WIDTH = 512, SHEET_HEIGHT = 256;
    private final float[] root = new float[16];
    private final LyricDrawList list = new LyricDrawList();
    private final boolean localInk;

    /** GL uses one stable world-space vertex format even at the start and end of a handoff. */
    public LyricScene() { this(false); }

    /** The device encoder may project a single ordinary row in its vertex pipeline. */
    public LyricScene(boolean localInk) { this.localInk = localInk; }

    void singleBillboard() {
        if (localInk) list.localPlanes();
    }

    private final LyricGlyphAtlas.DrawCells cells = new LyricGlyphAtlas.DrawCells();
    private final HuiguangRibbon.Brush brush = new HuiguangRibbon.Brush();
    private final HuiguangRibbon.Vertex trail = new HuiguangRibbon.Vertex() {
        @Override public void put(float x, float y, float u, float v, int color) {
            list.put(x, y, (384.5f + u * 127f) / SHEET_WIDTH, (128 + v * 128f) / SHEET_HEIGHT, color);
        }
        @Override public boolean repeatEdge() { return list.repeatEdge(); }
    };
    private WorldLyricsRenderer.Host host;
    private WorldLyricsSettings settings;
    private Pages pages;
    private int sheet;
    private boolean tint;
    private float ambient;
    private BlossomMesh flowers;

    public BlossomMesh prepareFlowers(int sprites, int masks) {
        if (flowers == null) flowers = new BlossomMesh(list, sprites, masks);
        list.localPlanes();
        flowers.begin();
        return flowers;
    }

    public BlossomMesh flowers() { return flowers; }
    /** The mask slots belong to this atlas. Never reuse their UVs after deleting its GL names. */
    public void releaseFlowers() { flowers = null; }
    @Override public boolean supportsGpuTrailCanvas() { return flowers != null && settings != null && settings.blossom; }

    public void begin(WorldLyricsRenderer.Host host, WorldLyricsSettings settings, float[] base,
                      Pages pages, int sheet, boolean tint) {
        this.host = host;
        this.settings = settings;
        this.pages = pages;
        this.sheet = sheet;
        this.tint = tint;
        ambient = 1;
        System.arraycopy(base, 0, root, 0, 16);
        list.clear();
    }

    public LyricDrawList list() { return list; }

    public void end() {
        host = null;
        settings = null;
        pages = null;
        cells.clear();
        sheet = 0;
        list.clear();
    }

    public static int[] spriteSheet() {
        int[] pixels = new int[SHEET_WIDTH * SHEET_HEIGHT];
        for (var mask : HuiguangMask.values()) {
            int start = originY(mask) * SHEET_WIDTH + originX(mask);
            mask.writeTo((x, y, color) -> pixels[start + y * SHEET_WIDTH + x] = color);
        }
        for (int y = 0; y < HuiguangRibbon.SIZE; y++) {
            for (int x = 0; x < HuiguangRibbon.SIZE; x++) {
                pixels[(128 + y) * SHEET_WIDTH + 384 + x] = HuiguangRibbon.profile(x, y);
            }
        }
        return pixels;
    }

    private static int originX(HuiguangMask mask) {
        return switch (mask) {
            case STAR -> 0;
            case HALO, STREAK -> 256;
            case RING -> 384;
        };
    }

    private static int originY(HuiguangMask mask) { return mask == HuiguangMask.STREAK ? 128 : 0; }

    @Override public void pushBillboard(double x, double y, double z, double yaw, double pitch, float scale) {
        list.plane(root, x, y, z, yaw, pitch, scale);
        // Keep the original matrix valid for a font fallback during a font-generation change.
        host.pushBillboard(x, y, z, yaw, pitch, scale);
    }

    @Override public void popBillboard() { host.popBillboard(); }
    @Override public void beginTrailBatch() { host.beginTrailBatch(); }
    @Override public void endTrailBatch() { host.endTrailBatch(); }
    @Override public float pixelWidth(String text) { return host.pixelWidth(text); }
    @Override public float pixelCharWidth(char c) { return host.pixelCharWidth(c); }
    @Override public float smoothCharWidth(char c, float px) { return host.smoothCharWidth(c, px); }
    @Override public float worldLightLevel() { return host.worldLightLevel(); }
    void ambient(float value) { ambient = value; }

    public float bloomPower() { return settings.glowStrength * ambient; }
    @Override public void drawPixelText(String text, float x, float y, int argb, boolean shadow) {
        host.drawPixelText(text, x, y, argb, shadow);
    }

    @Override public void drawGlowBackdrop(String text, float width, int color, float opacity) {
        host.drawGlowBackdrop(text, width, color, opacity);
    }

    @Override public void drawSmoothGlyph(char c, float x, float y, float size, int rgb, float alpha,
                                          float degrees, float dx, float dy, float scale,
                                          float multiplier, boolean glow, int glowRgb, int inkRgb) {
        int a = (int) (alpha * 255f) & 255;
        if (a == 0) return;
        float requested = settings.glowStrength * multiplier;
        int lightAlpha = glow && requested > .004f ? settings.glowVertexAlpha(alpha, requested) : 0;
        int lightColor = lightAlpha == 0 ? 0 : settings.glowBakeColor(glowRgb, requested);
        cells.resolve(c, rgb & 0xffffff, lightAlpha > 0 ? settings.glowBakeStrength(requested) : 0,
                settings.glowSpread, lightColor, settings.glowTier);
        LyricGlyphAtlas.GlyphCell ink = cells.ink, light = cells.light;
        if (ink == null) {
            if (!LyricGlyphAtlas.isFunctional())
                drawPixelText(WorldLyricsRenderer.pixelText(c), x, y, a << 24 | rgb & 0xffffff, true);
            return;
        }
        float cx = x + ink.halfAdvance, cy = y + ink.halfHeight;
        float cos = degrees == 0 ? 1 : (float) Math.cos(Math.toRadians(degrees));
        float sin = degrees == 0 ? 0 : (float) Math.sin(Math.toRadians(degrees));
        int texture = pages.texture(ink.page);
        int shadow = (int) (a * .22f);
        if (shadow != 0) cell(ink, texture, INK, x + .5f, y + 1, cx, cy, cos, sin, scale, shadow << 24);
        if (light != null) {
            int mode = lightColor == TextGlow.BLOOM_BASIS ? glowBasis(glowRgb) : LIGHT;
            cell(light, pages.texture(light.page), mode, x, y, cx, cy, cos, sin, scale,
                    lightAlpha << 24 | rgb & 0xffffff);
        }
        int color = tint ? LyricGlyphAtlas.inkVertexRgb(c, rgb) : rgb & 0xffffff;
        cell(ink, texture, INK, x, y, cx, cy, cos, sin, scale, a << 24 | color);
    }

    private void cell(LyricGlyphAtlas.GlyphCell cell, int texture, int mode, float x, float y, float cx,
                      float cy, float cos, float sin, float scale, int argb) {
        float left = x - cell.padX, top = y - cell.padY;
        list.material(texture, mode);
        list.packedQuad(left, top, left + cell.designWidth, top + cell.designHeight,
                cx, cy, cos, sin, scale, argb, cell.uvStart, cell.uvEnd);
    }

    @Override public void ribbon(float[] xs, float[] ys, float dx, float dy, int rgb, float alpha) {
        list.material(sheet, SOFT);
        brush.draw(trail, xs, ys, dx, dy, rgb, alpha);
    }

    private void sprite(HuiguangMask mask, float cx, float cy, float hw, float hh, float rotation, int color) {
        if ((color >>> 24) == 0) return;
        float cos = rotation == 0 ? 1 : (float) Math.cos(Math.toRadians(rotation));
        float sin = rotation == 0 ? 0 : (float) Math.sin(Math.toRadians(rotation));
        int x = originX(mask), y = originY(mask);
        list.material(sheet, SOFT);
        list.quad(cx - hw, cy - hh, cx + hw, cy + hh, cx, cy, cos, sin, 1, color,
                (x + .5f) / SHEET_WIDTH, (y + .5f) / SHEET_HEIGHT,
                (x + mask.width - .5f) / SHEET_WIDTH, (y + mask.height - .5f) / SHEET_HEIGHT);
    }

    @Override public void drawHalo(float cx, float cy, float size, int color) {
        float half = Math.max(1f, size * .5f);
        sprite(HuiguangMask.HALO, cx, cy, half, half, 0, color);
    }
    @Override public void drawStar(float cx, float cy, float size, float rotation, int color) {
        float half = Math.max(1f, size * .5f);
        sprite(HuiguangMask.STAR, cx, cy, half, half, rotation, color);
    }
    @Override public void drawRing(float cx, float cy, float size, int color) {
        float half = Math.max(1f, size * .5f);
        sprite(HuiguangMask.RING, cx, cy, half, half, 0, color);
    }
    @Override public void drawBurstLayer(float cx, float cy, float w, float h, float rotation, int color) {
        sprite(HuiguangMask.STREAK, cx, cy, Math.max(.5f, w * .5f), Math.max(.5f, h * .5f), rotation, color);
    }
}

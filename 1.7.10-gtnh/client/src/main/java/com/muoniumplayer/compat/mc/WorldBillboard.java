package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.core.lyrics3d.RowGlowSprite;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer;
import com.muoniumplayer.core.lyrics3d.WorldLyricsSettings;
import com.muoniumplayer.core.lyrics3d.WorldLyricsState;
import com.muoniumplayer.core.rendering.font.TextGlow;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

/**
 * 1.7.10 3D 世界歌词宿主绘制实现：
 * 支持公告牌矩阵、原版像素字、现代化 Skija 5× 超采样平滑字形（阴影→加色晕→墨）、
 * 描边/染色装饰字形、行级光晕垫底、绘光拖尾/画布/光晕/星芒/十字爆闪/冲击环。
 */
public final class WorldBillboard implements WorldLyricsRenderer.Host {

    static final float SHADOW_OFFSET_PX = 0.5f;
    static final float SHADOW_OFFSET_Y_PX = 1.0f;
    static final float SHADOW_STRENGTH = 0.22f;

    public static final WorldBillboard INSTANCE = new WorldBillboard();

    private boolean active;
    private double camX, camY, camZ;

    private int trailTexId;
    private boolean trailError;
    private int haloTexId;
    private boolean haloError;
    private int starTexId;
    private boolean starError;
    private int streakTexId;
    private boolean streakError;
    private int ringTexId;
    private boolean ringError;

    private int glowTexId;
    private int glowW, glowH;
    private int glowMipTop = -1;
    private String glowKey = "";
    private boolean glowError;

    private final int[] trailCanvasTexId = new int[5];
    private final int[] trailCanvasW = new int[5];
    private final int[] trailCanvasH = new int[5];
    private final int[] trailCanvasMipTop = {-1, -1, -1, -1, -1};
    private boolean trailCanvasError;

    private WorldBillboard() {
    }

    public void begin(double camX, double camY, double camZ) {
        this.camX = camX;
        this.camY = camY;
        this.camZ = camZ;
        this.active = true;
    }

    public void end() {
        this.active = false;
    }

    public void prewarmTextures() {
        trailTexture();
        haloTexture();
        starTexture();
        streakTexture();
    }

    @Override
    public void pushBillboard(double rx, double ry, double rz,
                              double yawDeg, double pitchDeg, float scale) {
        if (!active) return;
        GL11.glPushMatrix();
        GL11.glTranslatef((float) rx, (float) ry, (float) rz);
        GL11.glRotatef((float) -yawDeg, 0f, 1f, 0f);
        GL11.glRotatef((float) pitchDeg, 1f, 0f, 0f);
        GL11.glScalef(-scale, -scale, scale);
    }

    @Override
    public void popBillboard() {
        if (!active) return;
        GL11.glPopMatrix();
    }

    @Override
    public void drawPixelText(String text, float x, float y, int argb, boolean shadow) {
        if (!active || text == null || text.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.fontRenderer == null) return;
        int alpha = (argb >>> 24) & 0xFF;
        if (alpha <= 3) return;
        setNormalBlend();
        if (shadow) {
            int shadowColor = ((argb & 0xFCFCFC) >> 2) | (argb & 0xFF000000);
            GL11.glPushMatrix();
            GL11.glTranslatef(x + 1f, y + 1f, 0f);
            mc.fontRenderer.drawString(text, 0, 0, shadowColor, false);
            GL11.glPopMatrix();
        }
        GL11.glPushMatrix();
        GL11.glTranslatef(x, y, 0f);
        mc.fontRenderer.drawString(text, 0, 0, argb, false);
        GL11.glPopMatrix();
        // FontRenderer 会顺手开 alphaTest 或改颜色，立即复位成 3D 歌词世界态
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glColor4f(1f, 1f, 1f, 1f);
    }

    @Override
    public void drawSmoothGlyph(char c, float x, float y, float sizePx,
                                int rgb, float alpha, float rot, float dx, float dy, float sc,
                                float glowMul, boolean glowOn, int glowColorRgb, int inkRgb) {
        if (!active || alpha <= 0.004f) return;
        WorldLyricsSettings settings = WorldLyricsBridge.currentSettings;
        float glowStrength = (settings != null ? settings.glowStrength : 0f) * glowMul;
        float glowSpread = settings != null ? settings.glowSpread : 1f;
        boolean glowActive = glowOn && glowStrength > 0.004f;

        LyricGlyphAtlas.GlyphCell cell = LyricGlyphAtlas.getInkCell(c, rgb & 0xFFFFFF);
        if (cell == null) {
            if (LyricGlyphAtlas.isFunctional()) {
                return;
            }
            int argb = ((Math.min(255, Math.max(0, (int) (alpha * 255f)))) << 24) | (rgb & 0xFFFFFF);
            drawPixelText(String.valueOf(c), x, y, argb, true);
            return;
        }
        if (!(cell.page instanceof LyricGlyphAtlasBridge.PageHandle)) {
            return;
        }
        int inkTexId = ((LyricGlyphAtlasBridge.PageHandle) cell.page).texId;

        LyricGlyphAtlas.GlyphCell glowCell = glowActive
                ? LyricGlyphAtlas.getGlowCell(c, glowStrength, glowSpread,
                glowColorRgb & 0xFFFFFF, rgb & 0xFFFFFF,
                settings != null ? settings.glowTier : TextGlow.GLOW_TIER_DEFAULT)
                : null;
        int glowTex = (glowCell != null && glowCell.page instanceof LyricGlyphAtlasBridge.PageHandle)
                ? ((LyricGlyphAtlasBridge.PageHandle) glowCell.page).texId : 0;

        float inv = 1f / cell.scale;
        float qLeft = x - cell.inkX * inv;
        float qTop = y - cell.inkY * inv;
        float qRight = qLeft + cell.w * inv;
        float qBottom = qTop + cell.h * inv;

        float pageF = LyricGlyphAtlas.PAGE_SIZE;
        float halfTexel = 0.5f / pageF;
        float u0 = cell.x / pageF + halfTexel;
        float v0 = cell.y / pageF + halfTexel;
        float u1 = (cell.x + cell.w) / pageF - halfTexel;
        float v1 = (cell.y + cell.h) / pageF - halfTexel;

        float cx = x + (cell.advance * inv) * 0.5f;
        float cy = y + (cell.inkHeight * inv) * 0.5f;
        boolean transformed = rot != 0f || sc != 1f;
        float cos = transformed ? (float) Math.cos(Math.toRadians(rot)) : 1f;
        float sin = transformed ? (float) Math.sin(Math.toRadians(rot)) : 0f;
        float s = transformed ? sc : 1f;

        int a255 = Math.min(255, Math.max(0, (int) (alpha * 255f)));
        int argb = (a255 << 24) | (rgb & 0xFFFFFF);

        // 1. 阴影（最底层，常规透明混合）
        int shadowArgb = ((int) (a255 * SHADOW_STRENGTH)) << 24;
        if ((shadowArgb >>> 24) > 0) {
            setNormalBlend();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, inkTexId);
            drawTransformedQuad(
                    qLeft + SHADOW_OFFSET_PX, qTop + SHADOW_OFFSET_Y_PX,
                    qRight + SHADOW_OFFSET_PX, qBottom + SHADOW_OFFSET_Y_PX,
                    cx, cy, cos, sin, s, u0, v0, u1, v1, shadowArgb);
        }

        // 2. 晕格（加色混合，不压暗亮底）
        if (glowTex > 0) {
            float gInv = 1f / glowCell.scale;
            float gLeft = x - glowCell.inkX * gInv;
            float gTop = y - glowCell.inkY * gInv;
            float gRight = gLeft + glowCell.w * gInv;
            float gBottom = gTop + glowCell.h * gInv;
            float gu0 = glowCell.x / pageF + halfTexel;
            float gv0 = glowCell.y / pageF + halfTexel;
            float gu1 = (glowCell.x + glowCell.w) / pageF - halfTexel;
            float gv1 = (glowCell.y + glowCell.h) / pageF - halfTexel;
            setAdditiveBlend();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, glowTex);
            drawTransformedQuad(gLeft, gTop, gRight, gBottom,
                    cx, cy, cos, sin, s, gu0, gv0, gu1, gv1, argb);
        }

        // 3. 墨格本体（常规混合）
        setNormalBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, inkTexId);
        drawTransformedQuad(qLeft, qTop, qRight, qBottom,
                cx, cy, cos, sin, s, u0, v0, u1, v1, argb);
    }

    @Override
    public void drawOutlinedGlyph(char c, float x, float y, float sizePx,
                                  int rgb, float alpha, float rot, float dx, float dy, float sc,
                                  float strokeWidthPx) {
        drawDecorativeGlyph(c, x, y, rgb, alpha, rot, dx, dy, sc, strokeWidthPx, true);
    }

    @Override
    public void drawTintedGlyph(char c, float x, float y, float sizePx,
                                int rgb, float alpha, float rot, float dx, float dy, float sc) {
        drawDecorativeGlyph(c, x, y, rgb, alpha, rot, dx, dy, sc, 0f, false);
    }

    private void drawDecorativeGlyph(char c, float x, float y, int rgb, float alpha,
                                     float rot, float dx, float dy, float sc,
                                     float strokeWidthPx, boolean outline) {
        if (!active || alpha <= 0.004f) return;
        LyricGlyphAtlas.GlyphCell cell = outline
                ? LyricGlyphAtlas.getOutlineCell(c, strokeWidthPx)
                : LyricGlyphAtlas.getTintCell(c);
        if (cell == null || !(cell.page instanceof LyricGlyphAtlasBridge.PageHandle)) return;

        int texId = ((LyricGlyphAtlasBridge.PageHandle) cell.page).texId;
        float inv = 1f / cell.scale;
        float left = x - cell.inkX * inv;
        float top = y - cell.inkY * inv;
        float right = left + cell.w * inv;
        float bottom = top + cell.h * inv;
        float cx = x + cell.advance * inv * 0.5f;
        float cy = y + cell.inkHeight * inv * 0.5f;
        boolean transformed = rot != 0f || sc != 1f;
        float cos = transformed ? (float) Math.cos(Math.toRadians(rot)) : 1f;
        float sin = transformed ? (float) Math.sin(Math.toRadians(rot)) : 0f;
        float s = transformed ? sc : 1f;
        float pageF = LyricGlyphAtlas.PAGE_SIZE;
        float halfTexel = 0.5f / pageF;
        float u0 = cell.x / pageF + halfTexel;
        float v0 = cell.y / pageF + halfTexel;
        float u1 = (cell.x + cell.w) / pageF - halfTexel;
        float v1 = (cell.y + cell.h) / pageF - halfTexel;
        int argb = (Math.min(255, Math.max(0, (int) (alpha * 255f))) << 24) | (rgb & 0xFFFFFF);

        setNormalBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
        drawTransformedQuad(left + dx, top + dy, right + dx, bottom + dy,
                cx + dx, cy + dy, cos, sin, s, u0, v0, u1, v1, argb);
    }

    @Override
    public void drawGlowBackdrop(String text, float widthPx, int glowColor, float alpha) {
        if (!active || glowError || text == null || text.isEmpty() || alpha <= 0.004f) return;
        WorldLyricsSettings settings = WorldLyricsBridge.currentSettings;
        float strength = settings != null ? settings.glowStrength : 0f;
        float spread = settings != null ? settings.glowSpread : 1f;
        String key = text + "|" + Integer.toHexString(glowColor & 0xFFFFFF)
                + "|" + Math.round(strength * 64f) + "|" + Math.round(spread * 16f)
                + "|" + LyricGlyphAtlas.fontGeneration();

        int[] px = RowGlowSprite.bake(text, glowColor, strength, spread);
        if (px == null) return;
        float pad = RowGlowSprite.padPx(strength, spread);
        int w = RowGlowSprite.width();
        int h = RowGlowSprite.height();
        if (w <= 0 || h <= 0 || px.length < w * h) return;

        if (glowTexId == 0 || glowW < w || glowH < h) {
            try {
                if (glowTexId > 0) {
                    GL11.glDeleteTextures(glowTexId);
                    glowTexId = 0;
                }
                int capW = nextPow2(w);
                int capH = nextPow2(h);
                glowTexId = createBlankRgbaTexture(capW, capH, false);
                glowW = capW;
                glowH = capH;
                glowMipTop = -1;
                glowKey = "";
            } catch (Throwable t) {
                glowError = true;
                return;
            }
        }
        if (!key.equals(glowKey)) {
            try {
                uploadSubRgba(glowTexId, 0, 0, w, h, px, glowMipTop);
                glowKey = key;
            } catch (Throwable t) {
                glowError = true;
                return;
            }
        }

        float textW = RowGlowSprite.textWidth();
        float planeW = textW + pad * 2f;
        float planeH = WorldLyricsState.LINE_H + pad * 2f;
        float x0 = -(textW * 0.5f) - pad;
        float y0 = -(planeH * 0.5f);
        int argb = (Math.min(255, Math.max(0, (int) (alpha * 255f))) << 24) | (glowColor & 0xFFFFFF);

        setNormalBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glowTexId);
        drawPlainQuad(x0, y0, x0 + planeW, y0 + planeH, 0f, 0f, (float) w / glowW, (float) h / glowH, argb);
    }

    @Override
    public void drawTrail(float[] xs, float[] ys, int count, int argb, float widthPx) {
        if (!active || count < 2) return;
        int tex = trailTexture();
        if (tex <= 0) return;
        float half = Math.max(0.15f, widthPx * 0.5f);
        int baseAlpha = (argb >>> 24) & 0xFF;
        int rgb = argb & 0xFFFFFF;
        if (baseAlpha == 0) return;

        setNormalBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        emitTrail(xs, ys, count, half, baseAlpha, rgb, 1f, 1f);
        emitTrail(xs, ys, count, half * 3f, baseAlpha, rgb, 1f, 0.35f);
    }

    private static void emitTrail(float[] xs, float[] ys, int count,
                                  float half, int baseAlpha, int rgb,
                                  float widthScale, float alphaScale) {
        float hw = half * widthScale;
        int a = Math.min(255, Math.max(0, (int) (baseAlpha * alphaScale)));
        int r = (rgb >>> 16) & 0xFF;
        int g = (rgb >>> 8) & 0xFF;
        int b = rgb & 0xFF;

        Tessellator tess = Tessellator.instance;
        tess.startDrawingQuads();
        tess.setColorRGBA(r, g, b, a);
        for (int i = 0; i < count - 1; i++) {
            float x0 = xs[i], y0 = ys[i];
            float x1 = xs[i + 1], y1 = ys[i + 1];
            int p0 = Math.max(0, i - 1), q0 = Math.min(count - 1, i + 1);
            float dx0 = xs[q0] - xs[p0], dy0 = ys[q0] - ys[p0];
            float l0 = (float) Math.sqrt(dx0 * dx0 + dy0 * dy0);
            float n0x = l0 < 1e-4f ? 0f : -dy0 / l0, n0y = l0 < 1e-4f ? 1f : dx0 / l0;
            int p1 = i, q1 = Math.min(count - 1, i + 2);
            float dx1 = xs[q1] - xs[p1], dy1 = ys[q1] - ys[p1];
            float l1 = (float) Math.sqrt(dx1 * dx1 + dy1 * dy1);
            float n1x = l1 < 1e-4f ? 0f : -dy1 / l1, n1y = l1 < 1e-4f ? 1f : dx1 / l1;
            tess.addVertexWithUV(x0 + n0x * hw, y0 + n0y * hw, 0.0, 0.5, 0.03);
            tess.addVertexWithUV(x0 - n0x * hw, y0 - n0y * hw, 0.0, 0.5, 0.03);
            tess.addVertexWithUV(x1 - n1x * hw, y1 - n1y * hw, 0.0, 0.5, 0.03);
            tess.addVertexWithUV(x1 + n1x * hw, y1 + n1y * hw, 0.0, 0.5, 0.03);
        }
        tess.draw();
    }

    @Override
    public void beginTrailBatch() {
        com.muoniumplayer.render.skija.SkijaHost.beginOffscreenBatch();
    }

    @Override
    public void endTrailBatch() {
        com.muoniumplayer.render.skija.SkijaHost.endOffscreenBatch();
    }

    @Override
    public boolean reuseTrailCanvas(int w, int h, float planeX, float planeY,
                                    float planeW, float planeH, float alpha, int slot) {
        if (!active || trailCanvasError || w <= 0 || h <= 0 || alpha <= 0.01f
                || slot < 0 || slot >= trailCanvasTexId.length
                || trailCanvasTexId[slot] == 0 || trailCanvasW[slot] < w || trailCanvasH[slot] < h) {
            return false;
        }
        int argb = (Math.min(255, Math.max(0, (int) (alpha * 255f))) << 24) | 0xFFFFFF;
        setNormalBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, trailCanvasTexId[slot]);
        drawPlainQuad(planeX, planeY, planeX + planeW, planeY + planeH,
                0f, 0f, (float) w / trailCanvasW[slot], (float) h / trailCanvasH[slot], argb);
        return true;
    }

    @Override
    public boolean drawTrailCanvas(int[] px, int w, int h,
                                   float planeX, float planeY,
                                   float planeW, float planeH, float alpha, int slot) {
        if (!active || trailCanvasError || px == null || w <= 0 || h <= 0 || alpha <= 0.01f
                || slot < 0 || slot >= trailCanvasTexId.length || px.length < w * h) {
            return false;
        }
        try {
            if (trailCanvasTexId[slot] == 0 || trailCanvasW[slot] < w || trailCanvasH[slot] < h) {
                if (trailCanvasTexId[slot] > 0) {
                    GL11.glDeleteTextures(trailCanvasTexId[slot]);
                    trailCanvasTexId[slot] = 0;
                }
                int capW = nextPow2(w);
                int capH = nextPow2(h);
                trailCanvasTexId[slot] = createBlankRgbaTexture(capW, capH, false);
                trailCanvasW[slot] = capW;
                trailCanvasH[slot] = capH;
                trailCanvasMipTop[slot] = -1;
            }
            uploadSubRgba(trailCanvasTexId[slot], 0, 0, w, h, px, trailCanvasMipTop[slot]);
        } catch (Throwable t) {
            trailCanvasError = true;
            return false;
        }
        int argb = (Math.min(255, Math.max(0, (int) (alpha * 255f))) << 24) | 0xFFFFFF;
        setNormalBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, trailCanvasTexId[slot]);
        drawPlainQuad(planeX, planeY, planeX + planeW, planeY + planeH,
                0f, 0f, (float) w / trailCanvasW[slot], (float) h / trailCanvasH[slot], argb);
        return true;
    }

    @Override
    public void drawHalo(float cx, float cy, float sizePx, int argb) {
        if (!active || (argb >>> 24) == 0) return;
        int tex = haloTexture();
        if (tex <= 0) return;
        float half = Math.max(1f, sizePx * 0.5f);
        setAdditiveBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        drawPlainQuad(cx - half, cy - half, cx + half, cy + half, 0f, 0f, 1f, 1f, argb);
    }

    @Override
    public void drawStar(float cx, float cy, float sizePx, float rotDeg, int argb) {
        if (!active || (argb >>> 24) == 0) return;
        int tex = starTexture();
        if (tex <= 0) return;
        float half = Math.max(1f, sizePx * 0.5f);
        float cos = (float) Math.cos(Math.toRadians(rotDeg));
        float sin = (float) Math.sin(Math.toRadians(rotDeg));
        setAdditiveBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        drawRotatedQuad(cx, cy, half, half, cos, sin, argb);
    }

    @Override
    public void drawBurstLayer(float cx, float cy, float width, float height, float rotDeg, int argb) {
        if (!active || (argb >>> 24) == 0) return;
        int tex = streakTexture();
        if (tex <= 0) return;
        float hw = Math.max(0.5f, width * 0.5f);
        float hh = Math.max(0.5f, height * 0.5f);
        float cos = (float) Math.cos(Math.toRadians(rotDeg));
        float sin = (float) Math.sin(Math.toRadians(rotDeg));
        setAdditiveBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        drawRotatedQuad(cx, cy, hw, hh, cos, sin, argb);
    }

    @Override
    public void drawRing(float cx, float cy, float sizePx, int argb) {
        if (!active || (argb >>> 24) == 0) return;
        int tex = ringTexture();
        if (tex <= 0) return;
        float half = Math.max(1f, sizePx * 0.5f);
        setAdditiveBlend();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        drawPlainQuad(cx - half, cy - half, cx + half, cy + half, 0f, 0f, 1f, 1f, argb);
    }

    @Override
    public float worldLightLevel() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.theWorld == null) return 1f;
        try {
            int bx = MathHelper.floor_double(camX);
            int by = Math.max(0, Math.min(255, MathHelper.floor_double(camY)));
            int bz = MathHelper.floor_double(camZ);
            int raw = mc.theWorld.getBlockLightValue(bx, by, bz);
            return Math.max(0f, Math.min(1f, raw / 15f));
        } catch (Throwable ignored) {
            return 1f;
        }
    }

    @Override
    public float pixelWidth(String text) {
        Minecraft mc = Minecraft.getMinecraft();
        return (mc == null || mc.fontRenderer == null || text == null) ? 0f : mc.fontRenderer.getStringWidth(text);
    }

    @Override
    public float pixelCharWidth(char c) {
        Minecraft mc = Minecraft.getMinecraft();
        return (mc == null || mc.fontRenderer == null) ? 0f : mc.fontRenderer.getCharWidth(c);
    }

    @Override
    public float smoothCharWidth(char c, float sizePx) {
        float adv = LyricGlyphAtlas.designAdvance(c);
        if (adv > 0f) return adv;
        return pixelCharWidth(c);
    }

    // ==================== Quad & Blend Helpers ====================

    private static void setNormalBlend() {
        OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
    }

    private static void setAdditiveBlend() {
        OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
    }

    private static void drawPlainQuad(float x0, float y0, float x1, float y1,
                                      float u0, float v0, float u1, float v1, int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        Tessellator tess = Tessellator.instance;
        tess.startDrawingQuads();
        tess.setColorRGBA(r, g, b, a);
        tess.addVertexWithUV(x0, y0, 0.0, u0, v0);
        tess.addVertexWithUV(x0, y1, 0.0, u0, v1);
        tess.addVertexWithUV(x1, y1, 0.0, u1, v1);
        tess.addVertexWithUV(x1, y0, 0.0, u1, v0);
        tess.draw();
    }

    private static void drawTransformedQuad(float qLeft, float qTop, float qRight, float qBottom,
                                            float cx, float cy, float cos, float sin, float s,
                                            float u0, float v0, float u1, float v1, int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        boolean xform = cos != 1f || sin != 0f || s != 1f;
        Tessellator tess = Tessellator.instance;
        tess.startDrawingQuads();
        tess.setColorRGBA(r, g, b, a);
        addXformVertex(tess, qLeft, qTop, cx, cy, cos, sin, s, xform, u0, v0);
        addXformVertex(tess, qLeft, qBottom, cx, cy, cos, sin, s, xform, u0, v1);
        addXformVertex(tess, qRight, qBottom, cx, cy, cos, sin, s, xform, u1, v1);
        addXformVertex(tess, qRight, qTop, cx, cy, cos, sin, s, xform, u1, v0);
        tess.draw();
    }

    private static void addXformVertex(Tessellator tess, float px, float py,
                                       float cx, float cy, float cos, float sin, float s,
                                       boolean xform, float u, float v) {
        float vx = px;
        float vy = py;
        if (xform) {
            float ox = px - cx;
            float oy = py - cy;
            vx = cx + (ox * cos - oy * sin) * s;
            vy = cy + (ox * sin + oy * cos) * s;
        }
        tess.addVertexWithUV(vx, vy, 0.0, u, v);
    }

    private static void drawRotatedQuad(float cx, float cy, float hw, float hh,
                                        float cos, float sin, int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        float axX = cos, axY = sin;
        float nX = -sin, nY = cos;
        Tessellator tess = Tessellator.instance;
        tess.startDrawingQuads();
        tess.setColorRGBA(r, g, b, a);
        tess.addVertexWithUV(cx - axX * hw - nX * hh, cy - axY * hw - nY * hh, 0.0, 0.0, 0.0);
        tess.addVertexWithUV(cx - axX * hw + nX * hh, cy - axY * hw + nY * hh, 0.0, 0.0, 1.0);
        tess.addVertexWithUV(cx + axX * hw + nX * hh, cy + axY * hw + nY * hh, 0.0, 1.0, 1.0);
        tess.addVertexWithUV(cx + axX * hw - nX * hh, cy + axY * hw - nY * hh, 0.0, 1.0, 0.0);
        tess.draw();
    }

    // ==================== Procedural Effect Textures ====================

    private static int nextPow2(int v) {
        int p = 1;
        while (p < v) p <<= 1;
        return p;
    }

    private static int createBlankRgbaTexture(int w, int h, boolean mip) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        LyricGlyphAtlasBridge.resetUnpack();
        ByteBuffer empty = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, empty);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        int mipTop = mip ? LyricGlyphAtlasBridge.setupMipChain(w, h) : -1;
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                mipTop > 0 ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        return id;
    }

    private static int createRgbaTextureFromArgb(int w, int h, int[] argbPixels, boolean mip) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        LyricGlyphAtlasBridge.resetUnpack();
        ByteBuffer buf = LyricGlyphAtlasBridge.ensureScratch(w * h * 4);
        buf.clear();
        for (int i = 0; i < w * h; i++) {
            int argb = argbPixels[i];
            buf.put((byte) ((argb >>> 16) & 0xFF));
            buf.put((byte) ((argb >>> 8) & 0xFF));
            buf.put((byte) (argb & 0xFF));
            buf.put((byte) ((argb >>> 24) & 0xFF));
        }
        buf.flip();
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        int mipTop = mip ? LyricGlyphAtlasBridge.setupMipChain(w, h) : -1;
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                mipTop > 0 ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        return id;
    }

    private static void uploadSubRgba(int texId, int x, int y, int w, int h, int[] argbPixels, int mipTop) {
        ByteBuffer buf = LyricGlyphAtlasBridge.ensureScratch(w * h * 4);
        buf.clear();
        for (int i = 0; i < w * h; i++) {
            int argb = argbPixels[i];
            buf.put((byte) ((argb >>> 16) & 0xFF));
            buf.put((byte) ((argb >>> 8) & 0xFF));
            buf.put((byte) (argb & 0xFF));
            buf.put((byte) ((argb >>> 24) & 0xFF));
        }
        buf.flip();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
        LyricGlyphAtlasBridge.resetUnpack();
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, w, h,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        if (mipTop > 0) {
            try {
                GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            } catch (Throwable ignored) {
            }
        }
    }

    private int trailTexture() {
        if (trailError) return 0;
        if (trailTexId == 0) {
            try {
                int[] px = new int[128 * 8];
                for (int y = 0; y < 8; y++) {
                    int a = Math.max(0, 255 - (255 * y * y) / 49);
                    int c = (a << 24) | 0xFFFFFF;
                    for (int x = 0; x < 128; x++) {
                        px[y * 128 + x] = c;
                    }
                }
                trailTexId = createRgbaTextureFromArgb(128, 8, px, true);
            } catch (Throwable t) {
                trailError = true;
                return 0;
            }
        }
        return trailTexId;
    }

    private int haloTexture() {
        if (haloError) return 0;
        if (haloTexId == 0) {
            try {
                int[] px = new int[128 * 128];
                for (int y = 0; y < 128; y++) {
                    for (int x = 0; x < 128; x++) {
                        float dx = (x + 0.5f) / 64f - 1f;
                        float dy = (y + 0.5f) / 64f - 1f;
                        float r2 = dx * dx + dy * dy;
                        int a = (int) (255 * ((float) Math.exp(-r2 * 9f) * 0.85f
                                + (float) Math.exp(-r2 * 2.8f) * 0.15f));
                        px[y * 128 + x] = (Math.min(255, Math.max(0, a)) << 24) | 0xFFFFFF;
                    }
                }
                haloTexId = createRgbaTextureFromArgb(128, 128, px, true);
            } catch (Throwable t) {
                haloError = true;
                return 0;
            }
        }
        return haloTexId;
    }

    private int starTexture() {
        if (starError) return 0;
        if (starTexId == 0) {
            try {
                int size = 256;
                int[] px = new int[size * size];
                float half = size * 0.5f;
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        float nx = (x + 0.5f - half) / half;
                        float ny = (y + 0.5f - half) / half;
                        float r2 = nx * nx + ny * ny;
                        float v = (float) Math.exp(-r2 * 22f) + (float) Math.exp(-r2 * 4.5f) * 0.22f;
                        float ax = Math.abs(nx), ay = Math.abs(ny);
                        float rayX = (float) Math.exp(-ax * 4.2f) * (float) Math.exp(-(ny * ny) * (90f + 260f * ax));
                        float rayY = (float) Math.exp(-ay * 4.2f) * (float) Math.exp(-(nx * nx) * (90f + 260f * ay));
                        v += (rayX + rayY) * 0.85f;
                        float d45x = (nx + ny) * 0.7071f;
                        float d45y = (ny - nx) * 0.7071f;
                        float adx = Math.abs(d45x), ady = Math.abs(d45y);
                        float rayD = (float) Math.exp(-adx * 9f) * (float) Math.exp(-(d45y * d45y) * (160f + 380f * adx))
                                + (float) Math.exp(-ady * 9f) * (float) Math.exp(-(d45x * d45x) * (160f + 380f * ady));
                        v += rayD * 0.4f;
                        int a = Math.min(255, Math.max(0, (int) (255 * Math.min(1f, v))));
                        px[y * size + x] = (a << 24) | 0xFFFFFF;
                    }
                }
                starTexId = createRgbaTextureFromArgb(size, size, px, true);
            } catch (Throwable t) {
                starError = true;
                return 0;
            }
        }
        return starTexId;
    }

    private int streakTexture() {
        if (streakError) return 0;
        if (streakTexId == 0) {
            try {
                int[] px = new int[128 * 32];
                for (int y = 0; y < 32; y++) {
                    for (int x = 0; x < 128; x++) {
                        float u = (x + 0.5f) / 128f * 2f - 1f;
                        float v = (y + 0.5f) / 32f * 2f - 1f;
                        float a = (float) Math.exp(-u * u * 3.2f) * (float) Math.exp(-v * v * 3.5f);
                        px[y * 128 + x] = (Math.min(255, Math.max(0, (int) (255 * a))) << 24) | 0xFFFFFF;
                    }
                }
                streakTexId = createRgbaTextureFromArgb(128, 32, px, true);
            } catch (Throwable t) {
                streakError = true;
                return 0;
            }
        }
        return streakTexId;
    }

    private int ringTexture() {
        if (ringError) return 0;
        if (ringTexId == 0) {
            try {
                int[] px = new int[128 * 128];
                for (int y = 0; y < 128; y++) {
                    for (int x = 0; x < 128; x++) {
                        float dx = (x + 0.5f) / 64f - 1f;
                        float dy = (y + 0.5f) / 64f - 1f;
                        float r = (float) Math.sqrt(dx * dx + dy * dy);
                        float band = (float) Math.exp(-((r - 0.62f) * (r - 0.62f)) / (2f * 0.05f * 0.05f));
                        px[y * 128 + x] = (Math.min(255, Math.max(0, (int) (255 * band))) << 24) | 0xFFFFFF;
                    }
                }
                ringTexId = createRgbaTextureFromArgb(128, 128, px, true);
            } catch (Throwable t) {
                ringError = true;
                return 0;
            }
        }
        return ringTexId;
    }
}

package com.muoniumplayer.core.lyrics3d;

/** 花信的动作、排版和颜色只计算一次。画布和世界网格消费同一组设计坐标。 */
abstract class BlossomPainter {
    abstract void sprite(int id, float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                         int top, int bottom);
    abstract void drawStrip(float[] xs, float[] ys, int[] colors, int n, float width);
    abstract void drawHalo(float x, float y, float size, int color);
    abstract void drawStar(float x, float y, float size, float angle, int color);
    abstract void drawSmoothGlyph(char c, float x, float y, float size, int rgb, float alpha, float rot,
                                  float scale, float boost, boolean glow, int glowRgb, boolean bandsFollow);
    abstract void drawOutlineGlyph(char c, float x, float y, int rgb, float alpha, float rot, float scale);
    abstract void drawGlyphPart(char c, float x, float y, int top, int bottom, float rot, float scale,
                                float left, float upper, float right, float lower);
    abstract void bloomGlyph(char c, float x, float y, float rot, float scale, float progress, float alpha,
                             int high, int half, int low);
    abstract void subtitles(WorldLyricsState.LyricGlyphs layout, int first, int ink, boolean plain,
                            float night, float opacity, float down);
}

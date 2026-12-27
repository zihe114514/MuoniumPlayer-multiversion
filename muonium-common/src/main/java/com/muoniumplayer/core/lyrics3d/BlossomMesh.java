package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;

import java.lang.ref.Reference;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.muoniumplayer.core.lyrics3d.LyricDrawList.*;

/** The flower renderer's second target. No Skia drawing or native objects are queued in the mesh. */
public final class BlossomMesh extends BlossomPainter {
    public static final int WIDTH = 3072, HEIGHT = 2304;
    public static final int SPRITE_WIDTH = 4 * BlossomCanvas.TILE, SPRITE_HEIGHT = 3 * BlossomCanvas.TILE;
    private static final int SMALL = 384, LARGE = 12;
    private final Slot[] cells = new Slot[SMALL + LARGE];
    private final Slot[] byCharacter = new Slot[2 * 65536];
    private final Slot[] dirty = new Slot[cells.length];
    private int pending, generation = -1;
    private long frame;
    private final LyricDrawList list;
    private final int sprites, masks;
    private WorldLyricsState.PixelWidthOf widths;
    private WorldLyricsSettings settings;
    private CFontRenderer font;
    private float bake;
    private Slot glyph;
    private float half, cx, cy, cos, sin;

    public interface Upload {
        void copy(int x, int y, int width, int height, ByteBuffer pixels);
    }

    private static final class Slot {
        final int x, y;
        int key, w, h, pad;
        long last;
        final ByteBuffer pixels;

        Slot(int index, int size) {
            int offset = index < SMALL ? index : index - SMALL;
            x = (offset % (WIDTH / size)) * size;
            y = index < SMALL ? offset / (WIDTH / size) * size : HEIGHT - 256;
            pixels = ByteBuffer.allocateDirect(size * size);
        }
    }

    BlossomMesh(LyricDrawList list, int sprites, int masks) {
        this.list = list;
        this.sprites = sprites;
        this.masks = masks;
    }

    void begin() {
        // A rejected world frame may not have consumed the last uploads.
        for (int i = 0; i < pending; i++) byCharacter[dirty[i].key] = null;
        pending = 0;
        int id = LyricGlyphAtlas.fontGeneration();
        if (generation != id) {
            Arrays.fill(byCharacter, null);
            for (Slot cell : cells) if (cell != null) cell.last = 0;
            pending = 0;
            generation = id;
        }
        frame++;
    }

    public static ByteBuffer sprites() {
        ByteBuffer pixels = ByteBuffer.allocateDirect(SPRITE_WIDTH * SPRITE_HEIGHT * 4);
        read(BlossomCanvas.spriteImage(), pixels, pixels.capacity(), ImageInfo.makeN32Premul(SPRITE_WIDTH, SPRITE_HEIGHT));
        return pixels;
    }

    private static void read(Image image, ByteBuffer dst, int bytes, ImageInfo fallback) {
        ByteBuffer src = image.peekPixels();
        try {
            dst.clear().limit(bytes);
            if (src != null && src.remaining() == bytes) dst.put(src);
            else {
                try (Bitmap bitmap = new Bitmap()) {
                    if (!bitmap.allocPixels(fallback) || !image.readPixels(bitmap))
                        throw new IllegalStateException("Flower mask pixels unavailable");
                    dst.put(bitmap.readPixels());
                }
            }
            dst.flip();
        } finally {
            Reference.reachabilityFence(image);
        }
    }

    private Slot lookup(char c, boolean outline) {
        int key = c + (outline ? 65536 : 0);
        Slot cell = byCharacter[key];
        if (cell != null) {
            cell.last = frame;
            return cell;
        }
        BlossomMasks.Mask mask = BlossomCanvas.MASKS.get(font, c, outline, bake);
        return mask == null ? null : stage(key, mask);
    }

    Slot stage(int key, BlossomMasks.Mask mask) {
        Slot cell = byCharacter[key];
        if (cell != null) {
            cell.last = frame;
            return cell;
        }
        boolean small = mask.width() <= 128 && mask.height() <= 128;
        int end = small ? SMALL : cells.length;
        for (int i = small ? 0 : SMALL; i < end; i++) {
            Slot candidate = cells[i];
            if (candidate == null) {
                cells[i] = cell = new Slot(i, small ? 128 : 256);
                break;
            }
            if (candidate.last != frame && (cell == null || candidate.last < cell.last)) cell = candidate;
        }
        if (cell == null) return null;
        if (byCharacter[cell.key] == cell) byCharacter[cell.key] = null;
        int width = mask.width(), height = mask.height();
        read(mask.image(), cell.pixels, width * height, ImageInfo.makeA8(width, height));
        cell.w = width;
        cell.h = height;
        cell.pad = mask.pad();
        cell.key = key;
        cell.last = frame;
        byCharacter[key] = cell;
        dirty[pending++] = cell;
        return cell;
    }

    public boolean hasUploads() { return pending > 0; }

    public void upload(Upload upload) {
        for (int i = 0; i < pending; i++) {
            Slot cell = dirty[i];
            upload.copy(cell.x, cell.y, cell.w, cell.h, cell.pixels);
        }
        pending = 0;
    }

    boolean draw(WorldLyricsState.LyricGlyphs row, CFontRenderer font, WorldLyricsState.PixelWidthOf widths,
                 WorldLyricsSettings settings, int rgb, boolean plain, float night,
                 float opacity, float exit, float exitTotal) {
        this.font = font;
        this.widths = widths;
        this.settings = settings;
        bake = LyricGlyphAtlas.bakeScale();
        try {
            // Reserve all masks before committing this layer. A very long line can take the
            // existing per-character route without a partially emitted copy underneath it.
            for (var g : row.glyphs) {
                if (lookup(g.c, false) == null
                        || (g.k >= 0 || settings.translationEffects) && lookup(g.c, true) == null) return false;
            }
            list.layer(opacity);
            BlossomRenderer.draw(this, row, widths, settings, rgb, plain, night, 1, exit, exitTotal);
            return true;
        } finally {
            list.layer(1);
            this.font = null;
            this.widths = null;
            this.settings = null;
        }
    }

    @Override void subtitles(WorldLyricsState.LyricGlyphs layout, int first, int ink, boolean plain,
                             float night, float opacity, float down) {
        BlossomRenderer.simpleTranslation(this, layout, first, settings, ink, plain, opacity, down);
    }

    @Override void sprite(int id, float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy,
                          int top, int bottom) {
        if ((top >>> 24) + (bottom >>> 24) < 2) return;
        float[] uv = BlossomCanvas.spriteBounds(id);
        float l = uv[0] / SPRITE_WIDTH, t = uv[1] / SPRITE_HEIGHT;
        float r = uv[2] / SPRITE_WIDTH, b = uv[3] / SPRITE_HEIGHT;
        list.material(sprites, SPRITE);
        list.patch(ax, ay, bx, by, cx, cy, dx, dy, top, bottom, l, t, r, b);
    }

    @Override void drawHalo(float x, float y, float size, int color) {
        float r = size * .5f;
        sprite(BlossomSprites.COUNT, x - r, y - r, x - r, y + r, x + r, y + r, x + r, y - r, color, color);
    }

    @Override void drawStrip(float[] xs, float[] ys, int[] colors, int n, float width) {
        float ox = 0, oy = 0;
        float halfWidth = width * .5f, envelope = halfWidth + .35f;
        list.material(sprites, STRIP);
        for (int i = 0; i < n; i++) {
            int prev = Math.max(0, i - 1), next = Math.min(n - 1, i + 1);
            float dx = xs[next] - xs[prev], dy = ys[next] - ys[prev];
            float k = envelope / Math.max(.0001f, (float) Math.sqrt(dx * dx + dy * dy));
            float nx = -dy * k, ny = dx * k;
            if (i > 0 && ((colors[prev] | colors[i]) >>> 24) != 0) {
                segment(xs[prev], ys[prev], xs[i], ys[i], ox, oy, nx, ny, halfWidth / envelope,
                        colors[prev], colors[i]);
            }
            ox = nx; oy = ny;
        }
    }

    private void segment(float ax, float ay, float bx, float by, float ox, float oy, float nx, float ny,
                         float coverage, int a, int b) {
        list.patch(ax + ox, ay + oy, bx + nx, by + ny, bx - nx, by - ny, ax - ox, ay - oy,
                a, b, 0, coverage, 1, coverage);
    }

    @Override void drawStar(float x, float y, float size, float angle, int color) {
        float ax = (float) Math.cos(Math.toRadians(angle)), ay = (float) Math.sin(Math.toRadians(angle));
        float hx = ax * size / 2, hy = ay * size / 2;
        float nx = -ay * .48f, ny = ax * .48f;
        list.material(sprites, STRIP);
        segment(x - hx, y - hy, x + hx, y + hy, nx, ny, nx, ny, .13f / .48f, color, color);
        segment(x + hy, y - hx, x - hy, y + hx, -ny, nx, -ny, nx, .13f / .48f, color, color);
    }

    private void place(char c, float x, float y, float rot, float scale, boolean outline) {
        glyph = byCharacter[c + (outline ? 65536 : 0)];
        half = widths.charWidth(c) * .5f;
        cx = x + half; cy = y + 5;
        cos = scale * (float) Math.cos(Math.toRadians(rot));
        sin = scale * (float) Math.sin(Math.toRadians(rot));
    }

    private void vertex(float x, float y, int color, float radius) {
        float px = x - half, py = y - 5;
        if (radius > 0) list.reveal(px, py - .5f, radius);
        float u = (glyph.x + glyph.pad + x * bake) / WIDTH;
        float v = (glyph.y + glyph.pad + y * bake) / HEIGHT;
        list.put(cx + px * cos - py * sin, cy + px * sin + py * cos, u, v, color);
    }

    private void band(float left, float top, float right, float bottom, int high, int low, float radius) {
        if (!(right > left && bottom > top) || ((high | low) >>> 24) == 0) return;
        list.material(masks, radius > 0 ? REVEAL : MASK);
        vertex(left, top, high, radius);
        vertex(left, bottom, low, radius);
        vertex(right, bottom, low, radius);
        vertex(right, top, high, radius);
    }

    private void full(int color) {
        float edge = (.5f - glyph.pad) / bake;
        band(edge, edge, (glyph.w - glyph.pad - .5f) / bake, (glyph.h - glyph.pad - .5f) / bake, color, color, 0);
    }

    @Override void drawSmoothGlyph(char c, float x, float y, float size, int rgb, float alpha, float rot,
                                   float scale, float boost, boolean glow, int glowRgb, boolean bandsFollow) {
        place(c, x, y, rot, scale, false);
        if (glow) drawHalo(cx, y + size * .5f, size * (1 + settings.glowSpread),
                BlossomRenderer.argb(glowRgb, alpha * boost * settings.glowStrength));
        full(BlossomRenderer.argb(rgb, alpha));
    }

    @Override void drawOutlineGlyph(char c, float x, float y, int rgb, float alpha, float rot, float scale) {
        place(c, x, y, rot, scale, true);
        full(BlossomRenderer.argb(rgb, alpha));
    }

    @Override void drawGlyphPart(char c, float x, float y, int top, int bottom, float rot, float scale,
                                 float left, float upper, float right, float lower) {
        place(c, x, y, rot, scale, false);
        float edge = (.5f - glyph.pad) / bake;
        band(Math.max(edge, left), Math.max(edge, upper), Math.min((glyph.w - glyph.pad - .5f) / bake, right),
                Math.min((glyph.h - glyph.pad - .5f) / bake, lower), top, bottom, 0);
    }

    @Override void bloomGlyph(char c, float x, float y, float rot, float scale, float progress, float alpha,
                              int high, int middle, int low) {
        if (!(progress > 0 && alpha > 0)) return;
        place(c, x, y, rot, scale, false);
        float left = (.5f - glyph.pad) / bake, right = (glyph.w - glyph.pad - .5f) / bake;
        float bottom = (glyph.h - glyph.pad - .5f) / bake;
        float r = progress >= .999f ? 0 : (float) Math.hypot(half, 6) * 1.45f * progress;
        int a = BlossomRenderer.argb(high, alpha), b = BlossomRenderer.argb(middle, alpha);
        int d = BlossomRenderer.argb(low, alpha);
        band(left, left, right, 0, a, a, r);
        band(left, 0, right, 4.5f, a, b, r);
        band(left, 4.5f, right, 10, b, d, r);
        band(left, 10, right, bottom, d, d, r);
    }
}

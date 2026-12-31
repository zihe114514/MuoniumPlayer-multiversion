package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.texture.AnimatedCoverTexture;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.PlayerIslandTransition;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaImages;
import com.muoniumplayer.render.skija.SkijaShapes;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;

/** 只缓存已落定的透明卡片，位置、滚动裁剪和输入仍由当前帧决定。仅渲染线程访问。 */
public final class FavoriteCardCache {
    private static final int BUDGET = 4 * 1024 * 1024;
    private static final IdentityHashMap<Card, Tile> tiles = new IdentityHashMap<>();
    private static DirectContext device;
    private static float sx, sy, tx, ty;
    private static int pixels, builds, ink, muted;
    private static long frame;
    private static boolean ready, failed;

    private FavoriteCardCache() {}

    interface Card {
        void paintLabels(Canvas canvas, double x, double y, float alpha);
    }

    private static final class Tile {
        final WeakReference<Image> source;
        final Image image;
        final int area;
        long seen;

        Tile(Image source, Image image, int area) {
            this.source = new WeakReference<>(source);
            this.image = image;
            this.area = area;
        }

        void release() {
            pixels -= area;
            image.close();
        }
    }

    public static void clear() {
        for (Tile tile : tiles.values()) tile.release();
        tiles.clear();
        device = null;
        ready = failed = false;
    }

    static void discard(Card card) {
        Tile old = tiles.remove(card);
        if (old != null) old.release();
    }

    static void begin() {
        ready = false;
        if (failed || PlayerIslandTransition.isRunning() || SkijaClip.recording() || !SkijaGfx.active()) return;
        DirectContext context = SkijaGfx.context();
        if (context == null && !SkijaImages.usesRasterTextures()) return;
        float[] m = SkijaGfx.canvas().getLocalToDeviceAsMatrix33().getMat();
        if (!(m[0] > 0 && m[4] > 0) || m[1] != 0 || m[3] != 0 || m[6] != 0 || m[7] != 0 || m[8] != 1) return;
        if (device != context || m[0] != sx || m[4] != sy
                || ink != SPlayerStyle.onSurface() || muted != SPlayerStyle.onSurfaceVariant()) clear();
        device = context;
        sx = m[0]; sy = m[4]; tx = m[2]; ty = m[5];
        ink = SPlayerStyle.onSurface();
        muted = SPlayerStyle.onSurfaceVariant();
        ++frame;
        var it = tiles.values().iterator();
        while (it.hasNext()) {
            Tile tile = it.next();
            if (frame - tile.seen > 180) {
                tile.release();
                it.remove();
            }
        }
        builds = 2;
        ready = true;
    }

    static <T extends AbstractWidget<?> & Card> boolean draw(T card, Location location, double radius, boolean neutral) {
        if (!ready || location == null) return false;
        Tile tile = tiles.get(card);
        if (tile != null) tile.seen = frame;
        if (!neutral) return false;
        var texture = TextureManager.getInstance().getTexture(location);
        if (texture == null || texture instanceof AnimatedCoverTexture) {
            if (tile != null) discard(card);
            return false;
        }
        Image source = SkijaImages.wrap(texture.getGlTextureId());
        if (source == null) return false;
        if (tile != null && tile.source.get() != source) {
            discard(card);
            tile = null;
        }
        if (tile == null) {
            int w = (int) Math.ceil(card.getWidth() * sx);
            int h = (int) Math.ceil(card.getHeight() * sy);
            if (builds == 0 || w <= 0 || h <= 0 || (long) w * h > BUDGET) return false;
            while (pixels + w * h > BUDGET) {
                Card oldest = null;
                long last = frame - 1;
                for (var entry : tiles.entrySet()) {
                    if (entry.getValue().seen < last) {
                        oldest = entry.getKey();
                        last = entry.getValue().seen;
                    }
                }
                if (oldest == null) return false;
                discard(oldest);
            }
            builds--;
            try {
                ImageInfo info = ImageInfo.makeN32Premul(w, h);
                try (Surface layer = device == null ? Surface.makeRaster(info)
                        : Surface.makeRenderTarget(device, true, info)) {
                    if (layer == null) return false;
                    Canvas target = layer.getCanvas();
                    target.clear(0).scale(sx, sy);
                    float size = (float) card.getWidth();
                    target.save();
                    target.clipRRect(SkijaShapes.rrect(0, 0, size, size, radius), true);
                    target.drawImageRect(source, Rect.makeXYWH(0, 0, source.getWidth(), source.getHeight()),
                            Rect.makeXYWH(0, 0, size, size), SamplingMode.LINEAR, SkijaGfx.fill(-1), true);
                    target.restore();
                    card.paintLabels(target, 0, 0, 1f);
                    Image image = layer.makeImageSnapshot();
                    if (image == null) return false;
                    tile = new Tile(source, image, w * h);
                    tiles.put(card, tile);
                    tile.seen = frame;
                    pixels += tile.area;
                }
            } catch (RuntimeException failure) {
                clear();
                failed = true;
                System.err.println("[MuoniumPlayer] Favorite card cache unavailable: " + failure);
                return false;
            }
        }
        Canvas canvas = SkijaGfx.canvas();
        canvas.save();
        try {
            canvas.scale(1 / sx, 1 / sy);
            canvas.drawImage(tile.image, Math.round(card.getX() * sx + tx) - tx,
                    Math.round(card.getY() * sy + ty) - ty);
        } finally {
            canvas.restore();
        }
        return true;
    }
}

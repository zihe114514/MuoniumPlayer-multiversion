package com.muoniumplayer.ui.player;

import com.muoniumplayer.render.assets.FontManager;
import com.muoniumplayer.render.TextureManager;
import com.muoniumplayer.ui.components.AbstractWidget;
import com.muoniumplayer.ui.player.panels.HomePanel;
import com.muoniumplayer.util.cursor.CursorUtils;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaHost;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.types.IRect;
import io.github.humbleui.types.Rect;

import java.util.IdentityHashMap;

/**
 * Short-lived snapshot of the already composited content viewport, not an isolated page layer.
 * Captures only stable frames; movement reuses those pixels without traversing the page again.
 * All native references belong to this cache and are created/released in the host render context.
 */
public final class PlayerTransitionContentCache {
    private static final PlayerTransitionContentCache INSTANCE = new PlayerTransitionContentCache();
    private final PlayerTransitionCachePolicy policy = new PlayerTransitionCachePolicy();
    private Image image;
    private Surface snapshotSurface;
    private int snapshotWidth, snapshotHeight;
    private Object owner;
    private Object regularFont, boldFont;
    private long regularRevision, boldRevision;
    private Object context;
    private double x, y, width, height, captureScaleX, captureScaleY, captureTranslateX, captureTranslateY;
    private int left, top, themeColor, accentColor;
    private double guiScale;
    private long generation, uploadGeneration;
    private long idleCursor;
    private boolean cacheUnavailable;
    private final IdentityHashMap<AbstractWidget<?>, Tile> tiles = new IdentityHashMap<>();
    private Tile rowStart, rowEnd;

    private PlayerTransitionContentCache() {
    }

    static PlayerTransitionContentCache get() {
        return INSTANCE;
    }

    /** Shutdown hook; call before the host releases its Surface/DirectContext. */
    public static void clearAll() {
        PlayerBarCache.clearAll();
        PlayerMotionPaint.clear();
        INSTANCE.clear();
        INSTANCE.context = null;
        INSTANCE.cacheUnavailable = false;
    }

    void clear() {
        releaseImage();
        if (this.snapshotSurface != null) this.snapshotSurface.close();
        this.snapshotSurface = null;
        this.snapshotWidth = this.snapshotHeight = 0;
        this.policy.reset();
    }

    private void releaseImage() {
        invalidateTiles();
        if (this.image != null) this.image.close();
        this.image = null;
        this.owner = null;
        this.regularFont = this.boldFont = null;
    }

    static DirectContext playerContext() {
        return SkijaGfx.context();
    }

    private boolean matches(Object page, double px, double py, double pw, double ph) {
        return this.image != null && this.owner == page && this.context == playerContext()
                && this.guiScale == SkijaGfx.guiScale() && this.uploadGeneration == TextureManager.getInstance().revision()
                && this.regularFont == FontManager.pf14 && this.boldFont == FontManager.pf14bold
                && (regularFont == null || regularRevision == FontManager.pf14.metricsRevision())
                && (boldFont == null || boldRevision == FontManager.pf14bold.metricsRevision())
                && Math.abs(this.x - px) < .01 && Math.abs(this.y - py) < .01
                && Math.abs(this.width - pw) < .01 && Math.abs(this.height - ph) < .01
                && this.themeColor == PlayerTheme.getColor(PlayerScreen.ColorType.GENERIC_BACKGROUND)
                && this.accentColor == PlayerTheme.getColor(PlayerScreen.ColorType.ACCENT);
    }

    boolean settled(long generation, boolean eligible) {
        return policy.settled(SPlayerStyle.frameNanos(), generation, TextureManager.getInstance().revision(), eligible);
    }

    void invalidateTiles() {
        rowStart = rowEnd = null;
        tiles.clear();
    }

    // Tile metadata borrows the one viewport image. Never promote a partial repaint to a new snapshot.
    private record Tile(double x, double y, double width, double height, Rect source, Rect dest) {}

    public void rememberTile(AbstractWidget<?> child) {
        double x = child.getX(), y = child.getY(), w = child.getWidth(), h = child.getHeight();
        int l = Math.max(left, (int) Math.floor(x * captureScaleX + captureTranslateX));
        int t = Math.max(top, (int) Math.floor(y * captureScaleY + captureTranslateY));
        int r = Math.min(left + snapshotWidth, (int) Math.ceil((x + w) * captureScaleX + captureTranslateX));
        int b = Math.min(top + snapshotHeight, (int) Math.ceil((y + h) * captureScaleY + captureTranslateY));
        if (l >= r || t >= b) return;
        tiles.put(child, new Tile(x, y, w, h, Rect.makeLTRB(l - left, t - top, r - left, b - top),
                Rect.makeLTRB(l, t, r, b)));
    }

    boolean canReplayTiles(HomePanel page, long generation, boolean idle) {
        long now = System.nanoTime();
        if (tiles.isEmpty() || !policy.isFresh(now)
                || (policy.canCapture(now, 1, 1) && (this.generation != generation || idle))
                || !matches(page, page.getX(), page.getY(), page.getWidth(), page.getHeight())
                || !SkijaGfx.active()) return false;
        float[] m = SkijaGfx.canvas().getLocalToDeviceAsMatrix33().getMat();
        return axisAligned(m) && m[0] == captureScaleX && m[4] == captureScaleY
                && m[2] == captureTranslateX && m[5] == captureTranslateY;
    }

    public boolean queueTile(AbstractWidget<?> child) {
        Tile tile = tiles.get(child);
        if (tile == null || tile.x != child.getX() || tile.y != child.getY()
                || tile.width != child.getWidth() || tile.height != child.getHeight()) return false;
        if (rowStart != null && (rowEnd.y != tile.y || rowEnd.height != tile.height || rowEnd.x >= tile.x)) {
            flushTiles();
        }
        if (rowStart == null) rowStart = tile;
        rowEnd = tile;
        return true;
    }

    /** Replay one contiguous run, including the unchanged gutters, before the next live card. */
    public void flushTiles() {
        if (rowStart == null) return;
        Rect src = rowStart.source;
        Rect dst = rowStart.dest;
        if (rowStart != rowEnd) {
            src = Rect.makeLTRB(src.getLeft(), src.getTop(), rowEnd.source.getRight(), src.getBottom());
            dst = Rect.makeLTRB(dst.getLeft(), dst.getTop(), rowEnd.dest.getRight(), dst.getBottom());
        }
        rowStart = rowEnd = null;
        Canvas canvas = SkijaGfx.canvas();
        canvas.save();
        try {
            canvas.resetMatrix();
            canvas.drawImageRect(image, src, dst, null);
        } finally {
            canvas.restore();
        }
    }

    /** The base and controls stay live. Replay opaque pixels at the exact device origin, without motion sampling. */
    boolean drawIdle(Object page, long generation, double x, double y, double width, double height,
                     boolean restoreCursor) {
        if (!policy.canReuseIdle(System.nanoTime()) || this.generation != generation
                || !matches(page, x, y, width, height) || !SkijaGfx.active()) return false;
        try {
            Canvas canvas = SkijaGfx.canvas();
            float[] matrix = canvas.getLocalToDeviceAsMatrix33().getMat();
            if (!axisAligned(matrix) || matrix[0] != captureScaleX || matrix[4] != captureScaleY
                    || matrix[2] != captureTranslateX || matrix[5] != captureTranslateY) return false;
            canvas.save();
            try {
                canvas.resetMatrix();
                canvas.drawImage(image, left, top);
            } finally {
                canvas.restore();
            }
            if (restoreCursor) CursorUtils.setOverride(idleCursor);
            return true;
        } catch (RuntimeException failure) {
            cacheUnavailable = true;
            clear();
            System.err.println("[MuoniumPlayer/PlayerTransition] Idle draw unavailable: " + failure);
            return false;
        }
    }

    /** Called after the live page has drawn, before controls, queue and other overlays. */
    void capture(Object page, long contentGeneration, double px, double py, double pw, double ph,
                 boolean idle, boolean includeTiles) {
        if (this.cacheUnavailable) return;
        try {
            Image previousImage = image;
            captureReadyContent(page, contentGeneration, px, py, pw, ph, idle);
            if (includeTiles && image != null && image != previousImage && page instanceof HomePanel home) {
                home.rememberTiles(this);
            }
        } catch (RuntimeException failure) {
            this.cacheUnavailable = true;
            clear();
            System.err.println("[MuoniumPlayer/PlayerTransition] Content cache unavailable: " + failure);
        }
    }

    private void captureReadyContent(Object page, long contentGeneration, double px, double py, double pw, double ph, boolean idle) {
        if (!SkijaGfx.active() || page == null || pw <= 1.0 || ph <= 1.0) return;
        long now = System.nanoTime();
        if (!this.policy.canCapture(now, 1, 1)) return;
        DirectContext device = playerContext();
        if (device == null) return;
        if (matches(page, px, py, pw, ph) && this.generation == contentGeneration
                && this.policy.isFresh(now) && (!idle || policy.canReuseIdle(now))) return;
        Canvas canvas = SkijaGfx.canvas();
        float[] matrix = canvas.getLocalToDeviceAsMatrix33().getMat();
        if (!axisAligned(matrix)) return;
        int l = (int) Math.floor(px * matrix[0] + matrix[2]);
        int t = (int) Math.floor(py * matrix[4] + matrix[5]);
        int r = (int) Math.ceil((px + pw) * matrix[0] + matrix[2]);
        int b = (int) Math.ceil((py + ph) * matrix[4] + matrix[5]);
        if (!this.policy.canCapture(now, r - l, b - t)) return;
        int pixelWidth = r - l, pixelHeight = b - t;
        // Copy the short-lived host ROI into a bounded cache target, then release the Java
        // host snapshot. Skia's queued native references and actual COW costs still need profiling.
        this.releaseImage();
        if (this.snapshotSurface == null || this.snapshotWidth != pixelWidth
                || this.snapshotHeight != pixelHeight || this.context != device) {
            if (this.snapshotSurface != null) this.snapshotSurface.close();
            this.snapshotSurface = null;
            this.snapshotSurface = Surface.makeRenderTarget(device, true,
                    ImageInfo.makeN32Premul(pixelWidth, pixelHeight));
            this.context = device;
            this.snapshotWidth = pixelWidth;
            this.snapshotHeight = pixelHeight;
        }
        if (this.snapshotSurface == null) return;
        if (!copyViewport(IRect.makeLTRB(l, t, r, b))) return;
        Image next = this.snapshotSurface.makeImageSnapshot();
        if (next == null) return;
        this.image = next;
        this.owner = page;
        this.regularFont = FontManager.pf14;
        this.boldFont = FontManager.pf14bold;
        regularRevision = regularFont == null ? 0 : FontManager.pf14.metricsRevision();
        boldRevision = boldFont == null ? 0 : FontManager.pf14bold.metricsRevision();
        this.guiScale = SkijaGfx.guiScale();
        this.generation = contentGeneration;
        this.uploadGeneration = TextureManager.getInstance().revision();
        this.x = px;
        this.y = py;
        this.width = pw;
        this.height = ph;
        this.captureScaleX = matrix[0];
        this.captureScaleY = matrix[4];
        this.captureTranslateX = matrix[2];
        this.captureTranslateY = matrix[5];
        this.left = l;
        this.top = t;
        this.themeColor = PlayerTheme.getColor(PlayerScreen.ColorType.GENERIC_BACKGROUND);
        this.accentColor = PlayerTheme.getColor(PlayerScreen.ColorType.ACCENT);
        this.idleCursor = CursorUtils.currentOverride();
        this.policy.captured(now, idle);
    }

    private boolean copyViewport(IRect bounds) {
        try (Image hostImage = SkijaHost.snapshotContent(bounds)) {
            return copyPixels(hostImage);
        }
    }

    private boolean copyPixels(Image pixels) {
        if (pixels == null) return false;
        try (Paint copy = new Paint().setBlendMode(BlendMode.SRC)) {
            // SRC covers the complete target, including transparent pixels.
            this.snapshotSurface.getCanvas().drawImageRect(pixels,
                    Rect.makeXYWH(0, 0, snapshotWidth, snapshotHeight), copy);
        }
        return true;
    }

    static boolean axisAligned(float[] m) {
        if (m == null || m.length != 9) return false;
        for (float value : m) if (!Float.isFinite(value)) return false;
        return m[0] > 0f && m[4] > 0f && Math.abs(m[1]) < .0001f && Math.abs(m[3]) < .0001f
                && Math.abs(m[6]) < .0001f && Math.abs(m[7]) < .0001f && Math.abs(m[8] - 1f) < .0001f;
    }
}

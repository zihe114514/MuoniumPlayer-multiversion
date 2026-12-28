package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.settings.ClientSettings;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ClipMode;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;

import java.util.List;

/** Three independent, transparent, device-pixel layers. Only the host render thread draws and owns them. */
public enum PlayerBarCache {
    SIDEBAR(true), HEADER(false), CONTROLS(false);

    private static final PlayerBarCache[] PARTS = values();
    private static final NCMScreen.ColorType[] TYPES = NCMScreen.ColorType.values();
    private static final int[] colors = new int[TYPES.length];
    private static final long MAX_PIXELS = 1_048_576L;
    private static final long SETTLE_NANOS = 150_000_000L;
    private static DirectContext device;
    private static Canvas host;
    private static float sx, sy, tx, ty;
    private static long uploads;
    private static CFontRenderer regular, bold;
    private static long regularRevision, boldRevision;
    private static boolean prepared, disabled, moving;

    private Image image;
    private Rect source, destination;
    private AbstractWidget<?> owner;
    private double x, y, width, height;
    private int left, top;
    private long stableSince;
    private final Band band;
    private double mouseX, mouseY;
    private boolean live, partial;

    PlayerBarCache(boolean vertical) {
        band = new Band(vertical);
    }

    static void begin(boolean ready, boolean inMotion) {
        moving = inMotion;
        if (!ready || disabled || ClientSettings.SHOW_WIDGET_BOUNDARY || !SkijaGfx.active()) {
            invalidate();
            return;
        }
        DirectContext context = PlayerTransitionContentCache.playerContext();
        if (context == null) {
            invalidate();
            return;
        }
        Canvas canvas = SkijaGfx.canvas();
        float[] m = canvas.getLocalToDeviceAsMatrix33().getMat();
        if (!PlayerTransitionContentCache.axisAligned(m)) {
            invalidate();
            return;
        }
        boolean changed = context != device || m[0] != sx || m[4] != sy || m[2] != tx || m[5] != ty
                || regular != FontManager.pf16 || bold != FontManager.pf16bold
                || regular != null && regularRevision != regular.metricsRevision()
                || bold != null && boldRevision != bold.metricsRevision();
        for (int i = 0; i < TYPES.length; i++) {
            int color = NCMTheme.getColor(TYPES[i]);
            changed |= colors[i] != color;
            colors[i] = color;
        }
        if (changed) {
            invalidate();
            device = context;
            sx = m[0];
            sy = m[4];
            tx = m[2];
            ty = m[5];
            regular = FontManager.pf16;
            bold = FontManager.pf16bold;
            regularRevision = regular == null ? 0 : regular.metricsRevision();
            boldRevision = bold == null ? 0 : bold.metricsRevision();
        }
        long revision = TextureManager.getInstance().revision();
        if (uploads != revision) {
            SIDEBAR.reset();
            HEADER.reset();
            uploads = revision;
        }
        host = canvas;
        prepared = false;
    }

    static void end() {
        host = null;
    }

    static void clearAll() {
        com.muoniumplayer.core.screens.ncm.panels.FavoriteCardCache.clear();
        invalidate();
        device = null;
        regular = bold = null;
        disabled = false;
    }

    private static void invalidate() {
        host = null;
        for (PlayerBarCache part : PARTS) part.reset();
    }

    public void reset() {
        if (image != null) image.close();
        image = null;
        source = destination = null;
        owner = null;
    }

    public boolean beginPart(AbstractWidget<?> view, double mouseX, double mouseY, int wheel) {
        if (host == null || wheel != 0 || view.isHidden()
                || (moving ? view.getAlpha() <= 0 : view.getAlpha() != 1f)
                || view.getWidth() <= 0 || view.getHeight() <= 0) return false;
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        band.clear();
        live = view.isHovering() || view.isHovered(mouseX, mouseY, view.getX() - 10, view.getY() - 10,
                view.getWidth() + 20, view.getHeight() + 20);
        return true;
    }

    /** Keep the pointer and the tails of previous hover animations on the live path. */
    public void watch(AbstractWidget<?> child, boolean animating) {
        if (!animating && !child.isHovering() && !child.isHovered(mouseX, mouseY,
                child.getX(), child.getY(), child.getWidth(), child.getHeight())) return;
        live = true;
        band.include(child);
    }

    public boolean needsPaint(AbstractWidget<?> child) {
        return !partial || band.intersects(child);
    }

    public void keepLive() {
        live = true;
    }

    public boolean draw(AbstractWidget<?> view, List<AbstractWidget<?>> children, Runnable render) {
        long now = SPlayerStyle.frameNanos();
        if (owner != view || x != view.getX() || y != view.getY()
                || width != view.getWidth() || height != view.getHeight()) {
            reset();
            owner = view;
            x = view.getX();
            y = view.getY();
            width = view.getWidth();
            height = view.getHeight();
            stableSince = now;
            return false;
        }
        // 收起只消费已就绪的图。展开先让控件走完真实布局，再按最终分辨率每帧最多建一块。
        if (moving && live) return false;
        if (image == null && (live || prepared || PlayerIslandTransition.isClosing()
                || now - stableSince < (moving ? 24_000_000L : SETTLE_NANOS))) return false;
        boolean drawing = false;
        long animated = RoundedImageWidget.animatedDraws();
        try {
            if (image == null) {
                left = (int) Math.floor((x - 4) * sx + tx);
                top = (int) Math.floor((y - 4) * sy + ty);
                int w = (int) Math.ceil((x + width + 4) * sx + tx) - left;
                int h = (int) Math.ceil((y + height + 4) * sy + ty) - top;
                if (w <= 0 || h <= 0 || (long) w * h > MAX_PIXELS) return false;
                prepared = true;
                try (Surface layer = Surface.makeRenderTarget(device, true, ImageInfo.makeN32Premul(w, h))) {
                    if (layer == null) return false;
                    Canvas target = layer.getCanvas();
                    target.clear(0).translate(tx - left, ty - top).scale(sx, sy);
                    drawing = true;
                    if (!SkijaGfx.renderLayer(target, () -> view.paintLayer(render))) return false;
                    drawing = false;
                    image = layer.makeImageSnapshot();
                    if (image == null) return false;
                    source = Rect.makeXYWH(0, 0, w, h);
                    destination = Rect.makeXYWH((left - tx) / sx, (top - ty) / sy, w / sx, h / sy);
                }
            }
            if (moving) {
                // 继承正在形变的外层矩阵和圆角裁剪，不能沿用静止回放的 resetMatrix。
                int alpha = Math.max(0, Math.min(255, Math.round(view.getAlpha() * 255f)));
                host.drawImageRect(image, source, destination, SamplingMode.LINEAR,
                        SkijaGfx.fill((alpha << 24) | 0xFFFFFF), true);
                if (animated != RoundedImageWidget.animatedDraws()) reset();
                return true;
            }
            if (live && !band.fits(children)) return false;
            host.save();
            try {
                if (live) band.exclude(host, x, y, width, height);
                host.resetMatrix();
                host.drawImage(image, left, top);
            } finally {
                host.restore();
            }
            if (live) {
                partial = true;
                drawing = true;
                try {
                    render.run();
                } finally {
                    partial = false;
                }
                drawing = false;
            }
            if (animated != RoundedImageWidget.animatedDraws()) reset();
            return true;
        } catch (RuntimeException failure) {
            if (drawing) throw failure;
            invalidate();
            disabled = true;
            System.err.println("[MuoniumPlayer] Player bar cache unavailable: " + failure);
            return false;
        }
    }

    /** A single horizontal or vertical cut keeps adjacent hovered controls in their original paint order. */
    static final class Band {
        private static final float BLEED = .75f;
        private final boolean vertical;
        private double low, high;

        Band(boolean vertical) {
            this.vertical = vertical;
            clear();
        }

        void clear() {
            low = Double.POSITIVE_INFINITY;
            high = Double.NEGATIVE_INFINITY;
        }

        private double start(AbstractWidget<?> child) {
            return vertical ? child.getY() : child.getX();
        }

        private double extent(AbstractWidget<?> child) {
            return vertical ? child.getHeight() : child.getWidth();
        }

        void include(AbstractWidget<?> child) {
            double pos = start(child);
            low = Math.min(low, pos);
            high = Math.max(high, pos + extent(child));
        }

        boolean intersects(AbstractWidget<?> child) {
            double pos = start(child);
            return pos < high && pos + extent(child) > low;
        }

        boolean fits(List<AbstractWidget<?>> children) {
            if (low >= high) return true;
            for (AbstractWidget<?> child : children) {
                if (child.isHidden()) continue;
                double a = start(child), b = a + extent(child);
                // Fall back to a live traversal if the cut would split another control.
                if ((a < low && b > low - 2 * BLEED) || (a < high + 2 * BLEED && b > high)) return false;
            }
            return true;
        }

        void exclude(Canvas canvas, double x, double y, double width, double height) {
            if (low >= high) return;
            Rect cut = vertical
                    ? Rect.makeLTRB((float) x - 4, (float) low - BLEED, (float) (x + width) + 4, (float) high + BLEED)
                    : Rect.makeLTRB((float) low - BLEED, (float) y - 4, (float) high + BLEED, (float) (y + height) + 4);
            canvas.clipRect(cut, ClipMode.DIFFERENCE, false);
        }
    }
}

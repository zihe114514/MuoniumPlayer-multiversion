package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.TextBlob;
import io.github.humbleui.types.Rect;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Two owned font faces at one vector size; scene/glyph caches never own native font objects. */
final class SonnetTextFonts implements AutoCloseable {
    private static final float VECTOR_SIZE = 64;
    private final CFontRenderer boldSource, regularSource;
    private final long boldRevision, regularRevision;
    private final CFontRenderer bold, regular;
    private final Map<String, Geometry> geometry = new LinkedHashMap<String, Geometry>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Geometry> entry) { return size() > 1024; }
    };

    static final class Geometry {
        final float width, originX, originY;
        Geometry(float width, float originX, float originY) {
            this.width = width; this.originX = originX; this.originY = originY;
        }
    }

    SonnetTextFonts(CFontRenderer boldSource, CFontRenderer regularSource) {
        this.boldSource = boldSource;
        this.regularSource = regularSource != null ? regularSource : boldSource;
        boldRevision = boldSource.metricsRevision();
        regularRevision = this.regularSource.metricsRevision();
        CFontRenderer ownedBold = boldSource.deriveAtSize(VECTOR_SIZE);
        try {
            regular = this.regularSource.deriveAtSize(VECTOR_SIZE);
        } catch (Throwable failure) {
            ownedBold.close();
            throw failure;
        }
        bold = ownedBold;
    }

    static SonnetTextFonts current() {
        CFontRenderer source = FontManager.pf25bold;
        return source == null || source.fontHeight <= 0 ? null : new SonnetTextFonts(source, FontManager.pf25);
    }

    boolean matchesCurrent() {
        CFontRenderer regularNow = FontManager.pf25 != null ? FontManager.pf25 : FontManager.pf25bold;
        return boldSource == FontManager.pf25bold && regularSource == regularNow
                && boldRevision == boldSource.metricsRevision()
                && regularRevision == regularSource.metricsRevision();
    }

    float width(String text, float fontSize, SonnetTypography.Role role) {
        return (float) font(role).getStringWidthD(text) * fontSize / VECTOR_SIZE;
    }

    Geometry geometry(String text, SonnetTypography.Role role) {
        boolean thin = role == SonnetTypography.Role.DECORATION;
        String key = (thin ? "r|" : "b|") + text;
        Geometry result = geometry.get(key);
        if (result != null) return result;
        CFontRenderer font = font(role);
        float advance = (float) font.getStringWidthD(text);
        // Keep one baseline for a font face: centering each ink box would lift g/j and punctuation.
        result = new Geometry(advance, -advance / 2, 2f - font.lineBox() * 0.5f);
        font.prepareText(text);
        geometry.put(key, result);
        return result;
    }

    void draw(Canvas canvas, String text, SonnetTypography.Role role, Geometry glyph,
              float fontSize, Paint paint) {
        float scale = fontSize / VECTOR_SIZE;
        canvas.save();
        try {
            canvas.scale(scale, scale);
            font(role).drawPlainTextWithPaintOn(canvas, text, glyph.originX, glyph.originY, paint);
        } finally {
            canvas.restore();
        }
    }

    void glow(Canvas canvas, String text, SonnetTypography.Role role, Geometry glyph,
              float fontSize, int glowRgb, int inkRgb, double strength, float spread, int tier) {
        if (strength <= 0.004) return;
        float scale = fontSize / VECTOR_SIZE;
        canvas.save();
        try {
            canvas.scale(scale, scale);
            if (!cachedGlow) {
                TextGlow.drawGlowOn(canvas, font(role), text, glyph.originX, glyph.originY,
                        glowRgb, inkRgb, strength, spread, tier);
                return;
            }
            CFontRenderer font = font(role);
            int layers = TextGlow.glowLayerCount(tier);
            for (int layer = 0; layer < layers; layer++) {
                int argb = TextGlow.glowLayerArgb(glowRgb, inkRgb, strength, tier, layer);
                if (argb == 0) continue;
                float sigma = TextGlow.glowLayerSigma(font.sizePx, spread, tier, layer);
                GlowMasks.Mask mask = glowMasks.glyph(font, role == SonnetTypography.Role.DECORATION,
                        text, sigma, spread);
                if (mask != null) {
                    glowMasks.draw(canvas, mask, glyph.originX, glyph.originY, argb);
                } else {
                    drawLiveGlowLayer(canvas, font, text, glyph.originX, glyph.originY, argb, sigma);
                }
            }
        } finally {
            canvas.restore();
        }
    }

    /** One live blur layer, byte-for-byte the call {@link TextGlow#drawGlowOn} makes per layer. */
    private static void drawLiveGlowLayer(Canvas canvas, CFontRenderer font, String text,
                                          float x, float y, int argb, float sigma) {
        BlendMode previous = SkijaGfx.blendMode();
        SkijaGfx.setBlendMode(BlendMode.PLUS);
        try {
            font.drawGlyphsOn(canvas, text, x, y, argb, 255, sigma, null);
        } finally {
            SkijaGfx.setBlendMode(previous);
        }
    }

    /**
     * Ultra/High glow used to re-run Skia's CPU mask blur for every moving glyph on every
     * frame (GPU backends fall back to a software mask for blurred text paths, and the cache
     * misses because the transform changes each frame). Eligible layers are blurred once in
     * vector space and replayed as tinted A8 images. Small spreads retain live core layers.
     * Package-visible for pixel/perf probes; not a user setting.
     */
    boolean cachedGlow = true;
    private final GlowMasks glowMasks = new GlowMasks();

    /** Frame boundary: drops masks of stable-prefix blobs that were closed (render thread). */
    void beginFrame() {
        glowMasks.beginFrame();
    }

    TextBlob stablePrefix(List<SonnetTextScene.Glyph> glyphs, int count,
                          SonnetTypography.Role role, float fontSize, boolean settledPose) {
        if (glyphs == null || count < 2 || count > glyphs.size() || fontSize <= 0) return null;
        String[] text = new String[count];
        float[] x = new float[count], y = new float[count], rotation = new float[count];
        float[] anchorX = new float[count], anchorY = new float[count];
        float toVector = VECTOR_SIZE / fontSize;
        for (int i = 0; i < count; i++) {
            SonnetTextScene.Glyph glyph = glyphs.get(i);
            text[i] = glyph.text;
            x[i] = (settledPose ? glyph.baseX : glyph.x) * toVector;
            y[i] = (settledPose ? glyph.baseY : glyph.y) * toVector;
            rotation[i] = settledPose ? glyph.settledRotation : glyph.rotation;
            anchorX[i] = glyph.geometry.originX;
            anchorY[i] = glyph.geometry.originY - 2f;
        }
        return font(role).buildTransformedPlainTextBlob(text, x, y, rotation, anchorX, anchorY);
    }

    void drawBatch(Canvas canvas, TextBlob blob, float fontSize, Paint paint) {
        if (canvas == null || blob == null || paint == null) return;
        canvas.save();
        try {
            canvas.scale(fontSize / VECTOR_SIZE, fontSize / VECTOR_SIZE);
            canvas.drawTextBlob(blob, 0, 0, paint);
        } finally {
            canvas.restore();
        }
    }

    /** 空闲录制帧只补一层，不挤掉显示中的遮罩。显示时仍同步补齐尚未准备的层。 */
    boolean canPrewarm() {
        return cachedGlow && glowMasks.canPrewarm();
    }

    boolean prewarm(SonnetTypography.Role role, TextBlob blob, WorldLyricsSettings settings) {
        int tier = settings.glowTier;
        float size = font(role).sizePx;
        for (int layer = 0; layer < TextGlow.glowLayerCount(tier); layer++) {
            if (TextGlow.glowLayerArgb(0, 0, settings.glowStrength, tier, layer) == 0) continue;
            float sigma = TextGlow.glowLayerSigma(size, settings.glowSpread, tier, layer);
            glowMasks.blob(blob, sigma, settings.glowSpread);
            if (!glowMasks.canPrewarm()) return true;
        }
        return false;
    }

    void glowBatch(Canvas canvas, TextBlob blob, SonnetTypography.Role role,
                   float fontSize, int glowRgb, int inkRgb,
                   double strength, float spread, int tier) {
        if (canvas == null || blob == null || strength <= 0.004) return;
        canvas.save();
        try {
            canvas.scale(fontSize / VECTOR_SIZE, fontSize / VECTOR_SIZE);
            if (!cachedGlow) {
                TextGlow.drawGlowBlobOn(canvas, blob, font(role).sizePx, 0, 0,
                        glowRgb, inkRgb, strength, spread, tier);
                return;
            }
            float sizePx = font(role).sizePx;
            int layers = TextGlow.glowLayerCount(tier);
            for (int layer = 0; layer < layers; layer++) {
                int argb = TextGlow.glowLayerArgb(glowRgb, inkRgb, strength, tier, layer);
                if (argb == 0) continue;
                float sigma = TextGlow.glowLayerSigma(sizePx, spread, tier, layer);
                GlowMasks.Mask mask = glowMasks.blob(blob, sigma, spread);
                if (mask != null) {
                    glowMasks.draw(canvas, mask, 0, 0, argb);
                } else {
                    canvas.drawTextBlob(blob, 0, 0, glowPaint(argb, sigma));
                }
            }
        } finally {
            canvas.restore();
        }
    }

    /** Same paint {@link TextGlow#drawGlowBlobOn} builds for a live layer (PLUS, quantized blur). */
    private static Paint glowPaint(int argb, float sigma) {
        BlendMode previous = SkijaGfx.blendMode();
        SkijaGfx.setBlendMode(BlendMode.PLUS);
        try {
            return SkijaGfx.fillBlurred(argb, sigma);
        } finally {
            SkijaGfx.setBlendMode(previous);
        }
    }

    /**
     * Pre-blurred glow coverage masks (A8, vector space), replayed with the layer color.
     *
     * <p>Equivalence: Skia's blur MaskFilter respects the CTM, so a mask blurred in local space
     * and drawn through the same transform is the same Gaussian, up to bilinear resampling.
     * At small spreads the sharp core needs live rendering. At normal and larger spreads
     * cache the inner layers too, using the same sigma quantization as SkijaGfx.</p>
     *
     * <p>Lifetime: render thread only. Recorded Pictures hold their own native ref to each
     * Image, so evicting/closing here never invalidates a picture already handed to the host.
     * Bakes are not budgeted per frame on purpose: a frame must not depend on cache warmth (a direct
     * seek reproduces the same pixels), and a cold frame costs about what every frame used to.</p>
     */
    static final class GlowMasks implements AutoCloseable {
        // 小扩散时保留实时内环，避免对窄笔画重复插值。默认扩散起允许复用 64px 字体的白芯。
        private static float minimumSigma(float spread) {
            return spread >= 1f ? 1.25f : 8f;
        }

        private static final int MAX_SIDE = 2048;
        private static final long BYTE_BUDGET = 24L << 20;
        private static final int MAX_ENTRIES = 512;

        static final class Mask {
            final Bitmap bitmap;
            final Image image;
            final float left, top;
            final int width, height;
            final Rect source;
            private Rect destination;
            private float originX, originY;

            Rect destination(float x, float y) {
                if (destination == null || originX != x || originY != y) {
                    originX = x;
                    originY = y;
                    destination = Rect.makeXYWH(x + left, y + top, width, height);
                }
                return destination;
            }

            Mask(Bitmap bitmap, Image image,
                 float left, float top, int width, int height) {
                this.bitmap = bitmap; this.image = image;
                this.left = left; this.top = top; this.width = width; this.height = height;
                this.source = Rect.makeWH(width, height);
            }

            void close() {
                image.close();
                bitmap.close();
            }
        }

        private final Map<Object, Mask> masks = new LinkedHashMap<>(64, 0.75f, true);
        private final Paint paint = new Paint().setAntiAlias(true)
                .setBlendMode(BlendMode.PLUS);
        private long bytes;
        private boolean baked;
        // 仅渲染线程使用。探测键不会插入 map，真正缓存的键只在未命中时创建。
        private final GlyphKey glyphLookup = new GlyphKey(false, "", 0);
        private final BlobKey blobLookup = new BlobKey(null, 0);

        boolean canPrewarm() {
            return !baked && masks.size() < MAX_ENTRIES && bytes <= BYTE_BUDGET - (long) MAX_SIDE * MAX_SIDE;
        }

        void beginFrame() {
            baked = false;
            if (blobMasks == 0) return;
            // A stable prefix blob is closed when it grows or the segment resets; its mask can
            // never hit again (the key holds the Java object, so identity is never reused).
            Iterator<Map.Entry<Object, Mask>> it = masks.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Object, Mask> e = it.next();
                if (e.getKey() instanceof BlobKey && ((BlobKey) e.getKey()).blob.isClosed()) {
                    forget(e.getKey(), e.getValue());
                    it.remove();
                }
            }
        }

        private int blobMasks;

        private void forget(Object key, Mask mask) {
            bytes -= (long) mask.width * mask.height;
            if (key instanceof BlobKey) blobMasks--;
            mask.close();
        }

        /** Mask of a single plain glyph string drawn at the font's (originX, originY)口径. */
        Mask glyph(CFontRenderer font, boolean thin, String text, float sigma, float spread) {
            if (sigma < minimumSigma(spread) || text == null || text.isEmpty()) return null;
            int q = quantize(sigma);
            glyphLookup.thin = thin;
            glyphLookup.text = text;
            glyphLookup.sigma = q;
            Mask cached = masks.get(glyphLookup);
            if (cached != null) return cached;
            float sigmaQ = q / 16f;
            // getGlyphBounds uses the same baseline (baselineOffset - 2) the plain draw lands on.
            float pad = (float) Math.ceil(3f * sigmaQ) + 2f + Math.max(2f, font.lineBox() * 0.25f);
            Rect ink = font.getGlyphBounds(text);
            float l, t, r, b;
            if (ink != null) {
                l = ink.getLeft(); t = ink.getTop(); r = ink.getRight(); b = ink.getBottom();
            } else {
                l = 0; t = -2f; r = (float) font.getStringWidthD(text); b = font.lineBox();
            }
            Mask made = bake(l - pad, t - pad, r + pad, b + pad, sigmaQ,
                    (canvas, blurPaint) -> font.drawPlainTextWithPaintOn(canvas, text, 0, 0, blurPaint));
            if (made != null) remember(new GlyphKey(thin, text, q), made);
            return made;
        }

        /** Mask of a whole pre-positioned blob (stable prefix), keyed by blob identity. */
        Mask blob(TextBlob blob, float sigma, float spread) {
            if (sigma < minimumSigma(spread) || blob == null || blob.isClosed()) return null;
            int q = quantize(sigma);
            blobLookup.blob = blob;
            blobLookup.sigma = q;
            Mask cached = masks.get(blobLookup);
            blobLookup.blob = null;
            if (cached != null) return cached;
            float sigmaQ = q / 16f;
            float pad = (float) Math.ceil(3f * sigmaQ) + 2f;
            Rect bounds = blob.getBounds();   // conservative, already in blob space
            if (bounds == null) return null;
            Mask made = bake(bounds.getLeft() - pad, bounds.getTop() - pad,
                    bounds.getRight() + pad, bounds.getBottom() + pad, sigmaQ,
                    (canvas, blurPaint) -> { canvas.drawTextBlob(blob, 0, 0, blurPaint); return true; });
            if (made != null) remember(new BlobKey(blob, q), made);
            return made;
        }

        void draw(Canvas canvas, Mask mask, float x, float y, int argb) {
            paint.setColor(argb);
            canvas.drawImageRect(mask.image,
                    mask.source,
                    mask.destination(x, y),
                    SamplingMode.LINEAR, paint, true);
        }

        private interface Painter {
            boolean paint(Canvas canvas, Paint blurPaint);
        }

        private Mask bake(float l, float t, float r, float b, float sigma, Painter painter) {
            int left = (int) Math.floor(l), top = (int) Math.floor(t);
            int width = (int) Math.ceil(r) - left, height = (int) Math.ceil(b) - top;
            if (width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE) return null;
            baked = true;
            Bitmap bitmap = new Bitmap();
            boolean keep = false;
            try {
                if (!bitmap.allocPixels(ImageInfo.makeA8(width, height))) return null;
                boolean drawn;
                try (Canvas canvas = new Canvas(bitmap);
                     MaskFilter blur = MaskFilter.makeBlur(
                             FilterBlurMode.NORMAL, sigma);
                     Paint blurPaint = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF).setMaskFilter(blur)) {
                    canvas.clear(0);
                    canvas.translate(-left, -top);
                    drawn = painter.paint(canvas, blurPaint);
                }
                if (!drawn) return null;
                bitmap.setImmutable();
                Image image = Image.makeRasterFromBitmap(bitmap);
                if (image == null) return null;
                keep = true;
                return new Mask(bitmap, image, left, top, width, height);
            } finally {
                if (!keep) bitmap.close();
            }
        }

        private void remember(Object key, Mask mask) {
            Mask old = masks.put(key, mask);
            if (old != null) forget(key, old);
            bytes += (long) mask.width * mask.height;
            if (key instanceof BlobKey) blobMasks++;
            Iterator<Map.Entry<Object, Mask>> it = masks.entrySet().iterator();
            while ((bytes > BYTE_BUDGET || masks.size() > MAX_ENTRIES) && it.hasNext()) {
                Map.Entry<Object, Mask> eldest = it.next();
                if (eldest.getValue() == mask) continue;
                forget(eldest.getKey(), eldest.getValue());
                it.remove();
            }
        }

        /** Same quantization as SkijaGfx.blurMask, so cached and live layers share one sigma. */
        private static int quantize(float sigma) {
            return Math.max(1, Math.round(sigma * 16f));
        }

        @Override public void close() {
            for (Mask mask : masks.values()) mask.close();
            masks.clear();
            bytes = 0;
            blobMasks = 0;
            paint.close();
        }

        private static final class GlyphKey {
            boolean thin; String text; int sigma;
            GlyphKey(boolean thin, String text, int sigma) { this.thin = thin; this.text = text; this.sigma = sigma; }
            @Override public boolean equals(Object o) {
                return o instanceof GlyphKey && ((GlyphKey) o).thin == thin && ((GlyphKey) o).sigma == sigma
                        && ((GlyphKey) o).text.equals(text);
            }
            @Override public int hashCode() { return (text.hashCode() * 31 + sigma) * 2 + (thin ? 1 : 0); }
        }

        /** Identity key: a stable-prefix blob is immutable and replaced (never mutated) on growth. */
        private static final class BlobKey {
            TextBlob blob; int sigma;
            BlobKey(TextBlob blob, int sigma) { this.blob = blob; this.sigma = sigma; }
            @Override public boolean equals(Object o) {
                return o instanceof BlobKey && ((BlobKey) o).blob == blob && ((BlobKey) o).sigma == sigma;
            }
            @Override public int hashCode() { return System.identityHashCode(blob) * 31 + sigma; }
        }
    }

    private CFontRenderer font(SonnetTypography.Role role) {
        return role == SonnetTypography.Role.DECORATION ? regular : bold;
    }

    @Override public void close() {
        glowMasks.close();
        geometry.clear();
        bold.close();
        regular.close();
    }
}

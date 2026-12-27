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
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.TextBlob;
import io.github.humbleui.types.Rect;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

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
        // 同一镜头的试排、定稿和逐字动画使用同一个字体度量。
        return geometry(text, role).width * fontSize / VECTOR_SIZE;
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

    /** 调用方已保存画布，字形的晕、墨边和填充共用同一个局部变换。 */
    static void toVectorSpace(Canvas canvas, float fontSize) {
        float scale = fontSize / VECTOR_SIZE;
        canvas.scale(scale, scale);
    }

    void drawVector(Canvas canvas, SonnetTextScene.Glyph glyph, SonnetTypography.Role role, Paint paint) {
        if (cachedInk) drawShape(canvas, glyph, role, paint, 0);
        else drawLive(canvas, glyph, role, paint);
    }

    private void drawLive(Canvas canvas, SonnetTextScene.Glyph glyph, SonnetTypography.Role role, Paint paint) {
        font(role).drawPlainTextWithPaintOn(canvas, glyph.text, glyph.geometry.originX, glyph.geometry.originY, paint);
    }

    // 旋转、缩放和色散共用局部覆盖。0 表示实心，正值表示描边宽度，不烘入颜色和透明度。
    private record StrokeKey(boolean thin, String text, float width) {}
    private record Stroke(GlowMasks.Mask mask, Rect target) {}
    private record PreparedInk(StrokeKey key, Rect target) {}
    private final Map<StrokeKey, Stroke> outlines = new LinkedHashMap<>(64, .75f, true);
    private int outlineBytes;
    private static final int OUTLINE_LIMIT = 8 * 1024 * 1024;
    private static final int STROKE_SAMPLE = 2;
    private static final int INK_SAMPLE = 3;
    boolean cachedInk = true;

    void drawStroke(Canvas canvas, SonnetTextScene.Glyph glyph, SonnetTypography.Role role, Paint paint) {
        float width = paint.getStrokeWidth();
        if (width <= 0) drawLive(canvas, glyph, role, paint);
        else drawShape(canvas, glyph, role, paint, width);
    }

    private void drawShape(Canvas canvas, SonnetTextScene.Glyph glyph, SonnetTypography.Role role,
                           Paint paint, float width) {
        StrokeKey key = new StrokeKey(role == SonnetTypography.Role.DECORATION, glyph.text, width);
        Stroke stroke = outlines.get(key);
        if (stroke == null) {
            stroke = shape(font(role), key, glyph.geometry, false);
            if (stroke == null) {
                drawLive(canvas, glyph, role, paint);
                return;
            }
            rememberShape(key, stroke);
        }
        canvas.drawImageRect(stroke.mask.image, stroke.mask.source, stroke.target, SamplingMode.LINEAR, paint, true);
    }

    private void rememberShape(StrokeKey key, Stroke stroke) {
        outlines.put(key, stroke);
        outlineBytes += stroke.mask.width * stroke.mask.height;
        while (outlineBytes > OUTLINE_LIMIT || outlines.size() > 256) {
            var iterator = outlines.values().iterator();
            var retired = iterator.next().mask;
            iterator.remove();
            outlineBytes -= retired.width * retired.height;
            retired.close();
        }
    }

    private Stroke shape(CFontRenderer font, StrokeKey key, Geometry geometry, boolean prepare) {
        Rect bounds = font.getGlyphBounds(key.text);
        if (bounds == null || key.width < 0 || key.width > 16) return null;
        int pad = 3 + (int) Math.ceil(2 * key.width);
        int left = (int) Math.floor(bounds.getLeft()) - pad;
        int top = (int) Math.floor(bounds.getTop()) - pad;
        int w = (int) Math.ceil(bounds.getRight()) + pad - left;
        int h = (int) Math.ceil(bounds.getBottom()) + pad - top;
        if (w <= 0 || h <= 0 || w > 192 || h > 192) return null;
        int sample = key.width == 0 ? INK_SAMPLE : STROKE_SAMPLE;
        Rect destination = Rect.makeXYWH(geometry.originX + left, geometry.originY + top, w, h);
        java.util.function.Predicate<Canvas> draw = target -> {
            target.scale(sample, sample);
            try (Paint ink = new Paint().setAntiAlias(true).setColor(-1)
                    .setMode(key.width == 0 ? PaintMode.FILL : PaintMode.STROKE).setStrokeWidth(key.width)) {
                return font.drawPlainTextWithPaintOn(target, key.text, -left, -top, ink);
            }
        };
        if (prepare) {
            glowMasks.planShape(new PreparedInk(key, destination), 0, 0, w * sample, h * sample, draw);
            return null;
        }
        GlowMasks.Mask mask = GlowMasks.rasterMask(0, 0, w * sample, h * sample, draw);
        return mask == null ? null : new Stroke(mask, destination);
    }

    void glowVector(Canvas canvas, SonnetTextScene.Segment segment, SonnetTextScene.Glyph glyph,
                    TextBlob blob, WorldLyricsSettings settings) {
        double strength = glyph == null ? settings.glowStrength : settings.glowStrength * glyph.alpha;
        if (strength <= 0.004) return;
        float spread = settings.glowSpread;
        int tier = settings.glowTier;
        CFontRenderer font = font(segment.box.role);
        float x = glyph == null ? 0 : glyph.geometry.originX;
        float y = glyph == null ? 0 : glyph.geometry.originY;
        if (!cachedGlow) {
            if (blob == null) {
                TextGlow.drawGlowOn(canvas, font, glyph.text, x, y,
                        segment.glowRgb, segment.bodyRgb, strength, spread, tier);
            } else {
                TextGlow.drawGlowBlobOn(canvas, blob, font.sizePx, x, y,
                        segment.glowRgb, segment.bodyRgb, strength, spread, tier);
            }
            return;
        }
        int layers = TextGlow.glowLayerCount(tier);
        for (int layer = 0; layer < layers; layer++) {
            int argb = TextGlow.glowLayerArgb(segment.glowRgb, segment.bodyRgb, strength, tier, layer);
            if (argb == 0) continue;
            float sigma = TextGlow.glowLayerSigma(font.sizePx, spread, tier, layer);
            GlowMasks.Mask mask = blob != null ? glowMasks.blob(blob, sigma, spread)
                    : glowMasks.glyph(font, false, glyph.text, sigma, spread);
            if (mask != null) glowMasks.draw(canvas, mask, x, y, argb);
            else if (blob != null) canvas.drawTextBlob(blob, x, y, glowPaint(argb, sigma));
            else drawLiveGlowLayer(canvas, font, glyph.text, x, y, argb, sigma);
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
        glowMasks.beginFrame(this);
    }

    void cancelPrewarm() {
        glowMasks.cancelPrewarm();
    }

    void closeBatch(TextBlob blob) {
        blob.close();
        glowMasks.retiredBlob = true;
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

    /** 每个空闲帧只交接一个字或一个稳定前缀。显示时仍同步补齐尚未准备的层。 */
    boolean canPrewarm() {
        return cachedGlow && glowMasks.canPrewarm();
    }

    boolean prewarm(SonnetTypography.Role role, TextBlob blob, WorldLyricsSettings settings) {
        return prewarmLayer(font(role), blob, null, settings);
    }

    boolean prewarmGlyph(String text, WorldLyricsSettings settings) {
        return prewarmLayer(bold, null, text, settings);
    }

    /** 仅使用后台已交付的 A8 图像。提前绘制文字本体会改变 Skia 子像素字形缓存。 */
    void uploadPreparedGlow(Canvas canvas, String text, WorldLyricsSettings settings) {
        for (int i = 0; i < TextGlow.glowLayerCount(settings.glowTier); i++) {
            float sigma = TextGlow.glowLayerSigma(bold.sizePx, settings.glowSpread, settings.glowTier, i);
            GlowMasks.Mask mask = glowMasks.findGlyph(false, text, sigma);
            if (mask != null) glowMasks.draw(canvas, mask, 0, 0, 0x80ffffff);
        }
    }

    private boolean prewarmLayer(CFontRenderer font, TextBlob blob, String text, WorldLyricsSettings settings) {
        if (!glowMasks.canPrewarm()) return false;
        int tier = settings.glowTier;
        float size = font.sizePx;
        glowMasks.preparing = true;
        try {
            for (int layer = 0; layer < TextGlow.glowLayerCount(tier); layer++) {
                if (TextGlow.glowLayerArgb(0, 0, settings.glowStrength, tier, layer) == 0) continue;
                float sigma = TextGlow.glowLayerSigma(size, settings.glowSpread, tier, layer);
                if (blob == null) glowMasks.glyph(font, false, text, sigma, settings.glowSpread);
                else glowMasks.blob(blob, sigma, settings.glowSpread);
            }
            if (cachedInk && blob == null && text != null && !text.isEmpty()) {
                StrokeKey key = new StrokeKey(false, text, 0);
                if (!outlines.containsKey(key)) shape(font, key, geometry(text, SonnetTypography.Role.SUPPORT), true);
            }
            return glowMasks.submit();
        } finally {
            glowMasks.preparing = false;
            glowMasks.clearDraft();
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
     * <p>The render thread owns this cache. Recorded Pictures retain the referenced Images.
     * Speculation uses an isolated raster job and publishes bytes only. A live miss always uses
     * the same full-resolution blur without waiting for that job.</p>
     */
    static final class GlowMasks implements AutoCloseable {
        // 小扩散时保留实时内环，避免对窄笔画重复插值。默认扩散起允许复用 64px 字体的白芯。
        private static float minimumSigma(float spread) {
            return spread >= 1f ? 1.25f : 8f;
        }

        private static final int MAX_SIDE = 2048;
        private static final long BYTE_BUDGET = 24L << 20;
        private static final int MAX_ENTRIES = 512;
        private static final int KEEP_RECENT_FRAMES = 24;
        private static final int MAX_PREWARM_EVICTIONS = 8;

        // 工作线程独占 CPU 位图与画布。只回放已经封口的文字指令，没有宿主、字体缓存或 GPU。
        // 不替换排队任务，确保每个被接收的 Picture 都有唯一的关闭者。
        private static final ThreadPoolExecutor RASTER = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1), task -> {
                    Thread thread = new Thread(task, "Muonium-SonnetMask");
                    thread.setDaemon(true);
                    thread.setPriority(Thread.MIN_PRIORITY);
                    return thread;
                });
        static { RASTER.allowCoreThreadTimeOut(true); }

        private record Layer(Object key, Picture picture, int left, int top, int w, int h) {
            Mask raster() {
                return rasterMask(left, top, w, h, canvas -> {
                    canvas.drawPicture(picture);
                    return true;
                });
            }
        }

        private static final class Batch implements Runnable {
            // Up to four glow resolutions and one uncolored fill. A single handoff still owns every layer.
            final Layer[] layers = new Layer[5];
            final CompletableFuture<Mask[]> result = new CompletableFuture<>();
            int count, bytes;

            @Override public void run() {
                Mask[] ready = new Mask[count];
                try {
                    for (int i = 0; i < count && !result.isCancelled(); i++) {
                        ready[i] = layers[i].raster();
                    }
                    // complete 与 cancel 只有一方成功。交接后工作线程不再读写这些原生对象。
                    if (result.complete(ready)) ready = null;
                } catch (RuntimeException | LinkageError failure) {
                    result.completeExceptionally(failure);
                } finally {
                    if (ready != null) closeRemaining(ready);
                    closePictures();
                }
            }

            static void closeRemaining(Mask[] ready) {
                for (Mask mask : ready) if (mask != null) mask.close();
            }

            void closePictures() {
                for (int i = 0; i < count; i++) layers[i].picture.close();
            }
        }

        private boolean preparing, workerFailed;
        private Batch draft, pending;

        private void planShape(Object key, int left, int top, int width, int height,
                               java.util.function.Predicate<Canvas> draw) {
            if (draft == null) draft = new Batch();
            if (draft.count == draft.layers.length || draft.bytes + width * height > MAX_SIDE * MAX_SIDE) return;
            try (PictureRecorder recorder = new PictureRecorder()) {
                Canvas canvas = recorder.beginRecording(Rect.makeWH(width, height));
                if (!draw.test(canvas)) return;
                Picture picture = recorder.finishRecordingAsPicture();
                draft.layers[draft.count++] = new Layer(key, picture, left, top, width, height);
                draft.bytes += width * height;
            }
        }

        private void plan(Object key, int left, int top, int width, int height, float sigma, Painter painter) {
            if (draft == null) draft = new Batch();
            if (draft.count == draft.layers.length || draft.bytes + width * height > MAX_SIDE * MAX_SIDE) return;
            for (int i = 0; i < draft.count; i++) if (draft.layers[i].key.equals(key)) return;
            try (PictureRecorder recorder = new PictureRecorder();
                 MaskFilter blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, sigma);
                 Paint p = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF).setMaskFilter(blur)) {
                Canvas canvas = recorder.beginRecording(Rect.makeWH(width, height));
                canvas.translate(-left, -top);
                if (!painter.paint(canvas, p)) return;
                Picture picture = recorder.finishRecordingAsPicture();
                draft.layers[draft.count++] = new Layer(key, picture, left, top, width, height);
                draft.bytes += width * height;
            }
        }

        private boolean submit() {
            if (draft == null || draft.count == 0) return false;
            if (!canFit(draft)) {
                retryFrame = frame + 8;
                return false;
            }
            try {
                RASTER.execute(draft);
                pending = draft;
                draft = null;
            } catch (RejectedExecutionException busy) {
                // 上一个字体/世界尚在退出。本帧不再录制其他预热工作。
                baked = true;
            }
            return true;
        }

        private void clearDraft() {
            if (draft != null) draft.closePictures();
            draft = null;
        }

        void cancelPrewarm() {
            if (pending == null) return;
            var result = pending.result;
            pending = null;
            if (!result.cancel(false) && !result.isCompletedExceptionally()) {
                Batch.closeRemaining(result.getNow(null));
            }
        }

        // 长歌会填满缓存。按访问顺序预估本批最多会挤掉哪些条目，不提前移除，
        // 不驱逐最近用过的字。工作期间可能有正式未命中，接收时再检查一次。
        private boolean canFit(Batch batch) {
            long excess = bytes + batch.bytes - BYTE_BUDGET;
            int slots = masks.size() + batch.count - MAX_ENTRIES;
            if (excess <= 0 && slots <= 0) return true;
            int remaining = MAX_PREWARM_EVICTIONS;
            for (Mask mask : masks.values()) {
                if (frame - mask.lastUse < KEEP_RECENT_FRAMES) return false;
                excess -= (long) mask.width * mask.height;
                if (--slots <= 0 && excess <= 0) return true;
                if (--remaining == 0) break;
            }
            return false;
        }

        private void collect(SonnetTextFonts owner) {
            if (pending == null || !pending.result.isDone()) return;
            Batch batch = pending;
            pending = null;
            Mask[] ready;
            try {
                ready = batch.result.getNow(null);
            } catch (java.util.concurrent.CompletionException failure) {
                workerFailed = true;
                System.err.println("[MuoniumPlayer] 商籁遮罩预热失败，保留按需烘焙 " + failure.getCause());
                return;
            }
            try {
                if (!canFit(batch)) {
                    retryFrame = frame + 8;
                    return;
                }
                for (int i = 0; i < batch.count; i++) {
                    Object key = batch.layers[i].key;
                    if (ready[i] == null || key instanceof BlobKey prefix && prefix.blob.isClosed()
                            || masks.containsKey(key)) continue;
                    if (key instanceof PreparedInk ink) {
                        if (owner.outlines.containsKey(ink.key)) continue;
                        owner.rememberShape(ink.key, new Stroke(ready[i], ink.target));
                    } else remember(key, ready[i]);
                    ready[i] = null;
                }
            } finally {
                Batch.closeRemaining(ready);
            }
        }

        static final class Mask {
            final Bitmap bitmap;
            final Image image;
            final float left, top;
            final int width, height;
            final Rect source;
            private long lastUse;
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
        private long bytes, frame, retryFrame;
        private boolean baked, retiredBlob;
        // 仅渲染线程使用。探测键不会插入 map，真正缓存的键只在未命中时创建。
        private final GlyphKey glyphLookup = new GlyphKey(false, "", 0);
        private final BlobKey blobLookup = new BlobKey(null, 0);

        boolean canPrewarm() {
            return !baked && !workerFailed && pending == null && frame >= retryFrame;
        }

        void beginFrame(SonnetTextFonts owner) {
            frame++;
            baked = false;
            collect(owner);
            if (!retiredBlob) return;
            retiredBlob = false;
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

        private Mask findGlyph(boolean thin, String text, float sigma) {
            glyphLookup.thin = thin;
            glyphLookup.text = text;
            glyphLookup.sigma = quantize(sigma);
            return lookup(glyphLookup);
        }

        /** Mask of a single plain glyph string drawn at the font's (originX, originY)口径. */
        Mask glyph(CFontRenderer font, boolean thin, String text, float sigma, float spread) {
            if (sigma < minimumSigma(spread) || text == null || text.isEmpty()) return null;
            Mask cached = findGlyph(thin, text, sigma);
            if (cached != null) return cached;
            int q = glyphLookup.sigma;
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
            GlyphKey key = new GlyphKey(thin, text, q);
            Mask made = bake(key, l - pad, t - pad, r + pad, b + pad, sigmaQ,
                    (canvas, blurPaint) -> font.drawPlainTextWithPaintOn(canvas, text, 0, 0, blurPaint));
            if (made != null) remember(key, made);
            return made;
        }

        /** Mask of a whole pre-positioned blob (stable prefix), keyed by blob identity. */
        Mask blob(TextBlob blob, float sigma, float spread) {
            if (sigma < minimumSigma(spread) || blob == null || blob.isClosed()) return null;
            int q = quantize(sigma);
            blobLookup.blob = blob;
            blobLookup.sigma = q;
            Mask cached = lookup(blobLookup);
            blobLookup.blob = null;
            if (cached != null) return cached;
            float sigmaQ = q / 16f;
            float pad = (float) Math.ceil(3f * sigmaQ) + 2f;
            Rect bounds = blob.getBounds();   // conservative, already in blob space
            if (bounds == null) return null;
            BlobKey key = new BlobKey(blob, q);
            Mask made = bake(key, bounds.getLeft() - pad, bounds.getTop() - pad,
                    bounds.getRight() + pad, bounds.getBottom() + pad, sigmaQ,
                    (canvas, blurPaint) -> { canvas.drawTextBlob(blob, 0, 0, blurPaint); return true; });
            if (made != null) remember(key, made);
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

        private Mask bake(Object key, float l, float t, float r, float b, float sigma, Painter painter) {
            int left = (int) Math.floor(l), top = (int) Math.floor(t);
            int width = (int) Math.ceil(r) - left, height = (int) Math.ceil(b) - top;
            if (width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE) return null;
            if (preparing) {
                plan(key, left, top, width, height, sigma, painter);
                return null;
            }
            baked = true;
            return rasterMask(left, top, width, height, canvas -> {
                try (MaskFilter blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, sigma);
                     Paint blurPaint = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF).setMaskFilter(blur)) {
                    canvas.translate(-left, -top);
                    return painter.paint(canvas, blurPaint);
                }
            });
        }

        // 两条路径都从不可变 CPU 位图构造图像。无需把每层 A8 读回 Java 数组再拷回 Skia。
        private static Mask rasterMask(int left, int top, int width, int height,
                                       java.util.function.Predicate<Canvas> draw) {
            Bitmap bitmap = new Bitmap();
            boolean keep = false;
            try {
                if (!bitmap.allocPixels(ImageInfo.makeA8(width, height))) return null;
                try (Canvas canvas = new Canvas(bitmap)) {
                    canvas.clear(0);
                    if (!draw.test(canvas)) return null;
                }
                bitmap.setImmutable();
                Image image = Image.makeRasterFromBitmap(bitmap);
                if (image == null) return null;
                keep = true;
                return new Mask(bitmap, image, left, top, width, height);
            } finally {
                if (!keep) bitmap.close();
            }
        }

        private Mask lookup(Object key) {
            Mask mask = masks.get(key);
            if (mask != null) mask.lastUse = frame;
            return mask;
        }

        private void remember(Object key, Mask mask) {
            mask.lastUse = frame;
            Mask old = masks.put(key, mask);
            if (old != null) forget(key, old);
            bytes += (long) mask.width * mask.height;
            if (key instanceof BlobKey) blobMasks++;
            if (bytes <= BYTE_BUDGET && masks.size() <= MAX_ENTRIES) return;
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
            cancelPrewarm();
            clearDraft();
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
        for (Stroke stroke : outlines.values()) stroke.mask.close();
        outlines.clear();
        outlineBytes = 0;
        geometry.clear();
        bold.close();
        regular.close();
    }
}

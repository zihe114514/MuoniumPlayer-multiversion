package com.muoniumplayer.core.rendering.font;

import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.render.skija.SkijaTrailRenderer;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static com.muoniumplayer.core.rendering.font.TextGlow.*;

/**
 * Render-thread only. The host hands us an already active Ganesh target. All intermediate
 * masks stay on that device. The output uses the same straight-alpha pass as a lyric Picture.
 */
public record GpuTextGlow(CFontRenderer font, String text, int width, int height, int inset,
                          float spread, float strength, int rgb, boolean row, int inkRgb, int tier) {
    public GpuTextGlow(CFontRenderer font, String text, int width, int height, int inset,
                       float spread, float strength, int rgb, boolean row) {
        this(font, text, width, height, inset, spread, strength, rgb, row, 0, GLOW_TIER_ULTRA);
    }

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("muonium.lyrics3d.gpuGlow"));
    private static boolean failed;

    public static boolean enabled() { return ENABLED && !failed; }

    public static void disable(Throwable cause) {
        if (!failed) System.err.println("[MuoniumPlayer] 歌词辉光回退 CPU 烘焙: " + cause);
        failed = true;
    }

    // Radius, layout and transfer function come from the same constants as the raster reference.
    private enum Pass {
        BRIGHT("""
            uniform shader maskImage;
            uniform float2 threshold;
            half4 main(float2 p) {
                float a = maskImage.eval(p).a;
                float t = threshold.x, k = threshold.y;
                float soft = k * clamp(a - t + k, 0.0, 2.0 * k);
                float v = max(max(a - t, 0.0), soft * soft / (4.0 * k + 0.0001));
                return half4(pow(v, 2.2));
            }
            """),
        // The historical tent kernel counts the upper-right and lower-left samples twice.
        UP("""
            uniform shader fine;
            uniform shader coarse;
            uniform float4 params;
            half4 main(float2 p) {
                float2 d = params.xy, q = p * d;
                float2 dx = float2(d.x, 0), dy = float2(0, d.y);
                float c = coarse.eval(q).r;
                if (params.w > 0.5) {
                    c = (4.0 * c + coarse.eval(q-dx).r + coarse.eval(q+dx).r
                        + 3.0 * (coarse.eval(q+dx-dy).r + coarse.eval(q-dx+dy).r)
                        + 2.0 * (coarse.eval(q-d).r + coarse.eval(q+d).r)) / 12.0;
                }
                return half4(fine.eval(p).r + params.z * c);
            }
            """),
        ROW("""
            uniform shader glow;
            uniform float4 tint;
            uniform float whiten;
            half4 main(float2 p) {
                float c = 1.0 - exp(-max(0.0, glow.eval(p * 0.5).r) * tint.a);
                float v = max(0.0, (c - 0.35) / 0.65);
                float3 rgb = mix(tint.rgb, float3(1.0), v * v * whiten);
                return half4(rgb * c, c);
            }
            """),
        GLYPH("""
            uniform shader wide;
            uniform shader outerLight;
            uniform shader innerLight;
            uniform shader core;
            uniform float4 ratios;
            uniform float4 c0;
            uniform float4 c1;
            uniform float4 c2;
            uniform float4 c3;
            half4 main(float2 p) {
                float3 light = float3(wide.eval(p * ratios.xy).r, outerLight.eval(p * ratios.zw).r,
                                     innerLight.eval(p * ratios.xy).r);
                light = pow(max(light, float3(0.0)), float3(1.0 / 2.2));
                float3 rgb = c0.rgb * light.r + c1.rgb * light.g + c2.rgb * light.b + c3.rgb * core.eval(p).r;
                if (c0.a > 0.5) return half4(rgb, 1.0);
                float n = fract(52.9829189 * fract(dot(floor(p), float2(0.06711056, 0.00583715))));
                rgb = max(rgb + (n - 0.5) / 255.0, float3(0.0));
                float a = max(rgb.r, max(rgb.g, rgb.b));
                if (a < 0.001) return half4(0);
                return half4(rgb / max(1.0, a), min(1.0, a));
            }
            """);

        final String source;
        RuntimeEffect effect;
        Pass(String source) { this.source = source; }
        RuntimeEffect effect() {
            if (effect == null) effect = RuntimeEffect.makeForShader(source);
            return effect;
        }
    }

    public static void release() {
        releaseGlFields();
        for (Pass pass : Pass.values()) {
            if (pass.effect != null) pass.effect.close();
            pass.effect = null;
        }
        failed = false;
    }

    // Standard/High use the same sigmas and tints as the raster reference. Blur the shared
    // coverage image on the device instead of asking the font scaler for each blurred glyph.
    private static final BlurCache BLURS = new BlurCache();

    /** Filter objects are never passed between the window and the private WGL thread. */
    private static final class BlurCache implements AutoCloseable {
        private final LinkedHashMap<Float, ImageFilter> filters = new LinkedHashMap<>(16, .75f, true);

        ImageFilter get(float sigma, FilterTileMode mode) {
            // Both callers pass positive sigmas. CLAMP and DECAL have different edge pixels.
            Float key = mode == FilterTileMode.CLAMP ? -sigma : sigma;
            ImageFilter filter = filters.get(key);
            if (filter != null) return filter;
            if (filters.size() >= 16) {
                var it = filters.values().iterator();
                it.next().close();
                it.remove();
            }
            filter = ImageFilter.makeBlur(sigma, sigma, mode);
            filters.put(key, filter);
            return filter;
        }

        @Override public void close() {
            for (ImageFilter filter : filters.values()) filter.close();
            filters.clear();
        }
    }

    private void drawLayers(Canvas canvas, Image mask, boolean cache) {
        int save = canvas.save();
        try {
            canvas.clipRect(Rect.makeWH(width, height));
            canvas.clear(0);
            for (int layer = 0; layer < glowLayerCount(tier); layer++) {
                int color = glowLayerArgb(rgb, inkRgb, strength, tier, layer);
                if (color == 0) continue;
                float sigma = glowLayerSigma(font.sizePx, spread, tier, layer);
                try (ColorFilter tint = ColorFilter.makeBlend(color, BlendMode.SRC_IN);
                     ImageFilter local = cache ? null : ImageFilter.makeBlur(sigma, sigma, FilterTileMode.DECAL);
                     Paint p = new Paint().setColorFilter(tint).setImageFilter(cache ? BLURS.get(sigma, FilterTileMode.DECAL) : local)
                             .setBlendMode(BlendMode.PLUS)) {
                    canvas.drawImage(mask, 0, 0, p);
                }
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    // Only the window's current DirectContext can reuse coverage. Tint, strength and
    // dithering remain live. Never sample a retained image from another device.
    private record FieldKey(CFontRenderer font, long revision, String text, int w, int h,
                            int inset, float spread, boolean row, boolean bloom) {
        // 首格查找和换色命中都在渲染线程，避免在第一次烘焙时引导 record 的动态方法。
        @Override public int hashCode() {
            int key = (System.identityHashCode(font) * 31 + Long.hashCode(revision)) * 31 + text.hashCode();
            key = ((key * 31 + w) * 31 + h) * 31 + inset;
            return (key * 31 + Float.floatToIntBits(spread)) * 4 + (row ? 2 : 0) + (bloom ? 1 : 0);
        }
        @Override public boolean equals(Object other) {
            return other instanceof FieldKey k && font == k.font && revision == k.revision
                    && w == k.w && h == k.h && inset == k.inset && row == k.row && bloom == k.bloom
                    && Float.compare(spread, k.spread) == 0 && text.equals(k.text);
        }
    }
    private static final LinkedHashMap<FieldKey, Layer[]> WINDOW_FIELDS = new LinkedHashMap<>(32, .75f, true);
    private static DirectContext fieldOwner;
    private static final long FIELD_BYTES = 24L << 20;
    private static long retainedBytes, lastFieldNanos;
    private static FirstGlyph first;

    // Only the first window glyph pays for cold shader and blur setup. Never retain a page or its UVs.
    private static final class FirstGlyph {
        final FieldKey key;
        final Frame frame;
        final long started = System.nanoTime();
        Layer mask, bright;
        Layer[] levels, resolved;
        Layer intermediate;
        int pyramidStep;

        FirstGlyph(FieldKey key, DirectContext context) {
            this.key = key;
            frame = new Frame(context, true);
        }
    }

    private static void discardFirstIfDifferent(FieldKey key, DirectContext context) {
        if (first != null && (first.frame.context != context || !first.key.equals(key))) clearFirst();
    }

    private static void clearFirst() {
        if (first != null) first.frame.close();
        first = null;
    }

    private FieldKey fieldKey(int w, int h, boolean bloom) {
        return new FieldKey(font, font.metricsRevision(), text, w, h, inset, bloom ? spread : 0, row, bloom);
    }

    public record Tint(float strength, int rgb) {}

    /** Only a sealed picture and scalars leave the font's owner. */
    public record Recording(Picture picture, int width, int height, float scale) implements AutoCloseable {
        @Override public void close() { picture.close(); }
    }

    public Recording recordMask() {
        try (PictureRecorder recorder = new PictureRecorder()) {
            Canvas canvas = recorder.beginRecording(Rect.makeWH(width, height));
            drawMask(canvas);
            return new Recording(recorder.finishRecordingAsPicture(), width, height, blurScale());
        }
    }

    /** All resources in this object belong exclusively to the private GL context. */
    public static final class Baker implements AutoCloseable {
        private final RuntimeEffect[] effects = new RuntimeEffect[Pass.values().length];
        private final BlurCache filters = new BlurCache();

        public void draw(DirectContext context, Recording recording, Tint[] tints, Surface[] outputs) {
            int w = recording.width, h = recording.height;
            try (Frame frame = new Frame(context, filters, effects)) {
                Layer mask;
                try (Surface input = Surface.makeRenderTarget(context, true, ImageInfo.makeN32Premul(w, h))) {
                    Canvas canvas = input.getCanvas();
                    canvas.clear(0);
                    canvas.drawPicture(recording.picture);
                    mask = frame.snapshot(input, w, h);
                }
                Layer[] levels = downsample(frame, bright(frame, mask, false), recording.scale, false);
                Layer[] layers = upsample(frame, mask, levels, recording.scale, false, 0);
                for (int i = 0; i < tints.length; i++) {
                    Tint color = tints[i];
                    tint(frame, outputs[i].getCanvas(), w, h, layers, false, color.strength, color.rgb);
                }
            }
        }

        @Override public void close() {
            filters.close();
            for (RuntimeEffect effect : effects) if (effect != null) effect.close();
        }
    }

    /** Called on the render thread with the window's current GL or Vulkan context. */
    public boolean prepareFirstGlyph(DirectContext context) {
        if (row || tier != GLOW_TIER_ULTRA || width > 384 || height > 384) return false;
        FieldKey key = fieldKey(width, height, true);
        discardFirstIfDifferent(key, context);
        bindWindow(context);
        if (WINDOW_FIELDS.containsKey(key)) return false;
        if (first == null) first = new FirstGlyph(key, context);
        try {
            if (first.bright != null && SkijaTrailRenderer.isVulkanWindow(context)) {
                if (first.resolved != null) return false;
                stepPyramid(first);
            } else if (!prepareLayer(first)) return false;
            context.flush();
            if (!context.submit(false)) throw new IllegalStateException("GPU glyph warmup submission failed");
            return true;
        } catch (RuntimeException | Error failure) {
            clearFirst();
            throw failure;
        }
    }

    private boolean prepareLayer(FirstGlyph glyph) {
        Frame frame = glyph.frame;
        if (glyph.mask == null) glyph.mask = mask(frame, width, height);
        else if (glyph.bright == null) glyph.bright = bright(frame, glyph.mask, false);
        else if (glyph.levels == null) glyph.levels = downsample(frame, glyph.bright, blurScale(), false);
        else return false;
        return true;
    }

    /** A Vulkan driver can compile a separate pipeline for each blur. Keep at most one
     * pyramid level per idle frame. A visible miss consumes this exact partial result. */
    private void stepPyramid(FirstGlyph glyph) {
        Frame frame = glyph.frame;
        float k = blurScale();
        int step = glyph.pyramidStep++;
        if (step == 0) {
            glyph.levels = new Layer[3];
            glyph.intermediate = frame.blurAndDrop(glyph.bright, BLOOM_SIGMA_PRE * k);
        } else if (step <= 3) {
            glyph.intermediate = downLevel(frame, glyph.intermediate, k, false, step - 1);
            glyph.levels[step - 1] = glyph.intermediate;
        } else if (step <= 5) {
            int i = 5 - step;
            glyph.intermediate = upLevel(frame, glyph.levels[i], glyph.intermediate, k, false, 1f, i);
        } else {
            Layer core = frame.blurAndDrop(glyph.mask, BLOOM_SIGMA_CORE * k);
            glyph.resolved = new Layer[]{glyph.intermediate, glyph.levels[2], glyph.levels[0], core};
        }
    }

    /** Window-local programs also cover immediate playback when there is no future line to queue. */
    public final class Primer implements AutoCloseable {
        private final FirstGlyph partial;
        private Layer[] fields;

        public Primer(DirectContext context) {
            partial = new FirstGlyph(fieldKey(width, height, true), context);
        }

        public boolean step(Surface target) {
            Frame frame = partial.frame;
            boolean last = fields != null;
            if (last) tint(frame, target.getCanvas(), width, height, fields, false, strength, rgb);
            else if (!prepareLayer(partial)) fields = coverage(frame, width, height, partial);
            frame.context.flush();
            if (!frame.context.submit(false)) throw new IllegalStateException("Cannot prepare window glow");
            return last;
        }

        @Override public void close() { partial.frame.close(); }
    }

    private static void bindWindow(DirectContext context) {
        if (fieldOwner == context) return;
        if (fieldOwner != null) releaseGlFields();
        fieldOwner = context;
    }

    /** Shared frame/font invalidation hook. Also releases the active Vulkan window's fields. */
    public static void releaseGlFields() {
        clearFirst();
        for (Layer[] layers : WINDOW_FIELDS.values()) for (Layer layer : layers) layer.close();
        WINDOW_FIELDS.clear();
        BLURS.close();
        fieldOwner = null;
        retainedBytes = 0;
    }

    public static void releaseIdleGlFields(long nowNanos) {
        if (first != null && nowNanos - first.started > 1_000_000_000L) clearFirst();
        if (retainedBytes > 0 && nowNanos - lastFieldNanos > 30_000_000_000L) releaseGlFields();
    }

    public void drawGl(DirectContext context, Surface output) {
        draw(context, output, true);
    }

    public void draw(DirectContext context, Surface output) {
        draw(context, output, SkijaTrailRenderer.isVulkanWindow(context));
    }

    private void draw(DirectContext context, Surface output, boolean cache) {
        if (cache) bindWindow(context);
        int w = row ? width * 2 : width, h = row ? height * 2 : height;
        boolean bloom = row || tier == GLOW_TIER_ULTRA;
        FieldKey key = cache ? fieldKey(w, h, bloom) : null;
        FirstGlyph prepared = null;
        if (cache && first != null) {
            discardFirstIfDifferent(key, context);
            prepared = first;
            first = null;
        }
        try (Frame frame = prepared == null ? new Frame(context, cache) : prepared.frame) {
            Layer[] layers = cache ? WINDOW_FIELDS.get(key) : null;
            boolean missing = layers == null;
            if (missing) layers = coverage(frame, w, h, prepared);
            if (bloom) tint(frame, output.getCanvas(), w, h, layers, row, strength, rgb);
            else drawLayers(output.getCanvas(), layers[0].image, cache);
            if (cache) {
                lastFieldNanos = System.nanoTime();
                if (missing) retain(key, layers, frame);
            }
        }
    }

    private static long sizeOf(Layer[] layers, boolean bloom) {
        long bytes = 0;
        for (Layer layer : layers) bytes += (long) layer.w * layer.h * (bloom ? 8 : 4);
        return bytes;
    }

    private static void retain(FieldKey key, Layer[] layers, Frame frame) {
        // 绘光淡出、当前行和下一行会同时换色。仅窗口 Vulkan 的 Ultra 字形按需多留无色场。
        int extra = key.bloom && !key.row && SkijaTrailRenderer.isVulkanWindow(frame.context)
                ? LyricGlyphAtlas.huiguangReservePages() : 0;
        long limit = FIELD_BYTES + extra * (8L << 20);
        long bytes = sizeOf(layers, key.bloom);
        if (bytes > limit) return;
        var it = WINDOW_FIELDS.entrySet().iterator();
        while ((retainedBytes + bytes > limit || WINDOW_FIELDS.size() >= 64 + 18 * extra) && it.hasNext()) {
            var eldest = it.next();
            retainedBytes -= sizeOf(eldest.getValue(), eldest.getKey().bloom);
            for (Layer layer : eldest.getValue()) layer.close();
            it.remove();
        }
        WINDOW_FIELDS.put(key, layers);
        for (Layer layer : layers) frame.layers.remove(layer);
        retainedBytes += bytes;
    }

    private Layer mask(Frame frame, int w, int h) {
        try (Surface surface = Surface.makeRenderTarget(frame.context, true, ImageInfo.makeN32Premul(w, h))) {
            Canvas c = surface.getCanvas();
            c.clear(0);
            drawMask(c);
            return frame.snapshot(surface, w, h);
        }
    }

    private void drawMask(Canvas canvas) {
        font.drawGlyphsOn(canvas, text, inset, inset + 2f, 0xffffffff, 255, 0f, null);
    }

    private float blurScale() {
        return font.sizePx / 50f * Math.max(.05f, spread);
    }

    private static Layer bright(Frame frame, Layer mask, boolean row) {
        Layer bright = frame.run(mask.w, mask.h, Pass.BRIGHT, new float[]{BLOOM_THRESH, BLOOM_KNEE}, mask);
        if (row) frame.drop(mask);
        return bright;
    }

    private static Layer[] downsample(Frame frame, Layer bright, float k, boolean row) {
        Layer current = frame.blurAndDrop(bright, BLOOM_SIGMA_PRE * k);
        int count = row ? ROW_GLOW_LEVELS : 3;
        while (row && count > 1 && (Math.min(bright.w, bright.h) >> count) < 2) count--;
        Layer[] levels = new Layer[count];
        for (int i = 0; i < count; i++) {
            current = downLevel(frame, current, k, row, i);
            levels[i] = current;
        }
        return levels;
    }

    private static Layer downLevel(Frame frame, Layer current, float k, boolean row, int i) {
        float sigma = row || i == 0 ? BLOOM_SIGMA_M1 : i == 1 ? BLOOM_SIGMA_M2 : BLOOM_SIGMA_M3;
        Layer down = frame.down(current);
        if (i == 0) frame.drop(current);
        return frame.blurAndDrop(down, sigma * k);
    }

    private Layer[] coverage(Frame frame, int w, int h, FirstGlyph prepared) {
        if (prepared != null && prepared.pyramidStep != 0) {
            while (prepared.resolved == null) stepPyramid(prepared);
            return prepared.resolved;
        }
        Layer mask = prepared == null ? mask(frame, w, h) : prepared.mask;
        if (!row && tier != GLOW_TIER_ULTRA) return new Layer[]{mask};
        Layer[] levels = prepared == null ? null : prepared.levels;
        float k = blurScale();
        if (levels == null) {
            Layer bright = prepared != null && prepared.bright != null ? prepared.bright : bright(frame, mask, row);
            levels = downsample(frame, bright, k, row);
        }
        return upsample(frame, mask, levels, k, row, spread);
    }

    private static Layer[] upsample(Frame frame, Layer mask, Layer[] levels, float k, boolean row, float spread) {
        int count = levels.length;
        Layer current = levels[count - 1];
        float gain = row ? ROW_GLOW_GAIN_BASE + Math.min(1f, Math.max(0f, spread)) * ROW_GLOW_GAIN_SPREAD : 1f;
        for (int i = count - 2; i >= 0; i--) {
            current = upLevel(frame, levels[i], current, k, row, gain, i);
        }
        if (row) return new Layer[]{current};
        Layer core = frame.blurAndDrop(mask, BLOOM_SIGMA_CORE * k);
        return new Layer[]{current, levels[2], levels[0], core};
    }

    private static Layer upLevel(Frame frame, Layer fine, Layer coarse, float k, boolean row, float gain, int i) {
        Layer result = frame.run(fine.w, fine.h, Pass.UP, new float[]{
                (float) coarse.w / fine.w, (float) coarse.h / fine.h, gain, row ? 1 : 0}, fine, coarse);
        // GLYPH still needs levels 0 and 2 for the inner and outer rings.
        if (row || i != 0) frame.drop(fine);
        if (row || i != 1) frame.drop(coarse);
        return row ? result : frame.blurAndDrop(result, (i == 1 ? BLOOM_SIGMA_UP1 : BLOOM_SIGMA_UP2) * k);
    }

    private static void tint(Frame frame, Canvas canvas, int w, int h, Layer[] layers,
                             boolean row, float strength, int rgb) {
        Layer current = layers[0];
        float r = (rgb >> 16 & 255) / 255f, g = (rgb >> 8 & 255) / 255f, b = (rgb & 255) / 255f;
        float power = Math.min(1f, Math.max(0f, strength));
        if (row) {
            Layer resolved = frame.run(w, h, Pass.ROW, new float[]{
                    r, g, b, power * ROW_GLOW_EXPOSURE, ROW_GLOW_WHITEN}, current);
            frame.blit(canvas, resolved, w / 2, h / 2);
        } else {
            boolean basis = rgb == BLOOM_BASIS;
            float[][] tints = basis ? BASIS : bloomTints(r, g, b);
            float[] gains = {BLOOM_GAIN_WIDE, BLOOM_GAIN_OUTER, BLOOM_GAIN_INNER, BLOOM_GAIN_CORE};
            float[] uniforms = new float[20];
            uniforms[0] = (float) current.w / w;
            uniforms[1] = (float) current.h / h;
            uniforms[2] = (float) layers[1].w / w;
            uniforms[3] = (float) layers[1].h / h;
            if (basis) {
                power = 1;
                uniforms[7] = 1;
            }
            for (int i = 0; i < 4; i++)
                for (int j = 0; j < 3; j++) uniforms[4 + i * 4 + j] = tints[i][j] * gains[i] * power;
            frame.shade(canvas, w, h, Pass.GLYPH, uniforms, layers);
        }
    }

    /** The cached sampler uses the same immutable image for every tint of this layer. */
    private static final class Layer implements AutoCloseable {
        final Image image;
        final int w, h;
        private Shader sampler;

        Layer(Image image, int w, int h) {
            this.image = image;
            this.w = w;
            this.h = h;
        }

        Shader sampler() {
            if (sampler == null) {
                sampler = image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null);
            }
            return sampler;
        }

        @Override public void close() {
            if (sampler != null) sampler.close();
            image.close();
        }
    }

    // Snapshots retain the backend resources until their dependent draws have been recorded.
    // Skia's resource cache can recycle these budgeted textures on subsequent misses.
    private static final class Frame implements AutoCloseable {
        final DirectContext context;
        final List<Layer> layers = new ArrayList<>();
        final BlurCache filters;
        final RuntimeEffect[] effects;
        private Paint paint;

        Frame(DirectContext context, boolean cache) {
            this(context, cache ? BLURS : null, null);
        }

        Frame(DirectContext context, BlurCache filters, RuntimeEffect[] effects) {
            this.context = context;
            this.filters = filters;
            this.effects = effects;
        }

        Paint paint() {
            if (paint == null) paint = new Paint().setBlendMode(BlendMode.SRC);
            return paint;
        }

        Surface surface(int w, int h) {
            return Surface.makeRenderTarget(context, true,
                    new ImageInfo(w, h, ColorType.RGBA_F16, ColorAlphaType.PREMUL));
        }

        Layer snapshot(Surface surface, int w, int h) {
            Image image = surface.makeImageSnapshot();
            if (image == null) throw new IllegalStateException("No GPU glow snapshot");
            Layer layer = new Layer(image, w, h);
            layers.add(layer);
            return layer;
        }

        void drop(Layer layer) {
            if (layers.remove(layer)) layer.close();
        }

        Layer blurAndDrop(Layer src, float sigma) {
            if (sigma <= .01f) return src;
            try (Surface output = surface(src.w, src.h);
                 ImageFilter local = filters == null ? ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP) : null) {
                Canvas canvas = output.getCanvas();
                canvas.clear(0);
                Paint p = paint().setImageFilter(filters == null ? local : filters.get(sigma, FilterTileMode.CLAMP));
                canvas.drawImage(src.image, 0, 0, p);
                p.setImageFilter(null);
                Layer result = snapshot(output, src.w, src.h);
                drop(src);
                return result;
            }
        }

        Layer down(Layer src) {
            int w = src.w / 2, h = src.h / 2;
            try (Surface output = surface(w, h)) {
                output.getCanvas().drawImageRect(src.image, Rect.makeWH(w * 2, h * 2), Rect.makeWH(w, h),
                        SamplingMode.LINEAR, paint(), true);
                return snapshot(output, w, h);
            }
        }

        void blit(Canvas canvas, Layer src, int w, int h) {
            canvas.drawImageRect(src.image, Rect.makeWH(src.w, src.h), Rect.makeWH(w, h),
                    SamplingMode.LINEAR, paint(), true);
        }

        Layer run(int w, int h, Pass pass, float[] values, Layer... inputs) {
            try (Surface output = surface(w, h)) {
                shade(output.getCanvas(), w, h, pass, values, inputs);
                return snapshot(output, w, h);
            }
        }

        void shade(Canvas canvas, int w, int h, Pass pass, float[] values, Layer... inputs) {
            RuntimeEffect effect;
            if (effects == null) effect = pass.effect();
            else {
                int i = pass.ordinal();
                if (effects[i] == null) effects[i] = RuntimeEffect.makeForShader(pass.source);
                effect = effects[i];
            }
            ByteBuffer bytes = ByteBuffer.allocate(effect.getUniformSize()).order(ByteOrder.nativeOrder());
            for (float value : values) bytes.putFloat(value);
            Shader[] children = new Shader[inputs.length];
            for (int i = 0; i < inputs.length; i++) children[i] = inputs[i].sampler();
            try (Data data = Data.makeFromBytes(bytes.array());
                 Shader shader = effect.makeShader(data, children)) {
                Paint p = paint().setShader(shader);
                canvas.drawRect(Rect.makeWH(w, h), p);
                p.setShader(null);
            }
        }

        @Override public void close() {
            if (paint != null) paint.close();
            for (Layer layer : layers) layer.close();
        }
    }
}

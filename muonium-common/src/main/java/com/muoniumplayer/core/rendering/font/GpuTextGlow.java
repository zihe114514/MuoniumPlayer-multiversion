package com.muoniumplayer.core.rendering.font;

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
    private static final LinkedHashMap<Float, ImageFilter> BLURS = new LinkedHashMap<>(16, .75f, true);

    private static ImageFilter blur(float sigma) {
        ImageFilter filter = BLURS.get(sigma);
        if (filter != null) return filter;
        if (BLURS.size() >= 16) {
            var it = BLURS.values().iterator();
            it.next().close();
            it.remove();
        }
        filter = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.DECAL);
        BLURS.put(sigma, filter);
        return filter;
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
                     Paint p = new Paint().setColorFilter(tint).setImageFilter(cache ? blur(sigma) : local)
                             .setBlendMode(BlendMode.PLUS)) {
                    canvas.drawImage(mask, 0, 0, p);
                }
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    // SkijaTrailRenderer owns the GL context lifetime. The independent D3D context uses draw()
    // without retaining any GL images. The final tint, strength and dithering are always live.
    private record FieldKey(CFontRenderer font, long revision, String text, int w, int h,
                            int inset, float spread, boolean row, boolean bloom) {}
    private static final LinkedHashMap<FieldKey, Layer[]> GL_FIELDS = new LinkedHashMap<>(32, .75f, true);
    private static final long FIELD_BYTES = 24L << 20;
    private static long retainedBytes, lastFieldNanos;
    private static FirstGlyph first;

    // Only the first GL glyph pays for cold shader and blur setup. Never retain a page or its UVs.
    private static final class FirstGlyph {
        final FieldKey key;
        final Frame frame;
        final long started = System.nanoTime();
        Layer mask, bright;
        Layer[] levels;

        FirstGlyph(FieldKey key, DirectContext context) {
            this.key = key;
            frame = new Frame(context);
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

    /** Called only from the GL owner, with a current isolated context. */
    public boolean prepareFirstGlyph(DirectContext context) {
        if (row || tier != GLOW_TIER_ULTRA || width > 384 || height > 384) return false;
        FieldKey key = fieldKey(width, height, true);
        discardFirstIfDifferent(key, context);
        if (GL_FIELDS.containsKey(key)) return false;
        if (first == null) first = new FirstGlyph(key, context);
        try {
            Frame frame = first.frame;
            if (first.mask == null) {
                first.mask = mask(frame, width, height);
            } else if (first.bright == null) {
                first.bright = bright(frame, first.mask);
            } else if (first.levels == null) {
                first.levels = downsample(frame, first.bright);
            } else {
                return false;
            }
            context.flush();
            if (!context.submit(false)) throw new IllegalStateException("GL glyph warmup submission failed");
            return true;
        } catch (RuntimeException | Error failure) {
            clearFirst();
            throw failure;
        }
    }

    public static void releaseGlFields() {
        clearFirst();
        for (Layer[] layers : GL_FIELDS.values()) for (Layer layer : layers) layer.image.close();
        GL_FIELDS.clear();
        for (ImageFilter blur : BLURS.values()) blur.close();
        BLURS.clear();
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
        draw(context, output, false);
    }

    private void draw(DirectContext context, Surface output, boolean cache) {
        int w = row ? width * 2 : width, h = row ? height * 2 : height;
        boolean bloom = row || tier == GLOW_TIER_ULTRA;
        FieldKey key = cache ? fieldKey(w, h, bloom) : null;
        FirstGlyph prepared = null;
        if (cache && first != null) {
            discardFirstIfDifferent(key, context);
            prepared = first;
            first = null;
        }
        try (Frame frame = prepared == null ? new Frame(context) : prepared.frame) {
            Layer[] layers = cache ? GL_FIELDS.get(key) : null;
            boolean missing = layers == null;
            if (missing) layers = coverage(frame, w, h, prepared);
            if (bloom) tint(frame, output.getCanvas(), w, h, layers);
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
        long bytes = sizeOf(layers, key.bloom);
        if (bytes > FIELD_BYTES) return;
        var it = GL_FIELDS.entrySet().iterator();
        while ((retainedBytes + bytes > FIELD_BYTES || GL_FIELDS.size() >= 64) && it.hasNext()) {
            var eldest = it.next();
            retainedBytes -= sizeOf(eldest.getValue(), eldest.getKey().bloom);
            for (Layer layer : eldest.getValue()) layer.image.close();
            it.remove();
        }
        GL_FIELDS.put(key, layers);
        for (Layer layer : layers) frame.images.remove(layer.image);
        retainedBytes += bytes;
    }

    private Layer mask(Frame frame, int w, int h) {
        return frame.create(w, h, ImageInfo.makeN32Premul(w, h), c -> {
            c.clear(0);
            font.drawGlyphsOn(c, text, inset, inset + 2f, 0xffffffff, 255, 0f, null);
        });
    }

    private Layer bright(Frame frame, Layer mask) {
        Layer bright = frame.run(mask.w, mask.h, Pass.BRIGHT, new float[]{BLOOM_THRESH, BLOOM_KNEE}, mask);
        if (row) frame.drop(mask);
        return bright;
    }

    private Layer[] downsample(Frame frame, Layer bright) {
        float k = font.sizePx / 50f * Math.max(.05f, spread);
        Layer current = frame.blurAndDrop(bright, BLOOM_SIGMA_PRE * k);
        int count = row ? ROW_GLOW_LEVELS : 3;
        while (row && count > 1 && (Math.min(bright.w, bright.h) >> count) < 2) count--;
        Layer[] levels = new Layer[count];
        for (int i = 0; i < count; i++) {
            float sigma = row || i == 0 ? BLOOM_SIGMA_M1 : i == 1 ? BLOOM_SIGMA_M2 : BLOOM_SIGMA_M3;
            Layer down = frame.down(current);
            if (i == 0) frame.drop(current);
            current = frame.blurAndDrop(down, sigma * k);
            levels[i] = current;
        }
        return levels;
    }

    private Layer[] coverage(Frame frame, int w, int h, FirstGlyph prepared) {
        Layer mask = prepared == null ? mask(frame, w, h) : prepared.mask;
        if (!row && tier != GLOW_TIER_ULTRA) return new Layer[]{mask};
        Layer[] levels = prepared == null ? null : prepared.levels;
        if (levels == null) {
            Layer bright = prepared != null && prepared.bright != null ? prepared.bright : bright(frame, mask);
            levels = downsample(frame, bright);
        }
        int count = levels.length;
        Layer current = levels[count - 1];
        float k = font.sizePx / 50f * Math.max(.05f, spread);
        float gain = row ? ROW_GLOW_GAIN_BASE + Math.min(1f, Math.max(0f, spread)) * ROW_GLOW_GAIN_SPREAD : 1f;
        for (int i = count - 2; i >= 0; i--) {
            Layer fine = levels[i], coarse = current;
            current = frame.run(fine.w, fine.h, Pass.UP, new float[]{
                    (float) current.w / fine.w, (float) current.h / fine.h, gain, row ? 1 : 0}, fine, current);
            // GLYPH still needs levels 0 and 2 for the inner and outer rings.
            if (row || i != 0) frame.drop(fine);
            if (row || i != 1) frame.drop(coarse);
            if (!row) current = frame.blurAndDrop(current, (i == 1 ? BLOOM_SIGMA_UP1 : BLOOM_SIGMA_UP2) * k);
        }
        if (row) return new Layer[]{current};
        Layer core = frame.blurAndDrop(mask, BLOOM_SIGMA_CORE * k);
        return new Layer[]{current, levels[2], levels[0], core};
    }

    private void tint(Frame frame, Canvas canvas, int w, int h, Layer[] layers) {
        Layer current = layers[0];
        float r = (rgb >> 16 & 255) / 255f, g = (rgb >> 8 & 255) / 255f, b = (rgb & 255) / 255f;
        float power = Math.min(1f, Math.max(0f, strength));
        if (row) {
            Layer resolved = frame.run(w, h, Pass.ROW, new float[]{
                    r, g, b, power * ROW_GLOW_EXPOSURE, ROW_GLOW_WHITEN}, current);
            frame.blit(canvas, resolved, width, height);
        } else {
            float[][] tints = bloomTints(r, g, b);
            float[] gains = {BLOOM_GAIN_WIDE, BLOOM_GAIN_OUTER, BLOOM_GAIN_INNER, BLOOM_GAIN_CORE};
            float[] uniforms = new float[20];
            uniforms[0] = (float) current.w / w;
            uniforms[1] = (float) current.h / h;
            uniforms[2] = (float) layers[1].w / w;
            uniforms[3] = (float) layers[1].h / h;
            for (int i = 0; i < 4; i++)
                for (int j = 0; j < 3; j++) uniforms[4 + i * 4 + j] = tints[i][j] * gains[i] * power;
            frame.shade(canvas, w, h, Pass.GLYPH, uniforms, layers);
        }
    }

    private record Layer(Image image, int w, int h) {}

    // Snapshots retain the backend resources until their dependent draws have been recorded.
    // Skia's resource cache can recycle these budgeted textures on subsequent misses.
    private static final class Frame implements AutoCloseable {
        final DirectContext context;
        final List<Image> images = new ArrayList<>();
        Frame(DirectContext context) { this.context = context; }

        Layer create(int w, int h, java.util.function.Consumer<Canvas> draw) {
            return create(w, h, new ImageInfo(w, h, ColorType.RGBA_F16, ColorAlphaType.PREMUL), draw);
        }

        Layer create(int w, int h, ImageInfo info, java.util.function.Consumer<Canvas> draw) {
            try (Surface surface = Surface.makeRenderTarget(context, true, info)) {
                // Full-size SRC draws (downsample and shader passes) overwrite every pixel.
                // Only partial coverage draws need a transparent starting surface.
                draw.accept(surface.getCanvas());
                Image image = surface.makeImageSnapshot();
                if (image == null) throw new IllegalStateException("No GPU glow snapshot");
                images.add(image);
                return new Layer(image, w, h);
            }
        }

        void drop(Layer layer) {
            if (images.remove(layer.image)) layer.image.close();
        }

        Layer blurAndDrop(Layer src, float sigma) {
            if (sigma <= .01f) return src;
            Layer blurred = create(src.w, src.h, canvas -> {
                canvas.clear(0);
                try (ImageFilter filter = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP);
                     Paint p = new Paint().setImageFilter(filter).setBlendMode(BlendMode.SRC)) {
                    canvas.drawImage(src.image, 0, 0, p);
                }
            });
            drop(src);
            return blurred;
        }

        Layer down(Layer src) {
            int w = src.w / 2, h = src.h / 2;
            return create(w, h, canvas -> {
                try (Paint p = new Paint().setBlendMode(BlendMode.SRC)) {
                    canvas.drawImageRect(src.image, Rect.makeWH(w * 2, h * 2), Rect.makeWH(w, h),
                            SamplingMode.LINEAR, p, true);
                }
            });
        }

        void blit(Canvas canvas, Layer src, int w, int h) {
            try (Paint p = new Paint().setBlendMode(BlendMode.SRC)) {
                canvas.drawImageRect(src.image, Rect.makeWH(src.w, src.h), Rect.makeWH(w, h),
                        SamplingMode.LINEAR, p, true);
            }
        }

        Layer run(int w, int h, Pass pass, float[] values, Layer... inputs) {
            return create(w, h, c -> shade(c, w, h, pass, values, inputs));
        }

        void shade(Canvas canvas, int w, int h, Pass pass, float[] values, Layer... inputs) {
            RuntimeEffect effect = pass.effect();
            ByteBuffer bytes = ByteBuffer.allocate(effect.getUniformSize()).order(ByteOrder.nativeOrder());
            for (float value : values) bytes.putFloat(value);
            Shader[] children = new Shader[inputs.length];
            try {
                for (int i = 0; i < inputs.length; i++) {
                    children[i] = inputs[i].image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP,
                            SamplingMode.LINEAR, null);
                }
                try (Data data = Data.makeFromBytes(bytes.array());
                     Shader shader = effect.makeShader(data, children);
                     Paint paint = new Paint().setShader(shader).setBlendMode(BlendMode.SRC)) {
                    canvas.drawRect(Rect.makeWH(w, h), paint);
                }
            } finally {
                for (Shader child : children) if (child != null) child.close();
            }
        }

        @Override public void close() {
            for (Image image : images) image.close();
        }
    }
}

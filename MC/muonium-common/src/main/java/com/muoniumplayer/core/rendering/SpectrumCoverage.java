package com.muoniumplayer.core.rendering;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.RuntimeEffect;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.Rect;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Draw the original rounded rectangles in a single cropped shader invocation. */
final class SpectrumCoverage implements AutoCloseable {
    private static final int GROUPS = 64;
    private static final int SIZE = (2 + GROUPS) * 16;
    private final ByteBuffer parameters = ByteBuffer.allocate(SIZE).order(ByteOrder.nativeOrder());
    private final Shader[] children = new Shader[1];
    private RuntimeEffect program;
    private Paint paint;
    private boolean disabled;
    private final boolean wing;
    SpectrumCoverage() { this(false); }
    SpectrumCoverage(boolean wing) { this.wing = wing; }

    // Runtime effects require constant array indices on some backends.
    private static String select(int lo, int hi) {
        if (hi == lo+1) return "levels[" + lo + "]";
        int mid = (lo+hi)/2;
        return "(i < " + mid*4 + " ? " + select(lo, mid) + " : " + select(mid,hi) + ")";
    }

    private String source() {
        return """
            uniform shader gradient;
            uniform float4 geometry;
            uniform float4 size;
            uniform float4 levels[64];

            float heightAt(int i) {
                float4 v = HEIGHTS;
                int n = i - 4*(i/4);
                return n == 0 ? v.x : (n == 1 ? v.y : (n == 2 ? v.z : v.w));
            }

            float coverage(float2 local, float2 pixel, float w, float h, float radius) {
                float2 lo = max(local - 0.5 * pixel, float2(0.0));
                float2 hi = min(local + 0.5 * pixel, float2(w,h));
                if (lo.x >= hi.x || lo.y >= hi.y) return 0.0;
                float dx = hi.x - lo.x;
                float dy = hi.y - lo.y;
                if ((lo.x < radius || hi.x > w - radius) && (lo.y < radius || hi.y > h - radius)) {
                    float total = 0.0;
                    for (int j = 0; j < 8; ++j) {
                        float y = lo.y + (float(j) + 0.5) * (0.125 * dy);
                        float d = max(0.0, radius - min(y, h-y));
                        float inset = radius - sqrt(max(0.0, radius*radius - d*d));
                        total += max(0.0, min(w-inset,hi.x) - max(inset,lo.x));
                    }
                    dx = total * 0.125;
                }
                return min(1.0, dx*dy / (pixel.x*pixel.y));
            }
            half4 main(float2 p) {
                float w = geometry.z;
                float stepX = geometry.w;
                float u = p.x - geometry.x;
                float col = clamp(floor((u + (stepX-w)*0.5) / stepX), 0.0, size.z - 1.0);
                float h = heightAt(int(col));
                if (h <= 0.0) return half4(0.0);
                float2 local = float2(u - col * stepX, geometry.y - p.y);
                RESULT
            }
            """.replace("HEIGHTS",select(0,GROUPS)).replace("RESULT", wing ? """
                float ink = coverage(local, size.xy, w, h, w * 0.5) * size.w;
                float halo = coverage(local + float2(0.7), size.xy, w+1.4, h+1.4, w*0.5+0.7) * size.w * 0.08;
                return gradient.eval(p) * half(ink + halo * (1.0 - ink));
                """ : """
                float radius = min(1.6, min(h, w) * 0.25);
                return gradient.eval(p) * half(coverage(local, size.xy, w, h, radius));
                """);
    }

    boolean draw(Canvas canvas, Shader gradient, float[] values, int count, float barWidth, float x,
                 float width, float bottom, float maxHeight, float opacity) {
        return draw(canvas, gradient, values, 0, values.length, count, barWidth, barWidth + 1.5f, x,
                width, bottom, maxHeight, opacity);
    }

    boolean draw(Canvas canvas, Shader gradient, float[] values, int first, int length, int count,
                 float barWidth, float step, float x, float width, float bottom, float maxHeight, float opacity) {
        if (disabled || count < 1 || count > GROUPS * 4) return false;
        float[] transform = canvas.getLocalToDeviceAsMatrix33().getMat();
        // With at least one device pixel per unit, neighboring bars cannot cover
        // the same pixel. Other transforms keep Skia's original path coverage.
        if (!(transform[0] >= 1 && transform[4] >= 1) || !Float.isFinite(transform[0] + transform[4])
                || transform[1] != 0 || transform[3] != 0 || transform[6] != 0
                || transform[7] != 0 || transform[8] != 1) return false;
        try {
            if (program == null) {
                program = RuntimeEffect.makeForShader(source());
                if (program.getUniformSize() != SIZE) throw new IllegalStateException("Unexpected bar shader layout");
                paint = new Paint().setAntiAlias(false);
            }
            parameters.clear();
            float left = wing ? x + (step - barWidth) * .5f : x;
            parameters.putFloat(left).putFloat(bottom).putFloat(barWidth).putFloat(step);
            parameters.putFloat(1f/transform[0]).putFloat(1f/transform[4]).putFloat(count).putFloat(SpectrumVisualMath.finite01(opacity));
            for (int i = 0; i < count; i++) {
                if (wing) {
                    int from = first + i * length / count, to = first + (i + 1) * length / count;
                    float v = 0;
                    for (int j = from; j < to; j++) v = Math.max(v, SpectrumVisualMath.finite01(values[j]));
                    float edge = Math.min(1f, Math.min(i+1,count-i)/3f);
                    parameters.putFloat(v < .008f ? 0 : Math.max(barWidth,v*maxHeight*edge));
                } else {
                    float value = SpectrumVisualMath.fullLevel(values, i, count);
                    parameters.putFloat(value < .001f ? 0 : Math.max(1f, value*maxHeight));
                }
            }
            children[0] = gradient;
            try (var data = Data.makeFromBytes(parameters.array()); var mask = program.makeShader(data,children)) {
                if (mask == null) throw new IllegalStateException("Missing spectrum coverage shader");
                paint.setColor(-1).setAlphaf(wing ? 1 : SpectrumVisualMath.finite01(opacity)).setShader(mask);
                try {
                    Rect area = wing ? Rect.makeXYWH(x-1f,bottom-maxHeight-2f,width+2f,maxHeight+4f)
                            : Rect.makeXYWH(x,bottom-maxHeight,width,maxHeight);
                    canvas.drawRect(area,paint);
                } finally {
                    paint.setShader(null);
                }
            } finally {
                children[0] = null;
            }
            return true;
        } catch (RuntimeException | LinkageError error) {
            disabled = true;
            System.err.println("[Muonium] Falling back to geometric bars: " + error);
            return false;
        }
    }

    @Override public void close() {
        if (paint != null) paint.close();
        if (program != null) program.close();
        paint = null;
        program = null;
    }
}

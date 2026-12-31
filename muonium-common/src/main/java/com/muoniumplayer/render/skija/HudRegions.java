package com.muoniumplayer.render.skija;

import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Conservative coverage of a complete cached layer, in top-left device pixels.
 * The host attaches a write counter only during actual draws. Any unaccounted write
 * makes that generation full-screen. No canvas or texture survives finish().
 */
public final class HudRegions {
    private static final int LIMIT = 4;
    private static HudRegions active;
    private final int[] left = new int[LIMIT], top = new int[LIMIT];
    private final int[] right = new int[LIMIT], bottom = new int[LIMIT];
    private int width, height, count, checkpoint;
    private long area;
    private boolean full, inside;
    private IntSupplier generation;
    private Supplier<float[]> transform;

    public void reset(int width, int height) {
        this.width = width;
        this.height = height;
        count = 0;
        area = 0;
        full = width <= 0 || height <= 0;
        inside = false;
    }

    public void begin(int width, int height, int initial, IntSupplier generation, Supplier<float[]> transform) {
        if (active != null) active.abort();
        reset(width, height);
        checkpoint = initial;
        if (initial == 0) full = true;
        this.generation = generation;
        this.transform = transform;
        active = this;
    }

    /** Report a known footprint under the current transform. Padding is in physical pixels. */
    public static void item(double x, double y, double w, double h, int padding) {
        HudRegions r = active;
        if (r == null || r.full) return;
        if (r.inside || r.generation.getAsInt() != r.checkpoint) {
            r.full = true;
            return;
        }
        r.inside = true;
        r.include(r.transform.get(), x, y, w, h, padding);
    }

    /** Replaying a sealed island writes its original device-space footprint regardless of the host CTM. */
    public static void recordedItem(HudRegions footprint) {
        HudRegions r = active;
        if (r == null || r.full) return;
        if (r.inside || r.generation.getAsInt() != r.checkpoint) {
            r.full = true;
            return;
        }
        r.inside = true;
        r.union(footprint);
    }

    public static void endItem() {
        HudRegions r = active;
        if (r != null && r.inside) {
            r.checkpoint = r.generation.getAsInt();
            r.inside = false;
        }
    }

    public void finish() {
        if (active != this || inside || checkpoint == 0 || checkpoint != generation.getAsInt()) full = true;
        detach();
    }

    public void abort() {
        full = true;
        detach();
    }

    private void detach() {
        if (active == this) active = null;
        generation = null;
        transform = null;
    }

    public void include(float[] m, double x, double y, double w, double h, int pad) {
        if (m == null || m.length != 9 || !(w > 0 && h > 0) || pad < 0
                || m[1] != 0 || m[3] != 0 || m[6] != 0 || m[7] != 0 || m[8] != 1
                || !(m[0] > 0 && m[4] > 0)) {
            full = true;
            return;
        }
        double l = x * m[0] + m[2], t = y * m[4] + m[5];
        double r = (x + w) * m[0] + m[2], b = (y + h) * m[4] + m[5];
        if (!Double.isFinite(l + t + r + b)) {
            full = true;
            return;
        }
        add((int) Math.max(0, Math.floor(l) - pad), (int) Math.max(0, Math.floor(t) - pad),
                (int) Math.min(width, Math.ceil(r) + pad), (int) Math.min(height, Math.ceil(b) + pad));
    }

    public void union(HudRegions other) {
        int n = other.size(width, height);
        if (n == 0) full = true;
        for (int i = 0; i < n; i++) add(other.left[i], other.top[i], other.right[i], other.bottom[i]);
    }

    // Merge to a fixed point. An overlap would blend translucent pixels twice.
    private void add(int l, int t, int r, int b) {
        if (full || l >= r || t >= b) return;
        for (int i = 0; i < count;) {
            if (l >= right[i] || t >= bottom[i] || r <= left[i] || b <= top[i]) {
                i++;
                continue;
            }
            l = Math.min(l, left[i]);
            t = Math.min(t, top[i]);
            r = Math.max(r, right[i]);
            b = Math.max(b, bottom[i]);
            area -= (long) width(i) * height(i);
            --count;
            left[i] = left[count];
            top[i] = top[count];
            right[i] = right[count];
            bottom[i] = bottom[count];
            i = 0;
        }
        if (count == LIMIT) {
            full = true;
            return;
        }
        left[count] = l;
        top[count] = t;
        right[count] = r;
        bottom[count] = b;
        count++;
        area += (long) (r - l) * (b - t);
    }

    /** Zero selects the unchanged full-screen draw. Empty layers are gated by their owner. */
    public int size(int w, int h) {
        if (full || width != w || height != h) return 0;
        return area >= (long) w * h * 3 / 4 ? 0 : count;
    }

    public int x(int i) { return left[i]; }
    public int y(int i) { return top[i]; }
    public int bottomUpY(int i) { return height - bottom[i]; }
    public int width(int i) { return right[i] - left[i]; }
    public int height(int i) { return bottom[i] - top[i]; }
}

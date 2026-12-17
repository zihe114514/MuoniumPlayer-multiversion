package com.muoniumplayer.core.lyrics3d;

import java.util.Objects;

/**
 * Coalesces A/B/A runs in the final lyrics pass without changing the order of
 * overlapping pixels. Input vertices are camera-relative XYZ, RGBA, UV. The
 * caller supplies the actual column-major MVP used for this draw.
 */
public final class LyricSegmentBatch {
    private static final int VERTEX = 9;
    private static final int QUAD = 4 * VERTEX;
    private static final int LIMIT = 8;
    private final float[] temp = new float[LIMIT * QUAD];

    public int compact(float[] vertices, Object[] pages, boolean[] add, int[] starts, int[] sizes,
                       int count, float[] matrix, int width, int height) {
        if (count < 3 || width <= 0 || height <= 0) return count;
        int out = 0;
        for (int i = 0; i < count; i++) {
            int start = starts[i], size = sizes[i];
            Object page = pages[i];
            boolean additive = add[i];
            if (out > 0 && add[out - 1] == additive && Objects.equals(pages[out - 1], page)) {
                sizes[out - 1] += size;
                continue;
            }
            // Only move the last two short runs. Avoid sorting or scanning all preceding quads.
            if (out >= 2 && add[out - 2] == additive && Objects.equals(pages[out - 2], page)
                    && size <= LIMIT && sizes[out - 1] <= LIMIT
                    && separated(vertices, starts[out - 1], start, start + size, matrix, width, height)) {
                int from = starts[out - 1] * QUAD;
                System.arraycopy(vertices, start * QUAD, temp, 0, size * QUAD);
                System.arraycopy(vertices, from, vertices, from + size * QUAD, sizes[out - 1] * QUAD);
                System.arraycopy(temp, 0, vertices, from, size * QUAD);
                sizes[out - 2] += size;
                starts[out - 1] += size;
                continue;
            }
            pages[out] = page;
            add[out] = additive;
            starts[out] = start;
            sizes[out++] = size;
        }
        return out;
    }

    private static boolean separated(float[] v, int first, int middle, int end, float[] m, int w, int h) {
        float x0 = Float.POSITIVE_INFINITY, y0 = x0, x1 = -x0, y1 = x1;
        float left = x0, top = y0, right = x1, bottom = y1;
        for (int k = first * QUAD; k < end * QUAD; k += VERTEX) {
            float x = v[k], y = v[k + 1], z = v[k + 2];
            float cw = m[3] * x + m[7] * y + m[11] * z + m[15];
            if (!(cw > 0.001f) || !Float.isFinite(cw)) return false;
            float px = (m[0] * x + m[4] * y + m[8] * z + m[12]) / cw;
            float py = (m[1] * x + m[5] * y + m[9] * z + m[13]) / cw;
            if (!Float.isFinite(px) || !Float.isFinite(py)) return false;
            if (k < middle * QUAD) {
                x0 = Math.min(x0, px);
                y0 = Math.min(y0, py);
                x1 = Math.max(x1, px);
                y1 = Math.max(y1, py);
            } else {
                left = Math.min(left, px);
                top = Math.min(top, py);
                right = Math.max(right, px);
                bottom = Math.max(bottom, py);
            }
        }
        // Two pixels of separation in NDC absorb rasterization and rounding differences.
        return x1 + 4f / w < left || right + 4f / w < x0 || y1 + 4f / h < top || bottom + 4f / h < y0;
    }
}

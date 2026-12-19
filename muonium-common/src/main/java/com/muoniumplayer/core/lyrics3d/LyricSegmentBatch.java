package com.muoniumplayer.core.lyrics3d;

import java.util.Objects;

/**
 * Final lyric pass. Input vertices are camera-relative XYZ, RGBA, UV with the
 * actual column-major MVP used for this draw. Scratch belongs to the caller's
 * render thread and retains no texture references.
 */
public final class LyricSegmentBatch {
    private static final int VERTEX = 9;
    private static final int QUAD = 4 * VERTEX;
    // Bound the search and copy cost even for subtitles spanning thousands of quads.
    private static final int WINDOW = Long.SIZE;
    private final float[] temp = new float[WINDOW * QUAD];
    private final float[] left = new float[WINDOW], top = new float[WINDOW];
    private final float[] right = new float[WINDOW], bottom = new float[WINDOW];
    private final int[] source = new int[WINDOW];
    private final long[] members = new long[WINDOW];

    public int compact(float[] vertices, Object[] pages, boolean[] add, int[] starts, int[] sizes,
                       int count, float[] matrix, int width, int height) {
        if (count < 3 || width <= 0 || height <= 0) return count;
        float dx = 4f / width, dy = 4f / height;
        int out = 0;
        for (int first = 0; first < count;) {
            int base = starts[first], end = first + 1;
            while (end < count && starts[end] + sizes[end] - base <= WINDOW) end++;
            int n = end - first;
            int groups = n < 3 ? n : plan(vertices, pages, add, starts, sizes, first, end, matrix, dx, dy);
            if (groups < n) reorder(vertices, base, groups);

            int next = base;
            for (int g = 0; g < groups; g++) {
                int s = groups < n ? source[g] : first + g;
                int size = groups < n ? Long.bitCount(members[g]) : sizes[s];
                // Each source run can start at most one group: once appended,
                // the last group has its material. Thus s >= first + g >= out.
                if (out > 0 && add[out - 1] == add[s] && Objects.equals(pages[out - 1], pages[s])) {
                    sizes[out - 1] += size;
                } else {
                    pages[out] = pages[s];
                    add[out] = add[s];
                    starts[out] = next;
                    sizes[out++] = size;
                }
                next += size;
            }
            first = end;
        }
        return out;
    }

    private int plan(float[] vertices, Object[] pages, boolean[] add, int[] starts, int[] sizes,
                     int first, int end, float[] matrix, float dx, float dy) {
        int base = starts[first], groups = 0;
        for (int s = first; s < end; s++) {
            for (int q = starts[s] - base, limit = q + sizes[s]; q < limit; q++) {
                project(vertices, (base + q) * QUAD, matrix, q, dx, dy);
                // A run may contain the previous ink and the next shadow.
                // Append each quad to the earliest compatible group reachable
                // without crossing even one overlapping quad.
                int target = groups;
                for (int g = groups - 1; g >= 0; g--) {
                    int other = source[g];
                    if (add[other] == add[s] && Objects.equals(pages[other], pages[s])) target = g;
                    if (g == 0 || overlaps(q, members[g])) break;
                }
                if (target == groups) {
                    source[target] = s;
                    members[target] = 0;
                    groups++;
                }
                members[target] |= 1L << q;
            }
        }
        return groups;
    }

    private void reorder(float[] vertices, int base, int groups) {
        int dst = 0;
        for (int g = 0; g < groups; g++) {
            // Enumerating set bits in ascending order keeps each group stable.
            for (long bits = members[g]; bits != 0; bits &= bits - 1) {
                int q = Long.numberOfTrailingZeros(bits);
                System.arraycopy(vertices, (base + q) * QUAD, temp, dst, QUAD);
                dst += QUAD;
            }
        }
        System.arraycopy(temp, 0, vertices, base * QUAD, dst);
    }

    private boolean overlaps(int q, long bits) {
        for (; bits != 0; bits &= bits - 1) {
            int i = Long.numberOfTrailingZeros(bits);
            if (!(right[i] < left[q] || right[q] < left[i] || bottom[i] < top[q] || bottom[q] < top[i])) return true;
        }
        return false;
    }

    private void project(float[] v, int start, float[] m, int q, float dx, float dy) {
        float x0 = Float.POSITIVE_INFINITY, y0 = x0, x1 = -x0, y1 = x1;
        for (int k = start; k < start + QUAD; k += VERTEX) {
            float x = v[k], y = v[k + 1], z = v[k + 2];
            float cw = m[3] * x + m[7] * y + m[11] * z + m[15];
            float px = (m[0] * x + m[4] * y + m[8] * z + m[12]) / cw;
            float py = (m[1] * x + m[5] * y + m[9] * z + m[13]) / cw;
            if (!(cw > .001f) || !Float.isFinite(cw) || !Float.isFinite(px) || !Float.isFinite(py)) {
                x0 = y0 = Float.NEGATIVE_INFINITY;
                x1 = y1 = Float.POSITIVE_INFINITY;
                break;
            }
            x0 = Math.min(x0, px);
            y0 = Math.min(y0, py);
            x1 = Math.max(x1, px);
            y1 = Math.max(y1, py);
        }
        // Retain the two-pixel separation in NDC for rasterization and rounding.
        left[q] = x0;
        top[q] = y0;
        right[q] = x1 + dx;
        bottom[q] = y1 + dy;
    }
}

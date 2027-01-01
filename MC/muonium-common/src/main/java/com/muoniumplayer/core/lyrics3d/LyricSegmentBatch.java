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

    /** 已含公告牌变换的列主序矩阵。四角必须全在同一裁剪面外，近眼交叉和坏投影保留绘制。 */
    public static boolean outsidePlane(float[] clip, float x, float y, float w, float h) {
        if (clip == null || clip.length < 16 || !(w > 0 && h > 0)) return false;
        int sides = 15;
        boolean front = false, back = false;
        for (int i = 0; i < 4; i++) {
            float u = (i & 1) == 0 ? x : x + w;
            float v = (i & 2) == 0 ? y : y + h;
            float px = clip[0] * u + clip[4] * v + clip[12];
            float py = clip[1] * u + clip[5] * v + clip[13];
            float pz = clip[2] * u + clip[6] * v + clip[14];
            float cw = clip[3] * u + clip[7] * v + clip[15];
            if (!Float.isFinite(px) || !Float.isFinite(py) || !Float.isFinite(pz)
                    || !Float.isFinite(cw) || Math.abs(cw) < .01f) return false;
            if (cw < 0) back = true;
            else front = true;
            if (front && back) return false;
            // 给矩阵乘法舍入和边缘采样留出余量。只判断左右、上下与眼后，不假定深度方向。
            float edge = cw * 1.04f + .01f;
            sides &= (px < -edge ? 1 : 0) | (px > edge ? 2 : 0)
                    | (py < -edge ? 4 : 0) | (py > edge ? 8 : 0);
            if (front && sides == 0) return false;
        }
        return back || sides != 0;
    }

    public int compact(float[] vertices, Object[] pages, boolean[] add, int[] starts, int[] sizes,
                       int count, float[] matrix, int width, int height) {
        if (count < 3 || width <= 0 || height <= 0) return count;
        // Several canvas rows normally have distinct textures. No two segments can merge.
        if (count <= 6 && distinct(pages, add, count)) return count;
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

    private static boolean distinct(Object[] pages, boolean[] add, int count) {
        for (int s = 1; s < count; s++) {
            for (int i = 0; i < s; i++) {
                if (add[i] == add[s] && Objects.equals(pages[i], pages[s])) return false;
            }
        }
        return true;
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
        int dst = 0, firstChanged = -1;
        for (int g = 0; g < groups; g++) {
            // Enumerating set bits in ascending order keeps each group stable.
            for (long bits = members[g]; bits != 0;) {
                int q = Long.numberOfTrailingZeros(bits);
                int run = Long.numberOfTrailingZeros(~(bits >>> q));
                if (q != dst || firstChanged >= 0) {
                    if (firstChanged < 0) firstChanged = dst;
                    System.arraycopy(vertices, (base + q) * QUAD, temp, dst * QUAD, run * QUAD);
                }
                dst += run;
                bits = q + run == WINDOW ? 0 : bits & (-1L << (q + run));
            }
        }
        if (firstChanged >= 0) System.arraycopy(temp, firstChanged * QUAD, vertices,
                (base + firstChanged) * QUAD, (dst - firstChanged) * QUAD);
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
            if (px < x0) x0 = px;
            if (py < y0) y0 = py;
            if (px > x1) x1 = px;
            if (py > y1) y1 = py;
        }
        // Retain the two-pixel separation in NDC for rasterization and rounding.
        left[q] = x0;
        top[q] = y0;
        right[q] = x1 + dx;
        bottom[q] = y1 + dy;
    }
}

package com.muoniumplayer.core.lyrics3d;

/**
 * 一行绘光的不可变几何输入。只在收集期读 Strokes，稍后可用不同矩阵重复发射。
 * 使用原笔刷的 2 倍采样坐标，输出时才换回公告牌的设计单位。
 */
public final class HuiguangRibbon {
    public static final int SIZE = 128;
    private static final int LAST = HuiguangMotion.TRACK_SAMPLES * 2;
    private static final int STRIDE = LAST + 2;
    private static final float RADIUS = 7f;
    private static final float[] COS = {1, .8660254f, .5f, 0, -.5f, -.8660254f, -1};
    private static final float[] SIN = {0, .5f, .8660254f, 1, .8660254f, .5f, 0};

    @FunctionalInterface
    public interface Vertex {
        void put(float x, float y, float u, float v, int argb);

        /** The next segment begins at vertices 3 and 2 of the previous one, in that order. */
        default boolean repeatEdge() { return false; }
    }

    private final float x, y;
    private final float[] paths;
    private final int[] colors;

    /** 写入当帧顶点缓冲的画笔，不把暂存轨迹交给延迟回调。 */
    public static final class Brush {
        private final HuiguangRibbon line = new HuiguangRibbon();

        public void draw(Vertex out, float[] xs, float[] ys, float dx, float dy, int rgb, float alpha) {
            if (!(alpha > .01f)) return;
            for (int i = 0; i <= LAST; i += 2) {
                float px = (xs[i / 2] + dx) * 2, py = (ys[i / 2] + dy) * 2;
                if (!Float.isFinite(px + py)) return;
                line.paths[i] = px;
                line.paths[i + 1] = py;
            }
            line.emitPath(out, 0, ((int) (Math.min(1f, alpha) * 255f) << 24) | (rgb & 0xffffff));
        }
    }

    private HuiguangRibbon() {
        x = y = 0;
        paths = new float[STRIDE];
        colors = new int[0];
    }

    private HuiguangRibbon(HuiguangTrailCanvas.Strokes source, float x, float y) {
        this.x = x;
        this.y = y;
        colors = new int[source.count()];
        paths = new float[colors.length * STRIDE];
        for (int i = 0; i < colors.length; i++) {
            colors[i] = source.argb(i);
            System.arraycopy(source.points(i), 0, paths, i * STRIDE, STRIDE);
        }
    }

    /** 不可拆开一行的混合顺序。需要裁切、闭合或无有效方向时整行留给画布。 */
    public static HuiguangRibbon snapshot(HuiguangTrailCanvas.Strokes source, int w, int h, float x, float y) {
        if (source.count() <= 0 || !Float.isFinite(x + y)) return null;
        for (int i = 0; i < source.count(); i++) {
            float[] p = source.points(i);
            float dx = p[LAST] - p[0], dy = p[LAST + 1] - p[1];
            if (dx * dx + dy * dy < 1f) return null;
            for (int j = 0; j <= LAST; j += 2) {
                if (!(p[j] >= RADIUS && p[j] <= w - RADIUS
                        && p[j + 1] >= RADIUS && p[j + 1] <= h - RADIUS)) return null;
            }
        }
        return new HuiguangRibbon(source, x, y);
    }

    /**
     * 横轴是垂直轨迹的有符号距离，纵轴是渐变和笔画强度相乘后的能量。
     * 原四次同色 source-over 的剩余透明度相乘，色相留在顶点。只在建纹理时调用。
     */
    public static int profile(int column, int row) {
        float d = Math.abs((column + .5f) * (2f * RADIUS / SIZE) - RADIUS);
        float a = row / (SIZE - 1f);
        float transparency = (1 - .30f * a * unit(6.7f - d)) * (1 - .30f * a * unit(4.5f - d))
                * (1 - .85f * a * unit(3.1f - d)) * (1 - .95f * a * unit(1.4f - d));
        return (Math.round((1 - transparency) * 255f) << 24) | 0xffffff;
    }

    private static float unit(float v) {
        return Math.min(1f, Math.max(0f, v));
    }

    public void emit(Vertex out) {
        for (int i = 0; i < colors.length; i++) emitPath(out, i * STRIDE, colors[i]);
    }

    private void emitPath(Vertex out, int start, int argb) {
        int last = start + LAST;
        float tx = paths[start], ty = paths[start + 1];
        float ax = paths[last] - tx, ay = paths[last + 1] - ty;
        float length2 = ax * ax + ay * ay;
        boolean closed = length2 < .0001f;
        float inv = closed ? 0 : 1f / length2;
        ax *= inv;
        ay *= inv;
        float a = (argb >>> 24) / 255f;
        float peak = (closed ? a : a * a) * ((SIZE - 1f) / SIZE);
        int ink = argb | 0xff000000;
        float px = tx, py = ty, nx = 0, ny = 0, ox = 0, oy = 0;
        float left = 0, right = 0;
        boolean hasEdge = false;
        int next = start;
        for (int i = start; ; i = next) {
            float cx = paths[i], cy = paths[i + 1];
            float sx = nx, sy = ny;
            if (i != last) {
                next = nextSample(i, last);
                float dx = paths[next] - cx, dy = paths[next + 1] - cy;
                float d2 = dx * dx + dy * dy;
                if (!(d2 > 0)) return;
                float scale = RADIUS / (float) Math.sqrt(d2);
                float bx = -dy * scale, by = dx * scale;
                if (i == start) {
                    sx = bx;
                    sy = by;
                    cap(out, cx, cy, -bx, -by, closed ? 1 : 0, peak, ax, ay, ink);
                } else {
                    // 限制斜接长度。急转弯的内侧不能无限伸长。
                    float m = 1f / Math.max(.8f, 1f + (nx * bx + ny * by) / (RADIUS * RADIUS));
                    sx = (nx + bx) * m;
                    sy = (ny + by) * m;
                }
                nx = bx;
                ny = by;
            }
            float center = closed ? 1 : (cx - tx) * ax + (cy - ty) * ay;
            float spread = sx * ax + sy * ay;
            float l = unit(center + spread) * peak, r = unit(center - spread) * peak;
            if (i != start) {
                if (!hasEdge || !out.repeatEdge()) {
                    put(out, px + ox, py + oy, 0, left, ink);
                    put(out, px - ox, py - oy, 1, right, ink);
                }
                hasEdge = true;
                put(out, cx - sx, cy - sy, 1, r, ink);
                put(out, cx + sx, cy + sy, 0, l, ink);
            }
            if (i == last) {
                cap(out, cx, cy, nx, ny, 1, peak, ax, ay, ink);
                return;
            }
            px = cx; py = cy; ox = sx; oy = sy;
            left = l; right = r;
        }
    }

    // 静止时的位置仍带亚像素抖动。合并极短边，避免反复归一化一条来回翻转的法线。
    private int nextSample(int i, int last) {
        for (int j = i + 2; j < last; j += 2) {
            float dx = paths[j] - paths[i], dy = paths[j + 1] - paths[i + 1];
            if (dx * dx + dy * dy < 2.25f) continue;
            dx = paths[j] - paths[last]; dy = paths[j + 1] - paths[last + 1];
            if (dx * dx + dy * dy >= 2.25f) return j;
        }
        return last;
    }

    // 每个半圆三个四边形，沿 0-2 对角线分成六个扇形三角形。
    private void cap(Vertex out, float cx, float cy, float nx, float ny,
                     float center, float peak, float ax, float ay, int ink) {
        for (int i = 0; i < 6; i += 2) {
            put(out, cx, cy, .5f, center * peak, ink);
            for (int j = i; j <= i + 2; j++) {
                float dx = COS[j] * nx + SIN[j] * ny, dy = COS[j] * ny - SIN[j] * nx;
                put(out, cx + dx, cy + dy, 1, unit(center + dx * ax + dy * ay) * peak, ink);
            }
        }
    }

    private void put(Vertex out, float px, float py, float u, float energy, int ink) {
        out.put(x + px * .5f, y + py * .5f, u, energy + .5f / SIZE, ink);
    }
}

package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.ArrayList;
import java.util.List;

/** 只记录实际采样的少量路径。开关限本次客户端会话，快照不保留世界或方块。 */
public final class AcousticRayDebug {
    private static final int RAYS = 24;
    private static final int HITS = 4;
    private static volatile Object session;
    private static volatile Paths visible;

    private AcousticRayDebug() { }

    public static boolean enabled() {
        return session != null;
    }

    public static void setEnabled(boolean enabled) {
        visible = null;
        session = enabled ? new Object() : null;
    }

    /** 站定时也要在开启后补一轮带路径的几何采样。 */
    public static boolean needsCapture(Paths cached) {
        Object token = session;
        return token != null && (cached == null || cached.session != token);
    }

    static Recorder begin(int rays) {
        Object token = session;
        return token == null ? null : new Recorder(token, rays);
    }

    // 只允许调度器已经接纳的采样发布；失效、退出世界、超时都会清掉引用。
    static void publish(Paths paths) {
        visible = paths != null && paths.session == session ? paths : null;
    }

    static Paths combine(ListenerSample left, ListenerSample right) {
        if (!enabled()) return null;
        Paths a = left == null ? null : left.debugPaths();
        Paths b = right == null ? null : right.debugPaths();
        if (a == null || a.session != session) return b;
        if (b == null || b.session != session) return a;
        List<Segment> segments = new ArrayList<>(a.segments);
        segments.addAll(b.segments);
        return new Paths(a.session, segments);
    }

    public static Paths current() {
        Paths paths = visible;
        return paths != null && paths.session == session ? paths : null;
    }

    @FunctionalInterface
    public interface LineSink {
        void line(float ax, float ay, float az, float bx, float by, float bz, int rgb, int alpha);
    }

    /** 音箱标记的前向箭头独立于射线调试开关。近乎垂直时切换横轴，避免箭头退化。 */
    public static void drawFacing(SpeakerState source, float x, float y, float z, int rgb, LineSink sink) {
        if (!source.directional()) return;
        float dx = (float) source.frontX(), dy = (float) source.frontY(), dz = (float) source.frontZ();
        float ax = x + .95f * dx, ay = y + .95f * dy, az = z + .95f * dz;
        float bx = x + .72f * dx, by = y + .72f * dy, bz = z + .72f * dz;
        float sx = Math.abs(dy) < .95f ? dz : dy;
        float sy = Math.abs(dy) < .95f ? 0 : -dx;
        float sz = Math.abs(dy) < .95f ? -dx : 0;
        float scale = .11f / (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        sink.line(x, y, z, ax, ay, az, rgb, 240);
        sink.line(ax, ay, az, bx + scale * sx, by + scale * sy, bz + scale * sz, rgb, 240);
        sink.line(ax, ay, az, bx - scale * sx, by - scale * sy, bz - scale * sz, rgb, 240);
    }

    private record Segment(double ax, double ay, double az, double bx, double by, double bz,
                           boolean returning, int alpha) { }

    public static final class Paths {
        private final Object session;
        private final List<Segment> segments;

        private Paths(Object session, List<Segment> segments) {
            this.session = session;
            this.segments = List.copyOf(segments);
        }

        public void draw(double x, double y, double z, LineSink sink) {
            if (this != current()) return;
            for (Segment s : segments) {
                float bx = (float) (s.bx - x), by = (float) (s.by - y), bz = (float) (s.bz - z);
                sink.line((float) (s.ax - x), (float) (s.ay - y), (float) (s.az - z),
                        bx, by, bz, s.returning ? 0x65F49A : 0x47CEFF, s.alpha);
                if (!s.returning) {
                    // 第一人称下从眼位射出的线可能正对相机，命中标记仍然可见。
                    float r = 0.075f;
                    sink.line(bx - r, by, bz, bx + r, by, bz, 0xFFCA55, 235);
                    sink.line(bx, by - r, bz, bx, by + r, bz, 0xFFCA55, 235);
                    sink.line(bx, by, bz - r, bx, by, bz + r, 0xFFCA55, 235);
                }
            }
        }
    }

    static final class Recorder {
        private final Object token;
        private final int rays;
        private final ArrayList<Segment> segments = new ArrayList<>();
        private int selected;
        private Segment lastReturn;

        Recorder(Object token, int rays) {
            this.token = token;
            this.rays = rays;
        }

        boolean select(int index) {
            // 取均匀分布的纬度，避免只画球顶。每条线只画最后一次可达的回程。
            if (selected >= RAYS || index != (int) ((selected + 0.5) * rays / RAYS)) return false;
            selected++;
            return true;
        }

        void hit(int bounce, double fx, double fy, double fz, double x, double y, double z,
                 double ex, double ey, double ez, boolean reachable, double energy) {
            if (bounce >= HITS) return;
            int alpha = 60 + (int) (150 * Math.sqrt(energy));
            segments.add(new Segment(fx, fy, fz, x, y, z, false, alpha));
            if (reachable) lastReturn = new Segment(x, y, z, ex, ey, ez, true, alpha);
        }

        void endRay() {
            if (lastReturn != null) segments.add(lastReturn);
            lastReturn = null;
        }

        Paths finish() {
            return new Paths(token, segments);
        }
    }
}

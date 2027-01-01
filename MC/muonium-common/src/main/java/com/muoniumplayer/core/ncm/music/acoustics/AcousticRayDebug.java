package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.ArrayList;
import java.util.List;

/** 只记录实际采样的少量路径。开关限本次客户端会话，快照不保留世界或方块。 */
public final class AcousticRayDebug {
    private static final int RAYS = 24;
    private static final int HITS = 4;
    public enum Scope { ALL, LEFT, RIGHT }
    private static volatile Scope scope = Scope.ALL;
    private static volatile Session session;
    private static volatile Frame visible;
    private static volatile boolean frozen;

    static final class Session {
        // 仅音频线程写，采样发布时取最近一个块的耗时。
        volatile long dspNs;
    }

    public record Channel(int rays, int taps, int returns, float coupling, long nanos) { }
    public record Report(boolean paired, Channel left, Channel right, long snapshotNs, long totalNs, long dspNs) { }
    private record Frame(Paths paths, Report report) { }

    private AcousticRayDebug() { }

    public static boolean enabled() { return session != null; }
    public static boolean frozen() { return frozen; }
    public static Scope scope() { return scope; }
    public static void select(Scope next) { scope = next; }

    public static synchronized void setEnabled(boolean enabled) {
        visible = null;
        frozen = false;
        scope = Scope.ALL;
        session = enabled ? new Session() : null;
    }

    public static synchronized void toggleFreeze() {
        if (session == null || visible == null) return;
        frozen = !frozen;
        if (!frozen) {
            // 让缓存立即补一批新路径，不显示冻结前的缓存。
            session = new Session();
            visible = null;
        }
    }

    static Session recordingSession() { return frozen ? null : session; }
    static boolean recording() { return recordingSession() != null; }

    public static boolean needsCapture(Paths cached) {
        Session token = recordingSession();
        return token != null && (cached == null || cached.session != token);
    }

    static Recorder begin(int rays) {
        Session token = recordingSession();
        return token == null ? null : new Recorder(token, rays);
    }

    // 失效、退出世界、超时清除冻结帧。调试会话本身仍由开关控制。
    static synchronized void publish(Paths paths) {
        if (paths == null) {
            if (session != null && visible != null) session = new Session();
            visible = null;
            frozen = false;
            scope = Scope.ALL;
        } else if (paths.session == recordingSession()) {
            visible = new Frame(paths, null);
        }
    }

    private static Paths valid(ListenerSample sample, Session token) {
        Paths paths = sample == null ? null : sample.debugPaths();
        return paths != null && paths.session == token ? paths : null;
    }

    static synchronized void publishFrame(ListenerSample left, ListenerSample right, RoomPlan plan,
                                          StereoPlan pair, SceneRayBudget.Round round,
                                          long snapshotNs, long leftNs, long totalNs) {
        Session token = recordingSession();
        if (token == null) return;
        Paths a = valid(left, token), b = valid(right, token);
        if (a == null && b == null) {
            visible = null;
            return;
        }
        if (pair == null) scope = Scope.ALL;
        Paths paths = pair == null ? a : new Paths(token, a, b);
        Channel first = channel(left, pair == null ? plan : pair.left(), round.left(), leftNs);
        Channel second = pair == null ? null : channel(right, pair.right(), round.right(), totalNs - leftNs);
        visible = new Frame(paths, new Report(pair != null, first, second, snapshotNs, totalNs, token.dspNs));
    }

    private static Channel channel(ListenerSample sample, RoomPlan plan, SceneRayBudget.Share share, long ns) {
        if (sample == null) return null;
        return new Channel(share.rays, plan.tapCount, plan.openings.indirectReturns(), plan.openings.coupled(), ns);
    }

    public static Report report() {
        Frame frame = visible;
        return frame != null && frame.paths.session == session ? frame.report : null;
    }

    public static Paths current() {
        Frame frame = visible;
        return frame != null && frame.paths.session == session ? frame.paths : null;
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

    private record Opening(double x, double y, double z, double fromX, double fromY, double fromZ,
                           double toX, double toY, double toZ, boolean indirect) { }

    public static final class Paths {
        private final Object session;
        private final List<Segment> segments;

        private final List<Opening> openings;
        private final Paths left, right;

        private Paths(Object session, List<Segment> segments, List<Opening> openings) {
            this.session = session;
            this.segments = List.copyOf(segments);
            this.openings = List.copyOf(openings);
            left = right = null;
        }

        private Paths(Object session, Paths left, Paths right) {
            this.session = session;
            this.left = left;
            this.right = right;
            segments = List.of();
            openings = List.of();
        }

        public void draw(double x, double y, double z, LineSink sink) {
            if (this != current()) return;
            Scope selected = scope;
            if (left == null && right == null) drawChannel(x, y, z, sink, 0x47CEFF);
            if (left != null && selected != Scope.RIGHT) left.drawChannel(x, y, z, sink, 0x47CEFF);
            if (right != null && selected != Scope.LEFT) right.drawChannel(x, y, z, sink, 0xFF778F);
        }

        private void drawChannel(double x, double y, double z, LineSink sink, int color) {
            for (Segment s : segments) {
                float bx = (float) (s.bx - x), by = (float) (s.by - y), bz = (float) (s.bz - z);
                sink.line((float) (s.ax - x), (float) (s.ay - y), (float) (s.az - z),
                        bx, by, bz, s.returning ? 0x65F49A : color, s.alpha);
                if (!s.returning) {
                    // 第一人称下从眼位射出的线可能正对相机，命中标记仍然可见。
                    float r = 0.075f;
                    sink.line(bx - r, by, bz, bx + r, by, bz, 0xFFCA55, 235);
                    sink.line(bx, by - r, bz, bx, by + r, bz, 0xFFCA55, 235);
                    sink.line(bx, by, bz - r, bx, by, bz + r, 0xFFCA55, 235);
                }
            }
            for (Opening o : openings) {
                float px = (float) (o.x - x), py = (float) (o.y - y), pz = (float) (o.z - z);
                int orange = 0xFF902B;
                sink.line(px, py - .18f, pz, px, py + .18f, pz, orange, 245);
                sink.line((float) (o.fromX - x), (float) (o.fromY - y), (float) (o.fromZ - z),
                        px, py, pz, orange, 190);
                sink.line(px, py, pz, (float) (o.toX - x), (float) (o.toY - y), (float) (o.toZ - z),
                        orange, o.indirect ? 230 : 170);
            }
        }
    }

    static final class Recorder {
        private final Object token;
        private final int rays;
        private final ArrayList<Segment> segments = new ArrayList<>();
        private final ArrayList<Opening> openings = new ArrayList<>();
        private int directCount, indirectCount;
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

        void opening(double x, double y, double z, double ax, double ay, double az,
                     double bx, double by, double bz, boolean indirect) {
            if (indirect ? indirectCount++ >= 8 : directCount++ >= 8) return;
            openings.add(new Opening(x, y, z, ax, ay, az, bx, by, bz, indirect));
        }

        Paths finish() {
            return new Paths(token, segments, openings);
        }
    }
}

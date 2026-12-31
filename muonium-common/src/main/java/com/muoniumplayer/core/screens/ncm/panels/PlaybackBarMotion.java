package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.motion.FrameDelta;

/** 底栏绘制时钟。只保留上一次实际显示的文字，不持有播放器、会话或纹理。 */
final class PlaybackBarMotion {
    private final FrameDelta clock = new FrameDelta();
    private String key;
    private boolean audible;
    private double change = 500, transport = 500, arrival = 500;
    private boolean waiting;
    final Line title = new Line(0);
    final Line detail = new Line(42);

    boolean sample(String next, boolean ready, boolean playing, long now, double speed) {
        double delta = clock.sampleForward(now);
        double step = delta > 600 ? 500 : Math.min(delta, 80) * Math.max(.35, speed / 3);
        boolean changed = key != null && !key.equals(next);
        change = changed ? 0 : Math.min(500, change + step);
        transport = key != null && !changed && ready && audible != playing ? 0 : Math.min(500, transport + step);
        if (!ready || changed) transport = 500;
        if (ready) audible = playing;
        if (changed) {
            waiting = false;
            arrival = 500;
        } else arrival = Math.min(500, arrival + step);
        key = next;
        title.advance(step);
        detail.advance(step);
        return changed;
    }

    float artwork(boolean available) {
        if (!available) {
            waiting = true;
            return 0;
        }
        if (waiting) arrival = 0;
        waiting = false;
        return smooth(change, 12, 255) * smooth(arrival, 0, 190);
    }

    double coverScale() {
        return 1 - .12 * (1 - smooth(change, 0, 210))
                + .025 * Math.sin(Math.PI * smooth(change, 105, 330));
    }

    float outgoing() { return 1 - smooth(change, 0, 165); }
    float playWave() { return smooth(transport, 0, 380); }
    boolean active() { return change < 330 || title.active() || detail.active(); }

    static float smooth(double age, double start, double end) {
        double t = Math.max(0, Math.min(1, (age - start) / (end - start)));
        return (float) (t * t * (3 - 2 * t));
    }

    static final class Line {
        private final int delay;
        private double elapsed = 500;
        private String current;
        String previous;
        private float from;

        Line(int delay) { this.delay = delay; }

        void update(String next) {
            if (current != null && !current.equals(next)) {
                // 快速切换时只让占比高的一行继续退场，不把尚未出现的中间曲名闪出来。
                if (incoming() >= outgoing()) {
                    previous = current;
                    from = incoming();
                } else from = outgoing();
                elapsed = 0;
            }
            current = next;
        }

        void advance(double step) {
            elapsed = Math.min(500, elapsed + step);
            if (outgoing() == 0) previous = null;
        }

        boolean active() { return elapsed < delay + 265; }
        float incoming() { return smooth(elapsed, 65 + delay, 240 + delay); }
        float outgoing() { return from * (1 - smooth(elapsed, delay, 113 + delay)); }
        double lift() { return 1 - smooth(elapsed, 40 + delay, 265 + delay); }
    }
}

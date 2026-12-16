package com.muoniumplayer.core.rendering.ui;

import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;

import java.util.function.DoubleConsumer;
import java.util.function.LongSupplier;

/** Host wheel units are 1/120 notch. All distances use the receiving widget's layout space. */
public final class ScrollInput {
    private ScrollInput() {}

    public static double target(double actual, double pending, int wheel, double step, double viewport) {
        if (wheel == 0 || viewport <= 0) return pending;
        double delta = -(wheel / 120.0) * step;
        // Reverse from the visible row, not the end of the previous animation.
        if ((pending - actual) * delta < 0) pending = actual;
        double limit = Math.max(step, viewport * .85);
        return actual + Math.max(-limit, Math.min(limit, pending - actual + delta));
    }

    public static double advance(double current, double target, double frameMs) {
        if (frameMs <= 0.0) return current;
        double next = current + (target - current) * (1.0 - Math.exp(-Math.min(64, frameMs) / 42.0));
        return Math.abs(target - next) < .25 ? target : next;
    }

    /** Screen-owned capture. Only the normal, modal-aware click path may start a drag. */
    public static final class Capture {
        private static final ThreadLocal<Capture> PRESS = new ThreadLocal<>();
        private final LongSupplier focus;
        private Bar owner;
        private long focusStamp;
        private boolean visited, consumed;

        public Capture(LongSupplier focus) {
            this.focus = focus;
        }

        public void dispatch(Runnable click) {
            Capture previous = PRESS.get();
            consumed = false;
            focusStamp = focus.getAsLong();
            PRESS.set(this);
            try {
                click.run();
            } finally {
                if (previous == null) PRESS.remove();
                else PRESS.set(previous);
            }
        }

        public boolean active() { return owner != null; }

        public void release() {
            if (owner != null) owner.capture = null;
            owner = null;
        }

        public void beginFrame(boolean held) {
            if (!held || (active() && focusStamp != focus.getAsLong())) release();
            visited = false;
        }

        public void endFrame() {
            if (!visited) release();
        }
    }

    static boolean press(AbstractWidget<?> root, double x, double y) {
        Capture input = Capture.PRESS.get();
        if (input == null) return false;
        if (!input.consumed) input.consumed = root.pressScrollBar(x, y, input);
        return input.consumed;
    }

    /** Painting and hit testing share the exact same gutter and thumb geometry. */
    public static final class Bar {
        private double center, top, height, maximum, grab;
        private Capture capture;
        private boolean hot;
        private float emphasis;
        public double thumbTop, length;

        public boolean active() { return capture != null; }
        public boolean highlighted() { return hot || active(); }
        public double width() { return 2.5 + 1.5 * emphasis; }
        public float opacity() { return .55f + .30f * emphasis; }
        public double left() { return center - width() * .5; }

        private boolean hit(double x, double y) {
            return maximum > .5 && height > length && Math.abs(x - center) <= 5
                    && y >= top && y <= top + height;
        }

        public void layout(double center, double top, double height, double max, double actual,
                           double mouseX, double mouseY) {
            this.center = center;
            this.top = top;
            this.height = height;
            maximum = max;
            length = max > .5 ? Math.min(height, Math.max(14, height * height / (max + height))) : 0;
            thumbTop = top + (height - length) * (max > .5 ? Math.max(0, Math.min(1, actual / max)) : 0);
            hot = hit(mouseX, mouseY);
            emphasis = max <= .5 ? 0f : WidgetFeedback.approach(emphasis, highlighted() ? 1f : 0f);
        }

        public boolean press(double x, double y, Capture input, DoubleConsumer jump) {
            if (!hit(x, y)) return false;
            double offset = maximum * (thumbTop - top) / (height - length);
            if (y < thumbTop || y > thumbTop + length) {
                offset += Math.copySign(height * .9, y - thumbTop);
            } else {
                grab = y - thumbTop;
                capture = input;
                input.owner = this;
            }
            jump.accept(Math.max(0, Math.min(maximum, offset)));
            return true;
        }

        public double drag(double y, double current) {
            if (capture == null) return current;
            if (height <= length || maximum <= .5) {
                capture.release();
                return current;
            }
            capture.visited = true;
            return maximum * Math.max(0, Math.min(1, (y - top - grab) / (height - length)));
        }
    }
}

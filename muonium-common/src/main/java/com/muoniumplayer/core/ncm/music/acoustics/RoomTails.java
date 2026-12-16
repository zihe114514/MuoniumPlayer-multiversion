package com.muoniumplayer.core.ncm.music.acoustics;

/** 音频线程持有两个房间。交接时先转移输入，旧房间的延迟线继续按原阻尼衰减。 */
final class RoomTails {
    private Bank current = new Bank();
    private Bank previous = new Bank();
    private int rate;
    private float sendStep;

    void rebuild(int sampleRate) {
        rate = sampleRate;
        sendStep = 1f / (.040f * rate);
        current.rebuild();
        previous.rebuild();
    }

    void flush() {
        current.clear();
        previous.clear();
    }

    boolean hasOutput() {
        return current.room != null || previous.room != null;
    }

    void update(RoomPlan plan, float wet, float step, int frames) {
        boolean feeding = plan.wet > SceneAcoustics.WET_FLOOR && plan.decaySec > 0;
        if (feeding && current.room != plan) {
            // 往返时重新接回还在响的房间。第三个房间到来时在较近的一组上平滑整定。
            double distance = current.distance(plan);
            if (distance >= 1 && (previous.room == null || previous.distance(plan) + .25 < distance)) {
                Bank old = current;
                current = previous;
                previous = old;
            }
        }
        if (feeding) current.tune(plan, wet, step);
        current.advance(feeding, frames);
        previous.advance(false, frames);
    }

    void process(float l, float r, float[] out) {
        out[0] = out[1] = 0;
        if (current.room != null) current.render(l, r, out);
        if (previous.room != null) previous.render(l, r, out);
    }

    private final class Bank {
        private final FdnTail network = new FdnTail();
        private final TailPredelay predelay = new TailPredelay();
        private final float[] output = new float[2];
        private RoomPlan room;
        private float low, mid, high, amount, send, fade, fadeStep;
        private boolean feeding;

        void rebuild() {
            network.rebuild(rate);
            predelay.rebuild(rate);
            room = null;
        }

        double distance(RoomPlan plan) {
            if (room == null) return Double.POSITIVE_INFINITY;
            // 只有阻尼显著变化才需要保留另一套尾音。纯时序变化交给固定读点淡化。
            return Math.max(decayDifference(room.decaySec, plan.decaySec),
                    decayDifference(room.decayHighSec, plan.decayHighSec));
        }

        private double decayDifference(float a, float b) {
            return Math.abs(a - b) / Math.max(.35, .85 * Math.min(a, b));
        }

        void tune(RoomPlan plan, float wet, float step) {
            float lowTarget = plan.decayLowSec > 0 ? plan.decayLowSec : plan.decaySec;
            float highTarget = plan.decayHighSec > 0 ? plan.decayHighSec : plan.decaySec * (1 - .45f * plan.tone);
            if (room == null) {
                // 首次起声无需淡入发送。已有另一组时，两路发送互补。
                send = previous.room == null ? 1 : 1 - previous.send;
                amount = previous.room == null ? wet : plan.wet;
                fade = 1;
                low = lowTarget;
                mid = plan.decaySec;
                high = highTarget;
            } else {
                amount += (plan.wet - amount) * step;
                low += (lowTarget - low) * step;
                mid += (plan.decaySec - mid) * step;
                high += (highTarget - high) * step;
            }
            room = plan;
            network.update(low, mid, high);
            network.setDiffusion(plan.diffusion);
            predelay.update(plan);
            fadeStep = 1f / (rate * Math.min(1.6f, .28f + .5f * mid));
        }

        void advance(boolean active, int frames) {
            if (room == null) return;
            feeding = active;
            if (!feeding && fade <= 0) {
                clear();
                return;
            }
            network.advanceModulation(frames, rate);
        }

        void render(float l, float r, float[] out) {
            send = feeding ? Math.min(1, send + sendStep) : Math.max(0, send - sendStep);
            fade = feeding ? Math.min(1, fade + sendStep) : Math.max(0, fade - fadeStep);
            predelay.process(l * send, r * send);
            network.process(predelay.left, predelay.right, output);
            float gain = amount * fade * fade * (3 - 2 * fade);
            out[0] += output[0] * gain;
            out[1] += output[1] * gain;
        }

        void clear() {
            if (room == null) return;
            network.flush();
            predelay.flush();
            room = null;
        }
    }
}

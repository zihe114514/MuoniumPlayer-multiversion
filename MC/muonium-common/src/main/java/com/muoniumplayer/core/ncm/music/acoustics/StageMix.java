package com.muoniumplayer.core.ncm.music.acoustics;

import repackage.com.jsyn.unitgen.VariableRateStereoReader;

import java.util.Arrays;

/** 读头与最终输出回调在同一条合成线程。仅保留最近一段的对应关系，不维护第二个播放时钟。 */
final class StageMix implements VariableRateStereoReader.FrameObserver {
    private static final double STEP = 1.0 / (StageMaterial.RATE * .020);
    private final StemClock clock = new StemClock();
    private final double[] gains = {1, 1, 1, 1, 1, 1};
    final double[] output = new double[4];
    private final double[] points = new double[6];
    private final StageCrossover crossover = new StageCrossover();
    private final double[] sends = new double[36];
    private final int tracks;
    private final double[] tailPan = new double[6], tailGain = {1, 1, 1, 1, 1, 1};
    private double fifth, sixth;
    private int routingFrames;
    private double split;
    double fill, sub;
    boolean useFill, useSub;
    boolean useStageTrim;
    volatile boolean renderingExtras;
    volatile StageRack rack;
    StageRack current;
    final StageMaterial material;
    private double amount, mains;
    private int expected = -1;
    boolean buffering;
    private int enabled;
    private boolean toMains, original;
    private int draining;

    StageMix(StageMaterial material, SpeakerLayout rig) {
        this(material, new StageRack(rig), false);
    }

    StageMix(StageMaterial material, StageRack rack, boolean six) {
        if (six && (material == null || !material.ai || material.channels != 6 || !rack.six()))
            throw new IllegalArgumentException("六轨舞台需要六路分离素材");
        this.material = material;
        this.rack = rack;
        tracks = six ? 6 : 4;
        for (int i = 0; i < tracks; i++) sends[i * tracks + i] = 1;
        if (!six) Arrays.fill(sends, 16, 20, .5);
    }

    @Override public void frame(long outputFrame, int sampleFrame, double gain, double l, double r) {
        clock.frame(outputFrame, sampleFrame, gain, l, r);
    }

    boolean prepare(double[] pcm, int offset, int frames, long end, ConcertStage.Controls controls, boolean spatial) {
        return prepare(pcm, offset, frames, end, controls, spatial, null, rack);
    }

    boolean prepare(double[] pcm, int offset, int frames, long end, ConcertStage.Controls controls, boolean spatial,
                    StagePlan plan, StageRack next) {
        buffering = false;
        original = controls.mode() == ConcertStage.Mode.ORIGINAL;
        if (original && amount == 0) return reset();
        if (material != null && !clock.aligned(pcm, offset, frames, end, material)) return reset();
        if (tracks == 6) {
            int first = clock.source();
            if (first != expected) reset();
            expected = first + frames;
            buffering = !material.playable(first, frames, amount > 0);
            if (buffering && (amount == 0 || material.availableEnd(first) < expected)) return reset();
            original |= buffering;
        }
        if (current != next) {
            for (int i = 0; i < (tracks == 6 ? 6 : 5); i++) {
                if (current == null || current.source(i) != next.source(i)) {
                    routingFrames = 960;
                    break;
                }
            }
            current = next;
        }
        toMains = !spatial || controls.mode() == ConcertStage.Mode.MAINS;
        useStageTrim = spatial && controls.mode() == ConcertStage.Mode.FOUR;
        if (amount == 0) mains = toMains ? 1 : 0;
        else if (!spatial) mains = 1;
        if (!toMains) draining = StageMaterial.RATE * 3 / 5 + 2048;
        else draining = spatial ? Math.max(0, draining - frames) : 0;
        if (renderingExtras != (draining > 0)) renderingExtras = draining > 0;
        useFill = draining > 0 && plan != null && plan.fill() != null && plan.fill().emitter == next.fill;
        useSub = draining > 0 && plan != null && plan.sub() != null && plan.sub().emitter == next.sub;
        if (tracks == 4 && (useSub || split > 0)) crossover.beginBlock();
        enabled = controls.solo() < 0 ? ~controls.muted() : 1 << controls.solo();
        return true;
    }


    boolean reset() {
        amount = 0;
        expected = -1;
        draining = 0;
        if (renderingExtras) renderingExtras = false;
        if (split != 0) crossover.clear();
        split = fifth = sixth = 0;
        return false;
    }

    boolean hasExtraOutput() { return draining > 0; }

    /** 共享同一晚混响，保留少量入射方向。人声与贝斯减少发送，防止长尾掩盖歌词和低频节奏。 */
    void aimTail(int slot, double x, double y, double z, double rx, double ry, double rz, int frames) {
        double side = (x * rx + y * ry + z * rz) / Math.max(.7, Math.sqrt(x*x + y*y + z*z));
        double send = switch (current.source(slot)) { case 0 -> .66; case 2 -> .78; default -> 1; };
        double step = Math.min(1, frames / (StageMaterial.RATE * .035));
        tailPan[slot] += (.32 * side - tailPan[slot]) * step;
        tailGain[slot] += (send - tailGain[slot]) * step;
    }

    void addTail(int slot, float signal, float[] wet, int index) {
        double input = signal * tailGain[slot];
        wet[index] += (float) (input * (1 - tailPan[slot]));
        wet[index + 1] += (float) (input * (1 + tailPan[slot]));
    }

    private static double ramp(double x, boolean on) {
        return on ? Math.min(1, x + STEP) : Math.max(0, x - STEP);
    }

    private double route(int slot) {
        int target = current.source(slot);
        if (routingFrames == 0) return target < 0
                ? .5 * (points[0] + points[1] + points[2] + points[3]) : points[target];
        double sum = 0;
        for (int i = 0; i < tracks; i++) {
            int at = slot * tracks + i;
            double weight = target < 0 ? .5 : target == i ? 1 : 0;
            sends[at] += (weight - sends[at]) / routingFrames;
            sum += points[i] * sends[at];
        }
        return sum;
    }

    // 缺失的侧箱折回同侧主箱，恢复后淡入独立声路。六路都保持全频。
    private void concert(double l, double r, double level, int frame) {
        material.points(frame, points);
        double left = 0, right = 0;
        for (int i = 0; i < 6; i++) {
            double v = points[i] *= gains[i] * 1.55;
            double pan = i == 4 ? -.55 : i == 5 ? .55 : i == 1 ? .22 : 0;
            left += v * (1 - pan);
            right += v * (1 + pan);
        }
        double spatial = 1 - mains;
        for (int i = 0; i < 4; i++) output[i] = route(i) * spatial;
        double wingL = route(4) * spatial, wingR = route(5) * spatial;
        if (routingFrames > 0) routingFrames--;
        fifth = useFill ? ramp(fifth, true) : 0;
        sixth = useSub ? ramp(sixth, true) : 0;
        fill = wingL * fifth * level;
        sub = wingR * sixth * level;
        output[0] += left * mains + wingL * (1 - fifth);
        output[1] += right * mains + wingR * (1 - sixth);
        output[0] = l * (1 - amount) + output[0] * level;
        output[1] = r * (1 - amount) + output[1] * level;
        output[2] *= level;
        output[3] *= level;
    }

    void next(double l, double r) {
        amount = ramp(amount, !original);
        mains = ramp(mains, toMains);
        for (int i = 0; i < tracks; i++) gains[i] = ramp(gains[i], (enabled & (1 << i)) != 0);
        double level = amount;
        if (tracks == 6) {
            int frame = clock.source();
            concert(l, r, level * clock.advance(), frame);
            return;
        }
        if (material == null) {
            // 普通立体声的后排是较轻的同侧补声，不宣称分离出了乐器。
            points[0] = l * gains[0] * .8;
            points[1] = r * gains[1] * .8;
            points[2] = l * gains[2] * .32;
            points[3] = r * gains[3] * .32;
            points[4] = points[0] + points[2] * .625;
            points[5] = points[1] + points[3] * .625;
        } else {
            material.split(clock.source(), gains, points);
            level *= clock.advance();
        }
        // 分频在路由之前，每条轨只滤一次。低音炮不可用或静音时自动恢复全频。
        boolean bass = useSub && current.db(StageRack.SUB) > StageRack.MUTE_DB && !toMains && !original;
        sub = 0;
        if (bass || split > 0) {
            split = ramp(split, bass);
            double mono = 0;
            for (int i = 0; i < 4; i++) {
                mono += points[i];
                points[i] += (crossover.high(i, points[i]) - points[i]) * split;
            }
            sub = crossover.low(mono * .5) * split * level * (1 - mains);
            if (split == 0) crossover.clear();
        }
        for (int i = 0; i < 4; i++) output[i] = route(i) * (1 - mains);
        fill = useFill || routingFrames > 0 ? route(4) * level * (1 - mains) : 0;
        if (routingFrames > 0) routingFrames--;
        output[0] += points[4] * mains;
        output[1] += points[5] * mains;
        output[0] = l * (1 - amount) + output[0] * level;
        output[1] = r * (1 - amount) + output[1] * level;
        output[2] *= level;
        output[3] *= level;
    }
}

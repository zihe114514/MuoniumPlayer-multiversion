package com.muoniumplayer.core.ncm.music.acoustics;

import repackage.com.jsyn.unitgen.VariableRateStereoReader;

import java.util.Arrays;

/** 读头与最终输出回调在同一条合成线程。仅保留最近一段的对应关系，不维护第二个播放时钟。 */
final class StageMix implements VariableRateStereoReader.FrameObserver {
    private static final int SIZE = 512, MASK = SIZE - 1;
    private static final double STEP = 1.0 / (StageMaterial.RATE * .020);
    private final long[] stamp = new long[SIZE];
    private final int[] source = new int[SIZE];
    private final double[] amp = new double[SIZE], left = new double[SIZE], right = new double[SIZE];
    private final double[] gains = {1, 1, 1, 1};
    final double[] output = new double[4];
    private final double[] points = new double[6];
    private final StageCrossover crossover = new StageCrossover();
    private final double[] sends = new double[20];
    private int routingFrames;
    private double split;
    double fill, sub;
    boolean useFill, useSub;
    boolean useStageTrim;
    volatile boolean renderingExtras;
    volatile StageRack rack;
    StageRack current;
    final StageMaterial material;
    private int index;
    private double amount, mains;
    private int enabled;
    private boolean toMains, original;
    private int draining;

    StageMix(StageMaterial material, SpeakerLayout rig) {
        this.material = material;
        rack = new StageRack(rig);
        for (int i = 0; i < 4; i++) sends[i * 4 + i] = 1;
        Arrays.fill(sends, 16, 20, .5);
        Arrays.fill(stamp, Long.MIN_VALUE);
    }

    @Override public void frame(long outputFrame, int sampleFrame, double gain, double l, double r) {
        int i = (int) outputFrame & MASK;
        stamp[i] = outputFrame;
        source[i] = sampleFrame;
        amp[i] = gain;
        left[i] = l;
        right[i] = r;
    }

    boolean prepare(double[] pcm, int offset, int frames, long end, ConcertStage.Controls controls, boolean spatial) {
        return prepare(pcm, offset, frames, end, controls, spatial, null, rack);
    }

    boolean prepare(double[] pcm, int offset, int frames, long end, ConcertStage.Controls controls, boolean spatial,
                    StagePlan plan, StageRack next) {
        original = controls.mode() == ConcertStage.Mode.ORIGINAL;
        if (original && amount == 0) return reset();
        if (material != null && !aligned(pcm, offset, frames, end)) return reset();
        if (current != next) {
            for (int i = 0; i < 5; i++) {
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
        if (useSub || split > 0) crossover.beginBlock();
        enabled = controls.solo() < 0 ? ~controls.muted() : 1 << controls.solo();
        return true;
    }

    private boolean aligned(double[] pcm, int offset, int frames, long end) {
        if (pcm.length / 2 > SIZE) return false;
        long start = end - pcm.length / 2 + offset;
        index = (int) start & MASK;
        int first = source[index];
        if (first < 0 || first > material.frames - frames) return false;
        for (int f = 0; f < frames; f++) {
            int i = (index + f) & MASK;
            int p = 2 * (offset + f);
            // 不覆盖其他播放器、转场、失效的队列数据或未识别的后处理。
            if (stamp[i] != start + f || source[i] != first + f
                    || !(Math.abs(left[i] - pcm[p]) < 1e-5 && Math.abs(right[i] - pcm[p + 1]) < 1e-5)
                    || !Double.isFinite(amp[i])) return false;
        }
        return true;
    }

    boolean reset() {
        amount = 0;
        draining = 0;
        if (renderingExtras) renderingExtras = false;
        if (split != 0) crossover.clear();
        split = 0;
        return false;
    }

    boolean hasExtraOutput() { return draining > 0; }

    private static double ramp(double x, boolean on) {
        return on ? Math.min(1, x + STEP) : Math.max(0, x - STEP);
    }

    private double route(int slot) {
        int target = current.source(slot);
        if (routingFrames == 0) return target < 0
                ? .5 * (points[0] + points[1] + points[2] + points[3]) : points[target];
        double sum = 0;
        for (int i = 0; i < 4; i++) {
            int at = slot * 4 + i;
            double weight = target < 0 ? .5 : target == i ? 1 : 0;
            sends[at] += (weight - sends[at]) / routingFrames;
            sum += points[i] * sends[at];
        }
        return sum;
    }

    void next(double l, double r) {
        amount = ramp(amount, !original);
        mains = ramp(mains, toMains);
        for (int i = 0; i < 4; i++) gains[i] = ramp(gains[i], (enabled & (1 << i)) != 0);
        double level = amount;
        if (material == null) {
            // 普通立体声的后排是较轻的同侧补声，不宣称分离出了乐器。
            points[0] = l * gains[0] * .8;
            points[1] = r * gains[1] * .8;
            points[2] = l * gains[2] * .32;
            points[3] = r * gains[3] * .32;
            points[4] = points[0] + points[2] * .625;
            points[5] = points[1] + points[3] * .625;
        } else {
            material.split(source[index], gains, points);
            level *= amp[index];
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
        index = (index + 1) & MASK;
    }
}

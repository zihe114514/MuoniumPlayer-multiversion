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
    final SpeakerLayout rig;
    final StageMaterial material;
    private int index;
    private double amount, mains;
    private int enabled;
    private boolean toMains, original;
    private int draining;

    StageMix(StageMaterial material, SpeakerLayout rig) {
        this.material = material;
        this.rig = rig;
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
        original = controls.mode() == ConcertStage.Mode.ORIGINAL;
        if (original && amount == 0) return false;
        if (pcm.length / 2 > SIZE) return reset();
        long start = end - pcm.length / 2 + offset;
        index = (int) start & MASK;
        int first = source[index];
        if (first < 0 || first > material.frames - frames) return reset();
        for (int f = 0; f < frames; f++) {
            int i = (index + f) & MASK;
            int p = 2 * (offset + f);
            // 不覆盖其他播放器、转场、失效的队列数据或未识别的后处理。
            if (stamp[i] != start + f || source[i] != first + f
                    || !(Math.abs(left[i] - pcm[p]) < 1e-5 && Math.abs(right[i] - pcm[p + 1]) < 1e-5)
                    || !Double.isFinite(amp[i])) return reset();
        }
        toMains = !spatial || controls.mode() == ConcertStage.Mode.MAINS;
        if (amount == 0) mains = toMains ? 1 : 0;
        else if (!spatial) mains = 1;
        // 切主扩后只保留最长传播时间，避免一直处理两路静音。
        if (!toMains) draining = StageMaterial.RATE / 2 + 2048;
        else draining = spatial ? Math.max(0, draining - frames) : 0;
        enabled = controls.solo() < 0 ? ~controls.muted() : 1 << controls.solo();
        return true;
    }

    boolean reset() {
        amount = 0;
        draining = 0;
        return false;
    }

    boolean hasExtraOutput() { return draining > 0; }

    private static double ramp(double x, boolean on) {
        return on ? Math.min(1, x + STEP) : Math.max(0, x - STEP);
    }

    void next(double l, double r) {
        amount = ramp(amount, !original);
        mains = ramp(mains, toMains);
        for (int i = 0; i < 4; i++) gains[i] = ramp(gains[i], (enabled & (1 << i)) != 0);
        material.read(source[index], gains, mains, output);
        double level = amp[index] * amount;
        output[0] = l * (1 - amount) + output[0] * level;
        output[1] = r * (1 - amount) + output[1] * level;
        output[2] *= level;
        output[3] *= level;
        index = (index + 1) & MASK;
    }
}

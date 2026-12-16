package com.muoniumplayer.core.ncm.music.acoustics;

import repackage.com.jsyn.unitgen.VariableRateStereoReader;
import java.util.Arrays;

/** 一份读头时钟对应一首歌。所有帧记录和消费均在同一条 JSyn 线程。 */
final class StemClock implements VariableRateStereoReader.FrameObserver {
    private static final int SIZE = 512, MASK = SIZE - 1;
    private final long[] stamp = new long[SIZE];
    private final int[] source = new int[SIZE];
    private final double[] amp = new double[SIZE], left = new double[SIZE], right = new double[SIZE];
    private int index;

    StemClock() { Arrays.fill(stamp, Long.MIN_VALUE); }

    @Override public void frame(long outputFrame, int sampleFrame, double gain, double l, double r) {
        int i = (int) outputFrame & MASK;
        stamp[i] = outputFrame;
        source[i] = sampleFrame;
        amp[i] = gain;
        left[i] = l;
        right[i] = r;
    }

    boolean aligned(double[] pcm, int offset, int frames, long end, StageMaterial material) {
        return aligned(pcm, offset, frames, end, material.frames);
    }

    boolean aligned(double[] pcm, int offset, int frames, long end, int length) {
        if (pcm.length / 2 > SIZE) return false;
        long start = end - pcm.length / 2 + offset;
        index = (int) start & MASK;
        int first = source[index];
        if (first < 0 || first > length - frames) return false;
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

    int source() { return source[index]; }

    double advance() {
        double gain = amp[index];
        index = (index + 1) & MASK;
        return gain;
    }
}

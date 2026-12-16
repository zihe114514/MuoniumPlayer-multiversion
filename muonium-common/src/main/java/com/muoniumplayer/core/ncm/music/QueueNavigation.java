package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.CloudMusic.PlayMode;

/** 只计算目标。手动切歌、预备、自然结束在单曲循环和随机队尾有不同语义。 */
final class QueueNavigation {
    private QueueNavigation() {}

    static int manual(int current, int size, int direction, PlayMode mode) {
        if (size <= 0 || (direction != -1 && direction != 1)) return -1;
        int target = current + direction;
        if (target >= 0 && target < size) return target;
        if (mode == PlayMode.Sequential) return -1;
        return Math.floorMod(target, size);
    }

    static int preview(int current, int size, PlayMode mode, boolean fm, boolean pending, boolean moved) {
        if (moved || current < 0 || current >= size) return -1;
        if (!fm && mode == PlayMode.LoopSingle && !pending) return -1;
        if (current + 1 < size) return current + 1;
        // 随机队尾尚未重洗，不提前承诺下一首。
        return !fm && mode == PlayMode.LoopInList ? 0 : -1;
    }

    record Advance(int index, boolean newCycle, boolean shuffle) {}

    /** 顺序播放和 FM 以 size 表示已走完，交给原播放循环退出或续批。 */
    static Advance finish(int current, int size, PlayMode mode, boolean fm, boolean pending, boolean moved) {
        boolean repeat = !fm && mode == PlayMode.LoopSingle && !pending;
        int next = moved || repeat ? current : current + 1;
        if (fm || mode == PlayMode.Sequential || size == 0) return new Advance(next, false, false);
        if (next >= size || next < 0) return new Advance(0, true, mode == PlayMode.Random);
        return new Advance(next, false, false);
    }
}

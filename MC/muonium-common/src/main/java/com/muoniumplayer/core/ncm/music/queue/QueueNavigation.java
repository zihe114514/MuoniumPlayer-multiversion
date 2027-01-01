package com.muoniumplayer.core.ncm.music.queue;

import com.muoniumplayer.core.ncm.music.CloudMusic.PlayMode;
import com.muoniumplayer.core.ncm.music.dto.Music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 手动切歌、预备和自然结束的选曲规则。仅显式洗牌方法修改传入列表，不写播放器全局状态。 */
public final class QueueNavigation {
    private QueueNavigation() {}

    /** 优先使用原槽位，换位后按对象身份查找，避免跳到同曲的另一次入队。 */
    public static int findEntry(List<Music> queue, int preferred, Music selected) {
        if (selected == null) return -1;
        if (preferred >= 0 && preferred < queue.size() && queue.get(preferred) == selected) return preferred;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i) == selected) return i;
        }
        return -1;
    }

    /** 调用方持有账本锁，并在成功时将播放指针移至首位。 */
    public static boolean shuffleAroundCurrent(List<Music> queue, int index, Music playing) {
        if (queue == null || queue.size() < 2) return false;
        int current = findEntry(queue, index, playing);
        if (current < 0) current = Math.max(0, Math.min(index, queue.size() - 1));
        List<Music> shuffled = new ArrayList<>(queue);
        Music anchor = shuffled.remove(current);
        Collections.shuffle(shuffled);
        shuffled.add(0, anchor);
        Collections.copy(queue, shuffled);
        return true;
    }

    /** 跨轮随机播放时，队列中有其他曲目就避免立即重复。 */
    public static void shuffleNextCycle(List<Music> songs, Music justFinished) {
        if (songs.size() < 2) {
            return;
        }

        Collections.shuffle(songs);

        // 避免一个随机轮次结束后立刻又播放刚刚结束的那首。
        if (justFinished != null && songs.get(0).equals(justFinished)) {
            for (int i = 1; i < songs.size(); i++) {
                if (!songs.get(i).equals(justFinished)) {
                    Collections.swap(songs, 0, i);
                    break;
                }
            }
        }
    }

    public static int manual(int current, int size, int direction, PlayMode mode) {
        if (size <= 0 || (direction != -1 && direction != 1)) return -1;
        int target = current + direction;
        if (target >= 0 && target < size) return target;
        if (mode == PlayMode.Sequential) return -1;
        return Math.floorMod(target, size);
    }

    public static int preview(int current, int size, PlayMode mode, boolean fm, boolean pending, boolean moved) {
        if (moved || current < 0 || current >= size) return -1;
        if (!fm && mode == PlayMode.LoopSingle && !pending) return -1;
        if (current + 1 < size) return current + 1;
        // 随机队尾尚未重洗，不提前承诺下一首。
        return !fm && mode == PlayMode.LoopInList ? 0 : -1;
    }

    public record Advance(int index, boolean newCycle, boolean shuffle) {}

    /** 顺序播放和 FM 以 size 表示已走完，交给原播放循环退出或续批。 */
    public static Advance finish(int current, int size, PlayMode mode, boolean fm, boolean pending, boolean moved) {
        boolean repeat = !fm && mode == PlayMode.LoopSingle && !pending;
        int next = moved || repeat ? current : current + 1;
        if (fm || mode == PlayMode.Sequential || size == 0) return new Advance(next, false, false);
        if (next >= size || next < 0) return new Advance(0, true, mode == PlayMode.Random);
        return new Advance(next, false, false);
    }
}

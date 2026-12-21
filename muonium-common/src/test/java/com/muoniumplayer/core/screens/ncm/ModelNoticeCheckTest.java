package com.muoniumplayer.core.screens.ncm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ModelNoticeCheckTest {
    @Test
    @DisplayName("旧检查结束后不能覆盖重置后检查的结果")
    void resetKeepsWorkerResultsInTheirOwnTicket() {
        ModelNoticeCheck check = new ModelNoticeCheck();
        List<Runnable> tasks = new ArrayList<>();

        assertFalse(check.poll(() -> {
            // 模拟文件检查已开始，检查结束前玩家关闭并重新打开播放器。
            check.reset();
            check.poll(() -> false, tasks::add);
            return true;
        }, tasks::add));

        tasks.get(0).run();
        assertFalse(check.poll(() -> true, tasks::add));
        assertFalse(check.complete());
        tasks.get(1).run();
        assertFalse(check.poll(() -> true, tasks::add));
        assertEquals(2, tasks.size());
        assertTrue(check.complete());
    }

    @Test
    @DisplayName("等待时只提交一个检查任务")
    void repeatedPollsSharePendingTicket() {
        ModelNoticeCheck check = new ModelNoticeCheck();
        List<Runnable> tasks = new ArrayList<>();

        for (int frame = 0; frame < 120; frame++) {
            assertFalse(check.poll(() -> true, tasks::add));
        }
        assertEquals(1, tasks.size());
        tasks.get(0).run();
        assertTrue(check.poll(() -> false, tasks::add));
        assertTrue(check.complete());
        assertFalse(check.poll(() -> false, tasks::add));
    }

    @Test
    void failedProbeShowsNoticeOnce() {
        ModelNoticeCheck check = new ModelNoticeCheck();
        assertTrue(check.poll(() -> { throw new SecurityException("unreadable"); }, Runnable::run));
        assertTrue(check.complete());
        assertFalse(check.poll(() -> true, Runnable::run));
    }
}

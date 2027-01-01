package com.muoniumplayer.core.ncm.music.acoustics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SceneRayBudgetTest {
    private static RoomPlan speaker(float gain) {
        return new RoomPlan(20000, 0, 1, 1, 0, 0, .28f, 0, 0, 1,
                null, null, null, gain, 20000, 0, 4, false, 1, .5f, true, 4, 0, 0);
    }

    private static int count(SceneRayBudget.Share share, boolean moved) {
        return share.allocate(moved, 384, 1024);
    }

    @Test void weightedSharesFollowAudibilityWithoutSwitchingSides() {
        var budget = new SceneRayBudget();
        var left = speaker(1);
        var right = speaker(.01f);
        var pair = StereoPlan.of(left, right);
        var first = budget.begin(3);
        assertEquals(192, count(first.left(), true));
        assertEquals(192, count(first.right(), true));
        budget.accept(first, pair, 1_000_000);
        var next = budget.begin(3);
        assertEquals(240, count(next.left(), true));
        assertEquals(144, count(next.right(), true));
        for (int i = 0; i < 16; i++) {
            budget.accept(next, pair, 1_000_000);
            next = budget.begin(3);
            assertEquals(384, count(next.left(), true) + count(next.right(), true));
            assertTrue(next.right().rays >= 96);
        }
        assertSame(left, pair.left());
        assertSame(right, pair.right());
        assertEquals(384, count(budget.begin(2).right(), true));
        assertEquals(256, count(budget.begin(1).left(), false));
        budget.reset();
        assertEquals(128, count(budget.begin(3).right(), false));
    }

    @Test void slowPairDropsAsOneAndCachedFramesDoNotTriggerRecovery() {
        var budget = new SceneRayBudget();
        for (boolean moving : new boolean[]{true, false}) {
            for (int i = 0; i < 4; i++) {
                var round = budget.begin(3);
                count(round.left(), moving);
                count(round.right(), moving);
                budget.accept(round, null, 22_000_000);
            }
            for (int i = 0; i < 10; i++) budget.accept(budget.begin(3), null, 500);
            var lowest = budget.begin(3);
            assertEquals(moving ? 96 : 64, count(lowest.left(), moving) + count(lowest.right(), moving));
            for (int i = 0; i < 3; i++) {
                var quick = budget.begin(3);
                count(quick.left(), moving);
                count(quick.right(), moving);
                budget.accept(quick, null, 1_000_000);
            }
            assertEquals(moving ? 96 : 64, count(budget.begin(3).left(), moving));
        }
    }

    @Test void differentCacheStatesStillRespectTheGlobalCeiling() {
        var budget = new SceneRayBudget();
        for (int i = 0; i < 12; i++) {
            var round = budget.begin(3);
            int left = count(round.left(), i % 2 == 0);
            int right = count(round.right(), i % 2 != 0);
            assertTrue(left >= 32 && right >= 32 && left + right <= 384);
            budget.accept(round, StereoPlan.of(speaker(.01f), speaker(1)), 25_000_000);
        }
    }
}

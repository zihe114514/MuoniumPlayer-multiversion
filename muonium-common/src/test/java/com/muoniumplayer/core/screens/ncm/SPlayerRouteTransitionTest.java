package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SPlayerRouteTransitionTest {

    @Test
    void normalSwitchFollowsSequentialOutInTimingWithZeroOverlap() {
        SPlayerRouteTransition transition = new SPlayerRouteTransition();
        transition.begin(true, 1.0f, false, false);
        assertTrue(transition.isRunning());
        assertTrue(transition.isLeaving());
        assertEquals(1.0f, transition.oldAlpha(), 1e-5f);
        assertEquals(0.0f, transition.newAlpha(), 1e-5f);

        // At default 3.0x speed, OUT takes 100ms: halfway through OUT, new page stays at 0 alpha.
        transition.step(50.0, 3.0);
        assertTrue(transition.isLeaving());
        assertTrue(transition.oldAlpha() > 0f && transition.oldAlpha() < 1f);
        assertEquals(0.0f, transition.newAlpha(), 1e-5f);
        assertFalse(transition.consumeCompletedLeave());

        // Completing OUT (100ms total) finishes old page and starts IN at 0.
        transition.step(50.0, 3.0);
        assertFalse(transition.isLeaving());
        assertTrue(transition.consumeCompletedLeave());
        assertEquals(0.0f, transition.oldAlpha(), 1e-5f);
        assertEquals(0.0f, transition.newAlpha(), 1e-5f);
        assertTrue(transition.isRunning());

        // At default 3.0x speed, IN takes 180ms.
        transition.step(90.0, 3.0);
        assertTrue(transition.isRunning());
        assertTrue(transition.newAlpha() > 0f && transition.newAlpha() < 1f);
        assertEquals(0.0f, transition.oldAlpha(), 1e-5f);

        transition.step(90.0, 3.0);
        assertFalse(transition.isRunning());
        assertEquals(1.0f, transition.newAlpha(), 1e-5f);
    }

    @Test
    void rapidClickDuringLeaveKeepsOutgoingFadeContinuous() {
        SPlayerRouteTransition transition = new SPlayerRouteTransition();
        transition.begin(true, 1.0f, false, false);
        transition.step(60.0, 3.0);
        float alphaBeforeSecondClick = transition.oldAlpha();
        assertTrue(alphaBeforeSecondClick < 0.7f);

        // Interrupting while still in OUT must not reset oldAlpha back to 1.0.
        transition.begin(true, 1.0f, false, false);
        assertTrue(transition.isLeaving());
        assertEquals(alphaBeforeSecondClick, transition.oldAlpha(), 1e-5f);
        assertEquals(0.0f, transition.newAlpha(), 1e-5f);
    }

    @Test
    void interruptingEnterStartsLeaveFromCurrentAlpha() {
        SPlayerRouteTransition transition = new SPlayerRouteTransition();
        transition.begin(false, 0f, false, false);
        assertEquals(SPlayerRouteTransition.Phase.IN, transition.phase());
        transition.step(75.0, 3.0);
        float midAlpha = transition.newAlpha();
        assertTrue(midAlpha > 0.2f && midAlpha < 0.99f);

        transition.begin(true, midAlpha, false, false);
        assertEquals(SPlayerRouteTransition.Phase.OUT, transition.phase());
        assertEquals(midAlpha, transition.oldAlpha(), 1e-5f);
        assertEquals(0.0f, transition.newAlpha(), 1e-5f);
    }

    @Test
    void coverHeroSkipsOutInWaitAndDrives320msSharedCurve() {
        SPlayerRouteTransition transition = new SPlayerRouteTransition();
        transition.begin(true, 1.0f, false, true);
        assertTrue(transition.isCoverHero());
        assertFalse(transition.isLeaving());
        assertEquals(0.0f, transition.oldAlpha(), 1e-5f);
        assertEquals(1.0f, transition.newAlpha(), 1e-5f);
        assertEquals(0.0, transition.coverEased(), 1e-6);

        // Keep visible travel in both halves.
        transition.step(160.0, 3.0);
        assertTrue(transition.isRunning());
        assertTrue(transition.coverEased() > .60 && transition.coverEased() < .80);

        transition.step(160.0, 3.0);
        assertFalse(transition.isRunning());
        assertEquals(1.0, transition.coverEased(), 1e-6);
    }

    @Test
    void soloFadeSkipsOutStageForSourceSwitch() {
        SPlayerRouteTransition transition = new SPlayerRouteTransition();
        transition.begin(true, 1.0f, true, false);
        assertEquals(SPlayerRouteTransition.Phase.IN, transition.phase());
        assertEquals(0.0f, transition.oldAlpha(), 1e-5f);
    }

    @Test
    void frameRateDoesNotChangeFeedbackDuration() {
        for (int hz : new int[]{30, 60, 120, 144, 240}) {
            long start = 10_000_000_000L;
            try {
                SPlayerStyle.beginFrame(start);
                float value = 0;
                int frames = 0;
                while (value < 1 && frames < hz) {
                    SPlayerStyle.beginFrame(start + Math.round(++frames * 1e9 / hz));
                    value = SPlayerStyle.approach(value, 1);
                }
                assertEquals(1f, value);
                assertEquals(140, frames * 1000.0 / hz, 1000.0 / hz);
            } finally {
                SPlayerStyle.endFrame();
            }
        }
    }

    @Test
    void interruptedLiftRetainsPositionAndHeroStaysAnchored() {
        var route = new SPlayerRouteTransition();
        route.begin(false, 0, false, false);
        route.step(65, 3);
        double lift = route.enterOffset(false);
        assertTrue(lift > 0);
        assertEquals(-lift, route.enterOffset(true), 1e-6);
        route.captureDirection(false, true);
        route.begin(true, route.newAlpha(), false, false);
        assertEquals(lift, route.leaveOffset(), 1e-6);
        route.step(300, 3);
        assertEquals(0, route.enterOffset(true));
        route.begin(true, 1f, false, true);
        assertEquals(0, route.enterOffset(false));
    }
}

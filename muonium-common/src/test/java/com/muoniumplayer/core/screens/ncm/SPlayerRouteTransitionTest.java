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

        // At default 3.0x speed, IN takes 150ms.
        transition.step(75.0, 3.0);
        assertTrue(transition.isRunning());
        assertTrue(transition.newAlpha() > 0f && transition.newAlpha() < 1f);
        assertEquals(0.0f, transition.oldAlpha(), 1e-5f);

        transition.step(75.0, 3.0);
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
    void coverHeroSkipsOutInWaitAndDrives260msExpoCurve() {
        SPlayerRouteTransition transition = new SPlayerRouteTransition();
        transition.begin(true, 1.0f, false, true);
        assertTrue(transition.isCoverHero());
        assertFalse(transition.isLeaving());
        assertEquals(0.0f, transition.oldAlpha(), 1e-5f);
        assertEquals(1.0f, transition.newAlpha(), 1e-5f);
        assertEquals(0.0, transition.coverEased(), 1e-6);

        // Halfway (130ms of 260ms at 3.0x speed), expo curve is near end (> 0.9) and root stays crisp.
        transition.step(130.0, 3.0);
        assertTrue(transition.isRunning());
        assertTrue(transition.coverEased() > 0.85 && transition.coverEased() < 1.0);

        transition.step(130.0, 3.0);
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
}

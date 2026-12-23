package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PanelHistoryTest {
    @Test
    void revisitsKeepTheSamePanelAndReplacementKeepsForwardHistory() {
        PanelHistory<Object> history = new PanelHistory<>(3);
        Object a = new Object(), b = new Object(), c = new Object();
        history.push(a);
        history.push(a);
        assertFalse(history.canBack());
        history.push(b);
        assertSame(a, history.back());
        history.replace(c);
        assertSame(b, history.forward());
        assertSame(c, history.back());
        history.push(a);
        assertFalse(history.canForward());
        history.reset(b);
        assertFalse(history.canBack());
        assertFalse(history.canForward());
    }

    @Test
    void boundedHistoryDropsOppositeEndsWhenPushingOrPrependingHome() {
        PanelHistory<String> history = new PanelHistory<>(2);
        history.replace("a");
        history.push("b");
        history.push("c");
        assertEquals("b", history.back());
        assertNull(history.back());
        history.prepend("home");
        assertEquals("b", history.forward());
        assertNull(history.forward());
        assertEquals("home", history.back());
        history.reset(null);
        assertNull(history.forward());
    }
}

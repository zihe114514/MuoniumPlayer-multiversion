package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StartupPerformanceTest {
    @Test void lifecycleCountsOnlyVisibleAndCompletedFrames() {
        var clock = new StartupPerformance();
        var open = PlaybackPerformance.Metric.OPEN;
        int count = open.summary().count();
        clock.open(10, true);
        clock.close();
        clock.surface(11);
        assertEquals(count, open.summary().count());
        clock.open(20, true);
        clock.surface(21);
        clock.surface(22);
        assertEquals(count + 1, open.summary().count());
        var interactive = PlaybackPerformance.Metric.INTERACTIVE;
        int ready = interactive.summary().count();
        clock.interactive(30);
        clock.interactive(40);
        assertEquals(ready + 1, interactive.summary().count());
    }
}

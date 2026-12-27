package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackPerformanceTest {
    @Test void onlySustainedRepeatsExtendTheNetworkWindow() {
        assertEquals(24_000_000L, SelectionSignal.networkWindow(2_000_000L, true));
        assertEquals(24_000_000L, SelectionSignal.networkWindow(100_000_000L, false));
        assertEquals(65_000_000L, SelectionSignal.networkWindow(50_000_000L, true));
        assertEquals(115_000_000L, SelectionSignal.networkWindow(100_000_000L, true));
        assertEquals(145_000_000L, SelectionSignal.networkWindow(134_000_000L, true));
        assertEquals(24_000_000L, SelectionSignal.networkWindow(160_000_000L, true));
    }

    @Test void percentilesAreBoundedAndUseNearestRank() {
        long[] nanos = new long[20];
        for (int i = 0; i < 20; i++) nanos[i] = (20L - i) * 1_000_000;
        var summary = PlaybackPerformance.summarize(nanos, nanos.length);
        assertEquals(10.5, summary.medianMs());
        assertEquals(19, summary.p95Ms());
        assertEquals(0, PlaybackPerformance.summarize(nanos, 0).count());
    }

    @Test void noDoubleCountingOnTicksOrDuringAnOverlappingTransition() {
        var observer = new PlaybackPerformance();
        long before = PlaybackPerformance.Count.REBUFFER.total();
        int gaps = PlaybackPerformance.Metric.GAP.summary().count();
        observer.begin(PlaybackPerformance.Metric.GAP, 0, 1000);
        observer.sample(0, 0);
        observer.sample(999, 1);
        observer.sample(1001, 1);
        assertEquals(gaps, PlaybackPerformance.Metric.GAP.summary().count());
        observer.begin(PlaybackPerformance.Metric.GAP, 0, 1000);
        observer.sample(2000, 0);
        observer.sample(2000, 2);
        observer.sample(2000, 2);
        assertEquals(before + 3, PlaybackPerformance.Count.REBUFFER.total());
        assertEquals(gaps + 1, PlaybackPerformance.Metric.GAP.summary().count());
    }
}

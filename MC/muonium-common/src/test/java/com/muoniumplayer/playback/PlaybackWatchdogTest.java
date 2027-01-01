package com.muoniumplayer.playback;

import java.util.concurrent.FutureTask;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackWatchdogTest {
    @Test void recoveryProbesAreThrottledForOneOwnerOnly() {
        PlaybackWatchdog first = new PlaybackWatchdog();
        assertTrue(first.tryRecoveryProbe(10_000));
        assertFalse(first.tryRecoveryProbe(10_499));
        assertTrue(new PlaybackWatchdog().tryRecoveryProbe(10_499));
        assertTrue(first.tryRecoveryProbe(10_500));
        assertFalse(first.tryRecoveryProbe(10_500));
    }

    @Test void timeoutAndUnexpectedCompletionRemainDistinct() {
        FutureTask<Void> pending = new FutureTask<>(() -> null);
        assertNull(PlaybackWatchdog.preparationFailure(pending, 89_999_999_999L));
        assertEquals("播放准备超时", PlaybackWatchdog.preparationFailure(pending, 90_000_000_000L));
        assertFalse(pending.isCancelled(), "The playback owner controls cancellation");
        pending.cancel(false);
        assertEquals("播放准备意外结束", PlaybackWatchdog.preparationFailure(pending, 1));
    }
}

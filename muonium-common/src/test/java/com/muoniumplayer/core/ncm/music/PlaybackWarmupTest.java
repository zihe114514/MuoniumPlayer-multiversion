package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaybackWarmupTest {
    @Test
    void quietFlagIsLocalAndClearedBeforeWorkerReuse() throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        try {
            assertTrue(worker.submit(() -> {
                PlaybackWarmup.beginQuietDownload();
                return CloudMusic.quietDownload();
            }).get(5, TimeUnit.SECONDS));
            assertFalse(CloudMusic.quietDownload());
            worker.submit(PlaybackWarmup::endQuietDownload).get(5, TimeUnit.SECONDS);
            assertFalse(worker.submit(CloudMusic::quietDownload).get(5, TimeUnit.SECONDS));
        } finally {
            worker.shutdownNow();
        }
    }
}

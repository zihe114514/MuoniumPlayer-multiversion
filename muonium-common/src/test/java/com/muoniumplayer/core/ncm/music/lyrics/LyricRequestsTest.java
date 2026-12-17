package com.muoniumplayer.core.ncm.music.lyrics;

import org.junit.jupiter.api.Test;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class LyricRequestsTest {
    @Test void missExpiresWithoutExtendingWhenReadAndPinCanRetryImmediately() {
        String key = "test:lyrics:retry";
        long start = 1_000L;
        try {
            LyricRequests.rememberMiss(key, start);
            assertTrue(LyricRequests.missed(key, start + TimeUnit.SECONDS.toNanos(44)));
            assertFalse(LyricRequests.missed(key, start + TimeUnit.SECONDS.toNanos(45)));
            LyricRequests.rememberMiss(key, start);
            LyricRequests.retry(key);
            assertFalse(LyricRequests.missed(key, start + 1));
        } finally {
            LyricRequests.retry(key);
        }
    }

    @Test void clearingDisplayedSourceDoesNotAdvertiseAutomaticSelection() {
        String key = "test:lyrics:source";
        try {
            LyricLoadService.publishSource(key, LyricSourceMemory.QQ);
            assertEquals(LyricSourceMemory.QQ, LyricLoadService.servedSource(key));
        } finally {
            LyricLoadService.publishSource(key, -1);
        }
        assertEquals(-1, LyricLoadService.servedSource(key));
    }
}

package com.muoniumplayer.core.rendering;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IslandDownloadTest {
    @Test
    void newTaskInvalidatesCompletionWithoutMutatingCapturedFrame() {
        var download = new IslandDownload();
        download.begin(10);
        download.speed("42 KiB/s");
        download.update(.4, 20);
        var frame = download.snapshot();
        download.update(1.1, 30);
        assertTrue(frame.running());
        assertEquals(.4, frame.progress());
        assertEquals("42 KiB/s", frame.speed());
        assertTrue(download.snapshot().awaitingReceipt(0));
        assertFalse(download.snapshot().awaitingReceipt(30));
        assertTrue(download.snapshot().stillComplete(30));
        assertEquals(1, download.snapshot().progress());
        download.begin(40);
        assertFalse(download.snapshot().stillComplete(30));
        assertEquals("0 b/s", download.snapshot().speed());
        assertEquals(40, download.snapshot().startedAt());
        download.update(.3, 50);
        download.cancel();
        assertFalse(download.snapshot().running());
        assertFalse(download.snapshot().awaitingReceipt(0));
        assertEquals(0, download.snapshot().progress());
    }
}

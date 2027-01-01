package com.muoniumplayer.core.download;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AudioDownloadProgressTest {
    private final List<String> calls = new ArrayList<>();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AudioDownloadProgress progress = new AudioDownloadProgress(new AudioDownloadProgress.Listener() {
        public void begin() { calls.add("begin"); }
        public void progress(double value) { calls.add("progress " + value); }
        public void speed(String text) { calls.add(text); }
        public void finish() { calls.add("finish"); }
        public void cancel() { calls.add("cancel"); }
    }, cancelled::get);

    @Test void aLateTransferCannotOverwriteOrDismissItsReplacement() throws Exception {
        long old = progress.begin();
        long current = progress.begin();
        progress.progress(old, 1);
        progress.speed(old, "old");
        progress.cancel(old);
        progress.finish(old);
        progress.progress(current, .5);
        progress.speed(current, "new");
        progress.finish(current);
        progress.cancel(current);
        progress.progress(current, .9);
        assertEquals(List.of("begin", "begin", "progress 0.5", "new", "finish"), calls);
    }

    @Test void cancelledAndResetDownloadsDoNotPublishProgress() throws Exception {
        long ticket = progress.begin();
        cancelled.set(true);
        assertThrows(InterruptedIOException.class, progress::begin);
        progress.progress(ticket, .5);
        progress.speed(ticket, "cancelled");
        progress.reset();
        cancelled.set(false);
        progress.finish(ticket);
        assertEquals(List.of("begin", "cancel"), calls);
    }
}

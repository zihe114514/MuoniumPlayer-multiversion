package com.muoniumplayer.core.download;

import java.io.InterruptedIOException;
import java.util.function.BooleanSupplier;

/** Serialize foreground download events with ownership checks. No file or UI work in this class. */
public final class AudioDownloadProgress {
    public interface Listener {
        void begin();
        void progress(double value);
        void speed(String text);
        void finish();
        void cancel();
    }

    private final Listener listener;
    private final BooleanSupplier cancelled;
    private long generation;

    public AudioDownloadProgress(Listener listener, BooleanSupplier cancelled) {
        this.listener = listener;
        this.cancelled = cancelled;
    }

    public synchronized long begin() throws InterruptedIOException {
        if (cancelled.getAsBoolean()) throw new InterruptedIOException("Music download cancelled");
        long ticket = ++generation;
        listener.begin();
        return ticket;
    }

    public synchronized void progress(long ticket, double value) {
        if (ticket == generation && !cancelled.getAsBoolean()) listener.progress(value);
    }

    public synchronized void speed(long ticket, String text) {
        if (ticket == generation && !cancelled.getAsBoolean()) listener.speed(text);
    }

    public synchronized void finish(long ticket) {
        if (ticket != generation) return;
        generation++;
        listener.finish();
    }

    public synchronized void cancel(long ticket) {
        if (ticket == generation) reset();
    }

    public synchronized void reset() {
        generation++;
        listener.cancel();
    }
}

package com.muoniumplayer.core.screens.ncm;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Client-thread poll. A worker can only complete the ticket it was given. */
final class ModelNoticeCheck {
    private volatile Boolean result;
    private boolean started;
    private volatile long generation;
    private boolean complete;

    boolean poll(BooleanSupplier missing, Consumer<Runnable> submit) {
        if (complete) return false;
        if (!started) {
            started = true;
            final long ticket = generation;
            submit.accept(() -> {
                try {
                    if (ticket == generation) result = missing.getAsBoolean();
                } catch (Throwable failure) {
                    System.err.println("[MuoniumPlayer] Model check failed: " + failure);
                    if (ticket == generation) result = true;
                }
            });
        }
        Boolean value = result;
        if (value == null) return false;
        complete = true;
        return value;
    }

    boolean complete() {
        return complete;
    }

    void reset() {
        started = false;
        result = null;
        ++generation;
        complete = false;
    }
}

package com.muoniumplayer.core.screens.ncm;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Client-thread poll. A worker can only complete the ticket it was given. */
final class ModelNoticeCheck {
    private static final class Ticket {
        volatile Boolean result;
    }

    private Ticket pending;
    private boolean complete;

    boolean poll(BooleanSupplier missing, Consumer<Runnable> submit) {
        if (complete) return false;
        if (pending == null) {
            final Ticket ticket = new Ticket();
            pending = ticket;
            submit.accept(() -> {
                try {
                    ticket.result = missing.getAsBoolean();
                } catch (Throwable failure) {
                    System.err.println("[MuoniumPlayer] Model check failed: " + failure);
                    ticket.result = true;
                }
            });
        }
        Boolean value = pending.result;
        if (value == null) return false;
        complete = true;
        return value;
    }

    boolean complete() {
        return complete;
    }

    void reset() {
        pending = null;
        complete = false;
    }
}

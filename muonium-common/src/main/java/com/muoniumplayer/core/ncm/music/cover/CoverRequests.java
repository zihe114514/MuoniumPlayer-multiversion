package com.muoniumplayer.core.ncm.music.cover;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.utils.Location;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Consumer;

/** A texture stays in flight through the render-thread upload, including time in its queue. */
final class CoverRequests {
    private final Map<Location, Ticket> active = new HashMap<>();

    /** Only the owner gets a ticket. Different queue copies need their own palette publication. */
    Ticket begin(Location key, Music recipient, boolean reload) {
        return begin(key, recipient, reload, "");
    }

    Ticket begin(Location key, Music recipient, boolean reload, String hint) {
        Consumer<Music> ready;
        synchronized (active) {
            Ticket ticket = active.get(key);
            if (ticket == null || reload || (!hint.isBlank() && !hint.equals(ticket.hint))) {
                ticket = new Ticket(key, hint, reload);
                active.put(key, ticket);
                if (recipient != null) ticket.recipients.put(recipient, Boolean.TRUE);
                return ticket;
            }
            if (recipient == null || ticket.recipients.put(recipient, Boolean.TRUE) != null) return null;
            ready = ticket.ready;
        }
        if (ready != null) ready.accept(recipient);
        return null;
    }

    final class Ticket {
        private final Location key;
        private final String hint;
        final boolean reload;
        private final IdentityHashMap<Music, Boolean> recipients = new IdentityHashMap<>();
        private Consumer<Music> ready;

        private Ticket(Location key, String hint, boolean reload) {
            this.key = key;
            this.hint = hint;
            this.reload = reload;
        }

        boolean current() {
            synchronized (active) {
                return active.get(key) == this;
            }
        }

        Ticket replaceIfCurrent(Location derivedKey) {
            synchronized (active) {
                if (active.get(key) != this) return null;
                Ticket derived = new Ticket(derivedKey, "", false);
                active.put(derivedKey, derived);
                return derived;
            }
        }

        void publish(Consumer<Music> action) {
            Music[] targets;
            synchronized (active) {
                if (active.get(key) != this) return;
                ready = action;
                targets = recipients.keySet().toArray(new Music[0]);
            }
            for (Music target : targets) action.accept(target);
        }

        void finish() {
            synchronized (active) {
                active.remove(key, this);
                ready = null;
                recipients.clear();
            }
        }

        void upload(Runnable action) {
            try {
                if (current()) action.run();
            } finally {
                finish();
            }
        }
    }
}

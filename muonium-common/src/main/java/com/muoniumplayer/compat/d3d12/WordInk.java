package com.muoniumplayer.compat.d3d12;

import io.github.humbleui.skija.Picture;
import io.github.humbleui.types.Rect;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-window cache of already recorded, device-independent glyph pictures.
 * Only the immutable pair with a counted lifetime is shared with the presenter.
 */
final class WordInk implements AutoCloseable {
    private static final int LIMIT = 24;
    private final Entry[] slots = new Entry[LIMIT];
    private long counter;
    private long revision = Long.MIN_VALUE;

    record Style(Object font, long generation, int dark, int lit, boolean shadow, double glow, double spread) {}

    static final class Pair implements AutoCloseable {
        private final AtomicInteger references = new AtomicInteger(1);
        final Picture base, active;

        Pair(Picture base, Picture active) {
            this.base = base;
            this.active = active;
        }
        Pair retain() {
            references.incrementAndGet();
            return this;
        }
        @Override public void close() {
            if (references.decrementAndGet() == 0) {
                base.close();
                active.close();
            }
        }
    }

    private record Entry(Object token, Style style, double left, Rect area, Pair pair) {}

    void revision(long current) {
        if (current == revision) return;
        close();
        revision = current;
    }

    Pair acquire(CompositionCanvas target, Object token, Style style, double x, Rect area,
                 Runnable base, Runnable active) {
        int replace = (int)(counter % LIMIT);
        for (int i = 0; i < LIMIT; i++) {
            Entry e = slots[i];
            if (e == null) {
                replace = i;
                break;
            }
            if (token == e.token) {
                if (e.left == x && style.equals(e.style) && area.equals(e.area)) return e.pair.retain();
                replace = i;
                break;
            }
        }
        Picture dark = target.recordInk(area, base);
        Picture lit;
        try {
            lit = target.recordInk(area, active);
        } catch (RuntimeException | Error failure) {
            dark.close();
            throw failure;
        }
        Pair made = new Pair(dark, lit);
        var previous = slots[replace];
        slots[replace] = new Entry(token, style, x, area, made);
        if (previous != null) previous.pair.close();
        counter = replace + 1;
        return made.retain();
    }

    @Override public void close() {
        for (int i = 0; i < LIMIT; i++) {
            if (slots[i] != null) slots[i].pair.close();
            slots[i] = null;
        }
        counter = 0;
    }
}

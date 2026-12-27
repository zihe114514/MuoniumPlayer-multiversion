package com.muoniumplayer.render.d3d12;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Single producer, single consumer. The worker publishes completed frames.
 * A window-owned producer may publish early when GL queues a GPU wait.
 * The consumer keeps its frame across swaps until a newer frame is acquired.
 * Returning a frame means GL queued a signal, not that the signal has completed.
 */
public final class FrameRing {
    public static final int SIZE = 3;
    private enum State { FREE, DRAWING, SUBMITTED, PUBLISHED, DISPLAYING }

    public static final class Slot {
        private final int index;
        private volatile State state = State.FREE;
        private long ready, returned, sampled, revision;

        private Slot(int index) { this.index = index; }
        public int index() { return index; }
        public long readyValue() { return ready; }
        public long returnValue() { return returned; }
        public long revision() { return revision; }

        private void require(State expected) {
            if (state != expected) throw new IllegalStateException("Slot " + index + " is " + state);
        }
    }

    private final Slot[] slots = {new Slot(0), new Slot(1), new Slot(2)};
    private final AtomicReference<Slot> latest = new AtomicReference<>();
    private int cursor;
    private long submitted;
    private int pending;

    public Slot acquire(long completedByGL) {
        return acquire(completedByGL, Long.MAX_VALUE);
    }

    public Slot acquire(long completedByGL, long completedByDX) {
        return acquire(completedByGL, completedByDX, 0);
    }

    public Slot acquire(long completedByGL, long completedByDX, long copiedByCompositor) {
        for (int i = 0; i < SIZE; i++) {
            Slot slot = slots[cursor];
            cursor = (cursor + 1) % SIZE;
            if (slot.state == State.FREE && slot.returned <= completedByGL
                    && slot.ready <= completedByDX && slot.sampled <= copiedByCompositor) {
                slot.state = State.DRAWING;
                return slot;
            }
        }
        return null;
    }

    public void submit(Slot slot, long value, long revision) {
        slot.require(State.DRAWING);
        if (value <= submitted) throw new IllegalArgumentException("Non-monotonic DX12 fence");
        submitted = slot.ready = value;
        slot.revision = revision;
        slot.state = State.SUBMITTED;
        pending++;
    }

    public boolean hasPending() { return pending != 0; }

    /** A completed drawing that was consumed elsewhere. No reader owns this slot. */
    public void discard(Slot slot, long written) {
        slot.require(State.DRAWING);
        if (written <= submitted) throw new IllegalArgumentException("Non-monotonic DX12 fence");
        submitted = slot.ready = written;
        slot.state = State.FREE;
    }

    public void publish(long completedByDX) {
        Slot best = null;
        for (Slot s : slots) {
            if (s.state != State.SUBMITTED || s.ready > completedByDX) continue;
            pending--;
            // No consumer has seen these slots. Superseded frames need no GL fence.
            if (best == null || s.ready > best.ready) {
                if (best != null) best.state = State.FREE;
                best = s;
            } else {
                s.state = State.FREE;
            }
        }
        if (best != null) {
            best.state = State.PUBLISHED;
            Slot skipped = latest.getAndSet(best);
            if (skipped != null) skipped.state = State.FREE;
        }
    }

    public Slot take() {
        Slot slot = latest.getAndSet(null);
        if (slot != null) {
            slot.require(State.PUBLISHED);
            slot.state = State.DISPLAYING;
        }
        return slot;
    }

    public void release(Slot slot, long signal) {
        slot.require(State.DISPLAYING);
        if (signal <= slot.returned) throw new IllegalArgumentException("Stale GL fence");
        slot.returned = signal;
        slot.state = State.FREE;
    }

    /** Independent of the GL semaphore. A superseded layer may never have been copied. */
    void releaseLayer(Slot slot, long copied) {
        slot.require(State.DISPLAYING);
        if (copied != 0) {
            if (copied <= slot.sampled) throw new IllegalArgumentException("Stale composition fence");
            slot.sampled = copied;
        }
        slot.state = State.FREE;
    }
}

package com.muoniumplayer.core.rendering.texture;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.function.LongSupplier;

/** Workers submit; only the render thread drains. Never hold the lock during an upload. */
final class TextureUploadQueue {
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final Queue<Runnable> playing = new ArrayDeque<>();
    private int consecutivePlaying;
    private final LongSupplier clock;

    TextureUploadQueue() {
        this(System::nanoTime);
    }

    TextureUploadQueue(LongSupplier clock) {
        this.clock = clock;
    }

    void submit(Runnable task) {
        Objects.requireNonNull(task, "task");
        synchronized (tasks) {
            tasks.add(task);
        }
    }

    void submitPlaying(Runnable task) {
        synchronized (tasks) {
            playing.add(Objects.requireNonNull(task));
        }
    }

    int pending() {
        synchronized (tasks) {
            return tasks.size() + playing.size();
        }
    }

    /** Raster-backed textures can require another GPU transfer on first draw. */
    int drainFrame(boolean motion, boolean raster, double frameMillis) {
        if (motion) return drain(500_000L, 2);
        if (frameMillis >= 25) return drain(750_000L, raster ? 2 : 3);
        if (frameMillis >= 16) return drain(1_500_000L, raster ? 4 : 6);
        if (raster) return drain(2_000_000L, 6);
        return drain(4_000_000L, 12);
    }

    /** A running upload cannot be preempted; stop before the next one when over budget. */
    int drain(long budgetNanos, int maxUploads) {
        if (budgetNanos <= 0 || maxUploads <= 0 || pending() == 0) {
            return 0;
        }
        long start = clock.getAsLong();
        int uploaded = 0;
        do {
            Runnable task;
            synchronized (tasks) {
                // Keep the tick budget shared. A continuous stream of covers cannot starve the page.
                if (!playing.isEmpty() && (tasks.isEmpty() || consecutivePlaying < 2)) {
                    task = playing.poll();
                    consecutivePlaying = Math.min(2, consecutivePlaying + 1);
                } else {
                    task = tasks.poll();
                    consecutivePlaying = 0;
                }
                if (tasks.isEmpty()) consecutivePlaying = 0;
            }
            if (task == null) {
                break;
            }
            task.run();
            uploaded++;
        } while (uploaded < maxUploads && clock.getAsLong() - start < budgetNanos);
        return uploaded;
    }
}

package com.muoniumplayer.core.download;

import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.util.*;

/** Admission for blocking download workers. No executor, UI work or network I/O under the monitor. */
public final class ComponentTransfers implements AutoCloseable {
    private static final int LIMIT = 2;
    private static final List<ComponentTransfers> waiting = new ArrayList<>();
    private static final Set<ComponentTransfers> running = new HashSet<>();
    private static final ThreadLocal<ComponentTransfers> current = new ThreadLocal<>();
    private final String id;
    private final Path path;
    private final long enqueued = System.nanoTime();
    private volatile boolean cancelled;

    private ComponentTransfers(String id, Path path) {
        this.id = id;
        this.path = path.toAbsolutePath().normalize();
    }

    private int priority(long now) {
        if (now - enqueued > 30_000_000_000L) return -1;
        return switch (id) {
            case "skija", "ffmpeg-native" -> 0;
            case "closure", "zstd", "qishui" -> 1;
            default -> 2;
        };
    }

    private static ComponentTransfers next() {
        long now = System.nanoTime();
        ComponentTransfers best = null;
        for (var task : waiting) {
            if (task.cancelled || running.stream().anyMatch(t -> t.path.equals(task.path))) continue;
            if (best == null || task.priority(now) < best.priority(now)) best = task;
        }
        return best;
    }

    public static ComponentTransfers acquire(String id, Path path) throws InterruptedIOException {
        if (current.get() != null) throw new IllegalStateException("Recursive component download");
        var task = new ComponentTransfers(id, path);
        synchronized (waiting) {
            waiting.add(task);
            try {
                while (!task.cancelled && (running.size() >= LIMIT || next() != task)) waiting.wait();
                if (task.cancelled || Thread.currentThread().isInterrupted()) throw stopped();
                running.add(task);
                current.set(task);
                return task;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw stopped();
            } finally {
                waiting.remove(task);
                waiting.notifyAll();
            }
        }
    }

    public static int queued() { synchronized (waiting) { return waiting.size(); } }

    public static boolean active(String id) { return match(id, false); }
    public static boolean cancel(String id) { return match(id, true); }

    private static boolean match(String id, boolean cancel) {
        synchronized (waiting) {
            boolean found = false;
            for (var tasks : List.of(waiting, running)) {
                for (var task : tasks) if (task.id.equals(id)) {
                    found = true;
                    if (cancel) task.cancelled = true;
                }
            }
            if (cancel) waiting.notifyAll();
            return found;
        }
    }

    private static InterruptedIOException stopped() { return new InterruptedIOException("下载已取消，保留断点"); }
    public static void check() throws InterruptedIOException {
        var task = current.get();
        if (Thread.currentThread().isInterrupted() || task != null && task.cancelled) throw stopped();
    }

    @Override public void close() {
        synchronized (waiting) {
            running.remove(this);
            current.remove();
            waiting.notifyAll();
        }
    }
}

package com.muoniumplayer.core.ncm.music.library;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Serializes bursts into one durable transaction. A failed batch acknowledges no edits. */
final class LibraryWriter {
    private static final class Edit<T> {
        final Supplier<T> operation;
        final CompletableFuture<T> result = new CompletableFuture<>();
        T value;
        Edit(Supplier<T> operation) { this.operation = operation; }
        void apply() { value = operation.get(); }
        void complete() { result.complete(value); }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor(job -> {
        Thread thread = new Thread(job, "Muonium-library-save");
        thread.setDaemon(true);
        return thread;
    });
    private final Consumer<Runnable> transaction;
    private final List<Edit<?>> pending = new ArrayList<>();
    private boolean scheduled, stopping;

    LibraryWriter(Consumer<Runnable> transaction) {
        this.transaction = transaction;
        Runtime.getRuntime().addShutdownHook(new Thread(this::finish, "Muonium-library-flush"));
    }

    synchronized <T> CompletableFuture<T> submit(Supplier<T> operation) {
        if (stopping) return CompletableFuture.failedFuture(new IllegalStateException("曲库正在关闭"));
        Edit<T> edit = new Edit<>(operation);
        pending.add(edit);
        if (!scheduled) {
            scheduled = true;
            executor.execute(this::drain);
        }
        return edit.result;
    }

    private void drain() {
        while (true) {
            List<Edit<?>> batch;
            synchronized (this) {
                if (pending.isEmpty()) {
                    scheduled = false;
                    return;
                }
                batch = List.copyOf(pending);
                pending.clear();
            }
            try {
                transaction.accept(() -> batch.forEach(Edit::apply));
                batch.forEach(Edit::complete);
            } catch (Throwable failure) {
                batch.forEach(edit -> edit.result.completeExceptionally(failure));
            }
        }
    }

    void finish() {
        synchronized (this) {
            stopping = true;
            executor.shutdown();
        }
        try {
            if (!executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
                System.err.println("[Music] Local library save still pending at shutdown");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}

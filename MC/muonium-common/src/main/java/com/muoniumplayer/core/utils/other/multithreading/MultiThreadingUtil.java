package com.muoniumplayer.core.utils.other.multithreading;

import lombok.SneakyThrows;
import com.muoniumplayer.core.MuoniumPlayerEventHandler;
import com.muoniumplayer.core.utils.logging.Logger;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * @since 2024/12/28 17:57
 */
public class MultiThreadingUtil {

    public static final Logger LOGGER = new Logger("MultiThreadingUtil");

    // 请求可能依赖同一池中的子任务。合并重复工作由各数据源负责，避免在调用线程执行阻塞操作。
    private static final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable);
        thread.setDaemon(true);
        return thread;
    });

    @SneakyThrows
    public static CompletableFuture<Void> runAsync(Runnable runnable) {

        if (runnable == null) {
            CompletableFuture<Void> future = new CompletableFuture<>();
            future.completeExceptionally(new IllegalArgumentException("Runnable is null"));
            return future;
        }

        CompletableFuture<Void> future = new CompletableFuture<>();
        FutureTaskWrapper wrapper = new FutureTaskWrapper(runnable, future);

        executor.execute(wrapper);

        return future;
    }

    @SneakyThrows
    public static <T> T runOnMainThreadBlocking(Supplier<T> supplier) {
        return MuoniumPlayerEventHandler.addScheduledTask(supplier::get).get();
    }

    public static void runOnMainThread(Runnable runnable) {
        MuoniumPlayerEventHandler.addScheduledTask(runnable);
    }

    private static class FutureTaskWrapper implements Runnable {
        private final Runnable runnable;
        private final CompletableFuture<Void> future;

        public FutureTaskWrapper(Runnable runnable, CompletableFuture<Void> future) {
            this.runnable = runnable;
            this.future = future;
        }

        @Override
        public void run() {
            try {
                runnable.run();
                future.complete(null);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        }
    }
}

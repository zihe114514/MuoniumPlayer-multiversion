package com.muoniumplayer.app;

import com.muoniumplayer.render.texture.Textures;
import com.muoniumplayer.ui.player.PlayerWarmup;
import com.google.common.collect.Queues;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListenableFutureTask;
import org.apache.commons.lang3.Validate;
import com.muoniumplayer.util.logging.Logger;
import com.muoniumplayer.render.DownloadDynamicIsland;
import com.muoniumplayer.util.logging.LogManager;
import java.util.Queue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

/** The SDL loop consumes a bounded number of callbacks and texture uploads per tick. */
public final class DesktopTasks {
    private DesktopTasks() {}

    private static final Logger logger = LogManager.getLogger("DesktopTasks");
    private static final long MAIN_TASK_BUDGET_NANOS = 1_000_000L;
    private static final int MAX_MAIN_TASKS_PER_LOOP = 8;
    private static final Queue<FutureTask<?>> scheduledTasks = Queues.newArrayDeque();

    public static void tick() {
        DownloadDynamicIsland.maintainMusicCardContext();
        long startedAt = System.nanoTime();
        for (int count = 0; count < MAX_MAIN_TASKS_PER_LOOP; count++) {
            FutureTask<?> task;
            synchronized (scheduledTasks) {
                task = scheduledTasks.poll();
            }
            if (task == null) break;
            runTask(task, logger);
            if (System.nanoTime() - startedAt >= MAIN_TASK_BUDGET_NANOS) break;
        }
        Textures.processPendingUploads();
        PlayerWarmup.tick(startedAt + MAIN_TASK_BUDGET_NANOS);
    }

    private static <V> V runTask(FutureTask<V> task, Logger logger) {
        try {
            task.run();
            return task.get();
        } catch (ExecutionException executionexception) {
            logger.fatal("Error executing task", executionexception);

            if (executionexception.getCause() instanceof OutOfMemoryError) {
                throw (OutOfMemoryError) executionexception.getCause();
            }
        } catch (InterruptedException interruptedexception) {
            logger.fatal("Error executing task", interruptedexception);
        }

        return null;
    }

    public static <V> ListenableFuture<V> addScheduledTask(Callable<V> callableToSchedule) {
        Validate.notNull(callableToSchedule);

        if (!PlayerServices.isCallingFromMainThread()) {
            ListenableFutureTask<V> listenablefuturetask = ListenableFutureTask.create(callableToSchedule);

            synchronized (scheduledTasks) {
                scheduledTasks.add(listenablefuturetask);
                return listenablefuturetask;
            }
        } else {
            try {
                return Futures.immediateFuture(callableToSchedule.call());
            } catch (Exception exception) {
                return Futures.immediateFailedFuture(exception);
            }
        }
    }

    public static ListenableFuture<Object> addScheduledTask(Runnable runnableToSchedule) {
        Validate.notNull(runnableToSchedule);
        return addScheduledTask(Executors.callable(runnableToSchedule));
    }
}

package com.muoniumplayer.core.ncm.music.dto;

import com.muoniumplayer.core.ncm.bilibili.BilibiliMusicService;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.music.Quality;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** 后台请求只接收源标识与音质。取回结果后由调用者发布曲目元数据，超时任务不能回写。 */
final class StreamResolver {
    static final long EXTENDED_SECONDS = 35L;
    private static final AtomicInteger URL_RESOLVER_THREAD_ID = new AtomicInteger();
    private static final ExecutorService URL_RESOLVER = Executors.newCachedThreadPool(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable,
                    "Music URL Resolver-" + URL_RESOLVER_THREAD_ID.incrementAndGet());
            // 底层网络库即使忽略 interrupt，也不能阻止游戏/IDE 退出。
            thread.setDaemon(true);
            return thread;
        }
    });

    private StreamResolver() {}

    static YouTubeMusicService.ResolveResult youtube(String id, Quality quality, String key) {
        return await(() -> YouTubeMusicService.getSongUrl(id, quality), "YouTube Music", EXTENDED_SECONDS, key);
    }

    static QishuiMusicService.ResolveResult qishui(String id, Quality quality, String key) {
        return await(() -> QishuiMusicService.getSongUrl(id, quality), "Qishui Music", EXTENDED_SECONDS, key);
    }

    static BodianMusicService.ResolveResult bodian(String id, Quality quality, String key) {
        return await(() -> BodianMusicService.getSongUrl(id, quality), "Bodian Music", EXTENDED_SECONDS, key);
    }

    static BilibiliMusicService.ResolveResult bilibili(String id, Quality quality, String key) {
        return await(() -> BilibiliMusicService.getSongUrl(id, quality), "Bilibili", EXTENDED_SECONDS, key);
    }

    static <T> T await(Callable<T> resolver, String resolverName, long timeoutSeconds, String key) {
        Future<T> future = URL_RESOLVER.submit(resolver);
        try {
            return future.get(Math.max(1L, timeoutSeconds), TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            if ("GD Studio".equals(resolverName)) {
                DownloadDynamicIsland.showGdSourceFailure("GD音乐台", "获取播放链接超时");
            }
            System.err.println("[Music] " + resolverName + " URL resolver timed out for " + key);
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            if ("GD Studio".equals(resolverName)) {
                DownloadDynamicIsland.showGdSourceFailure("GD音乐台", "获取播放链接被中断");
            }
            Thread.currentThread().interrupt();
        } catch (ExecutionException failure) {
            future.cancel(true);
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            if ("GD Studio".equals(resolverName)) {
                DownloadDynamicIsland.showGdSourceFailure("GD音乐台",
                        cause.getMessage() == null || cause.getMessage().trim().isEmpty()
                                ? "获取播放链接失败" : cause.getMessage());
            }
            System.err.println("[Music] " + resolverName + " URL resolver failed for " + key
                    + ": " + cause.getMessage());
        }
        return null;
    }
}

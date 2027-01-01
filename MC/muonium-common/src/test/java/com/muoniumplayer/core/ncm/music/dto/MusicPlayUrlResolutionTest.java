package com.muoniumplayer.core.ncm.music.dto;

import com.google.gson.Gson;
import com.muoniumplayer.core.utils.Tuple;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Music#getPlayUrl()} 的在途合并。
 *
 * <p>交接预备、预备期换源救援与真正轮到它时的实播解析会前后脚打到同一首歌上。合并前
 * 每条都把三档音质探测 + 取流重跑一遍（实机日志里同一秒内两条线程对同一首歌发了十次
 * 请求）；合并后同一时刻只解析一次，其余等那一份结果。</p>
 */
class MusicPlayUrlResolutionTest {

    private static final Tuple<String, String> STREAM = new Tuple<>("https://example/a.flac", "flac");

    @Test
    void concurrentCallersResolveOnceAndShareTheResult() throws Exception {
        Music music = track();
        AtomicInteger resolves = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        music.setPlayUrlResolveHookForTest(() -> {
            resolves.incrementAndGet();
            entered.countDown();
            awaitQuietly(release);
            return STREAM;
        });

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Future<Tuple<String, String>> first = pool.submit(music::getPlayUrl);
            assertTrue(entered.await(5L, TimeUnit.SECONDS), "首请求者没有进入解析");
            List<Future<Tuple<String, String>>> waiters = new ArrayList<>();
            for (int index = 0; index < 3; index++) waiters.add(pool.submit(music::getPlayUrl));
            // 给等待者一点时间真的排到 wait 上，再放行首请求者。
            Thread.sleep(150L);
            release.countDown();

            assertEquals(STREAM, first.get(5L, TimeUnit.SECONDS));
            for (Future<Tuple<String, String>> waiter : waiters) {
                assertEquals(STREAM, waiter.get(5L, TimeUnit.SECONDS));
            }
            assertEquals(1, resolves.get(), "同一首歌并发解析必须只触发一次底层取流");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void waiterReResolvesWhenTheOwnerWasCancelled() throws Exception {
        Music music = track();
        AtomicInteger resolves = new AtomicInteger();
        CountDownLatch ownerEntered = new CountDownLatch(1);
        CountDownLatch cancelOwner = new CountDownLatch(1);
        music.setPlayUrlResolveHookForTest(() -> {
            if (resolves.incrementAndGet() == 1) {
                ownerEntered.countDown();
                awaitQuietly(cancelOwner);
                // 解析器把中断吞成「返回 null」是常态：这里照原样模拟。
                Thread.currentThread().interrupt();
                return null;
            }
            return STREAM;
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Tuple<String, String>> owner = pool.submit(music::getPlayUrl);
            assertTrue(ownerEntered.await(5L, TimeUnit.SECONDS));
            Future<Tuple<String, String>> waiter = pool.submit(music::getPlayUrl);
            Thread.sleep(150L);
            cancelOwner.countDown();

            assertNull(owner.get(5L, TimeUnit.SECONDS));
            // 首请求者的 null 是「被取消」而不是「这首歌没流」，等待者必须自己再解析一次。
            assertEquals(STREAM, waiter.get(5L, TimeUnit.SECONDS));
            assertEquals(2, resolves.get(), "被取消的那一份不作数，等待者要重解析");
        } finally {
            cancelOwner.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void deserializedInstanceDoesNotNpeOnTheLazilyCreatedLock() {
        // Gson 经 Unsafe.allocateInstance 建 DTO，不执行任何字段初始化式；锁必须惰性兜底。
        String json = "{\"name\":\"gson\",\"id\":7,\"duration\":200000}";
        Music music = new Gson().fromJson(json, Music.class);
        music.setPlayUrlResolveHookForTest(() -> STREAM);
        assertNotNull(music.getPlayUrl());
        assertEquals(STREAM, music.getPlayUrl());
    }

    @Test
    void sequentialCallsAreNotCached() {
        // 直链按分钟过期：合并只针对「此刻在飞」，连续两次调用必须各自解析。
        Music music = track();
        AtomicInteger resolves = new AtomicInteger();
        music.setPlayUrlResolveHookForTest(() -> {
            resolves.incrementAndGet();
            return STREAM;
        });
        assertEquals(STREAM, music.getPlayUrl());
        assertEquals(STREAM, music.getPlayUrl());
        assertEquals(2, resolves.get());
    }

    private static Music track() {
        List<Artist> artists = new ArrayList<>();
        artists.add(new Artist(1L, "测试艺人", Collections.emptyList(), Collections.emptyList()));
        Album album = new Album(1L, "测试专辑", "", Collections.emptyList());
        return new Music("测试曲名", "测试曲名", "", 9_001L, artists,
                Collections.emptyList(), album, 200_000L, 0L, 0L, Collections.emptyList());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5L, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}

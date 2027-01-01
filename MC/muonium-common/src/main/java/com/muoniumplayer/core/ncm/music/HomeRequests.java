package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.HomeRecommendations.Page;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Each platform owns one cache and one in-flight request. No I/O or callbacks under the lock. */
public final class HomeRequests {
    interface Loader {
        Page load(MusicPlatform platform, Page previous, Consumer<Page> progress);
    }

    private static final class Slot {
        volatile boolean invalid;
        Page cached;
        CompletableFuture<Page> request;
        final List<Subscription> listeners = new ArrayList<>();
    }

    public final class Subscription implements AutoCloseable {
        private final MusicPlatform platform;
        private final Slot slot;
        private volatile Consumer<Runnable> dispatch;
        private volatile Consumer<Page> display;
        private long revision;
        private CompletableFuture<Page> waiting;

        private Subscription(MusicPlatform platform, Slot slot, Consumer<Runnable> dispatch, Consumer<Page> display) {
            this.platform = platform;
            this.slot = slot;
            this.dispatch = dispatch;
            this.display = display;
        }

        private void send(Page page, long sequence) {
            Consumer<Runnable> target = dispatch;
            if (target == null) return;
            target.accept(() -> {
                Consumer<Page> render;
                synchronized (HomeRequests.this) {
                    if (slots.get(platform) != slot || sequence < revision) return;
                    revision = sequence;
                    render = display;
                }
                if (render != null) render.accept(page);
            });
        }

        /** 仅限制新订阅者的等待时间。超时后原请求仍可为其他视图填充缓存。 */
        private void awaitFirstResult(CompletableFuture<Page> request) {
            waiting = request.copy();
            // 冷启动预取的订阅者也应收到账号失败后的公开首页，最多两次首页和两次歌单首屏。
            long timeout = platform == MusicPlatform.YOUTUBE ? 55 : FOLLOWER_TIMEOUT_SECONDS;
            waiting.orTimeout(timeout, TimeUnit.SECONDS).whenComplete((page, failure) -> {
                if (!(failure instanceof java.util.concurrent.TimeoutException)) return;
                synchronized (HomeRequests.this) {
                    if (slot.request != request || slot.cached != null || !slot.listeners.remove(this)) return;
                }
                send(HomeRecommendations.failure(platform), Long.MAX_VALUE);
            });
        }

        /** A closed view may reuse its widgets only for the identical completed snapshot. */
        public boolean ownsComplete(List<com.muoniumplayer.core.ncm.music.dto.PlayList> cards) {
            synchronized (HomeRequests.this) {
                return !slot.invalid && slots.get(platform) == slot && slot.request == null
                        && slot.cached != null && slot.cached.complete() && slot.cached.playlists() == cards;
            }
        }

        public boolean invalidated() { return slot.invalid; }

        @Override
        public void close() {
            synchronized (HomeRequests.this) {
                slot.listeners.remove(this);
                display = null;
                dispatch = null;
                if (waiting != null) waiting.cancel(false);
            }
        }
    }

    private final EnumMap<MusicPlatform, Slot> slots = new EnumMap<>(MusicPlatform.class);
    private final Loader loader;
    private static final long FOLLOWER_TIMEOUT_SECONDS = 20;
    private final Consumer<Runnable> submit;
    private final long timeoutMillis;
    private long sequence;

    HomeRequests(Loader loader, Consumer<Runnable> submit, long timeoutMillis) {
        this.loader = loader;
        this.submit = submit;
        this.timeoutMillis = timeoutMillis;
    }

    synchronized void invalidate(MusicPlatform platform) {
        Slot old = slots.remove(platform);
        if (old != null) {
            old.invalid = true;
            for (Subscription listener : old.listeners) {
                listener.display = null;
                listener.dispatch = null;
                if (listener.waiting != null) listener.waiting.cancel(false);
            }
            old.listeners.clear();
            old.cached = null;
        }
    }

    Subscription subscribe(MusicPlatform platform, Consumer<Runnable> dispatch, Consumer<Page> display) {
        Slot slot;
        Subscription listener;
        Page cached;
        boolean start;
        long initial;
        synchronized (this) {
            slot = slots.computeIfAbsent(platform, ignored -> new Slot());
            listener = new Subscription(platform, slot, dispatch, display);
            cached = slot.cached;
            initial = sequence;
            boolean refresh = cached == null || !cached.complete();
            if (refresh && slot.request != null && cached == null) listener.awaitFirstResult(slot.request);
            start = refresh && slot.request == null;
            if (refresh) slot.listeners.add(listener);
            if (start) slot.request = new CompletableFuture<>();
        }
        if (cached != null) listener.send(cached, initial);
        if (start) launch(platform, slot, slot.request, cached);
        return listener;
    }

    private void launch(MusicPlatform platform, Slot slot, CompletableFuture<Page> request, Page cached) {
        request.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS).whenComplete((page, failure) -> {
            if (failure != null) {
                System.err.println("[Music/Home] " + platform + " " + failure.getClass().getSimpleName());
                page = HomeRecommendations.failure(platform);
            }
            publish(platform, slot, request, page, true);
        });
        try {
            submit.accept(() -> {
                synchronized (this) {
                    if (slots.get(platform) != slot || slot.request != request) return;
                }
                try {
                    Page page = loader.load(platform, cached, partial -> publish(platform, slot, request, partial, false));
                    request.complete(java.util.Objects.requireNonNull(page));
                } catch (Throwable failure) {
                    request.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException rejected) {
            request.completeExceptionally(rejected);
        }
    }

    private void publish(MusicPlatform platform, Slot slot, CompletableFuture<Page> request,
                         Page page, boolean finished) {
        List<Subscription> receivers;
        long revision;
        synchronized (this) {
            if (slots.get(platform) != slot || slot.request != request) return;
            if (finished) slot.request = null;
            if (page.cacheable()) slot.cached = page;
            if (page.failed() && slot.cached != null) page = slot.cached;
            receivers = new ArrayList<>(slot.listeners);
            if (finished) slot.listeners.clear();
            revision = ++sequence;
        }
        for (Subscription listener : receivers) listener.send(page, revision);
    }
}

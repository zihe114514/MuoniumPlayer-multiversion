package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.dto.PlayList;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.concurrent.Callable;

/**
 * 每个平台持有自己的账号歌单快照。网络请求和界面回调不持锁，只有当前请求可以发布。
 * 退出、换号或写操作后的主动重拉都会使旧任务失效，包括它的失败和收尾回调。
 */
public final class AccountPlaylists {
    private com.muoniumplayer.core.ncm.music.MusicSourceIdentity owner;

    public AccountPlaylists(com.muoniumplayer.core.ncm.music.MusicPlatform platform, String label, String threadName) {
        this(label, threadName);
        owner = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.capture(platform);
    }

    private void checkOwner() {
        if (owner != null && owner.invalidated()) {
            owner = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.capture(owner.platform());
            clear();
        }
    }

    private static final long RETRY_DELAY_MS = 15_000L;

    private final String label;
    private final Consumer<Runnable> submit;
    private List<PlayList> snapshot = List.of();
    private long revision;
    private long lastAttempt;
    private boolean loaded;
    private boolean loading;

    public AccountPlaylists(String label, String threadName) {
        this(label, work -> {
            Thread thread = new Thread(work, threadName);
            thread.setDaemon(true);
            thread.start();
        });
    }

    AccountPlaylists(String label, Consumer<Runnable> submit) {
        this.label = label;
        this.submit = submit;
    }

    public synchronized List<PlayList> snapshot() {
        checkOwner();
        return new ArrayList<>(snapshot);
    }

    public synchronized boolean loaded() { checkOwner(); return loaded; }
    public synchronized boolean loading() { checkOwner(); return loading; }

    public synchronized void clear() {
        revision++;
        snapshot = List.of();
        lastAttempt = 0;
        loaded = false;
        loading = false;
    }

    /** 自动加载复用成功结果，手动刷新绕过重试间隔。两者均不并发请求同一账号。 */
    public void refresh(boolean force, Callable<List<PlayList>> fetch, Consumer<PlaylistRefreshResult> callback) {
        final long request;
        long start = System.currentTimeMillis();
        PlaylistRefreshResult immediate = null;
        synchronized (this) {
            checkOwner();
            if (loading) {
                if (!force) return;
                immediate = PlaylistRefreshResult.failure(0, label + "歌单正在刷新中");
            } else if (!force && loaded) {
                immediate = PlaylistRefreshResult.success(0, snapshot.size());
            } else if (!force && start - lastAttempt < RETRY_DELAY_MS) {
                return;
            }
            request = immediate == null ? begin(start) : revision;
        }
        if (immediate != null) {
            if (callback != null) callback.accept(immediate);
            return;
        }
        try {
            submit.accept(() -> load(request, start, fetch, callback));
        } catch (RuntimeException failure) {
            synchronized (this) {
                checkOwner();
                if (request == revision) loading = false;
            }
            throw failure;
        }
    }

    /** 登录或编辑歌单的工作线程需要立即重读，旧快照在成功前仍可展示。 */
    public void reload(Callable<List<PlayList>> fetch) {
        long start = System.currentTimeMillis();
        long request;
        synchronized (this) {
            checkOwner();
            request = begin(start);
        }
        load(request, start, fetch, null);
    }

    private long begin(long start) {
        loading = true;
        lastAttempt = start;
        return ++revision;
    }

    private void load(long request, long start, Callable<List<PlayList>> fetch,
                      Consumer<PlaylistRefreshResult> callback) {
        synchronized (this) {
            checkOwner();
            if (request != revision) return;
        }
        List<PlayList> result = null;
        try {
            result = List.copyOf(fetch.call());
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            System.err.println("[Music] " + label + "账号歌单刷新失败: " + failure.getMessage());
        } finally {
            synchronized (this) {
                checkOwner();
                if (request == revision) {
                    loading = false;
                    loaded = result != null;
                    if (loaded) snapshot = result;
                }
            }
        }
        synchronized (this) {
            checkOwner();
            if (request != revision) return;
        }
        if (callback != null) {
            long elapsed = System.currentTimeMillis() - start;
            callback.accept(result == null ? PlaylistRefreshResult.failure(elapsed, label + "歌单刷新失败")
                    : PlaylistRefreshResult.success(elapsed, result.size()));
        }
    }
}

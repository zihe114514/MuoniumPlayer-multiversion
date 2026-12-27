package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.library.ImportedPlaylistStore;
import com.muoniumplayer.core.ncm.music.library.LocalPlaylistStore;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.screens.onboarding.OnboardingState;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.concurrent.CompletableFuture;

/** 开屏可以随时抢占准备。工作线程只读本地存储，装配及绘制留在客户端线程。 */
public final class PlayerWarmup {
    private static final LocalRows LOCAL = new LocalRows();
    private static boolean stopped;
    private static boolean started;
    private static boolean hudPrepared;

    private PlayerWarmup() {}

    private static void startLibrary() {
        started = true;
        LOCAL.loading = MultiThreadingUtil.runAsync(() -> {
            OnboardingState.isCompleted();
            com.muoniumplayer.core.ncm.music.library.MusicLibrary.instance();
            LocalPlaylistStore.list();
            ImportedPlaylistStore.list();
        }).exceptionally(error -> {
            System.err.println("[MuoniumPlayer] Local playlist warmup failed: " + error);
            return null;
        });
    }

    public static boolean localRowsReady() {
        if (!started) startLibrary();
        return LOCAL.available();
    }

    public static void prepareHud() {
        if (hudPrepared || FontManager.pf16 == null) return;
        if (PlayerIslandTransition.isBusy()) return;
        hudPrepared = true;
        try {
            PlayerMotionPaint.prepareHud();
        } catch (RuntimeException | LinkageError error) {
            System.err.println("[MuoniumPlayer] Player HUD warmup unavailable: " + error);
        }
    }

    public static void tick(long deadlineNanos) {
        PlayerMotionPaint.expire(System.nanoTime());
        if (LOCAL.pollRefresh()) NCMScreen.getInstance().markLibraryDirty();
        if (stopped || FontManager.pf16 == null || System.nanoTime() - deadlineNanos >= 0) return;
        try {
            if (started && NCMScreen.isLayoutPrewarmComplete()) return;
            if (!started) {
                startLibrary();
                return;
            }
            if (PlayerIslandTransition.isBusy() || NCMScreen.getInstance().isHostOpen()) return;
            if (Textures.pendingUploads() != 0 && System.nanoTime() + 750_000L >= deadlineNanos) return;
            if (NCMScreen.getInstance().getCurrentPanel() != null) {
                stopped = true;
                return;
            }
            NCMScreen.prewarmLayout();
        } catch (RuntimeException | LinkageError failure) {
            stopped = true;
            System.err.println("[MuoniumPlayer] Player warmup unavailable: " + failure);
        }
    }

    /** 在冷启动期间先画固定行，本地文件就绪后只补一次重建。 */
    static final class LocalRows {
        CompletableFuture<Void> loading;
        private boolean missed;

        boolean available() {
            if (loading == null || loading.isDone()) return true;
            missed = true;
            return false;
        }

        boolean pollRefresh() {
            if (loading == null || !loading.isDone()) return false;
            loading = null;
            boolean refresh = missed;
            missed = false;
            return refresh;
        }
    }
}

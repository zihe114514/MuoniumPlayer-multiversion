package com.muoniumplayer.core.rendering;

/** Decides notification priority, filtering, surface ownership and compact completion treatment. */
final class IslandNoticeRules {
    private IslandNoticeRules() {
    }

    static boolean completionUsesBubble(boolean downloadCompletion, boolean inferenceSuccess) {
        return completionUsesBubble(downloadCompletion, inferenceSuccess, false);
    }

    static boolean completionUsesBubble(boolean downloadCompletion, boolean inferenceSuccess,
                                        boolean transcodeSuccess) {
        return downloadCompletion || inferenceSuccess || transcodeSuccess;
    }

    /**
     * 成功气泡只是「刚才发生了什么」的告知，没有可操作内容。播放器界面本身就在显示歌曲、
     * 进度与队列，再在它上面叠一个带底板的气泡只会压住标题区。播放器打开时这类气泡不画，
     * 也不消耗它的展示时间；错误与即时状态通知不经过这里，仍按原优先级展示。
     */
    static boolean completionUsesBubble(boolean downloadCompletion, boolean inferenceSuccess,
                                        boolean transcodeSuccess, boolean playerUiOpen) {
        return !playerUiOpen
                && completionUsesBubble(downloadCompletion, inferenceSuccess, transcodeSuccess);
    }

    /**
     * 下载进度与下载完成停留是否在当前场合可见。
     *
     * <p>播放器界面打开时不画：两者和 {@link #completionUsesBubble} 挡掉的成功气泡是同一类
     * 「刚才发生了什么」的告知，没有可操作内容，叠上去只会压住播放器顶栏与搜索框。此前只有
     * 成功气泡读了 {@code playerUiOpen}，下载主体态仍走 {@code shouldShow} 的独立显示理由，
     * 于是播放器里照样展开一整块岛。这里不消耗完成停留的展示时间，回到游戏 HUD 后重新展示。</p>
     */
    static boolean downloadContentVisible(boolean playerUiOpen) {
        return !playerUiOpen;
    }

    static boolean downloadCompletionUsesBubble(boolean completing, boolean enabled, boolean cardOwnsSurface,
                                               boolean activeNotice, int noticePriority) {
        return completing && enabled && !cardOwnsSurface && (!activeNotice || noticePriority < 2);
    }

    static boolean activityBorderActive(boolean inferenceActive, boolean downloadActive) {
        return activityBorderActive(inferenceActive, downloadActive, false);
    }

    static boolean activityBorderActive(boolean inferenceActive, boolean downloadActive,
                                        boolean transcodeActive) {
        return inferenceActive || downloadActive || transcodeActive;
    }

    static boolean bubblePresentationReady(boolean active, boolean backendReady, float visibility,
                                          boolean entranceComplete) {
        return active && backendReady && visibility > .75f && entranceComplete;
    }

    static boolean keepCapsuleRow(boolean musicCapsule, boolean rowActive, boolean cardOwnsSurface,
                                  boolean transitionActive) {
        return musicCapsule && rowActive && !cardOwnsSurface && !transitionActive;
    }

    static boolean suppressAuxiliaryNotice(String type, String title, boolean enabled) {
        return suppressAuxiliaryNotice(type, title, enabled, false);
    }

    static boolean suppressAuxiliaryNotice(String type, String title, boolean enabled,
                                           boolean modelInferenceEnabled) {
        if (enabled || type == null) return false;
        if (modelInferenceEnabled && ("MODEL_INFERENCE".equals(type)
                || "MODEL_INFERENCE_SUCCESS".equals(type))) return false;
        String safeTitle = title == null ? "" : title;
        if ("LISTENING_DURATION_SUCCESS".equals(type) || "LISTENING_DURATION_ERROR".equals(type)
                || "NETEASE_UPLOADING".equals(type) || "RECENT_PLAY_SUCCESS".equals(type)
                || "RECENT_PLAY_ERROR".equals(type) || "ZSTD_NATIVE_SUCCESS".equals(type)
                || "MODEL_INFERENCE".equals(type) || "MODEL_INFERENCE_SUCCESS".equals(type)) return true;
        if ("QUALITY".equals(type)) return safeTitle.startsWith("获取音质：");
        return "AMBIENT_SCENE".equals(type)
                && !"环境选曲未开启".equals(safeTitle) && !"还没采到环境".equals(safeTitle);
    }

    static boolean preempts(int incoming, int current, boolean currentPersistent,
                            boolean incomingPersistent, boolean instant, boolean protectedResume) {
        if (incoming < current) return false;
        if (protectedResume && incoming < 3) return false;
        if (incoming > current) return true;
        if (current == 3) return false;
        return instant || currentPersistent && !incomingPersistent;
    }

    static boolean ownsSurface(boolean active, int priority, boolean downloading, boolean completing) {
        return ownsSurface(active, priority, downloading, completing, false);
    }

    static boolean ownsSurface(boolean active, int priority, boolean downloading, boolean completing,
                               boolean musicCardProtectsSurface) {
        if (!active || musicCardProtectsSurface) return false;
        return priority >= 2 || !downloading && !completing;
    }

    static boolean presentationReady(boolean ownsSurface, boolean backendReady, float visibility,
                                     double expansion, float contentAlpha, float contentTransition,
                                     float copyTransition, boolean instant) {
        return ownsSurface && backendReady && visibility > .75f && expansion > .70
                && contentAlpha > .70f && contentTransition > .70f
                && (instant || copyTransition > .70f);
    }

    static long minimumVisibleMillis(int priority, boolean instant) {
        return priority == 3 ? 1_800L : instant ? 500L : 1_000L;
    }
}

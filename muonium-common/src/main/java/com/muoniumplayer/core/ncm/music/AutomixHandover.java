package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.automix.planning.AutomixPlan;
import com.muoniumplayer.core.ncm.kugou.KuGouPlaybackReporter;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.netease.NeteasePlaybackHistoryReporter;

/** 单次交接的不可变策略。播放线程独占准备，调用方在状态锁内校验所有权并启动。 */
record AutomixHandover(AutomixPlan plan, long overlapMillis, boolean manual, boolean processing,
                       boolean rewind) {
    private static final long LATE_FIRE_FADE_MILLIS = 700L;

    static AutomixHandover resolve(AutomixPlan prepared, long overrideMillis, boolean natural,
                                   boolean enabled, boolean ended, long remaining) {
        boolean manual = !natural && overrideMillis > 0;
        // A direct start has no fade writer to restore the spectral entry filters.
        if (manual && ended) enabled = false;
        AutomixPlan plan = natural ? AutomixPlan.naturalQuickMix(overrideMillis)
                : manual ? AutomixPlan.manualQuickMix(overrideMillis, enabled) : prepared;
        long requested = overrideMillis > 0 ? overrideMillis : plan.overlapMillis;
        // Once the previous deck has ended there is nothing to crossfade. Preserve the first attack.
        long overlap = natural && (ended || !enabled) ? 0L : requested;
        if (manual && ended) overlap = 0L;
        else if (!natural && (!manual || requested >= LATE_FIRE_FADE_MILLIS)) {
            if (ended || remaining < 400L) overlap = LATE_FIRE_FADE_MILLIS;
            else if (remaining < requested) overlap = Math.max(LATE_FIRE_FADE_MILLIS, remaining);
        }
        // 复用自动预备时即使刚关闭 DSP，也要丢弃分析入点，从曲首开始。
        boolean rewind = manual && (prepared == null || !prepared.manualQuickMix);
        return new AutomixHandover(plan, overlap, manual, manual && enabled, rewind);
    }

    /** prepareStart 可能等音频块、预热流式窗口，必须在 PLAYER_STATE_LOCK 外执行。 */
    boolean prepare(AudioPlayer incoming) {
        if (!incoming.isUsable()) return false;
        if (manual) {
            incoming.resetAutomixProcessing();
            if (processing) incoming.enableManualTransitionProcessing();
            if (rewind) incoming.prepareStart(0f);
        }
        return incoming.isUsable() && incoming.isPrepared();
    }

    /** 所有首块增益在播放命令之前写入，正在静音预卷的读头不能重复启动。 */
    boolean start(AudioPlayer outgoing, AudioPlayer incoming, boolean preRolled, boolean preRollPaused) {
        incoming.setVolume(CloudMusic.getVolume());
        CloudMusic.applyPlaybackSpeedTo(incoming);
        incoming.setBassGainDb(plan.incomingBassDb(0.0));
        incoming.setVocalDuckDepth(plan.incomingVocalDepth(0.0));
        incoming.setMidGainDb(plan.incomingMidDb(0.0));
        incoming.setHighGainDb(plan.incomingHighDb(0.0));
        float relativeGain = outgoing.appliedTrackLoudnessGain()
                / Math.max(.000001f, incoming.appliedTrackLoudnessGain());
        incoming.setFadeGain(overlapMillis == 0L ? 1f : plan.incomingGain(0.0, relativeGain));
        if (!preRolled || preRollPaused) incoming.startPrepared();
        return !incoming.isPausing();
    }

    static void finishOutgoing(AudioPlayer outgoing, PlayList previousPlaylist, Music previousSong) {
        try {
            NeteasePlaybackHistoryReporter.finish(outgoing, NeteasePlaybackHistoryReporter.EndReason.COMPLETED);
        } catch (RuntimeException failure) {
            System.err.println("[Automix] Netease history: " + failure.getMessage());
        }
        try {
            KuGouPlaybackReporter.finish(outgoing, KuGouPlaybackReporter.EndReason.COMPLETED);
        } catch (RuntimeException failure) {
            System.err.println("[Automix] KuGou history: " + failure.getMessage());
        }
        try {
            ListeningStats.finish(outgoing);
            if (previousPlaylist != null && previousSong != null) {
                previousSong.updPlayCount(previousPlaylist, outgoing.getCurrentTimeSeconds());
            }
        } catch (RuntimeException failure) {
            System.err.println("[Automix] listening history: " + failure.getMessage());
        }
    }
}

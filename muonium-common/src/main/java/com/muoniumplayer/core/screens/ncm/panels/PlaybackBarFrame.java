package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.ncm.music.LiveStreamSession;
import com.muoniumplayer.core.ncm.music.PlaybackPresentation;
import com.muoniumplayer.core.ncm.spotify.SpotifyConnectMirror;

/** 时间标与进度条共用一次校时。准备中或采样时正好切曲时，不借用另一首歌的进度。 */
public record PlaybackBarFrame(PlaybackSnapshot clock, boolean live, boolean mirrored, boolean audible, boolean seekable) {
    static final PlaybackBarFrame EMPTY = new PlaybackBarFrame(null, false, false, false, false);

    static PlaybackBarFrame sample(PlaybackPresentation presentation) {
        if (presentation.preparing) return EMPTY;
        return from(presentation, CloudMusic.getSnapshot(), CloudMusic.hasPlaybackClock(),
                LiveStreamSession.isActive(), ExternalPlayback.isMirroring() || SpotifyConnectMirror.isMirroring(),
                CloudMusic.isAudibleNow());
    }

    static PlaybackBarFrame from(PlaybackPresentation presentation, PlaybackSnapshot clock,
                                 boolean running, boolean live, boolean mirrored, boolean audible) {
        if (presentation.preparing || clock.preparing || clock.music != presentation.audibleTrack) return EMPTY;
        return new PlaybackBarFrame(clock, live, mirrored, audible,
                !live && running && clock.music != null && clock.durationMs > 0);
    }

    long durationMs() {
        return clock == null ? 0 : clock.durationMs;
    }

    long positionMs() {
        return clock == null ? 0 : clock.positionMs;
    }

    /** Reuse the lyric panel's clock. Do not sample a second playhead during a drag. */
    public static PlaybackBarFrame forDrag(PlaybackPresentation presentation, PlaybackSnapshot clock) {
        return from(presentation, clock, CloudMusic.hasPlaybackClock(), LiveStreamSession.isActive(),
                ExternalPlayback.isMirroring() || SpotifyConnectMirror.isMirroring(), false);
    }

    public double fractionAt(double offset, double width) {
        return seekable && width > 0 && Double.isFinite(offset)
                ? Math.max(0, Math.min(1, offset / width)) : 0;
    }

    public boolean continues(PlaybackBarFrame press) {
        return seekable && press != null && press.seekable && mirrored == press.mirrored
                && clock.player == press.clock.player && clock.sessionId == press.clock.sessionId && clock.music == press.clock.music;
    }

    public PlaybackSnapshot expectedSession() {
        // 镜像由外部设备负责，没有本地播放会话可供 PlaybackControls 校验。
        return mirrored ? null : clock;
    }

    static String formatSeconds(int totalSeconds) {
        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int seconds = totalSeconds % 60;

        String result = "";

        if (hours > 0) {
            result += (hours < 10 ? "0" : "") + hours + ":";
        }

        result += (minutes < 10 ? "0" : "") + minutes + ":";
        result += (seconds < 10 ? "0" : "") + seconds;

        return result;
    }
}

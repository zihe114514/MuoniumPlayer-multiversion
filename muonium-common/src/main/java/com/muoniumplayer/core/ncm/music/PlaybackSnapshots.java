package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.spotify.SpotifyConnectMirror;

/** 只读采样。各播放来源独立校时，恢复态只展示已保存的位置，不启动音频引擎。 */
final class PlaybackSnapshots {
    private static final PlaybackClock LOCAL = new PlaybackClock(System::nanoTime);
    private static final PlaybackClock EXTERNAL = new PlaybackClock(System::nanoTime);
    private static final PlaybackClock SPOTIFY = new PlaybackClock(System::nanoTime);
    private static final double MAX_EXTRAPOLATION_MS = 500;

    private PlaybackSnapshots() {}

    static PlaybackSnapshot current() {
        PlaybackSession session = CloudMusic.currentSession;
        Music music = CloudMusic.currentlyPlaying;
        long sid = session == null ? -1L : session.sessionId;
        long song = music == null ? -1L : music.getId();
        if (LiveStreamSession.isActive()) {
            return new PlaybackSnapshot(sid, song, LiveStreamSession.elapsedMillis(), 0L,
                    LiveStreamSession.isPlaying(), null, music);
        }
        if (music != null && ExternalPlayback.isMirroring()) {
            ExternalSnapshot external = ExternalPlayback.rawSnapshot();
            if (external != null && external.hasSession()) {
                boolean playing = external.isPlaying();
                long duration = external.durationMs() > 0 ? external.durationMs() : music.getDuration();
                long raw = Math.max(0L, external.positionMs() - SmtcTimelineStabilizer.effectiveDelayMs(external.app()));
                long position = EXTERNAL.position(sid, song, raw, duration, !playing,
                        SmtcTimelineStabilizer.effectiveWindowMs(external.app()));
                return new PlaybackSnapshot(sid, song, position, duration, playing, null, music);
            }
        }
        if (music != null && SpotifyConnectMirror.isMirroring() && SpotifyConnectMirror.hasSession()) {
            boolean playing = SpotifyConnectMirror.isPlaying();
            long duration = SpotifyConnectMirror.durationMs();
            if (duration <= 0) duration = music.getDuration();
            long position = SPOTIFY.position(sid, song, SpotifyConnectMirror.positionMs(),
                    duration, !playing, MAX_EXTRAPOLATION_MS);
            return new PlaybackSnapshot(sid, song, position, duration, playing, null, music);
        }

        AudioPlayer player = CloudMusic.player;
        if (player == null || music == null) {
            PlaybackResumePoint resume = music == null ? null : CloudMusic.restoredResumePoint();
            return new PlaybackSnapshot(sid, song, resume == null ? 0 : resume.positionFor(music),
                    music == null ? 0 : Math.max(0, music.getDuration()), false, player, music);
        }
        long raw = Math.round(player.getCurrentTimeMillis());
        long duration = Math.round(player.getTotalTimeMillis());
        boolean paused = player.isPausing();
        boolean playing = !paused && !player.isFinished();
        long position = LOCAL.position(sid, song, raw, duration, paused, MAX_EXTRAPOLATION_MS);
        return new PlaybackSnapshot(sid, song, position, duration, playing, player, music);
    }
}

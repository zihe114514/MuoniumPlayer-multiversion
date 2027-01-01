package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.playback.PlaybackClock;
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

    /** True only after the new session has started producing audio, not when play is merely requested. */
    static boolean isAudibleSnapshot(PlaybackSnapshot snapshot) {
        if (snapshot == null || snapshot.music == null) return false;
        if (snapshot.player == null) {
            return snapshot.playing && (LiveStreamSession.isActive() || ExternalPlayback.isMirroring()
                    || SpotifyConnectMirror.isMirroring());
        }
        if (!snapshot.player.isUsable() || !snapshot.player.isPlaying() || snapshot.player.getFadeGain() <= .002f) {
            return false;
        }
        PlaybackSession session = CloudMusic.currentSession;
        Music current = CloudMusic.currentlyPlaying;
        return session != null && session.sessionId == snapshot.sessionId && session.audioActive
                && session.player == snapshot.player && session.trackKey.equals(snapshot.music.getStableKey())
                && current != null && current.getStableKey().equals(snapshot.music.getStableKey());
    }

    /** 音乐卡的渲染采样可在准备期间跳过旧播放器时钟查询。 */
    static PlaybackSnapshot getIslandSnapshot() {
        Music music = CloudMusic.currentlyPlaying;
        PlaybackSession session = CloudMusic.currentSession;
        PlaybackSnapshot identity = new PlaybackSnapshot(session == null ? -1L : session.sessionId,
                music == null ? -1L : music.getId(), 0L, music == null ? 0L : Math.max(0L, music.getDuration()),
                false, null, music);
        PlaybackPresentation presentation = CloudMusic.playbackPresentation();
        PlaybackSnapshot view = CloudMusic.islandPresentationSnapshot(identity, presentation);
        if (view.preparing) return view;
        PlaybackSnapshot actual = current();
        if (session != null && music != null && CloudMusic.currentSession == session && session.isActive()
                && actual.sessionId == session.sessionId && session.trackKey.equals(music.getStableKey())
                && actual.player != null && actual.player != session.player) return identity;
        return CloudMusic.islandPresentationSnapshot(actual, presentation);
    }

    /**
     * 这一帧有没有一个可用的播放时钟。
     *
     * <p>界面上原先写的是 {@code CloudMusic.player != null}，那在镜像态下是假的：
     * 外部播放器在响，只是不经过我们的音频引擎。这个判断就是给那几处用的。</p>
     */
    static boolean hasPlaybackClock() {
        // 直播也有"时钟"（已收听墙钟）：不加这一支，冷启动直接开电台时底栏时间标会
        // 恒显 00:00（CloudMusic.player==null 且未镜像时被当成"没有时钟"）。
        return ExternalPlayback.isMirroring() || SpotifyConnectMirror.isMirroring()
                || LiveStreamSession.isActive() || CloudMusic.player != null;
    }

    /**
     * 从玩家视角看「现在有没有声音在放」。暂停与没在放走同一支显示。
     *
     * <p>原先各处直接写 {@code CloudMusic.player == null || CloudMusic.player.isPausing()}。这里保留内部播放时
     * 的逐字段语义（播完一首但引擎还在也算「在响」，跟旧行为一致），只额外接上镜像。</p>
     */
    static boolean isAudibleNow() {
        if (SpotifyConnectMirror.isMirroring()) return SpotifyConnectMirror.isPlaying();
        if (ExternalPlayback.isMirroring()) return ExternalPlayback.rawSnapshot().isPlaying();
        if (LiveStreamSession.isActive()) return LiveStreamSession.isPlaying();
        AudioPlayer active = CloudMusic.player;
        return active != null && !active.isPausing();
    }

    /**
     * 有没有一首「正在播或暂停中」的曲目 —— 内部引擎与外部镜像都算。
     *
     * <p>界面上原先写的是 {@code CloudMusic.player != null && !CloudMusic.player.isFinished()}。镜像态下没有内部
     * 引擎，照原样判会让桌面歌词与歌曲信息条整块不画，表现成「镜像明明接管了，屏幕上却
     * 什么都没多出来」。内部播放的语义这里一个字都不改：还是「引擎在且这首没放完」。</p>
     */
    static boolean hasLiveTrack() {
        if (SpotifyConnectMirror.isMirroring()) return SpotifyConnectMirror.hasSession();
        if (ExternalPlayback.isMirroring()) {
            ExternalSnapshot external = ExternalPlayback.rawSnapshot();
            return external.hasSession() && !external.isStopped();
        }
        if (LiveStreamSession.isActive()) return true;
        AudioPlayer active = CloudMusic.player;
        return active != null && !active.isFinished();
    }

    /**
     * 这一帧该显示的位置，毫秒。
     *
     * <p>内部播放照旧直接读引擎，不改动逐字高亮现有的时序口径；镜像态下出声的是外部
     * 播放器，只能取快照里那份（外报位置已经过同一套墙钟外推，逐帧仍然连续）。</p>
     */
    static long positionMsNow() {
        // 直播：进度条画的是已收听时长（墙钟），不是媒体位置。
        if (LiveStreamSession.isActive()) return LiveStreamSession.elapsedMillis();
        AudioPlayer active = CloudMusic.player;
        if (ExternalPlayback.isMirroring() || SpotifyConnectMirror.isMirroring()
                || active == null) return current().positionMs;
        return Math.round(active.getCurrentTimeMillis());
    }

    /** 这一帧该显示的总时长，毫秒。口径与 {@link #positionMsNow()} 一致。 */
    static long durationMsNow() {
        // 直播：总时长为 0，界面据此切换到「直播态」绘制（不画进度条、画 LIVE 标）。
        if (LiveStreamSession.isActive()) return 0L;
        AudioPlayer active = CloudMusic.player;
        if (ExternalPlayback.isMirroring() || SpotifyConnectMirror.isMirroring()
                || active == null) return current().durationMs;
        return Math.round(active.getTotalTimeMillis());
    }
}

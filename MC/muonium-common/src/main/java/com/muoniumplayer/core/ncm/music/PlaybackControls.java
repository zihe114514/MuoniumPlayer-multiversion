package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.ncm.music.CloudMusic.PlayPauseResult;
import com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.lyrics.LyricDisplay;
import com.muoniumplayer.core.ncm.spotify.SpotifyConnectMirror;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.party.MpPartyClient;
import repackage.processing.sound.Engine;

import static com.muoniumplayer.core.ncm.music.CloudMusic.PLAYER_STATE_LOCK;
import static com.muoniumplayer.core.ncm.music.CloudMusic.currentSession;
import static com.muoniumplayer.core.ncm.music.CloudMusic.currentlyPlaying;
import static com.muoniumplayer.core.ncm.music.CloudMusic.player;

/** 播放命令的路由与本地提交。设备重启和淡化收尾归播放监督线程。 */
final class PlaybackControls {
    private PlaybackControls() {}

    // 只在 PLAYER_STATE_LOCK 内递增。后一次拖动先完成时，旧事件不能再回写歌词。
    private static volatile long seekSequence;

    record LyricSeek(PlaybackSession session, AudioPlayer deck, long sequence, float positionMillis) {
        static LyricSeek capture(PlaybackSession session, AudioPlayer deck, float positionMillis) {
            return new LyricSeek(session, deck, ++seekSequence, positionMillis);
        }

        private boolean current() {
            return sequence == seekSequence && currentSession == session && player == deck
                    && (session == null || session.isActive());
        }

        void apply() {
            long revision;
            synchronized (CloudMusic.lyrics) {
                if (!current()) return;
                LyricDisplay.resetForSeek(CloudMusic.lyrics, true);
                CloudMusic.updateCurrentLyric(positionMillis);
                revision = CloudMusic.lyricsRevision;
            }
            CloudMusic.postView(view -> {
                if (current() && CloudMusic.lyricsRevision == revision) view.seekApplied();
            });
        }
    }

    static float clampVolume(float volume) {
        return Float.isFinite(volume) ? Math.max(0f, Math.min(1f, volume)) : .10f;
    }

    static boolean setVolume(float volume, boolean showNotice) {
        float safeVolume = Math.round(clampVolume(volume) * 100f) / 100f;
        if (ExternalPlayback.writeVolume(safeVolume) || SpotifyConnectMirror.writeVolume(safeVolume)) {
            if (showNotice) DownloadDynamicIsland.showVolume(Math.round(CloudMusic.displayVolume() * 100f));
            return true;
        }
        if (Math.abs(CloudMusic.getVolume() - safeVolume) < .0001f) return false;
        HudConfig.playerVolume = safeVolume;
        HudConfig.saveVolumeAsync();
        try {
            // 保持既有的隐藏 OpenAPI 设置同步，以便与 HUD 模块以及任何直接读取它的
            // 旧集成兼容。
            MuoniumPlayerExtension.getInstance().musicInfo.volume.setValue((double) safeVolume);
        } catch (RuntimeException ignored) {
            // 即使模块尚未就绪，下面的活动播放器仍会收到新值。
        }

        applyPlayerVolume(safeVolume);

        if (showNotice) {
            DownloadDynamicIsland.showVolume(Math.round(safeVolume * 100.0f));
        }
        return true;
    }


    static boolean seek(float millis, boolean relative, PlaybackSnapshot expected) {
        if (!Float.isFinite(millis) || expected != null && !isExpectedPlayback(expected)) return false;
        if (relative ? MpPartyClient.interceptSeekBy(millis) : MpPartyClient.interceptSeekTo(millis)) return true;
        if (LiveStreamSession.isActive()) return false;
        if (SpotifyConnectMirror.isMirroring()) {
            if (relative) SpotifyConnectMirror.seekBy(millis);
            else SpotifyConnectMirror.seekTo((long) millis);
            return SpotifyConnectMirror.canSeek();
        }
        if (ExternalPlayback.isMirroring()) {
            ExternalSnapshot external = ExternalPlayback.rawSnapshot();
            if (external == null || !external.canSeek()) return false;
            long target = relative ? Math.max(0L, Math.min(external.durationMs(),
                    external.positionMs() + (long) millis)) : (long) millis;
            ExternalPlayback.seekTo(target);
            return true;
        }

        LyricSeek seek;
        synchronized (PLAYER_STATE_LOCK) {
            if (expected != null && !isExpectedPlayback(expected)) return false;
            AudioPlayer deck = player;
            PlaybackSession session = currentSession;
            if (deck == null || currentlyPlaying == null) return false;
            float total = deck.getTotalTimeMillis();
            if (!Float.isFinite(total) || total <= 0) return false;
            float target = relative ? deck.getCurrentTimeMillis() + millis : millis;
            if (!Float.isFinite(target)) return false;
            deck.setPlaybackTime(Math.max(0f, Math.min(total, target)));
            seek = LyricSeek.capture(session, deck, deck.getCurrentTimeMillis());
            // 与读头移动同属一次会话。这里只置位，不能在 UI 上结束交叠。
            CloudMusic.onSeekApplied();
        }
        seek.apply();
        CloudMusic.noteSeekForResume();
        return true;
    }

    static PlayPauseResult togglePlayPause(PlaybackSnapshot expected) {
        if (expected != null && !isExpectedPlayback(expected)) return PlayPauseResult.UNAVAILABLE;
        // 直播：暂停/继续由 LiveStreamSession 处理（广播不追进度，暂停即漏播）。
        if (LiveStreamSession.isActive()) {
            LiveStreamSession.togglePause();
            return LiveStreamSession.isPlaying() ? PlayPauseResult.RESUMED : PlayPauseResult.PAUSED;
        }
        // 镜像态下这条命令的对象是外部播放器，不是我们的音频引擎。结果按「当前是不是在响」
        // 乐观回报：真正的状态下一拍（≤500ms）由 SMTC 快照纠正，而玩家点按钮那一下
        // 必须立刻有一句反馈，否则会被当成按键没生效。
        if (SpotifyConnectMirror.isMirroring()) {
            boolean wasPlaying = SpotifyConnectMirror.isPlaying();
            SpotifyConnectMirror.toggle();
            return wasPlaying ? PlayPauseResult.PAUSED : PlayPauseResult.RESUMED;
        }
        if (ExternalPlayback.isMirroring()) {
            boolean wasPlaying = ExternalPlayback.rawSnapshot().isPlaying();
            ExternalPlayback.toggle();
            return wasPlaying ? PlayPauseResult.PAUSED : PlayPauseResult.RESUMED;
        }
        // 一起听房间中：房主/管理员按一下变成房间指令；普通成员被挡住，按 UNAVAILABLE 反馈。
        int party = MpPartyClient.interceptToggleState();
        if (party == 1) return PlayPauseResult.PAUSED;
        if (party == 2) return PlayPauseResult.RESUMED;
        if (party == 3) return PlayPauseResult.UNAVAILABLE;
        PlayPauseResult result;
        AudioPlayer active;
        synchronized (PLAYER_STATE_LOCK) {
            if (expected != null && !isExpectedPlayback(expected)) return PlayPauseResult.UNAVAILABLE;
            active = player;
            result = toggleLocalPlayPause();
        }
        if (active != null && result != PlayPauseResult.UNAVAILABLE) {
            CloudMusic.wakePlaybackOwner();
            // Queue capture may visit hundreds of entries. Keep it outside the deck commit.
            if (player == active) CloudMusic.notePlaybackEvent();
        }
        return result;
    }

    private static PlayPauseResult toggleLocalPlayPause() {
        AudioPlayer activePlayer = player;
        // 恢复态按播放才代表续播；曲目身份、当前队列槽位都必须仍与记忆一致。
        if (activePlayer == null && CloudMusic.restoredResumePoint() != null) {
            CloudMusic.resumeRestoredPlayback();
            return PlayPauseResult.RESUMED;
        }
        if (currentlyPlaying == null || activePlayer == null || activePlayer.isFinished()) {
            return PlayPauseResult.UNAVAILABLE;
        }
        if (activePlayer.isPausing()) {
            if (Engine.isCreated() && !Engine.isOutputRunning()) {
                // 不在状态锁内反向获取输出重建锁。监督循环读取意图，重启后按最新意图接回。
                activePlayer.requestResumeAfterRestart();
            } else {
                activePlayer.unpause();
            }
            return PlayPauseResult.RESUMED;
        }
        activePlayer.pause();
        return PlayPauseResult.PAUSED;
    }

    private static boolean isExpectedPlayback(PlaybackSnapshot expected) {
        PlaybackSession session = currentSession;
        Music music = currentlyPlaying;
        return expected != null && !expected.preparing && expected.music != null && music != null
                && session != null && session.isActive() && session.sessionId == expected.sessionId
                && session.trackKey.equals(expected.music.getStableKey())
                && session.trackKey.equals(music.getStableKey())
                && (expected.player == null || expected.player == player && expected.player == session.player);
    }

    /** Remote updates affect only this music engine. Never drive Windows system volume or save again. */
    static void applyPlayerVolume(float safeVolume) {
        AudioPlayer activePlayer = player;
        if (activePlayer != null) {
            activePlayer.setVolume(safeVolume);
        }
        // 让仍在淡出的播放牌保持同步，否则混音的电平会跳变。
        AudioPlayer fadingPlayer = CloudMusic.fadingOutPlayer;
        if (fadingPlayer != null && fadingPlayer != activePlayer) {
            fadingPlayer.setVolume(safeVolume);
        }
        // 直播流跟随同一根滑块：LiveStreamPlayer 内部为 no-op（无直播时）。
        LiveStreamSession.applyVolume(safeVolume);
    }
}

package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.kugou.KuGouPlaybackReporter;
import com.muoniumplayer.core.ncm.netease.NeteasePlaybackHistoryReporter;
import com.muoniumplayer.playback.PlaybackWatchdog;

/** One per playback thread. Only observe an already validated session, before any handover. */
final class PlaybackSupervisor {
    private final PlaybackWatchdog watchdog = new PlaybackWatchdog();

    void observe(AudioPlayer activePlayer) {
        // 归属校验后再推进歌词：切歌后新解码器已经在出声，而歌词还是上一首的时间轴，
        // 用新时钟去查旧时间轴查出来的行必然是错的（这就是"切歌歌词不同步"的根因）。
        if (CloudMusic.lyricsMatchCurrentTrack()) {
            CloudMusic.updateCurrentLyric(activePlayer.getCurrentTimeMillis());
        }
        PlaybackOutput.recoverIfStalled(activePlayer, watchdog);
        NeteasePlaybackHistoryReporter.observe(activePlayer);
        KuGouPlaybackReporter.observe(activePlayer);
        ListeningStats.observe(activePlayer);
        CloudMusic.observePlaybackSpeedLock();
    }
}

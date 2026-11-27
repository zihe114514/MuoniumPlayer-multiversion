package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.Quality;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsSettings;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.viper.ViperRuntime;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 播放栏「… → 输出信息」的正文（SPlayer 的 {@code quality.outputInfo}）。
 *
 * <p>只列本项目<b>确实掌握</b>的信息。码率、位深、声道数这几项当前播放链路没有可靠的公开来源，
 * 所以不列——放一行「—」充数比缺一项更误导：读的人会以为解析出了问题。</p>
 */
public final class OutputInfo {

    private OutputInfo() {
    }

    /** 此刻的输出信息，一行一条；没有歌在播时只有一条说明。 */
    public static List<String> lines() {
        List<String> lines = new ArrayList<>();
        Music music = CloudMusic.playbackPresentation().displayTrack;
        if (music == null) {
            lines.add("当前没有正在播放的歌曲");
            return lines;
        }

        lines.add("标题　" + safe(music.getName()));
        lines.add("歌手　" + blankIfEmpty(music.getArtistsName(), "未知歌手"));
        String album = music.getAlbum() == null ? "" : music.getAlbum().getName();
        if (album != null && !album.isEmpty()) lines.add("专辑　" + album);
        lines.add("平台　" + music.getSource().getDisplayName());
        lines.add("音质　" + Quality.displayNameOf(CloudMusic.quality));

        AudioPlayer player = CloudMusic.player;
        int sampleRate = player == null ? 0 : player.sampleRate();
        if (sampleRate > 0) {
            lines.add(String.format(Locale.ROOT, "采样率　%.1f kHz", sampleRate / 1000.0));
        }

        long total = CloudMusic.durationMsNow();
        if (total > 0L) {
            lines.add("时长　" + clock(CloudMusic.positionMsNow()) + " / " + clock(total));
        }
        lines.add("音量　" + Math.round(CloudMusic.displayVolume() * 100.0f) + "%");

        List<String> processing = new ArrayList<>();
        if (AutomixSettings.isEnabled()) processing.add("AUTOMIX");
        if (ViperRuntime.isEnabled()) processing.add("ViPER");
        if (AcousticsSettings.isEnabled()) processing.add("场景声学");
        lines.add("处理　" + (processing.isEmpty() ? "无" : String.join(" · ", processing)));

        return lines;
    }

    private static String clock(long millis) {
        long totalSeconds = Math.max(0L, millis / 1000L);
        return String.format(Locale.ROOT, "%d:%02d", totalSeconds / 60L, totalSeconds % 60L);
    }

    private static String blankIfEmpty(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.PlaybackSpeed;
import com.muoniumplayer.core.ncm.music.PlaybackSpeedMath;
import com.muoniumplayer.core.ncm.music.Quality;
import com.muoniumplayer.core.ncm.music.TrackLoudnessNormalization;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsSettings;
import com.muoniumplayer.core.ncm.music.audio.OpenALAudioDevice;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.viper.ViperRuntime;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 参考 SPlayer 的 {@code quality.outputInfo} / {@code AudioInfoDialog.vue} 的「输出信息」正文。
 * 只列本项目真实掌握的字段，拿不到的不出现。
 */
public final class OutputInfo {

    private OutputInfo() {
    }

    /** 一张小卡片。 */
    public record Card(String label, String value) {
    }

    /** 一个「名称 → 值」的字段行。 */
    public record Field(String label, String value) {
    }

    /** 一个分组。 */
    public record Section(String title, List<Field> fields) {
    }

    /** 核心卡片（采样率 / 声道），没有歌在播时为空。 */
    public static List<Card> cards() {
        List<Card> cards = new ArrayList<>();
        Music music = CloudMusic.playbackPresentation().displayTrack;
        if (music == null) return cards;
        AudioPlayer player = CloudMusic.player;
        if (player != null) {
            int sampleRate = player.sampleRate();
            if (sampleRate > 0) {
                cards.add(new Card("处理采样率", String.format(Locale.ROOT, "%.1f kHz", sampleRate / 1000.0)));
            }
            int channels = player.channels();
            if (channels > 0) {
                String name = channels == 1 ? "单声道" : channels == 2 ? "立体声" : "多声道";
                cards.add(new Card("声道", name + " · " + channels));
            }
        }
        return cards;
    }

    /** 分组列表：输出信息 + 音频处理。没有歌在播时为空。 */
    public static List<Section> sections() {
        List<Section> sections = new ArrayList<>();
        Music music = CloudMusic.playbackPresentation().displayTrack;
        if (music == null) return sections;

        List<Field> output = new ArrayList<>();
        output.add(new Field("音质", Quality.displayNameOf(CloudMusic.quality)));
        output.add(new Field("平台", music.getSource().getDisplayName()));
        long total = CloudMusic.durationMsNow();
        if (total > 0L) {
            output.add(new Field("时长", clock(CloudMusic.positionMsNow()) + " / " + clock(total)));
        }
        output.add(new Field("音量", Math.round(CloudMusic.displayVolume() * 100.0f) + "%"));
        String device = CloudMusic.formatAudioDeviceName(OpenALAudioDevice.activeDeviceName());
        if (!device.isEmpty()) output.add(new Field("输出设备", device));
        sections.add(new Section("输出信息", output));

        List<Field> dsp = new ArrayList<>();
        dsp.add(new Field("AUTOMIX", onOff(AutomixSettings.isEnabled())));
        dsp.add(new Field("蝰蛇音效", onOff(ViperRuntime.isEnabled())));
        if (com.muoniumplayer.api.OpenAPI.hasGameUi()) dsp.add(new Field("场景声学", onOff(AcousticsSettings.isEnabled())));
        dsp.add(new Field("音量均衡", onOff(TrackLoudnessNormalization.isEnabled())));
        dsp.add(new Field("变速变调", tempoText()));
        sections.add(new Section("音频处理", dsp));
        return sections;
    }

    /** 变速变调的状态：没在变时报「未启用」，否则报速度与音调。 */
    private static String tempoText() {
        if (PlaybackSpeed.isIdentity()) return "未启用";
        StringBuilder text = new StringBuilder(PlaybackSpeedMath.formatSpeed(PlaybackSpeed.speed()));
        int semis = PlaybackSpeed.semitones();
        if (semis != 0) text.append(" · ").append(PlaybackSpeedMath.formatSemitones(semis));
        if (!PlaybackSpeed.isPitchSynced()) text.append(" · 变调");
        return text.toString();
    }

    private static String onOff(boolean on) {
        return on ? "已启用" : "未启用";
    }

    /** 原来的纯文本口径，保留给 {@code ConfirmationOverlay.info} 那条路径。 */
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
        for (Field field : sections().get(0).fields()) {
            lines.add(field.label() + "　" + field.value());
        }
        for (Card card : cards()) {
            lines.add(card.label() + "　" + card.value());
        }
        StringBuilder processing = new StringBuilder();
        for (Field field : sections().get(1).fields()) {
            if ("未启用".equals(field.value())) continue;
            if (processing.length() > 0) processing.append(" · ");
            processing.append(field.label());
        }
        lines.add("处理　" + (processing.length() == 0 ? "无" : processing.toString()));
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

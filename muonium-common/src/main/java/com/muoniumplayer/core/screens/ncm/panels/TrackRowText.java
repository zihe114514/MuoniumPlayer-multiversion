package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.api.enums.EnumChatColor;
import com.muoniumplayer.core.ncm.music.dto.Music;

/** 首次创建和虚拟列表重绑走同一组文案规则。 */
final class TrackRowText {
    private TrackRowText() {}

    static String title(Music song) {
        String translated = song.getTranslatedNames();
        return song.getName() + (translated.isEmpty() ? "" : EnumChatColor.GRAY + " (" + translated + ")");
    }

    static String artistLine(Music song) {
        String album = song.getAlbum() == null ? null : song.getAlbum().getName();
        return song.getArtistsName() + " - " + (album == null ? "未知专辑" : album);
    }

    private static final java.util.Locale DURATION_LOCALE = java.util.Locale.getDefault(java.util.Locale.Category.FORMAT);
    private static final boolean ASCII_DIGITS = java.text.DecimalFormatSymbols.getInstance(DURATION_LOCALE).getZeroDigit() == '0';

    static String formatDuration(long totalMillis) {
        long totalSeconds = totalMillis / 1000;

        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;

        if (totalSeconds >= 0 && ASCII_DIGITS
                && DURATION_LOCALE.equals(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT))) {
            StringBuilder clock = new StringBuilder(8);
            if (hours > 0) {
                if (hours < 10) clock.append('0');
                clock.append(hours).append(':');
            }
            if (minutes < 10) clock.append('0');
            clock.append(minutes).append(':');
            if (seconds < 10) clock.append('0');
            return clock.append(seconds).toString();
        }
        StringBuilder sb = new StringBuilder();

        if (hours > 0) {
            sb.append(String.format("%02d:", hours));
        }

        sb.append(String.format("%02d:", minutes));
        sb.append(String.format("%02d", seconds));

        return sb.toString();
    }
}

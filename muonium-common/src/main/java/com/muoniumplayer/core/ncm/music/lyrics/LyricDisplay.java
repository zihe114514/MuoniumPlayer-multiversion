package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.utils.other.StringUtils;

import java.util.Arrays;
import java.util.List;

/** 歌词显示状态的批量操作。普通换行由播放时钟定位，无需重置整首歌的布局。 */
public final class LyricDisplay {
    private LyricDisplay() {}

    private static void resetPosition(LyricLine line) {
        line.shouldUpdatePosition = false;
        line.delayTimer.reset();
    }

    public static void resetPositions(List<LyricLine> lines) {
        lines.forEach(LyricDisplay::resetPosition);
    }

    public static void resetStatus(List<LyricLine> lines) {
        for (LyricLine line : lines) {
            resetPosition(line);
            for (LyricLine.Word word : line.words) Arrays.fill(word.emphasizes, 0);
            line.markDirty();
        }
    }

    public static void resetForSeek(List<LyricLine> lines) {
        resetForSeek(lines, false);
    }

    /** Seek changes animation state only. Keep text metrics and wrapping caches warm. */
    public static void resetForSeek(List<LyricLine> lines, boolean resetMotion) {
        for (LyricLine line : lines) {
            if (resetMotion) resetPosition(line);
            line.scrollWidth = 0;
            line.offsetX = 0;
            line.offsetY = Double.MIN_VALUE;
            line.lineAlpha = .4f;
            line.targetOffsetX = 0;
            for (LyricLine.Word word : line.words) {
                word.alpha = 0.0f;
                word.progress = 0.0;
                if (resetMotion) Arrays.fill(word.emphasizes, 0);
            }
        }
    }

    public static String secondary(LyricLine line, boolean translated, boolean romanized, boolean showRoman) {
        if (showRoman && romanized) {
            String roman = line.getRomanizationText();
            // 只有罗马音时保留原文。混合轨道的空白罗马音逐行回退到译文。
            if (!translated || (roman != null && !roman.trim().isEmpty())) {
                return StringUtils.returnEmptyStringIfNull(roman);
            }
        }
        return translated ? StringUtils.returnEmptyStringIfNull(line.getTranslationText()) : "";
    }
}

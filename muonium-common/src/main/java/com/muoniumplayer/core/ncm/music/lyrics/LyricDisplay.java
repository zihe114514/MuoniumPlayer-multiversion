package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.lyrics.LyricLine;
import com.muoniumplayer.core.lyrics.LyricViewState;
import com.muoniumplayer.core.utils.other.StringUtils;

import java.util.List;

/** 歌词显示状态的批量操作。普通换行由播放时钟定位，无需重置整首歌的布局。 */
public final class LyricDisplay {
    private LyricDisplay() {}

    public static void resetPositions(List<LyricLine> lines) {
        lines.forEach(LyricViewState::resetPosition);
    }

    public static void resetStatus(List<LyricLine> lines) {
        for (LyricLine line : lines) {
            LyricViewState.resetPosition(line);
            LyricViewState.resetEmphasis(line);
            line.markDirty();
        }
    }

    public static void resetForSeek(List<LyricLine> lines) {
        resetForSeek(lines, false);
    }

    /** Keep text metrics warm. Each renderer consumes its own invalidations. */
    public static void resetForSeek(List<LyricLine> lines, boolean resetMotion) {
        for (LyricLine line : lines) {
            if (resetMotion) {
                LyricViewState.resetPosition(line);
                LyricViewState.resetEmphasis(line);
            }
            LyricViewState.resetSeek(line);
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

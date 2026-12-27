package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.LyricGraphemeTimeline;
import com.muoniumplayer.core.screens.ncm.LyricLine;

import java.util.List;

/** 胶囊只跟随本句的演唱时钟向后揭示，停在句尾，不维护循环跑马灯。 */
final class MusicCapsuleLyrics {
    static final double SWITCH_MILLIS = 360.0;
    private LyricLine line;
    private CFontRenderer font;
    private long fontRevision;
    private String text = "";
    private List<LyricGraphemeTimeline.Glyph> timeline;
    private double[] edges;
    private double width = Double.NaN;

    void prepare(LyricLine nextLine, String nextText, CFontRenderer nextFont) {
        long revision = nextFont == null ? 0L : nextFont.metricsRevision();
        if (line == nextLine && text.equals(nextText) && font == nextFont && fontRevision == revision) return;
        line = nextLine;
        text = nextText;
        font = nextFont;
        fontRevision = revision;
        // 所有样式都推进换句动画。只有实际布局音乐胶囊时才需要行宽，展开卡片有自己的字体。
        width = Double.NaN;
        timeline = null;
        edges = null;
    }

    double width() {
        if (Double.isNaN(width)) width = font == null ? 60.0 : font.getStringWidthD(text);
        return width;
    }

    // 胶囊装得下时不拆字。仅在超宽且需要跟唱时取时间轴，markDirty 后重新按新字形定位。
    private void prepareEdges() {
        List<LyricGraphemeTimeline.Glyph> glyphs = LyricGraphemeTimeline.of(line);
        if (timeline == glyphs) return;
        double[] measured = new double[glyphs.size()];
        int leading = 0;
        while (leading < line.lyric.length() && line.lyric.charAt(leading) <= ' ') leading++;
        boolean simple = simpleAdvances(text);
        int cursor = 0, next = 0;
        double prefix = 0.0;
        for (int i = 0; i < glyphs.size(); i++) {
            cursor += glyphs.get(i).text.length();
            int end = Math.max(0, Math.min(text.length(), cursor - leading));
            if (end == 0) continue;
            if (end == text.length()) {
                measured[i] = width;
            } else if (simple) {
                // 与单独量前缀一致：字距只计入前缀内部，末字按无后继字符计算。
                while (next + 1 < end) {
                    prefix += font.getCharWidth(text.charAt(next), text.charAt(next + 1));
                    next++;
                }
                measured[i] = prefix + font.getCharWidth(text.charAt(next), '\0');
            } else {
                measured[i] = font.getStringWidthD(text.substring(0, end));
            }
        }
        edges = measured;
        timeline = glyphs;
    }

    // 格式码、换行、全角括号替换和组合字形仍由字体渲染器处理。
    private static boolean simpleAdvances(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\u00a7' || ch == '\n' || ch == '（' || ch == '）' || Character.isSurrogate(ch)) return false;
            int kind = Character.getType(ch);
            if (kind == Character.NON_SPACING_MARK || kind == Character.COMBINING_SPACING_MARK
                    || kind == Character.ENCLOSING_MARK) return false;
        }
        return true;
    }

    double offset(double viewport, double positionMillis) {
        if (line == null || viewport <= 0.0 || !Double.isFinite(positionMillis) || width() <= viewport) return 0.0;
        if (!line.hasTimedWords()) {
            // 普通 LRC 只有行时间：单次按行进度揭示，不伪造逐字演唱时间。
            double progress = DynamicIslandMath.clamp01((positionMillis - line.timestamp)
                    / (line.duration > 0L ? line.duration : 2400.0));
            return followOffset(width, viewport, width * progress);
        }
        if (font == null) return 0.0;
        prepareEdges();
        double revealed = 0.0;
        long end = Long.MIN_VALUE;
        for (int i = 0; i < edges.length; i++) {
            LyricGraphemeTimeline.Glyph glyph = timeline.get(i);
            if (glyph.wordIndex < 0 || glyph.wordIndex >= line.words.size()) continue;
            LyricLine.Word word = line.words.get(glyph.wordIndex);
            if (word == null || word.background) continue;
            end = Math.max(end, glyph.endTimestamp());
            if (positionMillis <= glyph.timestamp) continue;
            double start = i == 0 ? 0.0 : edges[i - 1];
            double progress = ease((positionMillis - glyph.timestamp) / Math.min(160.0, Math.max(1L, glyph.duration)));
            revealed = Math.max(revealed, start + (edges[i] - start) * progress);
        }
        if (end != Long.MIN_VALUE && positionMillis >= end) {
            revealed += (width - revealed) * ease((positionMillis - end) / 160.0);
        }
        return followOffset(width, viewport, revealed);
    }

    static double followOffset(double width, double viewport, double revealed) {
        if (!Double.isFinite(width) || !Double.isFinite(viewport) || !Double.isFinite(revealed)
                || width <= viewport || viewport <= 0.0) return 0.0;
        return DynamicIslandMath.clamp(revealed - viewport, 0.0, width - viewport);
    }

    static double ease(double progress) {
        double t = DynamicIslandMath.clamp01(progress);
        return t * t * t * (10.0 + t * (-15.0 + 6.0 * t));
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.lyrics.LyricViewState;
import com.muoniumplayer.core.lyrics.LyricDuetGroups;
import com.muoniumplayer.core.lyrics.LyricLine;
import com.muoniumplayer.core.ncm.music.CloudMusic;

final class LyricLineLayout {
    private final LyricViewState<LyricLineMetrics> rows = new LyricViewState<>(LyricLineMetrics::new);

    LyricLineMetrics row(LyricLine line) { return rows.row(line); }
    void clear() { rows.clear(); }

    /**
     * 为活动行的 1.14x 强调预留空间。没有这个除数，一个在 1.0x 下合适的
     * 行会在成为活动行时立即在右缘被裁剪。
     */
    static double wrapWidth(double columnWidth) {
        return Math.max(1.0, columnWidth / 1.14);
    }

    /**
     * 围绕一条锚点行重建完整歌词布局。seek 可一次改变活动行
     * 多个条目，因此每行必须使用同一锚点，而非
     * 留下新旧播放位置坐标的混合。
     */
    void place(double width, double anchorY, LyricLine anchorLyric, double spacing) {
        if (anchorLyric == null) return;

        synchronized (CloudMusic.lyrics) {
            int anchorIndex = CloudMusic.lyrics.indexOf(anchorLyric);
            if (anchorIndex < 0 || anchorIndex >= CloudMusic.lyrics.size()) return;

            // Full layout is opt-in. Interactive jumps use the visible reading window.
            for (LyricLine lyric : CloudMusic.lyrics) {
                row(lyric).computeHeight(lyric, wrapWidth(
                        LyricDuetGroups.columnWidth(width, lyric.duetSlot)));
            }

            // 对唱作为一个块锚定：其首行领先，块被上移
            //额外行数的一半，使这对歌手横跨锚点，而非把
            //第二位歌手推出阅读位置。
            int groupEnd = LyricDuetGroups.groupEnd(CloudMusic.lyrics, anchorIndex);
            anchorIndex = LyricDuetGroups.groupStart(CloudMusic.lyrics, anchorIndex);
            anchorY += groupAnchorLift(anchorIndex, groupEnd, spacing);

            setLyricPosition(CloudMusic.lyrics.get(anchorIndex), anchorY);

            double offsetY = anchorY;
            for (int i = anchorIndex - 1; i >= 0; i--) {
                LyricLine lyric = CloudMusic.lyrics.get(i);
                offsetY -= row(lyric).height + spacing;
                setLyricPosition(lyric, offsetY);
            }

            offsetY = anchorY + row(CloudMusic.lyrics.get(anchorIndex)).height + spacing;
            for (int i = anchorIndex + 1; i < CloudMusic.lyrics.size(); i++) {
                LyricLine lyric = CloudMusic.lyrics.get(i);
                setLyricPosition(lyric, offsetY);
                offsetY += row(lyric).height + spacing;
            }
        }
    }

    /**
     * 把一个对唱组整体抬起的偏移量：组内除第一行以外的行占掉多少高度，就抬起其一半，让整组
     * 以锚点为中心，而不是把第二位歌手挤到阅读位置之外。独唱行返回 0。
     */
    private double groupAnchorLift(int startIndex, int endIndex, double spacing) {
        double extra = 0.0;
        for (int i = startIndex + 1; i <= endIndex && i < CloudMusic.lyrics.size(); i++) {
            extra += row(CloudMusic.lyrics.get(i)).height + spacing;
        }
        return -extra * .5;
    }

    private void setLyricPosition(LyricLine lyric, double positionY) {
        row(lyric).posY = positionY;
    }
}

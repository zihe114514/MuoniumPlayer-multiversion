package com.muoniumplayer.core.widget.impl;

import com.muoniumplayer.core.rendering.entities.impl.ScrollText;

import java.time.Duration;

/** 卡片实例只保留最近一次的文字和滚动参数。绘制位置、透明度及动画始终由当前帧决定。 */
final class MusicCardText {
    final ClockLabel elapsed = new ClockLabel();
    final ClockLabel total = new ClockLabel();
    private String artist;
    private String preparingLabel;
    private boolean lyricMode;
    private long durationMillis = -1;

    String artist(String name, boolean preparing) {
        if (!preparing) return name;
        if (preparingLabel == null || !name.equals(artist)) {
            artist = name;
            preparingLabel = "准备播放 · " + name;
        }
        return preparingLabel;
    }

    void scroll(ScrollText target, boolean lyric, long millis) {
        if (lyricMode == lyric && durationMillis == millis) return;
        target.setWaitTime(lyric ? 100L : 2000L);
        target.setOneShot(lyric);
        target.anim.setDuration(Duration.ofMillis(millis));
        lyricMode = lyric;
        durationMillis = millis;
    }

    static final class ClockLabel {
        private int minutes;
        private int seconds;
        private String text;

        String label(double millis) {
            double time = millis / 1000.0;
            int min = (int) (time / 60);
            int sec = (int) (time - min * 60);
            if (text == null || minutes != min || seconds != sec) {
                text = (min < 10 ? "0" + min : min) + ":" + (sec < 10 ? "0" + sec : sec);
                minutes = min;
                seconds = sec;
            }
            return text;
        }
    }
}

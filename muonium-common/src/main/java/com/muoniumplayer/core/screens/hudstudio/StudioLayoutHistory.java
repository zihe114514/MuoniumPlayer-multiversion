package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.settings.HudConfig;

import java.util.ArrayDeque;
import java.util.Deque;

/** 只记录本次工作室的布局，配置项和模块开关由各自的编辑器管理。 */
final class StudioLayoutHistory {
    private record Layout(float infoX, float infoY, float infoScale, float lyricX, float lyricY,
                          float lyricScale, float width, float height, float islandY, float islandScale,
                          float spectrumHeight, float worldScale) {
        static Layout read() {
            return new Layout(HudConfig.infoX, HudConfig.infoY, HudConfig.infoScale, HudConfig.lyricX,
                    HudConfig.lyricY, HudConfig.lyricScale, HudConfig.lyricWidth, HudConfig.lyricHeight,
                    HudConfig.dynamicIslandY, HudConfig.dynamicIslandScale, HudConfig.spectrumHeight,
                    HudConfig.worldLyricsScale);
        }

        void apply() {
            HudConfig.infoX = infoX;
            HudConfig.infoY = infoY;
            HudConfig.infoScale = infoScale;
            HudConfig.lyricX = lyricX;
            HudConfig.lyricY = lyricY;
            HudConfig.lyricScale = lyricScale;
            HudConfig.lyricWidth = width;
            HudConfig.lyricHeight = height;
            HudConfig.dynamicIslandY = islandY;
            HudConfig.dynamicIslandScale = islandScale;
            HudConfig.spectrumHeight = spectrumHeight;
            HudConfig.worldLyricsScale = worldScale;
        }
    }

    private final Deque<Layout> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private Layout current = Layout.read();
    private HudItem wheelItem;
    private long wheelTime;

    boolean record(HudItem wheel, long now) {
        Layout next = Layout.read();
        if (current.equals(next)) return false;
        if (wheel == null || wheel != wheelItem || now - wheelTime > 360_000_000L) {
            if (undo.size() >= 48) undo.removeFirst();
            undo.addLast(current);
        }
        wheelItem = wheel;
        wheelTime = now;
        current = next;
        redo.clear();
        return true;
    }

    boolean available(boolean forward) {
        return !(forward ? redo : undo).isEmpty();
    }

    boolean restore(boolean forward) {
        record(null, 0);
        Deque<Layout> source = forward ? redo : undo;
        if (source.isEmpty()) return false;
        (forward ? undo : redo).addLast(current);
        current = source.removeLast();
        wheelItem = null;
        current.apply();
        return true;
    }
}

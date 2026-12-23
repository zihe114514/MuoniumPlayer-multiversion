package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.MusicPlatform;

/** 搜索建议的键盘状态。输入或平台改变后，旧高亮和收起状态不能沿用。 */
final class SuggestionSelection {
    private static final long DEBOUNCE_MS = 180;
    private MusicPlatform platform;
    private String query = "";
    private String dismissed;
    private long changedAt;
    private int index = -1;

    void restoreDismissal(SuggestionSelection previous) {
        platform = previous.platform;
        dismissed = previous.dismissed;
    }

    boolean update(MusicPlatform source, String text, boolean focused, long now) {
        if (source != platform || !text.equals(query)) {
            if (source != platform || !text.equals(dismissed)) dismissed = null;
            platform = source;
            query = text;
            changedAt = now;
            clear();
        }
        return focused && !text.isEmpty() && !text.equals(dismissed)
                && (source == MusicPlatform.NETEASE || source == MusicPlatform.KUGOU
                    || source == MusicPlatform.QISHUI);
    }

    boolean ready(long now) {
        return now - changedAt >= DEBOUNCE_MS;
    }

    void clamp(int count) {
        if (index >= count) clear();
    }

    boolean move(int delta, int count) {
        if (count <= 0) return false;
        if (index < 0) index = delta > 0 ? 0 : count - 1;
        else index = Math.floorMod(index + delta, count);
        return true;
    }

    int index() {
        return index;
    }

    void clear() {
        index = -1;
    }

    void dismiss() {
        dismissed = query;
        clear();
    }
}

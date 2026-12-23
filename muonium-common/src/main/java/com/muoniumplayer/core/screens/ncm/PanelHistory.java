package com.muoniumplayer.core.screens.ncm;

import java.util.ArrayList;
import java.util.List;

/** 保存页面实例，回退和前进沿用原控件树和滚动位置。挂载和动效仍由屏幕处理。 */
final class PanelHistory<T> {
    private final List<T> pages = new ArrayList<>();
    private final int limit;
    private int index = -1;

    PanelHistory(int limit) {
        if (limit < 1) throw new IllegalArgumentException("limit");
        this.limit = limit;
    }

    void reset(T page) {
        pages.clear();
        index = -1;
        if (page != null) push(page);
    }

    void push(T page) {
        if (page == null || (index >= 0 && pages.get(index) == page)) return;
        while (canForward()) pages.remove(pages.size() - 1);
        pages.add(page);
        if (pages.size() > limit) pages.remove(0);
        index = pages.size() - 1;
    }

    void replace(T page) {
        if (index < 0) push(page);
        else if (page != null) pages.set(index, page);
    }

    void prepend(T home) {
        if (index == 0 && pages.get(0) == home) return;
        pages.add(0, home);
        if (pages.size() > limit) pages.remove(pages.size() - 1);
        index = 0;
    }

    boolean canForward() {
        return index + 1 < pages.size();
    }

    boolean canBack() {
        return index > 0;
    }

    T forward() {
        return canForward() ? pages.get(++index) : null;
    }

    T back() {
        return canBack() ? pages.get(--index) : null;
    }
}

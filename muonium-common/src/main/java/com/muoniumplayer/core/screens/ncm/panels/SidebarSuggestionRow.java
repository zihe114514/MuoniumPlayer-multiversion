package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.SearchSuggestService;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * 一条搜索联想行。
 *
 * <p>行是固定几个、复用的，所以文案必须走 supplier 按下标去读当前的
 * {@link SidebarSearch#suggestions}，而不是构造时把字符串塞进去。下标越界要返回空串 ——
 * 行的显隐由 {@link SidebarSearch#layoutSuggestions()} 控制，但结果列表可能在两次布局之间被换掉。</p>
 */
final class SidebarSuggestionRow extends Panel {
    private final SidebarSearch search;

    private final int index;
    private float active;
    private SearchSuggestService.Suggestion displayed;

    SidebarSuggestionRow(SidebarSearch search, int index) {
        this.search = search;
        this.index = index;
        this.setShouldOverrideMouseCursor(true);

        // 高亮必须是一个独立的子组件，不能靠给整行设 alpha 来开关：
        // AbstractWidget#getAlpha 会把 alpha 逐层乘下去，行的 alpha 归零会把行里的文字一起抹掉。
        RoundedRectWidget highlight = new RoundedRectWidget();
        this.addChild(highlight);
        highlight.setClickable(false);
        highlight.setBeforeRenderCallback(() -> {
            highlight.setMargin(0);
            highlight.setRadius(SPlayerStyle.RADIUS_MD);
            SearchSuggestService.Suggestion next = current();
            if (next != displayed) {
                displayed = next;
                active = 0;
            }
            active = SPlayerStyle.approach(active, isActive() ? 1 : 0);
            highlight.setColor(SPlayerStyle.primary());
            highlight.setAlpha(.13f * active);
        });

        LabelWidget kind = new LabelWidget(this::kindText, FontManager.pf14);
        this.addChild(kind);
        kind.setClickable(false);
        kind.setBeforeRenderCallback(() -> {
            kind.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            kind.centerVertically();
            kind.setPosition(Math.max(0, this.getWidth() - kind.getWidth() - 5), kind.getRelativeY());
        });

        LabelWidget name = new LabelWidget(this::nameText, FontManager.pf16);
        this.addChild(name);
        name.setClickable(false);
        name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        name.setBeforeRenderCallback(() -> {
            name.setColor(SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), active));
            name.centerVertically();
            name.setPosition(6 + SPlayerStyle.px(3) * active, name.getRelativeY());
            name.setMaxWidth(Math.max(1, this.getWidth() - 6 - kind.getWidth() - 10));
        });

        // 整行的 alpha 就是展开进度：文字与高亮都跟着淡入。
        this.setBeforeRenderCallback(() -> this.setAlpha(search.reveal()));

        // 正常路径是 SidebarSearch#consumeSuggestionClick（在 NCMScreen 里前置消费、早退），
        // 这里留着组件树这一条只是兜底：两条路走同一个 selectSuggestion，行为一致。
        this.onPrimaryClick(() -> search.selectSuggestion(this.index));
    }

    /** 键盘高亮与鼠标悬停用同一套视觉：两者都表示"回车/点击会选这一条"。 */
    private boolean isActive() {
        return this.isHovering() || search.highlightedIndex() == this.index;
    }

    private SearchSuggestService.Suggestion current() {
        return search.suggestionAt(index);
    }

    private String nameText() {
        SearchSuggestService.Suggestion suggestion = this.current();
        return suggestion == null || suggestion.text == null ? "" : suggestion.text;
    }

    private String kindText() {
        SearchSuggestService.Suggestion suggestion = this.current();
        return suggestion == null || suggestion.kind == null ? "" : suggestion.kind;
    }
}

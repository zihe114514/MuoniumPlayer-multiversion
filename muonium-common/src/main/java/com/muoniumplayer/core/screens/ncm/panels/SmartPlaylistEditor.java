package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.library.MusicLibrary;
import com.muoniumplayer.core.ncm.music.library.SmartPlaylist;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;

import java.util.*;

import static com.muoniumplayer.core.ncm.music.library.SmartPlaylist.*;
import static com.muoniumplayer.core.screens.ncm.SPlayerButton.Variant.*;
import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** Inline page within the library. It shares the panel's existing dropdown and input routing. */
final class SmartPlaylistEditor extends Panel {
    private final SPlayerSearchField name = new SPlayerSearchField().hint("歌单名称", SPlayerIcons.PENCIL);
    private final SPlayerSearchField keyword = new SPlayerSearchField().hint("可选 · 歌名、歌手、专辑或路径", SPlayerIcons.SEARCH);
    private final List<SPlayerButton> choices = new ArrayList<>();
    private final Set<Condition> selected = EnumSet.noneOf(Condition.class);
    private final SPlayerButton save = SPlayerButton.pill(SPlayerIcons.CHECK, "保存", PRIMARY);
    private final SPlayerButton cancel = SPlayerButton.pill(SPlayerIcons.CLOSE, "取消", GHOST);
    private final SPlayerButton match, order, capacity;
    private String id;
    private Sort sort = Sort.ADDED;
    private boolean any;
    private int limit;
    private float validation;
    private String message = "";

    SmartPlaylistEditor(DropdownMenu menu, Runnable close) {
        setHidden(true);
        match = new SPlayerButton(null, () -> any ? "满足任一条件" : "满足全部条件", SECONDARY);
        order = new SPlayerButton(() -> SPlayerIcons.SORT_NAME, () -> sort.label, SECONDARY);
        capacity = new SPlayerButton(null, () -> limit == 0 ? "不限数量" : "前 " + limit + " 首", SECONDARY);
        match.onPrimaryClick(() -> any = !any);
        order.onPrimaryClick(() -> menu.show(() -> Arrays.stream(Sort.values()).map(value ->
                DropdownMenu.Item.item(value == sort ? SPlayerIcons.CHECK : SPlayerIcons.MUSIC,
                        value.label, () -> sort = value)).toList(), order));
        capacity.onPrimaryClick(() -> menu.show(() -> List.of(0, 30, 50, 100, 200, 500, 1000).stream().map(value ->
                DropdownMenu.Item.item(value == limit ? SPlayerIcons.CHECK : SPlayerIcons.LIST_MUSIC,
                        value == 0 ? "不限数量" : "前 " + value + " 首", () -> limit = value)).toList(), capacity));
        for (var button : List.of(match, order, capacity, save, cancel)) button.cornerLimit(px(6));
        name.setTextChangedCallback(value -> message = "");
        keyword.setTextChangedCallback(value -> message = "");
        addChild(name, keyword, match, order, capacity, save, cancel);
        for (Condition value : Condition.values()) {
            var button = new SPlayerButton(null, () -> value.label, TERTIARY).cornerLimit(px(6))
                    .active(() -> selected.contains(value)).badge(() -> selected.contains(value));
            button.onPrimaryClick(() -> {
                message = "";
                if (!selected.remove(value)) selected.add(value);
            });
            choices.add(button);
            addChild(button);
        }
        cancel.onPrimaryClick(close);
        save.onPrimaryClick(() -> {
            try {
                var rule = new SmartPlaylist(id, name.text(), keyword.text(), selected, any, sort, limit);
                MusicLibrary.instance().rules().save(rule, false);
                close.run();
            } catch (IllegalArgumentException invalid) {
                validation = 0;
                message = invalid.getMessage();
            }
        });
    }

    void edit(SmartPlaylist rule) {
        message = "";
        selected.clear();
        if (rule == null) selected.add(Condition.ONLINE);
        else selected.addAll(rule.conditions());
        name.setText(rule == null ? "" : rule.name());
        keyword.setText(rule == null ? "" : rule.keyword());
        id = rule == null || rule.builtin() ? UUID.randomUUID().toString() : rule.id();
        any = rule != null && rule.any();
        sort = rule == null ? Sort.ADDED : rule.sort();
        limit = rule == null ? 0 : rule.limit();
        setHidden(false);
        if (rule != null) name.requestFocusSelectAll();
    }

    @Override public void onRender(double mouseX, double mouseY) {
        double width = getWidth(), gap = px(7);
        int columns = width < px(680) ? 4 : 5;
        int lines = (choices.size() + columns - 1) / columns;
        double line = Math.min(px(43), (getHeight() - px(73)) / (lines + 2));
        double h = Math.max(px(21), line - gap);
        text(textLg(), "智能歌单", getX(), getY() + px(16), width, a(onSurface(), 1, getAlpha()));
        double y = px(38);
        name.setBounds(0, y, width * .4 - gap, h);
        keyword.setBounds(width * .4, y, width * .6, h);
        y += line;
        double third = (width + gap) / 3;
        match.setBounds(0, y, third - gap, h);
        order.setBounds(third, y, third - gap, h);
        capacity.setBounds(third * 2, y, third - gap, h);
        y += line;
        double step = (width + gap) / columns;
        for (int i = 0; i < choices.size(); i++)
            choices.get(i).setBounds(i % columns * step, y + i / columns * line, step - gap, h);
        y += line * lines;
        cancel.setBounds(width - px(174), y, px(82), px(32));
        save.setBounds(width - px(82), y, px(82), px(32));
        String hint = message.isEmpty() ? "已选 " + selected.size() + " 项 · 关键词始终生效" : message;
        validation = approach(validation, message.isEmpty() ? 0 : 1);
        double shift = message.isEmpty() ? 0 : px(6) * (1 - validation);
        text(textSm(false), hint, getX(), getY() + y + px(16) + shift, width - px(180),
                a(mix(onSurfaceVariant(), primary(), validation), .9, getAlpha()));
    }
}

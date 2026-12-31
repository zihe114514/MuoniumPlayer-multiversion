package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.control.ChoiceMenuLayout;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;

import java.util.Arrays;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 下拉框保留当前可见窗口和选择焦点。超过可用高度时提供翻页按钮和滚轮。 */
final class SPlayerChoicePopup {
    private final SPlayerSettingsFonts fonts;
    private final HudSettingsModel.Entry entry;
    private final String[] choices;
    private final EffectsMotion opacity = new EffectsMotion(0);
    private final Tween[] highlights;
    private final Tween before = new Tween(0, 130, SettingsMotion.EASE_OUT);
    private final Tween after = new Tween(0, 130, SettingsMotion.EASE_OUT);
    private final Tween reveal = new Tween(1, 145, SettingsMotion.EASE_OUT);
    private final Tween backward = new Tween(0, 135, SettingsMotion.EASE_OUT);
    private final Tween forward = new Tween(0, 135, SettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Press pagePress = new SPlayerSettingsMotion.Press();
    private boolean pressedUp, keyboard;
    private double pointerX = Double.NaN, pointerY = Double.NaN;
    private ChoiceMenuLayout layout;
    private boolean closing;
    private int first, count, cursor, direction;
    private boolean overflow;
    private double unit;

    SPlayerChoicePopup(SPlayerSettingsFonts fonts, HudSettingsModel.Entry entry, long now) {
        this.fonts = fonts;
        this.entry = entry;
        choices = entry.getChoices();
        cursor = Math.max(0, Arrays.asList(choices).indexOf(entry.getValueText()));
        opacity.retarget(1, now, 170);
        highlights = new Tween[choices.length];
        Arrays.setAll(highlights, i -> new Tween(0, 135, SettingsMotion.EASE_OUT));
    }

    ChoiceMenuLayout place(AbstractWidget<?> dialog, AbstractWidget<?> anchor, double unit) {
        this.unit = unit;
        int fit = Math.max(3, (int) ((dialog.getHeight() / unit - 32) / SettingsMetrics.MENU_ROW));
        int limit = Math.min(10, fit);
        overflow = choices.length > limit;
        int newCount = overflow ? limit - 2 : choices.length;
        if (newCount != count) {
            count = newCount;
            first = Math.max(0, Math.min(choices.length - count, cursor - count / 2));
        }
        double w = Math.max(anchor.getWidth(), 220 * unit);
        double left = Math.max(dialog.getX() + 10 * unit, anchor.getX() + anchor.getWidth() - w);
        layout = ChoiceMenuLayout.place(unit, count + (overflow ? 2 : 0), left, w,
                anchor.getY(), anchor.getY() + anchor.getHeight(), dialog.getY() + 12 * unit,
                dialog.getY() + dialog.getHeight() - 12 * unit, ChoiceMenuLayout.Overflow.KEEP_VISIBLE);
        return layout;
    }

    void close(long now) {
        closing = true;
        opacity.retarget(0, now, 130);
    }

    boolean gone(long now) { return closing && opacity.settled(now); }

    String choice() { return choices[cursor]; }

    void move(int delta, long now) {
        if (entry.hasChoiceLimit()) return;
        keyboard = true;
        cursor = Math.floorMod(cursor + delta, choices.length);
        if (cursor < first || cursor >= first + count) {
            scrollTo(cursor < first ? cursor : cursor - count + 1, now);
        }
    }

    private void scrollTo(int start, long now) {
        int target = Math.max(0, Math.min(choices.length - count, start));
        if (target == first) return;
        direction = Integer.compare(target, first);
        first = target;
        cursor = Math.max(first, Math.min(first + count - 1, cursor));
        reveal.jump(0);
        reveal.update(1, now);
    }

    void wheel(int dWheel, long now) {
        if (!overflow || dWheel == 0) return;
        keyboard = false;
        scrollTo(first - Integer.signum(dWheel) * Math.max(1, count / 3), now);
    }

    /** 分页按钮只移动窗口，点空白或外部关闭，点击选项返回对应文案。 */
    boolean pageButton(double x, double y, long now) {
        if (!overflow || layout == null) return false;
        int index = layout.itemAt(x, y);
        if (index != 0 && index != count + 1) return false;
        keyboard = false;
        pressedUp = index == 0;
        pagePress.trigger(now);
        scrollTo(first + (pressedUp ? -count : count), now);
        return true;
    }

    String at(double x, double y) {
        if (layout == null) return null;
        int row = layout.itemAt(x, y) - (overflow ? 1 : 0);
        return row < 0 || row >= count ? null : choices[first + row];
    }

    float alpha(long now, float parent) { return (float) opacity.value(now) * parent; }

    void draw(SettingsPalette p, double mx, double my, long now, float alpha) {
        var menu = layout;
        double x = menu.x(), y = menu.y(), w = menu.width(), h = menu.height(), rowH = menu.rowHeight();
        double grow = opacity.value(now);
        int base = mix(p.panel(), p.onSurface(), .055 * (1 - p.lightness()));
        fill(x, y, w, h, unit * (10 + 5 * (1 - grow)), a(base, 1, alpha));
        stroke(x, y, w, h, unit * 10, unit, a(p.onSurface(), .14, alpha));
        // 按方向键后，原地不动的鼠标不能遮住键盘选项。移动鼠标才重新接管。
        if (mx != pointerX || my != pointerY) {
            if (!Double.isNaN(pointerX)) keyboard = false;
            pointerX = mx;
            pointerY = my;
        }
        int hovered = closing || keyboard ? -1 : menu.itemAt(mx, my);
        int item = hovered - (overflow ? 1 : 0);
        if (item >= 0 && item < count && entry.isChoiceEnabled(choices[first + item])) cursor = first + item;
        if (overflow) {
            arrow(p, true, first > 0, hovered == 0, alpha, now);
            arrow(p, false, first + count < choices.length, hovered == count + 1, alpha, now);
        }
        double slide = direction * (1 - reveal.update(1, now)) * unit * 5;
        String current = entry.getValueText();
        for (int i = 0; i < count; i++) {
            int index = first + i, slot = i + (overflow ? 1 : 0);
            String choice = choices[index];
            boolean selected = choice.equals(current);
            double cy = menu.itemY(slot) + rowH * .5;
            if (!entry.isChoiceEnabled(choice)) {
                String hint = entry.choiceLimitHint();
                var small = fonts.get(12 * unit, false);
                double hintWidth = Math.min(w * .48, small.getStringWidthD(hint));
                int muted = a(p.onSurfaceVariant(), .72, alpha);
                text(fonts.get(14 * unit, false), choice, x + unit * 13, cy + slide,
                        w - hintWidth - unit * 34, muted);
                text(small, hint, x + w - unit * 13 - hintWidth, cy + slide, hintWidth, muted);
                continue;
            }
            double hot = highlights[index].update(hovered == slot || hovered < 0 && cursor == index ? 1 : 0, now);
            fill(menu.itemX(), cy - rowH * .5, menu.itemWidth(), rowH, 7 * unit,
                    a(p.primary(), .11 * hot + (selected ? .075 : 0), alpha));
            double offset = unit * (3 * hot - 4 * (1 - grow));
            text(fonts.get(14 * unit, selected), choice, x + unit * 13 + offset, cy + slide,
                    w - unit * 42, a(selected ? p.primary() : p.onSurface(), 1, alpha));
            if (selected) SPlayerIcons.draw(SPlayerIcons.CHECK, x + w - 16 * unit, cy + slide,
                    unit * (12 + 3 * grow), a(p.primary(), 1, alpha));
        }
    }

    private void arrow(SettingsPalette p, boolean up, boolean available, boolean over, float alpha, long now) {
        double hot = (up ? before : after).update(available && over ? 1 : 0, now);
        double enabled = (up ? backward : forward).update(available ? 1 : 0, now);
        double down = pressedUp == up ? pagePress.value(now) : 0;
        double cy = layout.itemY(up ? 0 : count + 1) + layout.rowHeight() * .5;
        double cx = layout.x() + layout.width() * .5;
        fill(layout.itemX(), cy - 15 * unit, layout.itemWidth(), 30 * unit, 6 * unit,
                a(p.onSurface(), .065 * hot + .05 * down, alpha));
        SPlayerIcons.draw(up ? SPlayerIcons.CHEVRON_UP : SPlayerIcons.CHEVRON_DOWN, cx,
                cy + (up ? -1 : 1) * (hot + 1.5 * down) * unit, (16 - down * 2) * unit,
                a(p.onSurface(), .25 + .65 * enabled, alpha));
    }
}

package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.control.ToggleMotion;
import com.muoniumplayer.core.rendering.ui.motion.MotionCurve;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.Entry;

import com.muoniumplayer.core.screens.ncm.effects.WorkbenchControls;
import com.muoniumplayer.core.screens.ncm.SPlayerSettingsMotion.Press;
import java.util.HashMap;
import java.util.Map;

/**
 * 设置栏里各个控件的<b>补间通道</b>，按条目身份存。
 *
 * <p>画法类自己无状态，所以「这个开关滑到哪了」「这个下拉的箭头转到哪了」需要有地方记。
 * 键是条目对象本身 —— 条目是模型里的静态常量，同一项设置每次都是同一个对象，身份稳定。</p>
 */
final class StudioTweens {
    private WorkbenchControls workbench;
    private final Map<Entry, Tween> locks = new HashMap<>();
    private final Map<Entry, Tween> thumbs = new HashMap<>();
    private final Map<Entry, com.muoniumplayer.core.screens.ncm.SPlayerSettingsMotion.Caption> captions = new HashMap<>();
    private final Map<Integer, Tween> options = new HashMap<>();
    private Entry popup;
    private long popupAt;

    double lock(Entry entry, boolean locked, long now) {
        return locks.computeIfAbsent(entry, e -> new Tween(locked ? 1 : 0, 165, SettingsMotion.EASE_OUT))
                .update(locked ? 1 : 0, now);
    }

    double ratio(Entry entry, double target, boolean dragging, long now) {
        Tween value = thumbs.computeIfAbsent(entry, e -> new Tween(target, 190, SettingsMotion.EXPO));
        if (dragging) value.jump(target);
        return value.update(target, now);
    }

    com.muoniumplayer.core.screens.ncm.SPlayerSettingsMotion.Caption caption(Entry entry, long now) {
        var caption = captions.computeIfAbsent(entry, e -> new com.muoniumplayer.core.screens.ncm.SPlayerSettingsMotion.Caption());
        caption.update(entry.getValueText(), now);
        return caption;
    }

    double popup(Entry target, long now) {
        if (target != popup) {
            options.clear();
            popup = target;
            popupAt = now;
        }
        return SettingsMotion.enter(popupAt, now, 0, 158, SettingsMotion.EASE_OUT);
    }

    double option(int index, boolean over, long now) {
        return options.computeIfAbsent(index, i -> new Tween(0, 132, SettingsMotion.EASE_OUT))
                .update(over ? 1 : 0, now);
    }

    private final Map<Entry, Press> taps = new HashMap<>();

    WorkbenchControls workbench() {
        if (workbench == null) workbench = new WorkbenchControls();
        workbench.palette(StudioSkin.colors());
        return workbench;
    }

    void press(Entry entry, long now) {
        taps.computeIfAbsent(entry, key -> new Press()).trigger(now);
    }

    double pulse(Entry entry, long now) {
        Press tap = taps.get(entry);
        return tap == null ? 0 : tap.value(now);
    }

    void release() {
        if (workbench != null) workbench.close();
        workbench = null;
        StudioSkin.release();
    }

    private final Map<HudItem, Tween> stageHover = new java.util.EnumMap<>(HudItem.class);

    double stageHover(HudItem item, boolean hovered, long now) {
        return stageHover.computeIfAbsent(item, key -> new Tween(
                0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT)).update(hovered ? 1 : 0, now);
    }

    private long entered;
    private final Map<Entry, Tween> cards = new HashMap<>();
    private final Map<Entry, Tween> fields = new HashMap<>();

    void beginPage(long now) {
        entered = now;
        taps.clear();
        locks.clear();
        thumbs.clear();
        captions.clear();
        popup = null;
        options.clear();
        cards.clear();
        fields.clear();
        hover.clear();
        sliderHover.clear();
        toggles.clear();
        chevron.clear();
        focus.jump(0);
    }

    float reveal(int index, long now) {
        return (float) (.42 + .58 * SettingsMotion.itemEnter(entered, now, index));
    }

    Tween card(Entry entry) {
        return tween(cards, entry, SettingsMotion.CARD_MS, SettingsMotion.EASE_OUT);
    }

    Tween field(Entry entry) {
        return tween(fields, entry, SettingsMotion.FIELD_MS, SettingsMotion.EASE_OUT);
    }

    private final Map<Entry, ToggleMotion> toggles = new HashMap<>();
    private final Map<Entry, Tween> hover = new HashMap<>();
    private final Map<Entry, Tween> chevron = new HashMap<>();
    private final Map<Entry, Tween> sliderHover = new HashMap<>();
    /** 取色器 HEX 输入框的聚焦过渡（边框换主色、光环淡入）。全局只有一个是开着的，所以不必按条目存。 */
    private final Tween focus = new Tween(0, SettingsMotion.FIELD_MS, SettingsMotion.EASE_OUT);

    private static Tween tween(Map<Entry, Tween> map, Entry entry,
                               double millis, MotionCurve curve) {
        return map.computeIfAbsent(entry, key -> new Tween(0, millis, curve));
    }

    ToggleMotion toggle(Entry entry) {
        return toggles.computeIfAbsent(entry, key -> new ToggleMotion(key.isOn()));
    }

    /** 行 / 按钮 / 下拉触发器的悬停（0 → 1）。 */
    Tween hover(Entry entry) {
        return tween(hover, entry, SettingsMotion.CARD_MS, SettingsMotion.EASE_OUT);
    }

    /** 下拉箭头的旋转（0 朝下 → 1 朝上）。 */
    Tween chevron(Entry entry) {
        return tween(chevron, entry, SettingsMotion.CHEVRON_MS, SettingsMotion.EXPO);
    }

    /** 滑块悬停时读数气泡的浮现（0 → 1）。 */
    Tween sliderHover(Entry entry) {
        return tween(sliderHover, entry, SettingsMotion.CHEVRON_MS, SettingsMotion.EASE_OUT);
    }

    /** 取色器 HEX 输入框的聚焦过渡（0 → 1）。 */
    Tween focus() {
        return focus;
    }
}

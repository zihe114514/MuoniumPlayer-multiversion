package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.motion.MotionCurve;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.Entry;

import java.util.HashMap;
import java.util.Map;

/**
 * 设置栏里各个控件的<b>补间通道</b>，按条目身份存。
 *
 * <p>画法类自己无状态，所以「这个开关滑到哪了」「这个下拉的箭头转到哪了」需要有地方记。
 * 键是条目对象本身 —— 条目是模型里的静态常量，同一项设置每次都是同一个对象，身份稳定。</p>
 */
final class StudioTweens {
    private final Tween snap = new Tween(0, 125, SettingsMotion.EASE_OUT);

    double snapEmphasis(boolean aligned, long now) {
        return snap.update(aligned ? 1 : 0, now);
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
        cards.clear();
        fields.clear();
        hover.clear();
        sliderHover.clear();
        switchKnob.clear();
        switchTrack.clear();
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

    private final Map<Entry, Tween> switchKnob = new HashMap<>();
    private final Map<Entry, Tween> switchTrack = new HashMap<>();
    private final Map<Entry, Tween> hover = new HashMap<>();
    private final Map<Entry, Tween> chevron = new HashMap<>();
    private final Map<Entry, Tween> sliderHover = new HashMap<>();
    /** 取色器 HEX 输入框的聚焦过渡（边框换主色、光环淡入）。全局只有一个是开着的，所以不必按条目存。 */
    private final Tween focus = new Tween(0, SettingsMotion.FIELD_MS, SettingsMotion.EASE_OUT);

    private static Tween tween(Map<Entry, Tween> map, Entry entry,
                               double millis, MotionCurve curve) {
        return map.computeIfAbsent(entry, key -> new Tween(0, millis, curve));
    }

    /** 开关滑块的位移（0 关 → 1 开）。 */
    Tween switchKnob(Entry entry) {
        return switchKnob.computeIfAbsent(entry, key -> SettingsMotion.switchKnob(key.isOn()));
    }

    /** 开关轨道的染色（0 关 → 1 开）。 */
    Tween switchTrack(Entry entry) {
        return switchTrack.computeIfAbsent(entry, key -> SettingsMotion.switchTrack(key.isOn()));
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

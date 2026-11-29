package com.muoniumplayer.core.screens.hudstudio;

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

    private final Map<Entry, StudioTween.Tween> switchKnob = new HashMap<>();
    private final Map<Entry, StudioTween.Tween> switchTrack = new HashMap<>();
    private final Map<Entry, StudioTween.Tween> hover = new HashMap<>();
    private final Map<Entry, StudioTween.Tween> chevron = new HashMap<>();
    private final Map<Entry, StudioTween.Tween> sliderHover = new HashMap<>();
    /** 输入框的聚焦过渡（边框换主色、光环淡入）。全局只有一个是开着的，所以不必按条目存。 */
    private final StudioTween.Tween focus = new StudioTween.Tween(0, StudioTween.FIELD_MS, StudioTween.EASE_OUT);

    private static StudioTween.Tween tween(Map<Entry, StudioTween.Tween> map, Entry entry,
                                           double millis, StudioTween.Curve curve) {
        return map.computeIfAbsent(entry, key -> new StudioTween.Tween(0, millis, curve));
    }

    /** 开关滑块的位移（0 关 → 1 开）。 */
    StudioTween.Tween switchKnob(Entry entry) {
        return tween(switchKnob, entry, StudioTween.SWITCH_MS, StudioTween.SWITCH);
    }

    /** 开关轨道的染色（0 关 → 1 开）。 */
    StudioTween.Tween switchTrack(Entry entry) {
        return tween(switchTrack, entry, StudioTween.SWITCH_MS, StudioTween.EASE_OUT);
    }

    /** 行 / 按钮 / 下拉触发器的悬停（0 → 1）。 */
    StudioTween.Tween hover(Entry entry) {
        return tween(hover, entry, StudioTween.CARD_MS, StudioTween.EASE_OUT);
    }

    /** 下拉箭头的旋转（0 朝下 → 1 朝上）。 */
    StudioTween.Tween chevron(Entry entry) {
        return tween(chevron, entry, StudioTween.CHEVRON_MS, StudioTween.EXPO);
    }

    /** 滑块悬停时读数气泡的浮现（0 → 1）。 */
    StudioTween.Tween sliderHover(Entry entry) {
        return tween(sliderHover, entry, StudioTween.CHEVRON_MS, StudioTween.EASE_OUT);
    }

    /** 输入框的聚焦过渡（0 → 1）。 */
    StudioTween.Tween focus() {
        return focus;
    }
}

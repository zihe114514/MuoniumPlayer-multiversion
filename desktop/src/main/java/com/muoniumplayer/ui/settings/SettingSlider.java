package com.muoniumplayer.ui.settings;

import com.muoniumplayer.ui.components.control.SettingInput;
import com.muoniumplayer.ui.components.control.SliderScale;
import com.muoniumplayer.settings.PlayerSetting;

/** 将设置模型的显示单位与通用滑条对接。这里只更新内存，保存、历史和撤销仍归页面。 */
public final class SettingSlider {
    private SettingSlider() {
    }

    public static double ratio(PlayerSetting setting) {
        return SliderScale.ratio(setting.getValue(), setting.getMin(), setting.getMax());
    }

    public static float valueAt(PlayerSetting setting, double x, double left, double width) {
        return SliderScale.valueAt(x, left, width, setting.getMin(), setting.getMax());
    }

    public static Float parse(PlayerSetting setting, String draft) {
        Float value = SettingInput.parseNumber(draft);
        if (value == null) return null;
        // 按实际显示单位判断，避免复制模型里的百分比设置清单。
        return SettingsModel.formatValue(setting, setting.getValue()).endsWith("%") ? value / 100f : value;
    }

    public static void write(PlayerSetting setting, float value) {
        setting.setValue(value);
    }
}

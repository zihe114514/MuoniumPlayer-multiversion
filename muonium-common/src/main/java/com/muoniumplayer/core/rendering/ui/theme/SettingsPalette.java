package com.muoniumplayer.core.rendering.ui.theme;

/**
 * 设置弹层与 HUD 工作室共用的帧色板。中性色按预设明暗切换，强调色直接使用宿主的显示值。
 * 绘制处再叠加控件和整层透明度。
 */
public record SettingsPalette(boolean light, int primary) {
    /** 同一预设的封面跟随和过渡中帧也可能给出新的强调色。 */
    public static SettingsPalette resolve(SettingsPalette previous, boolean light, int displayedAccent) {
        if (previous != null && previous.light == light && previous.primary == displayedAccent) {
            return previous;
        }
        return new SettingsPalette(light, displayedAccent);
    }

    public int surface() {
        return light ? 0xF6F6F6 : 0x101014;
    }

    public int surfaceAlt() {
        return light ? 0xFAFAFB : 0x27272A;
    }

    public int panel() {
        return light ? 0xFFFFFF : 0x18181C;
    }

    public int bright() {
        return light ? 0xFFFFFF : 0x48484E;
    }

    /** 亮表面以 40% 覆盖在卡片上，结果为不透明 ARGB。 */
    public int field() {
        return UiColors.mixOpaque(panel(), bright(), .40);
    }

    public int onSurface() {
        return light ? 0x18181B : 0xE4E4E7;
    }

    public int onSurfaceVariant() {
        return light ? 0x71717A : 0xA1A1AA;
    }

    public int outline() {
        return light ? 0xD4D4D8 : 0x52525B;
    }

    public int outlineVariant() {
        return light ? 0xE4E4E7 : 0x2E2E33;
    }
}

package com.muoniumplayer.core.rendering.ui.theme;

/** 设置与 HUD 工作室共用的帧色板。宿主仍可直接用两套预设，设置弹层自己推进明暗过渡。 */
public record SettingsPalette(double lightness, int primary) {
    public SettingsPalette(boolean light, int primary) {
        this(light ? 1.0 : 0.0, primary);
    }

    public boolean light() {
        return lightness >= .5;
    }

    /** 同一预设的封面跟随和过渡中帧也可能给出新的强调色。 */
    public static SettingsPalette resolve(SettingsPalette previous, boolean light, int displayedAccent) {
        return resolve(previous, light ? 1.0 : 0.0, displayedAccent);
    }

    public static SettingsPalette resolve(SettingsPalette previous, double lightness, int displayedAccent) {
        if (previous != null && previous.lightness == lightness && previous.primary == displayedAccent) {
            return previous;
        }
        return new SettingsPalette(lightness, displayedAccent);
    }

    // 过渡时让各层底色同时经过同一明度，文字在这里换成反色。直接将两套前景和底色
    // 分别混合会经过几帧灰底灰字，尤其容易丢失说明、输入值和标题。
    private int neutral(int dark, int day, int middle) {
        if (lightness <= 0) return dark;
        if (lightness >= 1) return day;
        return UiColors.mixOpaque(middle, light() ? day : dark, Math.abs(lightness * 2 - 1)) & 0xFFFFFF;
    }

    public int surface() {
        return neutral(0x101014, 0xF6F6F6, 0x757575);
    }

    public int surfaceAlt() {
        return neutral(0x27272A, 0xFAFAFB, 0x757575);
    }

    public int panel() {
        return neutral(0x18181C, 0xFFFFFF, 0x757575);
    }

    public int bright() {
        return neutral(0x48484E, 0xFFFFFF, 0x757575);
    }

    /** 亮表面以 40% 覆盖在卡片上，结果为不透明 ARGB。 */
    public int field() {
        return UiColors.mixOpaque(panel(), bright(), .40);
    }

    public int onSurface() {
        return neutral(0xE4E4E7, 0x18181B, light() ? 0 : 0xFFFFFF);
    }

    public int onSurfaceVariant() {
        return neutral(0xA1A1AA, 0x71717A, light() ? 0 : 0xFFFFFF);
    }

    public int outline() {
        return neutral(0x52525B, 0xD4D4D8, 0x88888C);
    }

    public int outlineVariant() {
        return neutral(0x2E2E33, 0xE4E4E7, 0x828286);
    }
}

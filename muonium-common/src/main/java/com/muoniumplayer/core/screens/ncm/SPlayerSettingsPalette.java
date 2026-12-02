package com.muoniumplayer.core.screens.ncm;

final class SPlayerSettingsPalette {

    // ---- 浅色（SOLID_PALETTE_LIGHT）----
    private static final int L_SURFACE = 0xFAFAFB;
    private static final int L_SURFACE_ALT = 0xF4F4F6;
    private static final int L_SURFACE_PANEL = 0xFFFFFF;
    private static final int L_SURFACE_BRIGHT = 0xFFFFFF;
    private static final int L_ON_SURFACE = 0x232326;
    private static final int L_ON_SURFACE_VARIANT = 0x63636C;
    private static final int L_OUTLINE = 0xD4D4D8;
    private static final int L_OUTLINE_VARIANT = 0xEEEEF0;

    // ---- 深色（SOLID_PALETTE_DARK）----
    private static final int D_SURFACE = 0x18181B;
    private static final int D_SURFACE_ALT = 0x1D1D20;
    private static final int D_SURFACE_PANEL = 0x202025;
    private static final int D_SURFACE_BRIGHT = 0x2C2C30;
    private static final int D_ON_SURFACE = 0xEEEEF0;
    private static final int D_ON_SURFACE_VARIANT = 0xADAEB7;
    private static final int D_OUTLINE = 0x6A6A70;
    private static final int D_OUTLINE_VARIANT = 0x343438;

    private SPlayerSettingsPalette() {
    }

    private static boolean light() {
        return NCMTheme.isLightPreset();
    }

    private static int pick(int light, int dark) {
        return light() ? light : dark;
    }

    /** 对话框底（{@code bg-surface-alt}）。 */
    static int surfaceAlt() {
        return pick(L_SURFACE_ALT, D_SURFACE_ALT);
    }

    /** 右栏底（{@code bg-surface}）。 */
    static int surface() {
        return pick(L_SURFACE, D_SURFACE);
    }

    /** 左栏底与条目卡底（{@code bg-surface-panel}）。 */
    static int panel() {
        return pick(L_SURFACE_PANEL, D_SURFACE_PANEL);
    }

    /** 下拉/取色器浮层底（{@code bg-surface-bright}）。 */
    static int bright() {
        return pick(L_SURFACE_BRIGHT, D_SURFACE_BRIGHT);
    }

    /**
     * 表单控件底色（UnoCSS 快捷类 {@code bg-field} = {@code bg-surface-bright/40}）：
     * 卡片底 {@code surface-panel} 朝 {@code surface-bright} 混 40%。半透明是叠在卡片上的，
     * 所以必须按「叠在 panel 上」折算成实色，不能直接拿 bright 当底——暗色下那是 #48484E，
     * 画出来是一块发白的灰砖。
     */
    static int field() {
        return SPlayerStyle.mix(surface(), onSurface(), .075);
    }

    /** 主要文字。 */
    static int onSurface() {
        return pick(L_ON_SURFACE, D_ON_SURFACE);
    }

    /** 次要文字。 */
    static int onSurfaceVariant() {
        return pick(L_ON_SURFACE_VARIANT, D_ON_SURFACE_VARIANT);
    }

    /** 分隔线 / 输入框描边（{@code border-outline}）。 */
    static int outline() {
        return pick(L_OUTLINE, D_OUTLINE);
    }

    /** 卡片描边（{@code border-outline-variant/15}）。 */
    static int outlineVariant() {
        return pick(L_OUTLINE_VARIANT, D_OUTLINE_VARIANT);
    }

    /** 强调色：跟播放器主题走，和主界面同一套。 */
    static int primary() {
        return SPlayerStyle.primary();
    }
}

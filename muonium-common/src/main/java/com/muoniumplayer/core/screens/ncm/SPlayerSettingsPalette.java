package com.muoniumplayer.core.screens.ncm;

/**
 * SPlayer 设置弹层用的语义色板，数值逐项取自 SPlayer {@code src/utils/color.ts}：
 * 浅色 {@code SOLID_PALETTE_LIGHT}（Zinc 系）、深色 {@code SOLID_PALETTE_DARK}。
 *
 * <p>为什么不用播放器主题色：SPlayer 的对话框是一套<b>中性</b>面板——白/近黑底、 zinc 灰描边、
 * 只有强调色是有彩度的。播放器主题（曜石红、极光海……）会把卡片底、描边、次要文字全部染色，
 * 弹层于是像「换了个皮肤」而不是 SPlayer。这里底/面/描边/文字按明暗取 SPlayer 原值，
 * 只有 {@link #primary} 跟播放器强调色走，保证和主界面是一套。</p>
 *
 * <p>全部是 0xRRGGBB，不带 alpha；透明度由 {@link SPlayerStyle#a} 在绘制处叠。</p>
 */
final class SPlayerSettingsPalette {

    // ---- 浅色（SOLID_PALETTE_LIGHT）----
    private static final int L_SURFACE = 0xF6F6F6;
    private static final int L_SURFACE_ALT = 0xFAFAFB;
    private static final int L_SURFACE_PANEL = 0xFFFFFF;
    private static final int L_SURFACE_BRIGHT = 0xFFFFFF;
    private static final int L_ON_SURFACE = 0x18181B;
    private static final int L_ON_SURFACE_VARIANT = 0x71717A;
    private static final int L_OUTLINE = 0xD4D4D8;
    private static final int L_OUTLINE_VARIANT = 0xE4E4E7;

    // ---- 深色（SOLID_PALETTE_DARK）----
    private static final int D_SURFACE = 0x101014;
    private static final int D_SURFACE_ALT = 0x27272A;
    private static final int D_SURFACE_PANEL = 0x18181C;
    private static final int D_SURFACE_BRIGHT = 0x48484E;
    private static final int D_ON_SURFACE = 0xE4E4E7;
    private static final int D_ON_SURFACE_VARIANT = 0xA1A1AA;
    private static final int D_OUTLINE = 0x52525B;
    private static final int D_OUTLINE_VARIANT = 0x2E2E33;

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
        return SPlayerStyle.mix(panel(), bright(), .40);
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

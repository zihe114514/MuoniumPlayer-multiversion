package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

import java.util.HashMap;
import java.util.Map;

/**
 * 工作室界面层的外观口径：SPlayer 设置弹层（{@code SettingsContent.vue}）那一套设计像素、语义色与字体。
 *
 * <h2>为什么与 {@code SPlayerSettingsSheet} 用同一组数</h2>
 * 工作室是从设置弹层点「编辑 HUD」进来的下一屏，两屏的卡片、开关、滑条、下拉必须看起来是同一个应用：
 * 行卡 {@code rounded-xl px-4 py-3.5}、控件 {@code h-8.5}、开关 {@code 40×22}、zinc 灰描边、只有强调色有彩度。
 * 这里的常量逐项对应 {@code SPlayerSettingsGeometry} / {@code SPlayerSettingsPalette}，
 * 改其中一边时另一边要一起看。
 *
 * <h2>单位</h2>
 * 全部是<b>设计像素</b>，绘制时经 {@link #u} 乘缩放系数换到布局轴。设置弹层那三件套是包私有的
 * （在 {@code ncm} 包里），工作室在另一个包，不能直接引用，也不为此放宽它们的可见性。
 */
final class StudioSkin {

    // ──────────────── 行卡与分节 ────────────────

    /** 圆角三档（{@code rounded-md / lg / xl}）。 */
    static final double RADIUS_MD = 6, RADIUS_LG = 8, RADIUS_XL = 12;
    /** 条目卡圆角（{@code rounded-xl}）。 */
    static final double ROW_RADIUS = 12;
    /** 条目卡之间的 {@code gap-2.5}。 */
    static final double ROW_GAP = 10;
    /** 条目卡左右内边距（{@code px-4}）。 */
    static final double ROW_PAD_X = 16;
    /** 条目卡上下内边距（{@code py-3.5}）。 */
    static final double ROW_PAD_Y = 14;
    /** 分区之间的 {@code mb-8}。 */
    static final double SECTION_GAP = 32;
    /** 分区标题行盒高（{@code h3 text-lg}；Tailwind 预设 28，SPlayer 截图实测 30）。 */
    static final double SECTION_TITLE_LINE = 30;
    /** 分区标题到第一张卡之间的 {@code mb-3}。 */
    static final double SECTION_TITLE_GAP = 12;

    // ──────────────── 字号与行盒 ────────────────
    static final double TITLE = 24, SECTION = 18, BODY = 16, SMALL = 14, TINY = 12;
    /** {@code text-base} 16/24。 */
    static final double BODY_LINE = 24;
    /** {@code text-sm} 14/20。 */
    static final double SMALL_LINE = 20;

    // ──────────────── 控件：SSwitch / SSlider / SSelect / SColor / SButton / SInput ────────────────
    /** 开关轨道。 */
    static final double SWITCH_W = 40, SWITCH_H = 22;
    /** 控件统一高度（{@code h-8.5}）。 */
    static final double CONTROL_H = 34;
    /** 滑条数值框（{@code SNumberInput}）。 */
    static final double FIELD_W = 72, FIELD_GAP = 8;
    /** 下拉菜单行高与上下留白。 */
    static final double MENU_ROW = 34, MENU_PAD = 4;
    /** {@code SButton small}：{@code h-8 px-2.5 rounded-lg}。 */
    static final double BUTTON_H = 32, BUTTON_PAD_X = 10;

    /** 控件列宽。工作室的设置栏比设置弹层右栏窄，取比 {@code w-50} 短一档。 */
    static final double CONTROL_WIDTH = 176;

    // ──────────────── 顶栏与设置栏外框 ────────────────
    // 几何（StudioChrome）与画法（StudioPainter）读同一份，不再各猜一套。

    /** 设置栏的设计宽度。 */
    static final double PANEL_WIDTH = 372;
    /** 顶栏高、圆角、左右内边距。 */
    static final double BAR_H = 40, BAR_RADIUS = 12, BAR_PAD = 6;
    /** 顶栏里组件格的高、左右内边距、格间距。 */
    static final double SLOT_H = 28, SLOT_PAD = 10, SLOT_GAP = 2;
    /** 组件格里的图标边长、图标与名字的间距。 */
    static final double SLOT_ICON = 14, SLOT_ICON_GAP = 6;
    /** 顶栏按钮的高、左右内边距、图标边长。 */
    static final double BAR_BUTTON_H = 28, BAR_BUTTON_PAD = 12, BAR_BUTTON_ICON = 13;
    /** 组件格与按钮之间那条分隔线两侧的留白。 */
    static final double DIVIDER_GAP = 10;
    /** 顶栏离屏幕顶的设计距离；界面层离屏幕边的最小留白。 */
    static final double BAR_TOP = 12, SCREEN_MARGIN = 8;

    /** 设置栏标题区高、设置栏圆角、默认离屏幕顶、正文两侧内边距、折叠按钮边长。 */
    static final double GRIP_H = 60, PANEL_RADIUS = 14, PANEL_TOP = 64, PANEL_PAD = 14, TOGGLE_SIZE = 28;
    /** 正文区离标题分隔线、离设置栏底边的留白。 */
    static final double BODY_TOP = 12, BODY_BOTTOM = 14;

    /** 顶栏组件名的字号；设置栏标题、副标题、折叠箭头的字号。 */
    static final double BAR_FONT = 13, PANEL_TITLE = 18, PANEL_SUBTITLE = 13;

    private StudioSkin() {
    }

    // ──────────────── 缩放 ────────────────

    private static double unit = 1;

    /** 设计像素 → 布局轴。 */
    static double u(double css) {
        return css * unit;
    }

    /** 一个设计像素换到布局轴之后的大小；每帧由界面层刷新，之后绘制与命中读同一份。 */
    static double unit() {
        return unit;
    }

    static void unit(double value) {
        unit = value;
    }

    // ──────────────── 语义色（逐项取自 SPlayer color.ts 的 SOLID_PALETTE） ────────────────

    private static final int L_SURFACE = 0xF6F6F6;
    private static final int L_SURFACE_PANEL = 0xFFFFFF;
    private static final int L_SURFACE_BRIGHT = 0xFFFFFF;
    private static final int L_ON_SURFACE = 0x18181B;
    private static final int L_ON_SURFACE_VARIANT = 0x71717A;
    private static final int L_OUTLINE = 0xD4D4D8;
    private static final int L_OUTLINE_VARIANT = 0xE4E4E7;

    private static final int D_SURFACE = 0x101014;
    private static final int D_SURFACE_PANEL = 0x18181C;
    private static final int D_SURFACE_BRIGHT = 0x48484E;
    private static final int D_ON_SURFACE = 0xE4E4E7;
    private static final int D_ON_SURFACE_VARIANT = 0xA1A1AA;
    private static final int D_OUTLINE = 0x52525B;
    private static final int D_OUTLINE_VARIANT = 0x2E2E33;

    private static boolean light() {
        return NCMTheme.isLightPreset();
    }

    private static int pick(int lightValue, int darkValue) {
        return light() ? lightValue : darkValue;
    }

    /** 设置栏、顶栏、浮层外框的底色（{@code bg-surface}）。 */
    static int surface() {
        return pick(L_SURFACE, D_SURFACE);
    }

    /** 行卡底色（{@code bg-surface-panel}）。 */
    static int panel() {
        return pick(L_SURFACE_PANEL, D_SURFACE_PANEL);
    }

    /** 下拉菜单、取色器浮层的底（{@code bg-surface-bright}）。 */
    static int bright() {
        return pick(L_SURFACE_BRIGHT, D_SURFACE_BRIGHT);
    }

    /** 表单控件底色：{@code bg-field} 是 surface-bright/40 叠在 panel 上，这里折算成实色。 */
    static int field() {
        return SPlayerStyle.mix(panel(), bright(), .40);
    }

    /** 输入框描边、分隔线（{@code border-outline}）。 */
    static int outline() {
        return pick(L_OUTLINE, D_OUTLINE);
    }

    /** 卡片描边（{@code border-outline-variant}）。 */
    static int outlineVariant() {
        return pick(L_OUTLINE_VARIANT, D_OUTLINE_VARIANT);
    }

    /** 主要文字。 */
    static int onSurface() {
        return pick(L_ON_SURFACE, D_ON_SURFACE);
    }

    /** 次要文字。 */
    static int onSurfaceVariant() {
        return pick(L_ON_SURFACE_VARIANT, D_ON_SURFACE_VARIANT);
    }

    /** 强调色：跟播放器主题走，和主界面同一套。 */
    static int primary() {
        return SPlayerStyle.primary();
    }

    /** 配上透明度（0..1），再乘界面层这一帧的整体透明度。 */
    static int a(int rgb, double alpha, float layerAlpha) {
        return SPlayerStyle.a(rgb, alpha, layerAlpha);
    }

    // ──────────────── 字体 ────────────────

    /** 一档字体缓存键：半像素字号 + 粗细 + 锚点字体的版本。 */
    private record FontKey(int halfPixels, boolean bold, long revision) {
    }

    private static final Map<FontKey, CFontRenderer> FONT_CACHE = new HashMap<>();

    /**
     * 按设计字号取一档字体，口径同设置弹层。
     *
     * <p>不能用 {@code SPlayerStyle.textBase} 那一组：它们是和主界面 {@code UNIT = 0.6} 配套的 0.5 倍档，
     * 拿去填 16px 的位置字会又细又小。这里从正文字体派生精确字号，主字体、回退链、字距、假粗设置全部沿用。</p>
     */
    static CFontRenderer font(double cssSize, boolean bold) {
        CFontRenderer anchor = bold ? FontManager.pf16bold : FontManager.pf16;
        if (anchor == null) return bold ? SPlayerStyle.textBase(true) : SPlayerStyle.textBase(false);
        // 半像素对齐：窗口拖动时缩放系数连续变化，不对齐的话每一帧都是一个新键，缓存无限长。
        long half = Math.round(cssSize * unit * 2.0);
        FontKey key = new FontKey((int) half, bold, anchor.metricsRevision());
        CFontRenderer cached = FONT_CACHE.get(key);
        if (cached != null) return cached;
        CFontRenderer made = anchor.deriveAtSize(half * .5f);
        FONT_CACHE.put(key, made);
        return made;
    }

    /** 一行文字的宽度（布局轴）。 */
    static double width(CFontRenderer font, String text) {
        return text == null || text.isEmpty() ? 0 : font.getStringWidthD(text);
    }

    /** 两个颜色之间按比例混合，透明度取前者。 */
    static int mix(int from, int to, double amount) {
        return SPlayerStyle.mix(from, to, amount);
    }
}

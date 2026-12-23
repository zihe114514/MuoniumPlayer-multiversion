package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

import java.util.HashMap;
import java.util.Map;

/** 工作室专属布局与字体。设计像素由本页换算，颜色在绘制前统一采样。 */
final class StudioSkin {
    static final double SWITCH_H = 22;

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

    private static SettingsPalette palette;

    static void beginFrame() {
        palette = NCMTheme.settingsPalette();
    }

    static SettingsPalette colors() {
        return palette;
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

    /** 两个颜色之间按比例混合，返回不透明 ARGB。 */
    static int mix(int from, int to, double amount) {
        return SPlayerStyle.mix(from, to, amount);
    }
}

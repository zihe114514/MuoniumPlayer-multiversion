package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.ncm.SPlayerSettingsFonts;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.effects.EffectsPalette;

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

    private static SettingsPalette source, palette;
    private static EffectsPalette ink;

    static void beginFrame() {
        var frame = NCMTheme.settingsPalette();
        if (frame.equals(source)) return;
        source = frame;
        ink = EffectsPalette.fromColors(frame.surface(), frame.panel(), frame.surfaceAlt(), frame.outline(),
                frame.onSurface(), frame.onSurfaceVariant(), frame.primary());
        palette = SettingsPalette.resolve(palette, frame.lightness(), ink.primary());
    }

    static int muted() { return ink.muted(); }
    static int onPrimary() { return ink.onPrimary(); }

    static SettingsPalette colors() {
        return palette;
    }

    /** 配上透明度（0..1），再乘界面层这一帧的整体透明度。 */
    static int a(int rgb, double alpha, float layerAlpha) {
        return SPlayerStyle.a(rgb, alpha, layerAlpha);
    }

    // ──────────────── 字体 ────────────────

    /** 工作室只持有本页派生字体，换字和关闭沿用全局设置的释放方式。 */
    private static final SPlayerSettingsFonts FONTS = new SPlayerSettingsFonts();

    static CFontRenderer font(double cssSize, boolean bold) {
        return FONTS.get(cssSize * unit, bold);
    }

    static void release() {
        FONTS.close();
    }

    static double width(CFontRenderer font, String text) {
        return text == null || text.isEmpty() ? 0 : font.getStringWidthD(text);
    }

    /** 两个颜色之间按比例混合，返回不透明 ARGB。 */
    static int mix(int from, int to, double amount) {
        return SPlayerStyle.mix(from, to, amount);
    }
}

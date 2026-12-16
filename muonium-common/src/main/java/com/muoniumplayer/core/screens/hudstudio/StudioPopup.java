package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;

import java.util.ArrayList;
import java.util.List;

/**
 * 工作室浮层的<b>几何</b>：下拉菜单与取色器画在哪、里面每一块的矩形。只算不画。
 *
 * <p>每帧由 {@link StudioEdit} 调一次，结果交给 {@link StudioRowPainter} 画、交给鼠标判定用 ——
 * 画与点各算一遍是旧实现漂移的根源，所以这里只有一份。</p>
 *
 * <h2>规格（SPlayer）</h2>
 * 下拉：{@code SSelect} 的菜单，行高 34、上下留白 4，锚在触发器下方 4px，下方放不下翻到上面。
 * 取色器：{@code SColor} 的弹层，宽 176，内含 SV 饱和度/明度正方形、色相条、HEX 框；优先浮在色块上方。</p>
 */
public final class StudioPopup {

    /** 下拉菜单：每一档一块。 */
    public static final class Menu {
        public final HudSettingsModel.Entry entry;
        public final Rect box;
        public final List<Rect> items;

        Menu(HudSettingsModel.Entry entry, Rect box, List<Rect> items) {
            this.entry = entry;
            this.box = box;
            this.items = items;
        }

        /** 指针落在第几档上；不在任何一档上返回 -1。 */
        public int itemAt(double x, double y) {
            for (int i = 0; i < items.size(); i++) if (items.get(i).contains(x, y)) return i;
            return -1;
        }
    }

    /** 取色器：SV 面板、色相条、HEX 框。 */
    public static final class ColorPicker {
        public final HudSettingsModel.Entry entry;
        public final Rect box;
        public final Rect sv;
        public final Rect hue;
        public final Rect hex;

        ColorPicker(HudSettingsModel.Entry entry, Rect box, Rect sv, Rect hue, Rect hex) {
            this.entry = entry;
            this.box = box;
            this.sv = sv;
            this.hue = hue;
            this.hex = hex;
        }
    }

    /** 取色器宽与内边距（设计像素）。 */
    private static final double PICKER_W = 176, PICKER_PAD = 10, PICKER_GAP = 10;
    private static final double HUE_H = 12, HEX_H = 34;
    /** 浮层离屏幕边至少留这么多。 */
    private static final double SCREEN_MARGIN = 8;

    private StudioPopup() {
    }

    /** 下拉菜单的矩形；{@code anchor} 是触发器，{@code limits} 是它要待在的那块区域（通常为整屏）。 */
    public static Menu menu(HudSettingsModel.Entry entry, Rect anchor, Rect limits) {
        String[] choices = entry.getChoices();
        double pad = StudioSkin.u(SettingsMetrics.MENU_PAD);
        double rowH = StudioSkin.u(SettingsMetrics.MENU_ROW);
        double width = anchor.width;
        double height = pad * 2 + choices.length * rowH;
        double x = clamp(anchor.x, limits.x + StudioSkin.u(SCREEN_MARGIN),
                limits.right() - width - StudioSkin.u(SCREEN_MARGIN));
        // 锚在触发器下方 4px；下方放不下就翻到上面。
        double below = anchor.bottom() + StudioSkin.u(4);
        double above = anchor.y - StudioSkin.u(4) - height;
        double top = limits.y + StudioSkin.u(SCREEN_MARGIN);
        double bottom = limits.bottom() - StudioSkin.u(SCREEN_MARGIN);
        double y = below + height <= bottom ? below : above >= top ? above
                : Math.max(top, Math.min(below, bottom - height));
        List<Rect> items = new ArrayList<Rect>();
        for (int i = 0; i < choices.length; i++) {
            items.add(new Rect(x + pad, y + pad + i * rowH, width - pad * 2, rowH));
        }
        return new Menu(entry, new Rect(x, y, width, height), items);
    }

    /** 取色器的矩形。 */
    public static ColorPicker picker(HudSettingsModel.Entry entry, Rect anchor, Rect limits) {
        double pad = StudioSkin.u(PICKER_PAD);
        double gap = StudioSkin.u(PICKER_GAP);
        double width = StudioSkin.u(PICKER_W);
        double side = width - pad * 2;
        double hueH = StudioSkin.u(HUE_H);
        double hexH = StudioSkin.u(HEX_H);
        double height = pad + side + gap + hueH + gap + hexH + pad;
        // 右沿与色块控件右沿对齐（align="end"）。
        double margin = StudioSkin.u(SCREEN_MARGIN);
        double x = clamp(anchor.right() - width, limits.x + margin, limits.right() - width - margin);
        double top = limits.y + margin, bottom = limits.bottom() - margin;
        // 垂直：优先在色块上方；放不下就翻到下方；两处都放不下就夹进区域内。
        double y;
        if (anchor.y - height - StudioSkin.u(8) >= top) {
            y = anchor.y - height - StudioSkin.u(8);
        } else if (anchor.bottom() + StudioSkin.u(8) + height <= bottom) {
            y = anchor.bottom() + StudioSkin.u(8);
        } else {
            y = top;
        }
        y = Math.max(top, Math.min(y, bottom - height));
        double svY = y + pad;
        return new ColorPicker(entry, new Rect(x, y, width, height),
                new Rect(x + pad, svY, side, side),
                new Rect(x + pad, svY + side + gap, side, hueH),
                new Rect(x + pad, svY + side + gap + hueH + gap, side, hexH));
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }
}

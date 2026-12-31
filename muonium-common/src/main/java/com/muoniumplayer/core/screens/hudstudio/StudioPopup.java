package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.control.ChoiceMenuLayout;
import com.muoniumplayer.core.rendering.ui.control.ColorPickerLayout;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;

/** 将工作室的锚点和可用区域交给共用浮层布局。 */
public final class StudioPopup {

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

    private static final double SCREEN_MARGIN = 8;

    private StudioPopup() {
    }

    public static ChoiceMenuLayout menu(int count, Rect anchor, Rect limits) {
        double margin = StudioSkin.u(SCREEN_MARGIN);
        double x = Math.max(limits.x + margin, Math.min(anchor.x, limits.right() - anchor.width - margin));
        var menu = ChoiceMenuLayout.place(StudioSkin.unit(), count, x, anchor.width, anchor.y, anchor.bottom(),
                limits.y + margin, limits.bottom() - margin, ChoiceMenuLayout.Overflow.KEEP_VISIBLE);
        if (menu.y() + menu.height() <= limits.bottom() - margin) return menu;
        // 小窗中固定工具条占了正文高度。菜单绘制在裁剪外，可借用上方空间。
        double top = Math.max(margin, limits.bottom() - margin - menu.height());
        return new ChoiceMenuLayout(menu.x(), top, menu.width(), menu.height(), menu.pad(), menu.rowHeight(), count);
    }

    public static ColorPicker picker(HudSettingsModel.Entry entry, Rect anchor, Rect limits) {
        double margin = StudioSkin.u(SCREEN_MARGIN);
        var origin = new ColorPickerLayout.Anchor(anchor.right(), anchor.y, anchor.bottom());
        ColorPickerLayout layout = new ColorPickerLayout(StudioSkin.unit(), origin,
                limits.x + margin, limits.y + margin, limits.right() - margin, limits.bottom() - margin);
        if (layout.y + layout.h > limits.bottom() - margin) {
            layout = new ColorPickerLayout(StudioSkin.unit(), origin,
                    limits.x + margin, margin, limits.right() - margin, limits.bottom() - margin);
        }
        return new ColorPicker(entry, new Rect(layout.x, layout.y, layout.w, layout.h),
                new Rect(layout.svX, layout.svY, layout.svSize, layout.svSize),
                new Rect(layout.hueX, layout.hueY, layout.hueW, layout.hueH),
                new Rect(layout.hexX, layout.hexY, layout.hexW, layout.hexH));
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.rendering.ui.WidgetStyle;

/** Map the live player theme and panel to the generic widget contract. */
public enum PlayerWidgetStyle implements WidgetStyle {
    INSTANCE;

    @Override public long frameNanos() { return SPlayerStyle.frameNanos(); }

    @Override public Bounds tooltipBounds() {
        NCMScreen player = NCMScreen.getInstance();
        if (!player.isHostOpen()) {
            return new Bounds(3, 3, RenderSystem.getWidth() - 3, RenderSystem.getHeight() - 3);
        }
        double inset = Math.max(4, player.getPlayerCornerRadius() * .5);
        double x = player.getPanelX(), y = player.getPanelY();
        return new Bounds(x + inset, y + inset, x + player.getPanelWidth() - inset,
                y + player.getPanelHeight() - inset);
    }

    @Override public int border() { return NCMScreen.getColor(NCMScreen.ColorType.BORDER); }
    @Override public int background() { return NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND); }
    @Override public int primaryText() { return NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT); }
    @Override public int secondaryText() { return NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT); }

    @Override public String fitTitle(CFontRenderer font, String text, double width) {
        return SPlayerStyle.fitTitle(font, text, width);
    }

    @Override public void textCentered(CFontRenderer font, String text, double x, double centerY, double width, int color) {
        SPlayerStyle.textCentered(font, text, x, centerY, width, color);
    }
}

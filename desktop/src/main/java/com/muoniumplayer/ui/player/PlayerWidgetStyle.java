package com.muoniumplayer.ui.player;

import com.muoniumplayer.render.font.CFontRenderer;
import com.muoniumplayer.render.rendersystem.RenderSystem;
import com.muoniumplayer.ui.components.WidgetStyle;

/** Map the live player theme and panel to the generic widget contract. */
public enum PlayerWidgetStyle implements WidgetStyle {
    INSTANCE;

    @Override public long frameNanos() { return SPlayerStyle.frameNanos(); }

    @Override public Bounds tooltipBounds() {
        PlayerScreen player = PlayerScreen.getInstance();
        if (!player.isHostOpen()) {
            return new Bounds(3, 3, RenderSystem.getWidth() - 3, RenderSystem.getHeight() - 3);
        }
        double inset = Math.max(4, player.getPlayerCornerRadius() * .5);
        double x = player.getPanelX(), y = player.getPanelY();
        return new Bounds(x + inset, y + inset, x + player.getPanelWidth() - inset,
                y + player.getPanelHeight() - inset);
    }

    @Override public int border() { return PlayerScreen.getColor(PlayerScreen.ColorType.BORDER); }
    @Override public int background() { return PlayerScreen.getColor(PlayerScreen.ColorType.INPUT_BACKGROUND); }
    @Override public int primaryText() { return PlayerScreen.getColor(PlayerScreen.ColorType.PRIMARY_TEXT); }
    @Override public int secondaryText() { return PlayerScreen.getColor(PlayerScreen.ColorType.SECONDARY_TEXT); }

    @Override public String fitTitle(CFontRenderer font, String text, double width) {
        return SPlayerStyle.fitTitle(font, text, width);
    }

    @Override public void textCentered(CFontRenderer font, String text, double x, double centerY, double width, int color) {
        SPlayerStyle.textCentered(font, text, x, centerY, width, color);
    }
}

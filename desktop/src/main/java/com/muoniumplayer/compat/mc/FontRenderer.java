package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import java.util.Objects;

/** The fallback font in this host uses the same loaded typeface as the player. */
public final class FontRenderer {
    private final CFontRenderer font;
    public final int FONT_HEIGHT;

    private FontRenderer(CFontRenderer font) {
        this.font = Objects.requireNonNull(font, "Font manager has not initialized");
        FONT_HEIGHT = font.getHeight();
    }
    public static FontRenderer vanilla() { return new FontRenderer(FontManager.pf12); }
    public int getStringWidth(String text) { return font.getStringWidth(text); }
    public int drawString(String text, int x, int y, int argb) {
        return Math.round(font.drawString(text, x, y, argb));
    }
}

package com.muoniumplayer.compat.mc;

import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

/**
 * 1.7.10 {@code net.minecraft.client.gui.FontRenderer} 包装层。
 */
public final class FontRenderer {

    public final int FONT_HEIGHT;
    private final net.minecraft.client.gui.FontRenderer delegate;

    public FontRenderer(net.minecraft.client.gui.FontRenderer delegate) {
        this.delegate = delegate;
        this.FONT_HEIGHT = delegate == null ? 9 : delegate.FONT_HEIGHT;
    }

    public static FontRenderer vanilla() {
        Minecraft mc = Minecraft.getMinecraft();
        return new FontRenderer(mc == null ? null : mc.fontRenderer);
    }

    public net.minecraft.client.gui.FontRenderer delegate() {
        return delegate;
    }

    public int getStringWidth(String text) {
        if (delegate == null || text == null) {
            return 0;
        }
        return delegate.getStringWidth(text);
    }

    @SuppressWarnings("unchecked")
    public List<String> listFormattedStringToWidth(String text, int wrapWidth) {
        if (delegate == null || text == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>((List<String>) delegate.listFormattedStringToWidth(text, wrapWidth));
    }

    public int drawString(String text, int x, int y, int color) {
        if (delegate == null || text == null) {
            return x;
        }
        return delegate.drawString(text, x, y, color);
    }

    public int drawStringWithShadow(String text, float x, float y, int color) {
        if (delegate == null || text == null) {
            return (int) x;
        }
        return delegate.drawStringWithShadow(text, (int) x, (int) y, color);
    }
}

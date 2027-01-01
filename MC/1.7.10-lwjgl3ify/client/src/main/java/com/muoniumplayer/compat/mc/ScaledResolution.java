package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.lwjgl2.Display;
import net.minecraft.client.Minecraft;

/**
 * 1.7.10 {@code net.minecraft.client.gui.ScaledResolution} 兼容包装。
 */
public final class ScaledResolution {

    private final int scaleFactor;
    private final int scaledWidth;
    private final int scaledHeight;

    public ScaledResolution() {
        this(null);
    }

    public ScaledResolution(Object ignoredMinecraft) {
        Minecraft mc = Minecraft.getMinecraft();
        int w = Display.getWidth();
        int h = Display.getHeight();
        if (mc == null || w <= 0 || h <= 0) {
            this.scaleFactor = 1;
            this.scaledWidth = Math.max(0, w);
            this.scaledHeight = Math.max(0, h);
        } else {
            net.minecraft.client.gui.ScaledResolution sr =
                    new net.minecraft.client.gui.ScaledResolution(mc, w, h);
            this.scaleFactor = Math.max(1, sr.getScaleFactor());
            this.scaledWidth = sr.getScaledWidth();
            this.scaledHeight = sr.getScaledHeight();
        }
    }

    public int getScaleFactor() {
        return scaleFactor;
    }

    public int getScaledWidth() {
        return scaledWidth;
    }

    public int getScaledHeight() {
        return scaledHeight;
    }
}

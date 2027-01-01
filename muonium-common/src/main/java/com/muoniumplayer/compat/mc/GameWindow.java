package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.host.PlayerWindow;

/** Minecraft bindings stay in the owning version's existing compat classes. */
public enum GameWindow implements PlayerWindow {
    INSTANCE;

    @Override public Resolution resolution() {
        ScaledResolution current = new ScaledResolution((Object) null);
        return new Resolution(current.getScaleFactor(), current.getScaledWidth(), current.getScaledHeight());
    }

    @Override public int pixelWidth() { return Display.getWidth(); }
    @Override public int pixelHeight() { return Display.getHeight(); }
    @Override public int mouseX() { return Mouse.getX(); }
    @Override public int mouseY() { return Mouse.getY(); }
}

package com.muoniumplayer.loader.forge;

/** Optional service compiled into the reobfuscated jar when IRC sources are supplied. */
public interface ChatHost {
    void initialize();
    void tick();
    void renderHud();
    boolean ownsScreen(net.minecraft.client.gui.GuiScreen screen);
}

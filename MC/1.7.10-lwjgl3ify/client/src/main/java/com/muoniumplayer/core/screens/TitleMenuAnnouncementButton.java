package com.muoniumplayer.core.screens;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;

/**
 * 1.7.10 原版主菜单底部的「公告」按钮。
 */
public final class TitleMenuAnnouncementButton {

    public static final String LABEL = "公告";
    public static final int BUTTON_ID = 0x4D55_0001;
    private static final int WIDTH = 100;
    private static final int HEIGHT = 20;
    private static final int BOTTOM_GAP = 6;

    private TitleMenuAnnouncementButton() {
    }

    public static boolean appliesTo(GuiScreen screen) {
        return screen instanceof GuiMainMenu;
    }

    public static GuiButton create(GuiScreen screen) {
        int left = screen.width / 2 - WIDTH / 2;
        int top = screen.height - HEIGHT - BOTTOM_GAP;
        return new GuiButton(BUTTON_ID, left, top, WIDTH, HEIGHT, LABEL);
    }
}

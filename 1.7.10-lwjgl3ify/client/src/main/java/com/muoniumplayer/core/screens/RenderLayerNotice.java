package com.muoniumplayer.core.screens;

import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;

import java.util.ArrayList;
import java.util.List;

/**
 * Skija 渲染层尚未就绪或伴生库下载中时的 1.7.10 原版 GUI 提示条。
 */
public final class RenderLayerNotice {

    private static final int MARGIN = 4;
    private static final int LINE_HEIGHT = 10;
    private static final int TEXT_COLOR = 0xFFE6E6E6;
    private static final int BACKDROP = 0xC0101014;
    private static final int BAR_GAP = 4;
    private static final int BAR_HEIGHT = 4;
    private static final int BAR_TRACK = 0xFF2E2E34;
    private static final int BAR_FILL = 0xFF6EDAA0;

    private RenderLayerNotice() {
    }

    public static void draw(boolean onScreen) {
        SkijaNatives.Rescue rescue = SkijaNatives.rescue();
        if (!SkijaHost.isSuspended() && rescue == null) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.fontRenderer == null) {
            return;
        }
        FontRenderer font = mc.fontRenderer;
        boolean downloadVisible = rescue != null && rescue.showBar();
        int downloadPercent = downloadVisible ? rescue.percent() : -1;

        List<String> lines = new ArrayList<>();
        if (rescue != null) {
            lines.add(rescue.title());
            if (onScreen || downloadVisible) {
                lines.addAll(rescue.lines());
            }
        } else {
            String reason = SkijaHost.suspendReason();
            lines.add("MuoniumPlayer: Skija 渲染层暂未就绪");
            if (onScreen && reason != null && !reason.isEmpty()) {
                lines.add(reason.length() > 96 ? reason.substring(0, 96) + "..." : reason);
            }
        }

        int maxWidth = 0;
        for (String line : lines) {
            maxWidth = Math.max(maxWidth, font.getStringWidth(line));
        }
        int boxW = maxWidth + MARGIN * 2;
        int boxH = lines.size() * LINE_HEIGHT + MARGIN * 2 + (downloadVisible ? BAR_GAP + BAR_HEIGHT : 0);
        int x = 6;
        int y = 6;

        Gui.drawRect(x, y, x + boxW, y + boxH, BACKDROP);
        int ty = y + MARGIN;
        for (int i = 0; i < lines.size(); i++) {
            int color = (i == 0 && rescue != null) ? rescue.color() : TEXT_COLOR;
            font.drawStringWithShadow(lines.get(i), x + MARGIN, ty, color);
            ty += LINE_HEIGHT;
        }
        if (downloadVisible) {
            int barX = x + MARGIN;
            int barY = ty + BAR_GAP - 2;
            int barW = Math.max(40, maxWidth);
            Gui.drawRect(barX, barY, barX + barW, barY + BAR_HEIGHT, BAR_TRACK);
            int fillW = (int) Math.round(barW * Math.max(0, Math.min(100, downloadPercent)) / 100.0);
            if (fillW > 0) {
                Gui.drawRect(barX, barY, barX + fillW, barY + BAR_HEIGHT, BAR_FILL);
            }
        }
    }
}

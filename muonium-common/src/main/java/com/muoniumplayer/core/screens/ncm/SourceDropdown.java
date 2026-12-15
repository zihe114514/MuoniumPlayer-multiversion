package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.GdStudioMusicService;
import com.muoniumplayer.core.ncm.music.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.rendering.AppStoreBrandIcons;
import com.muoniumplayer.core.rendering.BrandVectorIcons;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.RRect;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 顶栏的快捷来源列表。命中只读上一次实际绘制的矩形，避免动画中点到相邻平台。 */
public final class SourceDropdown {
    private static final int GD = MusicSourceOverlay.OFFICIAL.size();
    private static final int MANAGE = GD + 1;
    private final float[] hover = new float[MANAGE + 1];
    private boolean open;
    private float reveal;
    private double left, top, width, height, rowHeight, heading, padding;
    private int columns, rows;
    private int focus = -1;
    private double pointerX, pointerY;

    public boolean isVisible() {
        return open || reveal > .01f;
    }

    public boolean isOpen() {
        return open;
    }

    public void open() {
        open = true;
        focus = -1;
        width = 0;
    }

    public void close() {
        open = false;
        focus = -1;
    }

    public void move(int direction) {
        if (focus < 0) {
            int current = MusicSourceOverlay.OFFICIAL.indexOf(NeteaseMusicService.getCurrentPlatform());
            focus = current < 0 ? GD : current;
        }
        focus = Math.floorMod(focus + direction, MANAGE + 1);
    }

    public void choose(double x, double y, Runnable manage, Runnable gd) {
        int index = hit(x, y);
        if (index < 0 && x >= left && x < left + width && y >= top && y < top + height) return;
        select(index, manage, gd);
    }

    public void confirm(Runnable manage, Runnable gd) {
        if (focus >= 0) select(focus, manage, gd);
    }

    private void select(int index, Runnable manage, Runnable gd) {
        close();
        if (index == MANAGE) manage.run();
        else if (index == GD) gd.run();
        else if (index >= 0) MusicSourceOverlay.selectOfficial(MusicSourceOverlay.OFFICIAL.get(index));
    }

    private double x(int index) {
        return left + padding + (index == MANAGE ? 0 : index % columns * cellWidth());
    }

    private double y(int index) {
        return top + heading + (index == MANAGE ? rows : index / columns) * rowHeight;
    }

    private double cellWidth() {
        return (width - 2 * padding) / columns;
    }

    private double span(int index) {
        return index == MANAGE ? width - 2 * padding : cellWidth();
    }

    int hit(double mx, double my) {
        if (!open || width <= 0) return -1;
        for (int i = 0; i <= MANAGE; i++) {
            if (mx >= x(i) && mx < x(i) + span(i) && my >= y(i) && my < y(i) + rowHeight) return i;
        }
        return -1;
    }

    public void draw(double anchor, double start, double minX, double maxX, double bottom,
                     double mx, double my, float opacity) {
        reveal = approach(reveal, open ? 1 : 0);
        if (reveal <= .01f || maxX <= minX || bottom <= start) {
            width = 0;
            return;
        }
        double available = bottom - start;
        columns = available < px(370) && maxX - minX >= px(306) ? 2 : 1;
        rows = (MANAGE + columns - 1) / columns;
        width = Math.min(maxX - minX, px(columns == 1 ? 232 : 376));
        padding = Math.min(px(6), width * .04);
        heading = Math.min(px(38), available * .12);
        rowHeight = Math.min(px(36), (available - heading - padding) / (rows + 1));
        height = heading + (rows + 1) * rowHeight + padding;
        left = Math.max(minX, Math.min(anchor, maxX - width));
        top = start - px(6) * (1 - reveal);
        if (mx != pointerX || my != pointerY) focus = -1;
        pointerX = mx;
        pointerY = my;
        int hovered = focus >= 0 ? focus : hit(mx, my);
        float alpha = opacity * reveal;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas != null) {
            canvas.drawRRect(RRect.makeXYWH((float) left, (float) (top + px(5)), (float) width,
                    (float) height, (float) RADIUS_XL), SkijaGfx.fillBlurred(a(0, .32, alpha), (float) px(16)));
        }
        fill(left, top, width, height, RADIUS_XL, a(bright(), 1, alpha));
        stroke(left, top, width, height, RADIUS_XL, px(1), a(onSurface(), .10, alpha));
        MusicPlatform current = NeteaseMusicService.getCurrentPlatform();
        String name = current == MusicPlatform.GD
                ? "GD · " + GdStudioMusicService.displayName(GdStudioSourceSettings.getPlatform())
                : current.getDisplayName();
        text(textXs(true), "当前来源  ·  " + name, left + px(16), top + heading * .5,
                Math.max(1, width - px(32)), a(onSurfaceVariant(), .86, alpha));
        line(left + px(12), y(MANAGE), left + width - px(12), y(MANAGE), px(1), a(onSurface(), .09, alpha));
        for (int i = 0; i <= MANAGE; i++) {
            hover[i] = approach(hover[i], i == hovered ? 1 : 0);
            double progress = Math.min(1, Math.max(0, reveal * 1.32 - .028 * i));
            drawRow(i, current, (float) (opacity * progress));
        }
    }

    private void drawRow(int i, MusicPlatform current, float alpha) {
        MusicPlatform platform = i == MANAGE ? null : i == GD ? MusicPlatform.GD : MusicSourceOverlay.OFFICIAL.get(i);
        boolean active = current == platform;
        double x = x(i), cy = y(i) + rowHeight * .5, w = span(i);
        double iconX = x + px(19), size = Math.min(px(19), rowHeight * .72);
        int tint = active || platform == null ? primary() : onSurface();
        if (active || hover[i] > 0) {
            fill(x + 1, y(i) + 1, w - 2, Math.max(1, rowHeight - 2), RADIUS_LG,
                    a(tint, (active ? .12 : 0) + .08 * hover[i], alpha));
        }
        if (platform == null || platform == MusicPlatform.GD) {
            SPlayerIcons.draw(platform == null ? SPlayerIcons.SETTINGS : SPlayerIcons.RADIO,
                    iconX, cy, size * .86, a(tint, .85, alpha));
        } else {
            int color = a(platform.getBrandColor(), 1, alpha);
            if (!AppStoreBrandIcons.drawCentered(platform, iconX, cy, size, color)
                    && !BrandVectorIcons.drawCentered(platform, iconX, cy, size, color)) {
                SPlayerIcons.draw(SPlayerIcons.MUSIC, iconX, cy, size * .85, color);
            }
        }
        text(textSm(active || platform == null), platform == null ? "账号与音源中心" : platform.getDisplayName(),
                x + px(37) + px(2) * hover[i], cy, Math.max(1, w - px(64)), a(tint, 1, alpha));
        if (active || i >= GD) {
            SPlayerIcons.draw(active ? SPlayerIcons.CHECK : SPlayerIcons.CHEVRON_RIGHT,
                    x + w - px(15), cy, px(15), a(tint, active ? 1 : .65, alpha));
        }
    }
}

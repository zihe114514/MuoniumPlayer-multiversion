package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.library.MusicLibrary;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** Short-lived operation feedback. Scan controls remain available while a job is running. */
final class LibraryNotice extends Panel {
    private final MusicLibrary library;
    private String lastStatus, message = "";
    private boolean wasBusy, wasPaused, selecting;
    private int selected;
    private long until;
    private float level, width;

    LibraryNotice(MusicLibrary library) {
        this.library = library;
        lastStatus = library.status();
        setClickable(false);
    }

    void show(String message) {
        this.message = message;
        until = frameNanos() + 3_200_000_000L;
    }

    void selection(TrackBatch batch) {
        if (batch.isActive() == selecting && selected == batch.size()) return;
        selecting = batch.isActive();
        selected = batch.size();
        if (selecting) show("已选 " + selected + " 首 · 点击多选按钮操作");
        else if (!wasBusy) until = 0;
    }

    @Override public void onRender(double mouseX, double mouseY) {
        boolean busy = library.busy(), paused = library.paused();
        String status = library.status();
        if (!status.equals(lastStatus) || wasBusy != busy || wasPaused != paused) {
            lastStatus = status;
            wasBusy = busy;
            wasPaused = paused;
            if (!status.isBlank()) show(paused ? "已暂停 · " + status : status);
        }
        long now = frameNanos();
        level = approach(level, !message.isEmpty() && (busy || selecting || now < until) ? 1 : 0);
        if (level == 0) {
            width = 0;
            return;
        }
        double size = px(16), height = px(36);
        var font = textSm(false);
        float targetWidth = (float) (font.getStringWidthD(message) + px(52));
        width = width == 0 ? targetWidth : approach(width, targetWidth);
        double w = Math.min(getWidth(), width);
        double x = getX() + (getWidth() - w) / 2;
        double y = getY() + px(8) * (1 - level);
        float alpha = level * getAlpha();
        fill(x, y, w, height, height / 2, a(onSurface(), .95, alpha));
        int ink = a(surface(), 1, alpha);
        double cx = x + px(19), cy = y + height / 2;
        if (busy && !paused) PanelLoadingWidget.paintRotorArgb(cx, cy, size,
                (now % 1_000_000_000L) * 360f / 1_000_000_000L, ink);
        else SPlayerIcons.draw(paused ? SPlayerIcons.PAUSE : selecting ? SPlayerIcons.CHECK_SQUARE
                : message.contains("失败") || message.contains("取消") ? SPlayerIcons.CLOSE : SPlayerIcons.CHECK,
                cx, cy, size, ink);
        text(font, message, x + px(34), cy, Math.max(1, w - px(48)), ink);
    }
}

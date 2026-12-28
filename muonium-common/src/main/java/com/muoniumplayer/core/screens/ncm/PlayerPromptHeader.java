package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.render.skija.SkijaGfx;

import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 播放器提示共用的标题区。只借用本帧字体与颜色，动画随当前弹层销毁。 */
final class PlayerPromptHeader extends Panel {
    private final String icon;
    private final Supplier<String> title, caption;
    private final IntSupplier tone;
    private final Tween entrance = new Tween(0, 305, SettingsMotion.CSS_EASE);
    private final Tween hover = new Tween(0, 175, SettingsMotion.CSS_EASE);
    private final AnnouncementButton close;

    PlayerPromptHeader(Panel host, DoubleSupplier height, String icon, Supplier<String> title,
                       Supplier<String> caption, IntSupplier tone, Runnable dismiss) {
        this.icon = icon;
        this.title = title;
        this.caption = caption;
        this.tone = tone;
        host.addChild(this);
        setClickable(false).setTooltip(title);
        setBeforeRenderCallback(() -> setBounds(0, 0, host.getWidth(), height.getAsDouble()));
        close = dismiss == null ? null : new AnnouncementButton(this, NcmExpressive::labelFont,
                AnnouncementButton.Style.CLOSE, SPlayerIcons.CLOSE, () -> "", dismiss);
        if (close != null) close.setTooltip("关闭");
    }

    @Override public void onRender(double mx, double my) {
        long now = frameNanos();
        boolean compact = getWidth() < 410 || getHeight() < 68;
        double pad = compact ? 16 : 24, cy = getY() + getHeight() / 2;
        double left = getX() + pad, r = compact ? 17 : 22;
        if (close != null) close.place(now, getWidth() - pad - 34, getHeight() / 2 - 17, 34, 34);
        var font = compact ? FontManager.pf34bold : NcmExpressive.dialogTitleFont();
        var small = NcmExpressive.captionFont();
        if (font == null || small == null) return;
        String heading = title.get(), sub = caption.get();
        double textX = left + 2 * r + (compact ? 10 : 14);
        double end = getX() + getWidth() - pad - (close == null ? 0 : 48);
        double room = Math.max(1, end - textX);
        double hot = hover.update(testHovered(mx, my) && mx < textX + Math.min(room, font.getStringWidthD(heading)) ? 1 : 0, now);
        double t = Math.min(getAlpha(), entrance.update(1, now));
        int color = tone.getAsInt();
        var p = NcmExpressivePalette.live();
        float alpha = getAlpha();
        double size = r + hot * 1.5;
        fill(left + r - size, cy - size, size * 2, size * 2, 13 + hot * 5, a(color, .14 + .05 * hot, alpha));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(left + r, cy);
            SkijaGfx.rotateZ((float) ((t - 1) * 18 + hot * 7));
            SPlayerIcons.draw(icon, 0, 0, size * (.78 + .30 * t), a(color, 1, alpha));
        } finally {
            SkijaGfx.popMatrix();
        }
        double dy = (1 - t) * 7;
        text(font, heading, textX, cy - 10 + dy, room, a(p.text(), 1, alpha));
        text(small, sub, textX, cy + 12 + dy, room, a(p.muted(), t, alpha));
    }
}

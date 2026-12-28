package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.control.ButtonContent;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.render.skija.SkijaGfx;

import java.util.function.Supplier;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 点按只改变绘制，命中框始终保持原尺寸。各个按钮独立保留悬停与回弹。 */
final class AnnouncementButton extends Panel {
    enum Style { TAB, CLOSE, REFRESH, DONE, LINK, SECONDARY, FOLD }

    private final Style style;
    private final String icon;
    private final Supplier<String> label;
    private final ButtonContent group = new ButtonContent();
    private final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();
    private final Tween hover = new Tween(0, 135, SettingsMotion.EASE_OUT);
    private final Tween selected = new Tween(0, 155, SettingsMotion.CSS_EASE);
    private final Supplier<CFontRenderer> fontSource;
    boolean active;
    double angle;
    long now;

    AnnouncementButton(Panel host, SPlayerSettingsFonts fonts, Style style, String icon,
                       Supplier<String> label, Runnable run) {
        this(host, () -> fonts.get(14, style == Style.DONE || style == Style.LINK), style, icon, label, run);
    }

    AnnouncementButton(Panel host, Supplier<CFontRenderer> fontSource, Style style, String icon,
                       Supplier<String> label, Runnable run) {
        this.style = style;
        this.fontSource = fontSource;
        this.icon = icon;
        this.label = label;
        host.addChild(this);
        useClickBounds();
        setShouldOverrideMouseCursor(true);
        setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            press.trigger(frameNanos());
            run.run();
            return true;
        });
    }

    void place(long time, double x, double y, double width, double height) {
        now = time;
        setBounds(x, y, width, height);
    }

    void reset() {
        hover.jump(0);
        selected.jump(0);
        angle = 0;
    }

    @Override public void onRender(double mx, double my) {
        var p = NcmExpressivePalette.live();
        var font = fontSource.get();
        if (font == null) return;
        double hot = hover.update(testHovered(mx, my) ? 1 : 0, now);
        double down = press.value(now);
        double focus = selected.update(active ? 1 : 0, now);
        double w = getWidth(), h = getHeight(), cx = getX() + w / 2, cy = getY() + h / 2;
        double scale = 1 - down * (style == Style.CLOSE ? .12 : .055);
        int ink = p.muted(), bg = p.text();
        double opacity = .05 + .055 * hot + .06 * down;
        switch (style) {
            case DONE -> {
                bg = mix(p.primary(), p.primaryHover(), hot);
                ink = p.onPrimary();
                opacity = 1;
            }
            case LINK -> {
                bg = ink = p.primary();
                opacity = .13 + hot * .085 + down * .09;
            }
            case TAB -> {
                ink = mix(p.muted(), p.primary(), Math.max(focus, hot * .65));
                bg = p.primary();
                opacity = .07 * hot * (1 - focus) + .08 * down;
            }
            case FOLD -> {
                ink = mix(p.muted(), p.primary(), hot);
                opacity = .07 * hot + .04 * down;
            }
            default -> ink = mix(p.muted(), p.text(), hot);
        }
        float alpha = getAlpha();
        double radius = style == Style.TAB || style == Style.CLOSE ? h / 2 : 11;
        fill(cx - w * scale / 2, cy - h * scale / 2, w * scale, h * scale, radius,
                a(bg, opacity, alpha));
        String caption = label.get();
        double size = style == Style.CLOSE ? 18 : 16;
        String shown = fitTitle(font, caption, w - size - 24);
        group.layout(w, size, shown.isEmpty() ? 0 : 7, font.getStringWidthD(shown), 0);
        double dx = group.iconCenter() - w / 2;
        double rotation = angle;
        if (style == Style.CLOSE) rotation += hot * 12;
        if (style == Style.LINK || style == Style.SECONDARY) dx -= hot * 1.5;
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(cx, cy + down - hot * .6);
            SkijaGfx.scale(scale, scale);
            if (!shown.isEmpty()) text(font, shown, group.textLeft() - w / 2, 0, 0, a(ink, 1, alpha));
            SkijaGfx.translate(dx, 0);
            SkijaGfx.rotateZ((float) rotation);
            SPlayerIcons.draw(icon, 0, 0, size + hot, a(ink, 1, alpha));
        } finally {
            SkijaGfx.popMatrix();
        }
    }
}

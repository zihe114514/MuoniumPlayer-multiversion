package com.muoniumplayer.party.ui;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 两张唱片围绕同一颗心。只用本帧的主题和时钟，无纹理或后台任务。 */
public final class ListeningArtwork extends AbstractWidget<ListeningArtwork> {
    private final boolean single;

    public ListeningArtwork(AbstractWidget<?> parent, boolean single) {
        this.single = single;
        parent.addChild(this);
        setClickable(false);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (getHeight() < 20 || getAlpha() < .005f) return;
        double x = getX() + getWidth() * .5, y = getY() + getHeight() * .5;
        double t = frameNanos() / 1e9;
        if (single) {
            record(x, y, getHeight() * .46, primary(), t * .47, false);
            return;
        }
        double s = Math.min(getWidth() / 230, getHeight() / 96);
        int accent = primary();
        int companion = mix(0x9585ee, accent, .22);
        for (int side = -1; side <= 1; side += 2) {
            int color = side < 0 ? companion : accent;
            for (int i = 0; i < 7; i++) {
                double size = s * (3 + (6-i) * (1.8 + 1.45 * Math.sin(t*2.7 + i*1.6 + side)));
                double px = x + side * s * (75 + 5 * i);
                fill(px - 1.2*s, y - size/2, 2.4*s, size, 1.2*s, tint(color, .78 - i*.085));
            }
        }
        double bob = 1.7 * Math.sin(t * 1.8) * s;
        record(x - 30*s, y - 3*s + bob, 36*s, companion, -.9 + t * .36, true);
        record(x + 30*s, y + 3*s - bob, 36*s, accent, -.25 + t * .36, true);
        double heart = (12.5 + .5 * Math.sin(t * 3.6)) * s;
        circle(x, y, heart + 2*s, tint(bright(), 1));
        circle(x, y, heart, tint(mix(accent, 0xea4569, .55), 1));
        SPlayerIcons.draw(SPlayerIcons.HEART, x, y + .6*s, 13*s, tint(0xffffff, 1), true);
        sparkle(x - 74*s, y - 27*s + bob, 5*s, accent);
        sparkle(x + 70*s, y + 29*s + bob, 4*s, companion);
        SPlayerIcons.draw(SPlayerIcons.MUSIC, x + 68*s, y - 31*s - bob, 13*s, tint(accent, .95));
        circle(x + s*81, y - s*19, 1.4*s, tint(companion, .9));
        circle(x - s*68, y + s*23, 1.7*s, tint(accent, .9));
    }

    private void record(double x, double y, double radius, int color, double phase, boolean colored) {
        int body = colored ? mix(color, 0x261e36, .18) : mix(0x15131d, color, .15);
        circle(x, y, radius, tint(body, 1));
        for (double r = .54; r < 1; r += .09) {
            double a = r * radius;
            stroke(x-a, y-a, 2*a, 2*a, a, radius * .017, tint(0xffffff, .27));
        }
        for (int i = 0; i < 2; i++) {
            double angle = phase + i * Math.PI;
            for (int j = 0; j < 3; j++) {
                double dx = radius * Math.cos(angle + j * .085);
                double dy = radius * Math.sin(angle + j * .085);
                SPlayerStyle.line(x+dx*.56, y+dy*.56, x+dx*.92, y+dy*.92, radius*.054,
                        tint(0xffffff, .40 - j*.1));
            }
        }
        circle(x, y, radius*.44, tint(colored ? mix(color, 0xffffff, .74) : color, 1));
        circle(x, y, radius*.32, tint(color, .55));
        circle(x, y, radius*.102, tint(body, 1));
        circle(x, y, radius*.055, tint(0xfff9ed, 1));
    }

    private void sparkle(double x, double y, double size, int rgb) {
        int color = tint(rgb, .92);
        for (int i=-4; i<=4; i++) {
            double w = size * Math.pow(1-Math.abs(i)/5., 2);
            fill(x-w, y + (i-.5)*size/5, w*2, size*.24, .4, color);
        }
    }

    private int tint(int rgb, double opacity) {
        return a(rgb, opacity, getAlpha());
    }
}

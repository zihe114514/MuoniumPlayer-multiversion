package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.MotionSample;
import com.muoniumplayer.render.skija.SkijaGfx;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 动画速度旁边的小样。独立的转场实例只读当前倍率，不改播放器路由或播放状态。 */
final class SPlayerMotionPreview extends AbstractWidget<SPlayerMotionPreview> {
    private final SPlayerSettingsFonts fonts;
    private final MotionSample type;
    private final Tween hover = new Tween(0, 145, SettingsMotion.EASE_OUT);
    private final Tween active = new Tween(0, 125, SettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();
    private final PlayerIslandMotion island = new PlayerIslandMotion();
    private final PlayerIslandMotion.Sample sample = new PlayerIslandMotion.Sample();
    private final SPlayerRouteTransition route = new SPlayerRouteTransition();
    private double unit;
    private SettingsPalette palette;
    private boolean enabled, playing, reopen;
    private long last;
    private double hold;
    private float value;

    SPlayerMotionPreview(SPlayerSettingsFonts fonts, MotionSample type, float initial) {
        this.fonts = fonts;
        this.type = type;
        value = initial;
        island.setPanel(-20, -11, 40, 22);
        island.snap(-20, -11, 40, 22, 4, 1);
        setShouldOverrideMouseCursor(true);
    }

    void frame(double unit, SettingsPalette palette, boolean enabled, boolean dragging, float next) {
        this.unit = unit;
        this.palette = palette;
        this.enabled = enabled;
        if (!dragging && next != value) {
            value = next;
            if (enabled) play(SPlayerSettingsMotion.now());
        }
    }

    @Override
    public boolean onMouseClicked(double x, double y, int button) {
        if (button != 0 || !enabled) return false;
        play(SPlayerSettingsMotion.now());
        return true;
    }

    private void play(long now) {
        last = now;
        playing = true;
        hold = 0;
        press.trigger(now);
        if (type == MotionSample.PLAYER) {
            reopen = true;
            island.retarget(-10, -10, 20, 6, 3, 0, PlayerIslandMotion.CLOSE_MILLIS / value, true, true);
        } else {
            route.captureDirection(false, false);
            route.begin(true, route.isLeaving() ? route.oldAlpha() : route.newAlpha(), false, false);
        }
    }

    private void step(long now) {
        if (!playing) return;
        double ms = Math.min(50, Math.max(0, (now - last) * .000001));
        last = now;
        island.tick(now);
        route.step(ms, value);
        if (island.isRunning() || route.isRunning()) return;
        hold += ms;
        if (reopen && hold > 105) {
            reopen = false;
            hold = 0;
            island.retarget(-20, -11, 40, 22, 4, 1, PlayerIslandMotion.OPEN_MILLIS / value, false, true);
        } else if (hold > 340) {
            playing = false;
        }
    }

    @Override
    public void onRender(double mx, double my) {
        long now = SPlayerSettingsMotion.now();
        step(now);
        double hot = hover.update(enabled && testHovered(mx, my) ? 1 : 0, now);
        double shown = active.update(playing ? 1 : 0, now);
        double down = press.value(now);
        double cy = getY() + getHeight() * .5;
        double x = getX(), w = getWidth(), h = unit * (30 - 2 * down);
        float alpha = getAlpha();
        int ink = mix(palette.onSurfaceVariant(), palette.primary(), Math.max(hot, shown));
        fill(x, cy - h * .5, w, h, unit * 9, a(ink, .075 + hot * .055, alpha));
        if (shown < .999) {
            SPlayerIcons.draw(SPlayerIcons.CIRCLE_PLAY, x + 16 * unit, cy,
                    unit * (15 + 1.4 * hot), a(ink, 1 - shown, alpha));
            text(fonts.get(12.5 * unit, true), "预览", x + 28 * unit, cy,
                    w - 30 * unit, a(ink, 1 - shown, alpha));
        }
        if (shown < .001) return;
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(x + w * .5, cy);
            SkijaGfx.scale(unit, unit);
            island.sample(0, sample);
            alpha *= (float) shown;
            fill(sample.x, sample.y, sample.width, sample.height, sample.radius, a(ink, .28, alpha));
            double visible = sample.contentAlpha;
            circle(-12, 0, 4.5, a(ink, visible, alpha));
            double slide = (route.isLeaving() ? route.leaveOffset() : route.enterOffset(false)) / UNIT;
            double opacity = visible * (route.oldAlpha() + route.newAlpha());
            fill(-3 + slide, -4, 17, 2.4, 1.2, a(ink, opacity, alpha));
            fill(-3 + slide, 1, 11, 2.4, 1.2, a(ink, .60 * opacity, alpha));
        } finally {
            SkijaGfx.popMatrix();
        }
    }
}

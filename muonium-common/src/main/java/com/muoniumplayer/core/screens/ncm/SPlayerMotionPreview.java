package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.MotionSample;
import com.muoniumplayer.core.screens.hud.SettingSlider;
import com.muoniumplayer.render.skija.SkijaGfx;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 行内小样只读取模型。悬停演一遍，拖动跟手，下拉菜单可试看片段，不调用设置写入。 */
final class SPlayerMotionPreview extends AbstractWidget<SPlayerMotionPreview> {
    static final double WIDTH = 150, HEIGHT = 42, GAP = 19;
    private final HudSettingsModel.Entry entry;
    private final MotionSample type;
    private final String[] choices;
    private final SPlayerSampleScene scene;
    private final Tween hover = new Tween(0, 140, SettingsMotion.EASE_OUT);
    private final Tween active = new Tween(0, 145, SettingsMotion.EASE_OUT);
    private final Tween visibility = new Tween(0, 195, SettingsMotion.EASE_OUT);
    private final Tween state = new Tween(0, 275, SettingsMotion.EXPO);
    private final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();
    private final boolean persistent;
    private final PlayerSample player;
    private double unit;
    private SettingsPalette palette;
    private boolean enabled, playing, tracking, focused, pending, initialized;
    private long focusTime, last;
    private double elapsed, value;
    private int option;

    SPlayerMotionPreview(SPlayerSettingsFonts fonts, HudSettingsModel.Entry entry) {
        this.entry = entry;
        type = entry.motionSample();
        choices = entry.getChoices();
        scene = new SPlayerSampleScene(fonts);
        player = type == MotionSample.PLAYER || type == MotionSample.PAGE ? new PlayerSample(type) : null;
        persistent = entry.setting == null || player != null;
        visibility.jump(persistent ? 1 : 0);
        useClickBounds();
        setShouldOverrideMouseCursor(true);
    }

    /** 预览按钮与整行开关有独立命中区域，实际展开后才接收点击。 */
    void frame(double u, SettingsPalette p, boolean interactive, boolean rowHot,
               boolean manipulating, String candidate) {
        unit = u;
        palette = p;
        enabled = interactive;
        long now = SPlayerSettingsMotion.now();
        int next = 0;
        if (entry.kind == HudSettingsModel.Kind.CHOICE) {
            String label = candidate != null ? candidate : entry.getValueText();
            for (int i = 0; i < choices.length; i++) if (choices[i].equals(label)) next = i;
        }
        double scalar = entry.setting != null ? SettingSlider.ratio(entry.setting)
                : choices.length > 0 ? (double) next / Math.max(1, choices.length - 1) : entry.isOn() ? 1 : 0;
        boolean changed = initialized && (next != option || value != scalar);
        boolean released = tracking && !manipulating;
        value = scalar;
        option = next;
        if (!initialized || manipulating) state.jump(scalar);
        initialized = true;
        tracking = manipulating;
        boolean interested = rowHot && interactive;
        if (interested != focused) {
            focused = interested;
            pending = interested;
            focusTime = now;
        }
        if (candidate != null || interactive) {
            if ((changed && (!tracking || !playing)) || released) play(now, false);
            if (pending && now - focusTime >= 155_000_000L) {
                if (!playing) play(now, false);
                pending = false;
            }
        }
        double visible = visibility.update(persistent || tracking || interested || playing ? 1 : 0, now);
        setClickable(enabled && visible > .45);
    }

    @Override
    public boolean onMouseClicked(double x, double y, int button) {
        if (button != 0 || !enabled || visibility.value() <= .45) return false;
        play(SPlayerSettingsMotion.now(), true);
        return true;
    }

    private void play(long now, boolean direct) {
        last = now;
        playing = true;
        pending = false;
        elapsed = 0;
        if (direct) press.trigger(now);
        if (player != null) player.play(entry.setting.getValue());
    }

    private void step(long now) {
        if (!playing) return;
        double ms = Math.max(0, (now - last) * .000001);
        last = now;
        elapsed += ms;
        if (player != null) {
            playing = player.step(now, Math.min(80, ms), entry.setting.getValue());
        } else if (elapsed >= scene.duration(type, entry.setting, option)) {
            playing = tracking;
            if (playing) elapsed = 0;
        }
    }

    @Override
    public void onRender(double mx, double my) {
        long now = SPlayerSettingsMotion.now();
        step(now);
        double show = visibility.value();
        if (show < .003 || unit <= 0) return;
        double hot = hover.update(enabled && testHovered(mx, my) ? 1 : 0, now);
        double run = active.update(playing ? 1 : 0, now);
        double down = press.value(now);
        double scalar = state.update(value, now);
        double y = getY() + getHeight() * .5;
        double x = getX() + unit * 6 * (1 - show);
        double w = getWidth(), h = unit * (HEIGHT - 2 * down);
        float alpha = getAlpha() * (float) show;
        int accent = palette.primary();
        int ink = mix(palette.onSurfaceVariant(), accent, Math.max(hot, run));
        fill(x, y - h * .5, w, h, unit * 11, a(palette.onSurface(), .035 + .032 * hot, alpha));
        stroke(x, y - h * .5, w, h, unit * 11, unit, a(accent, .09 + .25 * hot + .12 * run, alpha));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(x + unit * 60, y);
            double scale = unit * (1 + .03 * hot - .05 * down);
            SkijaGfx.scale(scale, scale);
            scene.frame(palette, alpha, scalar, option, elapsed, run, entry.setting);
            if (player != null) player.draw(scene);
            else scene.draw(type);
        } finally {
            SkijaGfx.popMatrix();
        }
        double cx = x + w - unit * 18;
        double radius = unit * (9 + hot - down);
        circle(cx, y, radius, a(accent, .10 + .08 * hot, alpha));
        SPlayerIcons.draw(SPlayerIcons.PLAY, cx + unit * .55, y, unit * 10, a(ink, 1 - run, alpha), true);
        if (run > .003) {
            for (int i = -1; i <= 1; i++) {
                double bar = unit * (4.8 + Math.sin(elapsed * .012 + i * 2.1) * 2.6 + (i == 0 ? 2 : 0));
                fill(cx + unit * (3 * i - .8), y - bar * .5, unit * 1.6, bar, unit, a(ink, run, alpha));
            }
        }
    }

    /** 播放器转场借用真实动画方程，每个样例持有自己的时间轴。 */
    private static final class PlayerSample {
        private final PlayerIslandMotion island = new PlayerIslandMotion();
        private final PlayerIslandMotion.Sample sample = new PlayerIslandMotion.Sample();
        private final SPlayerRouteTransition route = new SPlayerRouteTransition();
        private boolean reopen;
        private final boolean page;
        private double hold;

        PlayerSample(MotionSample type) {
            page = type == MotionSample.PAGE;
            island.setPanel(-30, -14, 60, 28);
            island.snap(-30, -14, 60, 28, 5, 1);
        }

        void play(float speed) {
            hold = 0;
            if (page) {
                route.captureDirection(false, false);
                route.begin(true, route.isLeaving() ? route.oldAlpha() : route.newAlpha(), false, false);
            } else {
                reopen = true;
                island.retarget(-14, -12, 28, 8, 4, 0, PlayerIslandMotion.CLOSE_MILLIS / speed, true, true);
            }
        }

        boolean step(long now, double ms, float speed) {
            island.tick(now);
            route.step(ms, speed);
            if (island.isRunning() || route.isRunning()) return true;
            hold += ms;
            if (reopen && hold > 100) {
                reopen = false;
                hold = 0;
                island.retarget(-30, -14, 60, 28, 5, 1, PlayerIslandMotion.OPEN_MILLIS / speed, false, true);
            }
            return hold < 295;
        }

        void draw(SPlayerSampleScene scene) {
            island.sample(0, sample);
            double slide = page ? (route.isLeaving() ? route.leaveOffset() : route.enterOffset(false)) / UNIT : 0;
            double content = page && route.isRunning() ? route.oldAlpha() + route.newAlpha() : sample.contentAlpha;
            scene.player(sample.x, sample.y, sample.width, sample.height, sample.radius, content, slide, page);
        }
    }
}

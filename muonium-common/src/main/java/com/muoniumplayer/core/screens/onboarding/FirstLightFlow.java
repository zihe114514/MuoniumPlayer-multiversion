package com.muoniumplayer.core.screens.onboarding;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.PlatformAppIcons;
import com.muoniumplayer.core.screens.ncm.NCMTheme.ThemePreset;
import com.muoniumplayer.core.screens.onboarding.FirstLightMotion.Box;
import com.muoniumplayer.core.screens.onboarding.FirstLightMotion.Layout;
import com.muoniumplayer.core.screens.onboarding.steps.SourceStep;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.core.settings.UserStorage;
import com.muoniumplayer.render.skija.SkijaGfx;

import java.util.Arrays;

import static com.muoniumplayer.core.management.FontManager.*;
import static com.muoniumplayer.core.screens.ncm.NCMScreen.ColorType.ACCENT;
import static com.muoniumplayer.core.screens.onboarding.FirstLightMotion.smooth;
import static com.muoniumplayer.core.screens.onboarding.OnboardingUi.*;

/** The short path and the detailed editor share the same controller and account overlay. */
final class FirstLightFlow implements AutoCloseable {
    private static final int INK = 0xff211e36;
    private static final Box BACK = new Box(-312, -232, 84, 34);
    private static final Box SKIP = new Box(306, -232, 96, 34);
    private static final Box QUICK = new Box(0, 231, 158, 30);
    private static final Box NEXT = new Box(0, 185, 164, 44);
    private static final Box ACCOUNT = new Box(0, 122, 266, 34);
    private static final Box DETAILS = new Box(0, 232, 210, 30);

    private final OnboardingController host;
    private final Runnable openDetails;
    private final Runnable openStudio;
    private final FirstLightMotion motion;
    private static final Box LOCAL = new Box(149, 86, 122, 32);
    private static final Box SHARED = new Box(-70, 86, 282, 44);
    private boolean requestedChange;
    private boolean preferShared = UserStorage.recommendShared();
    private final FirstLightArt art = new FirstLightArt();
    private final MusicPlatform[] platforms = SourceStep.platforms();
    private final ThemePreset[] themes = Arrays.stream(ThemePreset.values())
            .filter(NCMTheme::isSelectable).toArray(ThemePreset[]::new);
    private final double[] hover = new double[64];
    private final double[] press = new double[64];
    private OnboardingGreeting greeting;
    private boolean detailed;
    private boolean handedOff;
    private double mx, my, dt, time, p;
    private double badgeX, badgeY;
    private double pageAlpha;
    private int selected = -1;

    FirstLightFlow(OnboardingController controller, boolean replay, Runnable openDetails, Runnable openStudio) {
        motion = new FirstLightMotion(!replay && OnboardingState.isIntroSeen());
        this.openStudio = openStudio;
        this.openDetails = openDetails;
        host = controller;
        for (int i = 0; i < platforms.length; i++) {
            if (platforms[i] == host.selectedPlatform()) choose(i);
        }
        if (motion.target() == 0) greeting = new OnboardingGreeting();
    }

    boolean detailed() { return detailed; }

    void update() {
        if (!detailed && !handedOff && motion.target() == FirstLightMotion.STUDIO && motion.settled()) {
            handedOff = true;
            openStudio.run();
        }
    }

    void forward() {
        if (motion.target() == 0) {
            if (UserStorage.savingChoice()) return;
            if (preferShared == UserStorage.nextLocal() && UserStorage.canShare()) {
                OnboardingState.markIntroSeen();
                requestedChange = true;
                UserStorage.toggleIsolation();
                return;
            }
            if (pendingRestart()) {
                host.skip();
                return;
            }
            OnboardingState.markIntroSeen();
        }
        motion.forward();
    }

    void click(Layout view, double x, double y) {
        double u = view.x(x), v = view.y(y);
        int page = motion.target();
        if (page == FirstLightMotion.STUDIO) return;
        if (page == 0 && motion.settled() && UserStorage.canShare()) {
            if (UserStorage.savingChoice()) return;
            boolean local = LOCAL.hit(u, v);
            if (local || SHARED.hit(u, v)) {
                preferShared = !local;
                press[local ? 45 : 46] = 1;
                return;
            }
        }
        if ((page == 0 ? QUICK : SKIP).hit(u, v)) {
            host.skip();
            return;
        }
        if (page > 0 && BACK.hit(u, v)) {
            motion.back();
            if (motion.target() == 0 && greeting == null) greeting = new OnboardingGreeting();
            return;
        }
        if (!motion.settled()) return;
        if (NEXT.hit(u, v)) {
            press[0] = 1;
            forward();
        } else if (page == 1) {
            for (int i = 0; i < platforms.length; i++) {
                if (!FirstLightMotion.source(i).hit(u, v)) continue;
                host.selectPlatform(platforms[i]);
                choose(i);
                press[i + 4] = 1;
                return;
            }
            if (ACCOUNT.hit(u, v) && loginAvailable()) host.openAccountManager();
        } else if (page == 2) {
            for (int i = 0; i < themes.length; i++) {
                if (!swatch(i).hit(u, v)) continue;
                host.selectTheme(themes[i]);
                press[i + 16] = 1;
                return;
            }
            if (DETAILS.hit(u, v)) {
                detailed = true;
                openDetails.run();
            }
        }
    }

    private void choose(int i) {
        Box b = FirstLightMotion.source(i);
        badgeX = b.x();
        badgeY = b.y() - 12;
        selected = i;
    }

    private boolean loginAvailable() {
        return host.selectedPlatform() != MusicPlatform.YOUTUBE && host.selectedPlatform() != MusicPlatform.GD;
    }

    private Box swatch(int i) {
        return new Box((i - (themes.length - 1) * .5) * 33, 132, 32, 34);
    }

    void draw(Layout view, double mouseX, double mouseY, float alpha) {
        drawAt(view, mouseX, mouseY, alpha, System.nanoTime());
    }

    void drawAt(Layout view, double mouseX, double mouseY, float alpha, long now) {
        dt = motion.advance(now, Math.max(.55, HudSetting.PLAYER_UI_SWITCH_SPEED.getValue() / 3.0));
        time += dt;
        p = motion.value();
        mx = motion.settled() ? view.x(mouseX) : Double.NaN;
        my = motion.settled() ? view.y(mouseY) : Double.NaN;
        art.update(dt);
        double shade = detailed ? 1 : Math.min(1, Math.min(p, 3 - p));
        double exit = smooth((p - 2.28) / .72);
        double w = view.width(), h = view.height();
        double zoom = 1.015 + .065 * Math.max(0, shade) + .012 * Math.sin(time * .32);
        alpha *= (float) (1 - exit);
        roundedRect(0, 0, w, h, 0, colorWithAlpha(BACKDROP, (int) (255 * (1 - exit))));
        art.draw(w * (1 - zoom) / 2, h * (1 - zoom) / 2, w * zoom, h * zoom, alpha);
        roundedRect(0, 0, w, h, 0, colorWithAlpha(0x100c29, (int) ((1 - exit) * (85 + 110 * Math.max(0, shade)))));
        if (detailed) return;
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(w / 2, h / 2);
            SkijaGfx.scale(view.scale(), view.scale());
            drawPages(alpha, now);
            drawShared(alpha);
            navigation(alpha);
        } finally {
            endStep();
            SkijaGfx.popMatrix();
        }
    }

    private void drawPages(float alpha, long now) {
        for (int i = 0; i <= 2; i++) {
            double delta = i - p;
            double opacity = 1 - smooth(Math.abs(delta) * 1.65);
            if (opacity <= 0) continue;
            pageAlpha = opacity * alpha;
            beginStep((float) pageAlpha);
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.translate(0, 42 * delta);
                switch (i) {
                    case 0 -> intro(alpha * opacity, now);
                    case 1 -> sources();
                    case 2 -> appearance();
                    }
            } finally {
                SkijaGfx.popMatrix();
                endStep();
            }
        }
    }

    private void intro(double opacity, long now) {
        if (greeting == null || greeting.wordCount() == 0) {
            label(pf65bold, "hello", 0, -68, WHITE);
        } else {
            greeting.renderAt(0, -68, 300, 105, opacity, now);
        }
        label(pf32, "让音乐融入你的世界", 0, 20, WHITE);
        if (UserStorage.canShare()) {
            boolean local = !preferShared;
            label(pf20, UserStorage.hasSharedSettings() ? "发现系统配置 · 为此实例选择保存位置" : "为此实例选择保存位置", 0, 49, WHITE);
            button(LOCAL, "仅此实例", 45, local);
            button(SHARED, "系统共享  ·  推荐", 46, !local);
            String hint = UserStorage.savingChoice() ? "正在保存…"
                    : pendingRestart() ? "已保存。重启游戏后，用新配置继续引导。"
                    : requestedChange ? UserStorage.managementStatus()
                    : "系统配置会共享账号、偏好、歌单与历史。切换位置需重启游戏。";
            label(pf20, hint, 0, 132, WHITE);
        } else {
            label(pf20, "当前使用实例配置", 0, 97, WHITE);
        }
        if (!pendingRestart()) button(QUICK, "保留当前配置并跳过", 3, false);
    }

    private boolean pendingRestart() {
        return preferShared == UserStorage.localOnly() && UserStorage.localOnly() != UserStorage.nextLocal();
    }

    private void title(String title, String subtitle) {
        label(pf50bold, title, 0, -176, WHITE);
        label(pf20, subtitle, 0, -139, 0xe8ffffff);
    }

    private void sources() {
        title("你喜欢在哪里听歌？", "选一个常用平台，之后随时可以切换。");
        for (int i = 0; i < platforms.length; i++) {
            MusicPlatform platform = platforms[i];
            Box b = FirstLightMotion.source(i);
            double lift = feedback(b, 4 + i);
            double y = b.y() - lift * 4;
            int brand = platform.getBrandColor();
            roundedRect(b.x() - 65, y - 46, 130, 92, 16, i == selected
                    ? colorWithAlpha(brand, 80) : colorWithAlpha(WHITE, (int) (28 + 24 * lift)));
            roundedOutline(b.x() - 65, y - 46, 130, 92, 16, 1, i == selected ? WHITE : 0x44ffffff);
            if (i != selected || p <= 1) platformIcon(platform, b.x(), y - 12, 57 + lift * 5);
            label(pf20, ellipsize(pf20, platform.getDisplayName(), 119), b.x(), y + 24, WHITE);
        }
        if (loginAvailable()) {
            button(ACCOUNT, "连接或管理账号（可选）", 12, false);
        } else {
            label(pf20, host.selectedPlatform() == MusicPlatform.GD ? "沿用 GD 音源配置" : "无需登录，可直接继续", 0, 122, WHITE);
        }
    }

    private void appearance() {
        button(DETAILS, "更多设置 · 字体与智能混音", 43, false);
        label(pf40bold, "选择你喜欢的样子", 0, -180, WHITE);
        FirstLightPlayer.draw(art, pageAlpha);
        label(pf20, host.selectedTheme().getDisplayName(), 0, 99, WHITE);
        for (int i = 0; i < themes.length; i++) {
            Box b = swatch(i);
            double r = 10 + 2 * feedback(b, i + 16);
            int rgb = themes[i].getColor(ACCENT);
            roundedRect(b.x() - r, b.y() - r, r * 2, r * 2, r, colorWithAlpha(rgb, 255));
            if (themes[i] == host.selectedTheme()) {
                roundedOutline(b.x() - 14, b.y() - 14, 28, 28, 14, 1.5, WHITE);
            }
        }
    }

    private void drawShared(float alpha) {
        if (p > 1 && p < 3) {
            double t = Math.min(1, p - 1);
            double a = 1 - smooth((p - 2) * 1.8);
            pageAlpha = alpha * a;
            beginStep((float) pageAlpha);
            if (selected >= 0) {
                Box b = FirstLightMotion.source(selected);
                double settle = 1 - Math.exp(-dt * 23);
                badgeX += (b.x() - badgeX) * settle;
                badgeY += (b.y() - 12 - 4 * hover[selected + 4] - badgeY) * settle;
            }
            double x = badgeX * (1 - t) + FirstLightPlayer.SOURCE_X * t;
            double y = badgeY * (1 - t) + FirstLightPlayer.SOURCE_Y * t - Math.sin(t * Math.PI) * 34;
            platformIcon(host.selectedPlatform(), x, y, 57 - t * 30);
            endStep();
        }
        if (p <= 1) return;
        double travel = smooth((p - 2) * 1.45);
        double visibility = alpha * smooth((p - 1.18) / .82);
        Box album = FirstLightPlayer.ALBUM;
        Box capsule = new Box(-74, -195, 30, 30);
        Box cover = album.to(capsule, travel);
        if (travel > 0) {
            beginStep((float) (travel * visibility));
            double width = 40 + 152 * travel;
            roundedRect(-96, -216, width, 42, 21, 0xeb121025);
            if (travel > .8) {
                beginStep((float) (visibility * smooth((travel - .8) * 5)));
                label(pf20bold, "Afterglow", -4, -195, WHITE);
                for (int j = 0; j < 5; j++) {
                    double h = 9 + 5 * Math.sin(time * 6 + j * 1.4);
                    roundedRect(56 + 5 * j, -195 - h / 2, 2.5, h, 1, 0xffffb5ac);
                }
            }
            endStep();
        }
        double x = cover.x() - cover.w() / 2;
        double y = cover.y() - cover.h() / 2;
        double size = cover.w();
        SkijaClip.beginClip(() -> roundedRect(x, y, size, size, Math.min(8 + 7 * travel, size * .5), WHITE));
        try {
            art.draw(x, y, cover.w(), cover.h(), visibility);
        } finally {
            SkijaClip.endClip();
        }
    }

    private void platformIcon(MusicPlatform platform, double x, double y, double size) {
        int color = colorWithAlpha(WHITE, (int) (255 * pageAlpha));
        if (!PlatformAppIcons.drawCentered(platform, x, y, size * .69, color)) {
            drawPlatformIcon(platform, x, y, size, WHITE);
        }
    }

    private void navigation(float alpha) {
        beginStep(alpha);
        if (p > 0) {
            beginStep((float) (alpha * Math.min(1, p)));
            button(BACK, "返回", 1, false);
            button(SKIP, "直接进入", 2, false);
            for (int i = 1; i <= 3; i++) {
                double amount = Math.max(0, 1 - Math.abs(p - i));
                double w = 11 + 13 * amount;
                roundedRect((i - 2) * 26 - w / 2, 254, w, 3, 1.5,
                        colorWithAlpha(WHITE, (int) (68 + 180 * amount)));
            }
        }
        beginStep(alpha);
        label(pf24bold, "Muonium Player", 0, -232, WHITE);
        String start = pendingRestart() ? "本次先进入播放器"
                : preferShared == UserStorage.nextLocal() ? "确认并保存选择" : "开始体验";
        button(NEXT, p < .5 ? start : p < 1.5 ? "继续" : "进入 HUD 工作室", 0, true);
        endStep();
    }

    private double feedback(Box b, int i) {
        hover[i] += ((b.hit(mx, my) ? 1 : 0) - hover[i]) * (1 - Math.exp(-dt * 18));
        press[i] *= Math.exp(-dt * 13);
        return hover[i] - press[i];
    }

    private void button(Box b, String text, int id, boolean primary) {
        double f = feedback(b, id);
        double w = b.w() * (1 + .04 * f);
        double h = b.h() * (1 + .06 * f);
        roundedRect(b.x() - w / 2, b.y() - h / 2 - f * 2, w, h, h / 2,
                primary ? WHITE : colorWithAlpha(WHITE, (int) (22 + 18 * f)));
        label(primary ? pf25bold : pf20, text, b.x(), b.y() - f * 2, primary ? INK : WHITE);
    }

    private static void label(CFontRenderer font, String text, double x, double y, int color) {
        if (font != null) drawCentered(font, text, x, y - font.getHeight() * .5, color);
    }

    @Override
    public void close() {
        if (greeting != null) greeting.close();
        art.close();
    }
}

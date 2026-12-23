package com.muoniumplayer.core.screens.onboarding;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.RGBA;
import com.muoniumplayer.core.rendering.Rect;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.render.skija.SkijaEffects;

/**
 * 1.7.10 GTNH 版首启招呼覆盖层（仅 {@link #playerName()} 适配 1.7.10）。
 */
final class OnboardingOverlay {

    private static final float BLUR_SIGMA = 5.0f;
    private static final int SCRIM_RGB = 0x0A0B0F;
    private static final int SCRIM_ALPHA = 132;
    private static final long FADE_NANOS = 320_000_000L;
    static final double HINT_FROM = .72;
    private static final String HINT_READY = "点任意处 / 回车继续 · 按 ESC 跳过整段引导";
    static final double SKIP_GATE_SECONDS = 5.0;
    static final double GATE_EPSILON_SECONDS = 1e-6;

    private final OnboardingGreeting greeting;
    private boolean retired;
    private long fadeStartedAt = -1L;
    private double fade;

    OnboardingOverlay() {
        this.greeting = new OnboardingGreeting();
    }

    boolean blocking() {
        return !retired && fadeStartedAt < 0L;
    }

    boolean gone() {
        return retired;
    }

    boolean tick() {
        if (retired) {
            return false;
        }
        if (fadeStartedAt < 0L) {
            if (!greeting.stranded()) {
                return false;
            }
            fadeStartedAt = System.nanoTime();
        }
        fade = Math.min(1.0, (System.nanoTime() - fadeStartedAt) / (double) FADE_NANOS);
        if (fade < 1.0) {
            return false;
        }
        retired = true;
        return true;
    }

    boolean dismiss() {
        if (retired || fadeStartedAt >= 0L || !gateOpen()) {
            return false;
        }
        fadeStartedAt = System.nanoTime();
        fade = 0.0;
        return true;
    }

    boolean gateOpen() {
        return gateRemainingSeconds(greeting.elapsedSeconds()) <= GATE_EPSILON_SECONDS;
    }

    double gateRemaining() {
        return gateRemainingSeconds(greeting.elapsedSeconds());
    }

    static double gateRemainingSeconds(double elapsedSeconds) {
        return Math.max(0.0, SKIP_GATE_SECONDS - Math.max(0.0, elapsedSeconds));
    }

    static boolean gateWaiting(double remainingSeconds) {
        return remainingSeconds > GATE_EPSILON_SECONDS;
    }

    static String gateHintText(double remainingSeconds) {
        if (!gateWaiting(remainingSeconds)) {
            return null;
        }
        long tenths = (long) Math.ceil(remainingSeconds * 10.0 - 1e-6);
        return "还有 " + (tenths / 10) + "." + (tenths % 10) + " 秒可跳过";
    }

    void draw(double width, double height, float screenAlpha) {
        if (retired || screenAlpha <= .01f) {
            return;
        }
        float presence = (float) ((1.0 - fade) * screenAlpha);
        if (presence <= .004f) {
            return;
        }
        SkijaEffects.backdropBlur(0, 0, width, height, BLUR_SIGMA, presence);
        Rect.draw(0, 0, width, height, RGBA.color(SCRIM_RGB, (int) (SCRIM_ALPHA * presence)));

        double centerX = width * .5;
        double centerY = height * .42;
        greeting.render(centerX, centerY,
                Math.min(width * .74, 660), Math.min(height * .30, 170), presence);

        double reveal = greeting.firstPassProgress();
        float textAlpha = (float) (Math.max(0.0, Math.min(1.0,
                (reveal - HINT_FROM) / (1.0 - HINT_FROM))) * presence);
        if (textAlpha <= .01f) {
            return;
        }
        drawCentered(FontManager.pf14, "Welcome to MuoniumPlayer, " + playerName(),
                centerX, centerY + Math.min(height * .30, 170) * .5 + 12,
                OnboardingUi.colorWithAlpha(OnboardingUi.WHITE, (int) (235 * textAlpha)));
        String waiting = gateHintText(gateRemaining());
        drawCentered(FontManager.pf12, waiting == null ? HINT_READY : waiting,
                centerX, centerY + Math.min(height * .30, 170) * .5 + 34,
                OnboardingUi.colorWithAlpha(OnboardingUi.DIM, (int) (215 * textAlpha)));
    }

    private String playerName() {
        try {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getMinecraft();
            String name = (client == null || client.getSession() == null) ? null : client.getSession().getUsername();
            return name == null || name.isEmpty() ? "玩家" : name;
        } catch (Throwable unavailable) {
            return "玩家";
        }
    }

    private static void drawCentered(CFontRenderer font, String text, double centerX,
                                     double y, int color) {
        if (font == null || text == null) {
            return;
        }
        OnboardingUi.drawText(font, text, centerX - font.getStringWidthD(text) * .5, y, color);
    }

    void close() {
        greeting.close();
    }
}

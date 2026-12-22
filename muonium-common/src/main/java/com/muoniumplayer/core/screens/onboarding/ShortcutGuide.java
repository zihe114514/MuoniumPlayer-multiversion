package com.muoniumplayer.core.screens.onboarding;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.render.skija.SkijaGfx;

import static com.muoniumplayer.core.management.FontManager.*;
import static com.muoniumplayer.core.screens.onboarding.OnboardingUi.*;

/** A non-interactive HUD hint. Count only time actually presented in the world. */
public final class ShortcutGuide {
    public record Shortcut(String label, boolean standard) {}

    private static final double DURATION = 10;
    private Shortcut player;
    private Shortcut chat;
    private boolean finished;
    private long lastFrame;
    private double elapsed;

    public void bindings(Shortcut player, Shortcut chat) {
        this.player = player;
        this.chat = chat;
    }

    public boolean visible(boolean playing) {
        if (!playing || finished || player == null) {
            lastFrame = 0;
            return false;
        }
        if (OnboardingState.shortcutsSeen()) {
            finished = true;
            return false;
        }
        return true;
    }

    public void draw() {
        long now = System.nanoTime();
        if (lastFrame != 0) elapsed += Math.min(.15, (now - lastFrame) / 1e9);
        lastFrame = now;
        if (elapsed >= DURATION) {
            finished = true;
            OnboardingState.markShortcutsSeen();
            return;
        }
        double fade = ease(Math.min((elapsed - .35) / .48, (DURATION - elapsed) / .55));
        if (fade <= 0) return;
        double width = RenderSystem.getWidth(), height = RenderSystem.getHeight();
        double scale = Math.min(1.25, Math.min(width / 465, height / 400));
        if (scale <= 0) return;
        SkijaGfx.pushMatrix();
        beginStep((float) fade);
        try {
            SkijaGfx.translate(width / 2, height * .09 - 14 * (1 - fade));
            SkijaGfx.scale(scale, scale);
            panel(elapsed, player, chat);
        } finally {
            endStep();
            SkijaGfx.popMatrix();
        }
    }

    static double ease(double value) {
        double x = Math.max(0, Math.min(1, value));
        return x * x * (3 - 2 * x);
    }

    static void panel(double seconds, Shortcut player, Shortcut chat) {
        roundedRect(-178, 3, 356, 110, 15, 0x44000000);
        roundedGradient(-178, 0, 356, 110, 15, 0xf51c2032, 0xf5111521);
        roundedOutline(-178, 0, 356, 110, 15, .7, 0x40ffffff);
        double beat = seconds * Math.PI / 2.4;
        double music = chat == null ? 1 : .5 - .5 * Math.cos(beat);
        double press = Math.pow(Math.sin(beat), 8);
        boolean keyboard = player.standard() || chat != null && chat.standard();
        if (keyboard) {
            // Right-hand section, with the space bar ending immediately before Alt.
            row(15, "U I O P [ ]", 6);
            row(34, "J K L ;", 4);
            cap(-72, 34, 44, "Enter", 0, 0);
            row(53, "M , . /", 4);
            cap(-72, 53, 44, "Shift", player.standard() ? AQUA : 0, music * press);
            cap(-160, 72, 66, "", 0, 0);
            cap(-90, 72, 28, "Alt", chat != null && chat.standard() ? 0xffc2a7ff : 0, (1 - music) * press);
            cap(-58, 72, 30, "Ctrl", 0, 0);
        }
        double x = keyboard ? -8 : -148;
        label(pf16bold, "MUONIUM   /   快捷键", x, 21, SOFT);
        action(x, chat == null ? 59 : 46, player, "打开播放器", AQUA, music);
        if (chat != null) action(x, 74, chat, "IRC 聊天", 0xffc2a7ff, 1 - music);
        roundedRect(-159, 99, 318, 1.5, .75, LINE);
        roundedGradient(-159, 99, 318 * (1 - seconds / DURATION), 1.5, .75, AQUA, 0xffc2a7ff);
    }

    private static void row(double y, String keys, int count) {
        for (int i = 0; i < count; i++) {
            cap(-160 + 22 * i, y, 19, keys.substring(i * 2, i * 2 + 1), 0, 0);
        }
    }

    private static void cap(double x, double y, double w, String key, int color, double press) {
        if (color != 0) {
            roundedRect(x - 3, y - 3, w + 6, 22, 6, colorWithAlpha(color, (int) (24 + 78 * press)));
        }
        roundedRect(x, y + 2, w, 14, 3, color == 0 ? 0xff222738 : colorWithAlpha(color, 115));
        y += 2 * press;
        roundedRect(x, y, w, 14, 3, color == 0 ? 0xff373d50 : color);
        if (!key.isEmpty() && pf16bold != null) {
            drawCentered(pf16bold, key, x + w / 2, y + 7 - pf16bold.getHeight() * .5,
                    color == 0 ? SOFT : BACKDROP);
        }
    }

    private static void action(double x, double y, Shortcut shortcut, String title, int color, double focus) {
        roundedRect(x, y - 10, 76, 20, 6, colorWithAlpha(color, (int) (27 + 32 * focus)));
        if (pf20bold != null) {
            drawCentered(pf20bold, ellipsize(pf20bold, shortcut.label(), 70), x + 38,
                    y - pf20bold.getHeight() * .5, color);
        }
        label(pf20, title, x + 85, y, WHITE);
    }

    private static void label(CFontRenderer font, String text, double x, double y, int color) {
        if (font != null) drawText(font, text, x, y - font.getHeight() * .5, color);
    }
}

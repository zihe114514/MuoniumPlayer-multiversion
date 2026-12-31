package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.motion.FrameDelta;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;

/** 一组控件共用一条时间线。按视觉顺序取样，隐藏的入口不占等待时间。 */
public final class PlayerEntrance {
    private final FrameDelta elapsed = new FrameDelta();
    private double progress;

    public void restart() {
        elapsed.reset();
        progress = 0;
    }

    void advance() {
        advance(SPlayerStyle.frameNanos(), SheetClock.speed());
    }

    void advance(long now, double speed) {
        if (complete()) return;
        double millis = Math.min(80, elapsed.sampleForward(now));
        progress = Math.min(1, progress + millis * speed / 1020);
    }

    boolean complete() {
        return progress >= 1;
    }

    float reveal(int index, int count) {
        double delay = count <= 1 ? 0 : .44 * index / (count - 1);
        double t = SheetClock.window(progress, delay, delay + .56);
        return (float) (1 - (1 - t) * (1 - t) * (1 - t));
    }

    // 按整条时间线取样，起步和收尾都减速，末项与静态缓存同时就绪。
    float phase(double start, double end) {
        double t = SheetClock.window(progress, start, end);
        return (float) (t * t * (3 - 2 * t));
    }

    float label(boolean secondary) {
        advance();
        return secondary ? phase(.22, .94) : phase(0, .69);
    }

    void line(CFontRenderer font, String text, double x, double cy, double width,
              int color, float alpha, double start, double end) {
        float level = phase(start, end);
        SPlayerStyle.text(font, text, x, cy + lift(level), width, SPlayerStyle.a(color, level, alpha));
    }

    // 短中文标题按字错峰。混排、组合字符、截断行保留整个字形串的排版。
    void heading(CFontRenderer font, String text, double x, double cy, double width, float alpha,
                 double start, double end) {
        int ink = SPlayerStyle.onSurface();
        if (progress < end && text != null && text.length() > 4 && text.charAt(3) == '，'
                && canCascade(text.substring(0, 3)) && (width <= 0 || font.getStringWidthD(text) <= width)) {
            // 账号名可能含有 emoji 或连字，跟在问候之后整段进入。
            String greeting = text.substring(0, 3);
            double span = end - start;
            heading(font, greeting, x, cy, 0, alpha, start, start + .8 * span);
            line(font, text.substring(3), x + font.getStringWidthD(greeting), cy, 0, ink, alpha,
                    start + .32 * span, end);
            return;
        }
        if (progress >= end || !canCascade(text) || width > 0 && font.getStringWidthD(text) > width) {
            line(font, text, x, cy, width, ink, alpha, start, end);
            return;
        }
        if (progress <= start) return;
        double spread = (end - start) * .38;
        for (int i = 0; i < text.length(); i++) {
            double delay = spread * i / (text.length() - 1);
            String glyph = text.substring(i, i + 1);
            line(font, glyph, x, cy, 0, ink, alpha, start + delay, end - spread + delay);
            x += font.getStringWidthD(glyph);
        }
    }

    static boolean canCascade(String text) {
        if (text == null || text.length() < 2 || text.length() > 10) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x4e00 || c > 0x9fff) return false;
        }
        return true;
    }

    static double lift(float reveal) {
        return SPlayerStyle.px(7) * (1 - reveal);
    }
}

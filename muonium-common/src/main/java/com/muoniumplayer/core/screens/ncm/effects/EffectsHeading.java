package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.motion.FrameDelta;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.Rect;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsLayout.Box;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsPaint.alpha;

/** 栏目标题的两行共用一次换页时刻。仅短暂保留最近两次切换中可见的文字，不持有画布或原生字形。 */
final class EffectsHeading {
    private static final Pattern CLUSTER = Pattern.compile("\\X");
    private static final double EXIT_MS = 110;
    // 首次打开某栏可能有一帧很长。限制单帧可跳过的时间，恢复绘制时还看得到后续字的过渡。
    private static final double MAX_STEP_MS = 120;

    enum Row {
        TITLE(18, 42, 126, 210, 7),
        SUBTITLE(82, 14, 168, 190, 4);

        final double lead, delay, spread, duration, rise;

        Row(double lead, double delay, double spread, double duration, double rise) {
            this.lead = lead;
            this.delay = delay;
            this.spread = spread;
            this.duration = duration;
            this.rise = rise;
        }

        double end() { return lead + spread + duration; }

        double progress(double ms, int index, int count) {
            double stagger = Math.min(delay, spread / Math.max(1, count - 1));
            return Math.max(0, Math.min(1, (ms - lead - index * stagger) / duration));
        }
    }

    private static final double END_MS = Math.max(Row.TITLE.end(), Row.SUBTITLE.end());

    private record Glyph(String text, double x) {}

    private record Line(CFontRenderer font, long revision, String source, double width, String shown,
                        double left, double top, List<Glyph> glyphs) {
        static Line prepare(Line old, CFontRenderer font, String source, double width, boolean entering) {
            long revision = font.metricsRevision();
            if (old != null && old.font == font && old.revision == revision
                    && old.source.equals(source) && old.width == width && (!entering || old.glyphs != null)) return old;
            String plain = source.indexOf('\u00a7') < 0 ? source : CFontRenderer.stripControlCodes(source);
            String shown = SPlayerStyle.fitTitle(font, plain, width - 2);
            if (!entering) return new Line(font, revision, source, width, shown, 0, 0, null);
            Rect ink = font.getGlyphBounds(shown);
            double left = ink == null ? 0 : -Math.min(0, ink.getLeft());
            double top = ink == null ? -Math.max(1, font.getFontHeight()) * .5 : -ink.getTop() - ink.getHeight() * .5;
            List<Glyph> glyphs = new ArrayList<>();
            var matcher = CLUSTER.matcher(shown);
            double x = 0;
            String previous = null;
            while (matcher.find()) {
                String part = matcher.group();
                // 相邻字符一起度量可保留字距，避免测量和缓存一整串越来越长的前缀。
                if (previous != null) {
                    x += previous.length() == 1 && part.length() == 1
                            ? font.getStringWidthD(previous + part) - font.getStringWidthD(part)
                            : font.getStringWidthD(previous);
                }
                if (!part.isBlank()) glyphs.add(new Glyph(part, x));
                previous = part;
            }
            return new Line(font, revision, source, width, shown, left, top, glyphs);
        }

        void draw(Canvas canvas, EffectsPaint painter, Row row, Box box, double cy, int color, double ms) {
            if (ms >= row.end() || glyphs == null) {
                painter.text(canvas, font, shown, box.x(), cy, box.width(), color);
                return;
            }
            for (int i = 0; i < glyphs.size(); i++) {
                double t = row.progress(ms, i, glyphs.size());
                if (t <= 0) break;
                Glyph glyph = glyphs.get(i);
                double rest = 1 - t;
                double y = cy + top + row.rise * rest * rest * rest;
                int tint = alpha(color, t * t * (3 - 2 * t));
                font.drawGlyphsOn(canvas, glyph.text, box.x() + left + glyph.x, y, tint, tint >>> 24, 0, null);
            }
        }
    }

    private record Exit(Line title, Line subtitle, double held, long start, double nanosPerMs) {}

    private final List<Exit> exits = new ArrayList<>(2);
    private Line title, subtitle;
    private final FrameDelta clock = new FrameDelta();
    private double timeScale, elapsed = END_MS;

    void change(long now, double timeScale) {
        if (timeScale == 0) {
            clear();
            return;
        }
        // 连按时上一次退场继续走自己的时钟。刚进入的行只退出实际亮过的字。
        if (title != null && elapsed > Row.TITLE.lead) {
            if (exits.size() == 2) exits.remove(0);
            exits.add(new Exit(title, subtitle, elapsed, now, 1_000_000 * timeScale));
        }
        clock.sample(now, 0);
        this.timeScale = timeScale;
        elapsed = 0;
    }

    void draw(Canvas canvas, EffectsPaint painter, Box box, String name, String description,
              int ink, int muted, long now) {
        if (timeScale > 0) {
            double step = Math.min(MAX_STEP_MS, clock.sampleForward(now) / timeScale);
            elapsed = Math.min(END_MS, elapsed + step);
        }
        title = Line.prepare(title, EffectsTypography.heading(), name, box.width(), elapsed < Row.TITLE.end());
        subtitle = Line.prepare(subtitle, EffectsTypography.caption(), description, box.width(), elapsed < Row.SUBTITLE.end());
        if (elapsed >= END_MS) {
            timeScale = 0;
            if (!exits.isEmpty()) exits.clear();
            paintLines(canvas, painter, box, title, subtitle, ink, muted, END_MS);
            return;
        }
        int saved = canvas.save();
        try {
            canvas.clipRect(EffectsPaint.rect(box), true);
            for (int i = 0; i < exits.size();) {
                Exit exit = exits.get(i);
                double out = (now - exit.start) / (exit.nanosPerMs * EXIT_MS);
                if (out >= 1 || exit.title.font != title.font || exit.title.revision != title.revision
                        || exit.subtitle.font != subtitle.font || exit.subtitle.revision != subtitle.revision) {
                    exits.remove(i);
                    continue;
                }
                double opacity = 1 - EffectsMotion.smooth(out);
                paintLines(canvas, painter, box.offset(0, -4 * out), exit.title, exit.subtitle,
                        alpha(ink, opacity), alpha(muted, opacity), exit.held);
                i++;
            }
            paintLines(canvas, painter, box, title, subtitle, ink, muted, elapsed);
        } finally { canvas.restoreToCount(saved); }
    }

    private static void paintLines(Canvas canvas, EffectsPaint painter, Box box, Line first, Line second,
                                   int ink, int muted, double ms) {
        first.draw(canvas, painter, Row.TITLE, box, box.centerY() - 9, ink, ms);
        second.draw(canvas, painter, Row.SUBTITLE, box, box.centerY() + 12, muted, ms);
    }

    void clear() {
        title = subtitle = null;
        exits.clear();
        elapsed = END_MS;
        clock.reset();
        timeScale = 0;
    }
}

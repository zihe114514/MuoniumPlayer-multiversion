package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.TextBlob;
import io.github.humbleui.types.Rect;

import java.util.function.IntFunction;
import java.util.function.IntToDoubleFunction;

/**
 * Render-thread command cache, only for contiguous words with identical resolved ink.
 * Cached blobs and pictures hold only glyphs and paints. They never borrow a GPU texture or canvas.
 * Moving words, clipping, highlights and the actual composition order belong to the caller.
 */
public final class HudTextRuns {
    private static final boolean ENABLED = Boolean.parseBoolean(
            System.getProperty("muonium.performance.hudTextRuns", "true"));
    private static final boolean JOIN = Boolean.parseBoolean(
            System.getProperty("muonium.performance.hudWordBlob", "true"));
    private static final int LIMIT = 24;
    private static final Slot[] slots = new Slot[LIMIT];
    private static final SkijaGfx.InkRecorder recorder = new SkijaGfx.InkRecorder();
    private static long previousSweep;
    private static boolean unavailable;

    private HudTextRuns() {}

    public static boolean enabled() {
        return ENABLED && !unavailable && HudFrameClock.reuseText() && SkijaGfx.onHostCanvas()
                && SkijaGfx.blendMode() == BlendMode.SRC_OVER;
    }

    /** A portable lyric mask may reuse sealed blobs, but cannot start another recording. */
    public static boolean portableLabels() {
        return JOIN && ENABLED && !unavailable && HudFrameClock.reuseText()
                && SkijaImages.recordingPortable() && SkijaGfx.blendMode() == BlendMode.SRC_OVER;
    }

    /** No current time or position enters the recording. The caller draws the run at y = 2
     * (the label baseline is y - 2). A changing row position moves the recorded commands. */
    public static boolean draw(Object layout, int start, int end, CFontRenderer font, int color,
                               double x, double y, double width, boolean shadow, double glow,
                               double spread, Runnable ink) {
        return draw(layout, start, end, font, color, x, y, width, shadow, glow, spread, ink, null, null);
    }

    public static boolean draw(Object layout, int start, int end, CFontRenderer font, int color,
                               double x, double y, double width, boolean shadow, double glow, double spread,
                               Runnable ink, IntFunction<String> word, IntToDoubleFunction origin) {
        boolean plain = JOIN && word != null && origin != null && !shadow && glow == 0;
        boolean canRecord = enabled();
        if (!(canRecord || plain && portableLabels()) || end - start < 2 || end - start > 128 || font == null
                || font.getClass() != CFontRenderer.class || !Double.isFinite(x + y + width + glow + spread)
                || width <= 0 || font.sizePx <= 0 || font.fontHeight <= 0) return false;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return false;
        long now = HudFrameClock.nanoTime();
        Slot old = null;
        int unused = -1;
        for (int i = 0; i < slots.length; i++) {
            Slot slot = slots[i];
            if (slot == null) {
                if (unused == -1) unused = i;
                continue;
            }
            if (slot.layout == layout && slot.start == start && slot.end == end
                    && slot.font == font && slot.revision == font.metricsRevision()
                    && slot.plain == plain && (slot.color == color || plain && !slot.complex)
                    && slot.x == x && slot.width == width
                    && slot.shadow == shadow && slot.glow == glow && slot.spread == spread) {
                slot.used = now;
                if (plain && !slot.complex) {
                    if (slot.blob == null) slot.blob = font.buildPositionedLabels(start, end, word, origin);
                    if (slot.blob == null) {
                        slot.complex = true;
                        if (slot.color != color) {
                            slot.color = color;
                            return false;
                        }
                    } else {
                        float top = (float)(y - 2);
                        if (!SkijaGfx.drawHudGlyphs(canvas, slot.blob, 0, top, color, 0))
                            canvas.drawTextBlob(slot.blob, 0, top, SkijaGfx.fill(color));
                        return true;
                    }
                }
                if (!canRecord) return false;
                if (slot.picture == null) {
                    // Admit only repeated states. A changing opacity or a one-frame
                    // timing boundary should never force a native recording.
                    float pad = (float) (48 + font.sizePx * (4 + Math.abs(spread) * 4));
                    try {
                        slot.picture = recorder.record(Rect.makeXYWH((float)x - pad, -pad,
                                (float)width + pad * 2, pad * 2), ink);
                    } catch (RuntimeException | LinkageError error) {
                        // No draw has reached the destination yet. Leave this run to its caller.
                        unavailable = true;
                        System.err.println("[Muonium] Keeping direct HUD glyphs: " + error);
                        return false;
                    }
                }
                int save = canvas.save();
                try {
                    canvas.translate(0, (float)(y - 2));
                    canvas.drawPicture(slot.picture);
                } finally {
                    canvas.restoreToCount(save);
                }
                return true;
            }
            if (old == null || slot.used < old.used) old = slot;
        }
        if (unused != -1) old = slots[unused] = new Slot();
        old.close();
        old.layout = layout;
        old.start = start;
        old.end = end;
        old.font = font;
        old.revision = font.metricsRevision();
        old.color = color;
        old.x = x;
        old.width = width;
        old.shadow = shadow;
        old.plain = plain;
        old.complex = false;
        old.glow = glow;
        old.spread = spread;
        old.used = now;
        return false;
    }

    static void sweep(long now) {
        if (now >= previousSweep && now - previousSweep < 1_000_000_000L) return;
        previousSweep = now;
        for (int i = 0; i < slots.length; i++) {
            Slot slot = slots[i];
            if (slot != null && (now < slot.used || now - slot.used >= 2_000_000_000L
                    || slot.font.metricsRevision() != slot.revision)) {
                slot.close();
                slots[i] = null;
            }
        }
    }

    static void release() {
        previousSweep = 0;
        unavailable = false;
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null) slots[i].close();
            slots[i] = null;
        }
        recorder.close();
    }

    private static final class Slot {
        Object layout;
        int start, end, color;
        CFontRenderer font;
        long revision, used;
        double x, width, glow, spread;
        boolean shadow, plain, complex;
        Picture picture;
        TextBlob blob;

        void close() {
            if (blob != null) blob.close();
            blob = null;
            if (picture != null) picture.close();
            picture = null;
        }
    }
}

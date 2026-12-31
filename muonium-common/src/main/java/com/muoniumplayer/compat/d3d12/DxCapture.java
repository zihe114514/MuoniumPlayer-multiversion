package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.skija.SkijaImages;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;

/**
 * Render-thread UI commands for a single window. Keep only the HUD recording between presents.
 * A borrowed GL image pins its entire layer to the original GL canvas.
 */
public final class DxCapture implements AutoCloseable {
    public static final int HUD = 1, MAIN = 2;
    private final PictureRecorder recorder = new PictureRecorder();
    private final boolean composition;
    private final com.muoniumplayer.render.skija.SkijaGfx.InkRecorder ink =
            new com.muoniumplayer.render.skija.SkijaGfx.InkRecorder();
    private final CompositionCanvas.EmptyHud emptyHud;
    private final WordInk wordInk;
    private CompositionCanvas timed;
    private CompositionCanvas.Frame timedHud, timedMain;
    private Picture hud, main;
    private Canvas original;
    private boolean recordingHud, pinned, mainOnGl, hudDirty, hudOnGl, needsInput;
    private boolean hostLayer;
    private int width, height;

    public DxCapture() { this(false); }
    public DxCapture(boolean composition) {
        this.composition = composition;
        wordInk = composition ? new WordInk() : null;
        emptyHud = composition ? new CompositionCanvas.EmptyHud() : null;
    }

    public Canvas begin(Canvas destination, int w, int h, boolean isHud, boolean eligible) {
        if (isHud) {
            if (eligible) dropHudFrame();
            else clearHud();
        }
        if (w != width || h != height) {
            clearHud();
            endPresent();
            width = w;
            height = h;
        }
        if (!eligible || (!isHud && mainOnGl)) {
            hostLayer = true;
            if (!isHud) {
                if (timedMain != null) {
                    destination.clear(0);
                    timedMain.replay(destination);
                    timedMain.close();
                    timedMain = null;
                }
                if (main != null) {
                    destination.clear(0);
                    destination.drawPicture(main);
                    main.close();
                    main = null;
                }
                mainOnGl = true;
            }
            return destination;
        }
        Rect bounds = Rect.makeWH(w, h);
        Canvas canvas = recorder.beginRecording(bounds);
        if (!isHud && main != null) {
            canvas.drawPicture(main);
            main.close();
            main = null;
        }
        recordingHud = isHud;
        pinned = false;
        original = destination;
        SkijaImages.recordPortable(true);
        if (composition) return timed = new CompositionCanvas(recorder, canvas, bounds, ink,
                isHud ? wordInk : null);
        return canvas;
    }

    public void pinToGl() {
        if (original != null) {
            pinned = needsInput = true;
            hostLayer = true;
        }
    }

    // Immediate hosts have already composited these pixels by the time they submit.
    boolean drewOnHost() { return hostLayer; }

    public boolean needsInput() { return needsInput; }

    /** True when no GL writes were made and the caller can skip its GL flush. */
    public boolean finish() {
        if (original == null) return false;
        Canvas fallback = original;
        original = null;
        SkijaImages.recordPortable(false);
        if (timed != null) {
            CompositionCanvas.Frame result = timed.finish(recordingHud ? null : timedMain, emptyHud);
            timed = null;
            if (!recordingHud) timedMain = null;
            if (pinned) {
                try (result) {
                    fallback.clear(0);
                    result.replay(fallback);
                }
                if (!recordingHud) mainOnGl = true;
            } else if (recordingHud) {
                timedHud = result;
                if (result.empty()) wordInk.close();
                hudDirty = true;
            } else timedMain = result;
            return !pinned;
        }
        Picture result = recorder.finishRecordingAsPicture();
        if (pinned) {
            try (result) {
                fallback.clear(0);
                fallback.drawPicture(result);
            }
            if (!recordingHud) mainOnGl = true;
        } else if (recordingHud) {
            hud = result;
            hudDirty = true;
        } else {
            main = result;
        }
        return !pinned;
    }

    boolean canSubmit(int layers) {
        if (composition) return ((layers & HUD) == 0 || timedHud != null)
                && ((layers & MAIN) == 0 || timedMain != null);
        return ((layers & HUD) == 0 || hud != null) && ((layers & MAIN) == 0 || main != null);
    }

    /** A later pinned pass may already have replayed an earlier screen into the game. */
    public int available(int layers) {
        return layers & ((timedHud != null ? HUD : 0) | (timedMain != null ? MAIN : 0));
    }

    CompositionCanvas.Frame acquire(int mask, int layer) {
        if ((mask & layer) == 0) return null;
        return (layer == HUD ? timedHud : timedMain).retain();
    }

    int visible(int layers) {
        if ((layers & HUD) != 0 && timedHud.empty()) layers &= ~HUD;
        if ((layers & MAIN) != 0 && timedMain.empty()) layers &= ~MAIN;
        return layers;
    }

    boolean changed(int layers) { return (layers & MAIN) != 0 || ((layers & HUD) != 0 && hudDirty); }
    void submitted() { hudDirty = false; }

    Picture copy(int layers, int w, int h) {
        Canvas canvas = recorder.beginRecording(Rect.makeWH(w, h));
        if ((layers & HUD) != 0) canvas.drawPicture(hud);
        if ((layers & MAIN) != 0) canvas.drawPicture(main);
        return recorder.finishRecordingAsPicture();
    }

    public boolean needsReplay(int layers) {
        return ((layers & HUD) != 0 && (hud != null || timedHud != null) && !hudOnGl)
                || ((layers & MAIN) != 0 && (main != null || timedMain != null));
    }

    public void replay(int layers, Surface hudTarget, Surface mainTarget) {
        if ((layers & HUD) != 0 && timedHud != null && !hudOnGl) {
            hudTarget.getCanvas().clear(0);
            timedHud.replay(hudTarget.getCanvas());
            hudOnGl = true;
        }
        if ((layers & MAIN) != 0 && timedMain != null) {
            mainTarget.getCanvas().clear(0);
            timedMain.replay(mainTarget.getCanvas());
        }
        if ((layers & HUD) != 0 && hud != null && !hudOnGl) {
            hudTarget.getCanvas().clear(0);
            hudTarget.getCanvas().drawPicture(hud);
            hudOnGl = true;
        }
        if ((layers & MAIN) != 0 && main != null) {
            mainTarget.getCanvas().clear(0);
            mainTarget.getCanvas().drawPicture(main);
        }
    }

    public void clearHud() {
        dropHudFrame();
        if (wordInk != null) wordInk.close();
    }

    private void dropHudFrame() {
        if (timedHud != null) timedHud.close();
        timedHud = null;
        if (hud != null) hud.close();
        hud = null;
        hudDirty = hudOnGl = false;
    }

    public void endPresent() {
        if (timedMain != null) timedMain.close();
        timedMain = null;
        needsInput = false;
        hostLayer = false;
        mainOnGl = false;
        if (main != null) main.close();
        main = null;
    }

    @Override public void close() {
        SkijaImages.recordPortable(false);
        if (timed != null) timed.abort();
        timed = null;
        endPresent();
        clearHud();
        ink.close();
        recorder.close();
    }
}

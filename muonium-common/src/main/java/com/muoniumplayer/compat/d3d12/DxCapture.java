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
    private Picture hud, main;
    private Canvas original;
    private boolean recordingHud, pinned, mainOnGl, hudDirty, hudOnGl, needsInput;
    private int width, height;

    public Canvas begin(Canvas destination, int w, int h, boolean isHud, boolean eligible) {
        if (isHud) clearHud();
        if (w != width || h != height) {
            clearHud();
            endPresent();
            width = w;
            height = h;
        }
        if (!eligible || (!isHud && mainOnGl)) {
            if (!isHud) {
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
        Canvas canvas = recorder.beginRecording(Rect.makeWH(w, h));
        if (!isHud && main != null) {
            canvas.drawPicture(main);
            main.close();
            main = null;
        }
        recordingHud = isHud;
        pinned = false;
        original = destination;
        SkijaImages.recordPortable(true);
        return canvas;
    }

    public void pinToGl() {
        if (original != null) pinned = needsInput = true;
    }

    public boolean needsInput() { return needsInput; }

    /** True when no GL writes were made and the caller can skip its GL flush. */
    public boolean finish() {
        if (original == null) return false;
        Canvas fallback = original;
        original = null;
        SkijaImages.recordPortable(false);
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
        return ((layers & HUD) == 0 || hud != null) && ((layers & MAIN) == 0 || main != null);
    }

    boolean changed(int layers) { return (layers & MAIN) != 0 || hudDirty; }
    void submitted() { hudDirty = false; }

    Picture copy(int layers, int w, int h) {
        Canvas canvas = recorder.beginRecording(Rect.makeWH(w, h));
        if ((layers & HUD) != 0) canvas.drawPicture(hud);
        if ((layers & MAIN) != 0) canvas.drawPicture(main);
        return recorder.finishRecordingAsPicture();
    }

    public boolean needsReplay(int layers) {
        return ((layers & HUD) != 0 && hud != null && !hudOnGl) || ((layers & MAIN) != 0 && main != null);
    }

    public void replay(int layers, Surface hudTarget, Surface mainTarget) {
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
        if (hud != null) hud.close();
        hud = null;
        hudDirty = hudOnGl = false;
    }

    public void endPresent() {
        needsInput = false;
        mainOnGl = false;
        if (main != null) main.close();
        main = null;
    }

    @Override public void close() {
        SkijaImages.recordPortable(false);
        endPresent();
        clearHud();
        recorder.close();
    }
}

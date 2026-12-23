package com.muoniumplayer.core.screens.onboarding;

import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.types.Rect;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CompletableFuture;

/** Only encoded bytes cross threads. The screen owns the Skija image until close. */
final class FirstLightArt implements AutoCloseable {
    static final String ASSET = "/muonium/textures/first-light.png";
    private CompletableFuture<byte[]> pending = CompletableFuture.supplyAsync(FirstLightArt::read);
    private Image image;
    private double opacity;
    private int width, height;

    private static byte[] read() {
        try (InputStream in = FirstLightArt.class.getResourceAsStream(ASSET)) {
            if (in == null) throw new IOException("Missing " + ASSET);
            return in.readAllBytes();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    void update(double dt) {
        if (pending != null && pending.isDone() && SkijaGfx.active()) {
            try {
                image = Image.makeFromEncoded(pending.join());
                width = image.getImageInfo().getWidth();
                height = image.getImageInfo().getHeight();
            } catch (RuntimeException ex) {
                System.err.println("[Muonium] First Light artwork unavailable: " + ex);
                close();
            } finally {
                pending = null;
            }
        }
        if (image != null) opacity = Math.min(1, opacity + dt / .45);
    }

    void draw(double x, double y, double w, double h, double alpha) {
        if (image == null || alpha <= 0 || w <= 0 || h <= 0) return;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return;
        double scale = Math.max(w / width, h / height);
        double sw = w / scale, sh = h / scale;
        Rect src = Rect.makeXYWH((float) ((width - sw) * .5), (float) ((height - sh) * .5),
                (float) sw, (float) sh);
        Rect dst = Rect.makeXYWH((float) x, (float) y, (float) w, (float) h);
        try (Paint paint = new Paint()) {
            paint.setAlphaf((float) (alpha * FirstLightMotion.smooth(opacity)));
            canvas.drawImageRect(image, src, dst, SamplingMode.LINEAR, paint, true);
        }
    }

    @Override
    public void close() {
        if (pending != null) pending.cancel(false);
        pending = null;
        if (image != null) image.close();
        image = null;
    }
}

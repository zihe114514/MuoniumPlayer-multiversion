package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.render.skija.SkijaHost;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;

/** Capture only our own player surface for the onboarding card. */
public final class ScreenCapture {
    private static final AtomicBoolean pending = new AtomicBoolean();
    private ScreenCapture() {}
    public record Frame(File png, int width, int height) {}
    public interface Callback { void onFrame(Frame frame); }

    public static void capture(File png, Callback callback) {
        if (!pending.compareAndSet(false, true)) {
            callback.onFrame(null);
            return;
        }
        try {
            Frame frame = new Frame(png, SkijaHost.guiWidth(), SkijaHost.guiHeight());
            byte[] bytes = SkijaHost.readPng();
            MultiThreadingUtil.runAsync(() -> {
                Frame ready = null;
                try {
                    Files.createDirectories(png.toPath().toAbsolutePath().getParent());
                    Files.write(png.toPath(), bytes);
                    ready = frame;
                } catch (IOException ex) {
                    System.err.println("Onboarding capture: " + ex);
                } finally {
                    pending.set(false);
                    callback.onFrame(ready);
                }
            });
        } catch (RuntimeException ex) {
            pending.set(false);
            throw ex;
        }
    }

    public static void release(File png) {
        if (png == null) return;
        MultiThreadingUtil.runAsync(() -> {
            try { Files.deleteIfExists(png.toPath()); }
            catch (IOException ex) { System.err.println("Onboarding capture cleanup: " + ex); }
        });
    }
}

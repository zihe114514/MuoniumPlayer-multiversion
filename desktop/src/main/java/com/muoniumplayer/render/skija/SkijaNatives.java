package com.muoniumplayer.render.skija;

import io.github.humbleui.skija.impl.Library;

/** Only the Skija binary bundled with this desktop build may be loaded. */
public final class SkijaNatives {
    private SkijaNatives() {}

    private static volatile boolean loaded;
    private static volatile String failure;

    public static boolean loaded() { return loaded; }
    public static String failure() { return failure; }

    public static synchronized boolean ensureLoaded() {
        if (!loaded && failure == null) {
            try {
                Library.load();
                loaded = true;
            } catch (LinkageError | RuntimeException problem) {
                failure = "Skija failed to load: " + problem;
                problem.printStackTrace(System.err);
            }
        }
        return loaded;
    }
}

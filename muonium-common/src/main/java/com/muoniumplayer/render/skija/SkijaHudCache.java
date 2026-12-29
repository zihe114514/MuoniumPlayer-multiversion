package com.muoniumplayer.render.skija;

/**
 * Shared HUD offscreen cache & FPS cap controller for {@code SkijaHost}.
 *
 * <p>Inspired by Gnetum's HUD FBO caching and HUD FPS cap: during normal gameplay
 * (no {@code Screen} open), Skia HUD overlays (Dynamic Island, Desktop Lyrics,
 * Music Info Card) are redrawn at most {@link #HUD_FPS_CAP} times per second into a
 * dedicated offscreen {@code Surface}. Intermediate frames skip all Skia drawing,
 * {@code saveLayer}, text shaping, and GL snapshot overhead for the draw pass,
 * compositing the cached HUD texture directly at frame end.</p>
 *
 * <p>Configure via {@code -Dmuonium.skija.hudFps=<N>} (default {@code 60};
 * {@code <= 0} disables throttling).</p>
 */
public final class SkijaHudCache {

    private static final int MAX_FPS_CAP = 240;
    private static final int HUD_FPS_CAP = clampFps(Integer.getInteger("muonium.skija.hudFps", 60));
    private static final long HUD_INTERVAL_NANOS =
            HUD_FPS_CAP > 0 ? 1_000_000_000L / HUD_FPS_CAP : 0L;
    private static final long IDLE_INTERVAL_NANOS = 100_000_000L; // 10 Hz when idle
    private static final long IDLE_HOLD_NANOS = 1_500_000_000L;

    private static long lastDrawNanos;
    private static long idleSinceNanos;
    private static boolean playerListVisible;

    /** Render-thread observation only. Never adjust the playback or lyric clock. */
    public static final class Activity {
        private long session, song, revision, position;
        private boolean initialized, playing, island, live;

        public void observe(long session, long song, long revision, long position,
                            boolean playing, boolean island, boolean live) {
            if (!initialized || this.session != session || this.song != song || this.revision != revision
                    || this.playing != playing || this.island != island || this.live != live
                    || (!playing && this.position != position)) {
                idleSinceNanos = 0L;
                markDirty();
            }
            initialized = true;
            this.session = session;
            this.song = song;
            this.revision = revision;
            this.position = position;
            this.playing = playing;
            this.island = island;
            this.live = live;
        }
    }
    /** A proven empty built-in HUD only needs a maintenance pulse. Any change wakes it immediately. */
    public static final class EmptyHud {
        private boolean empty;
        private long lastMaintenance;

        public boolean skip(boolean confirmedEmpty, long now) {
            if (!confirmedEmpty || !isEnabled()) {
                if (empty) markDirty();
                empty = false;
                return false;
            }
            if (!empty) {
                empty = true;
                markDirty();
            } else if (valid && !dirty && now >= lastMaintenance && now - lastMaintenance < IDLE_INTERVAL_NANOS) {
                return true;
            }
            lastMaintenance = now;
            return false;
        }
    }

    private static int cachedWidth;
    private static int cachedHeight;
    private static boolean valid;
    private static boolean dirty = true;

    private SkijaHudCache() {
    }

    private static int clampFps(int fps) {
        if (fps <= 0) {
            return 0;
        }
        return Math.min(fps, MAX_FPS_CAP);
    }

    public static boolean isEnabled() {
        return HUD_INTERVAL_NANOS > 0L;
    }

    public static int fpsCap() {
        return HUD_FPS_CAP;
    }

    /** Marks the cached HUD texture invalid (e.g. on resize, shutdown, or context reset). */
    public static void invalidate() {
        valid = false;
        dirty = true;
    }

    /** Requests a redraw on the next HUD frame without dropping the existing cache. */
    public static void markDirty() {
        dirty = true;
    }

    /** Wake on both edges. Holding the key should still allow the HUD to idle. */
    public static void observePlayerList(boolean visible) {
        if (visible == playerListVisible) return;
        playerListVisible = visible;
        idleSinceNanos = 0L;
        markDirty();
    }

    /**
     * Returns whether the HUD should be redrawn this frame.
     *
     * @param bypassThrottle true when an interactive screen is open (e.g. HUD Studio / NCM)
     * @param width          current framebuffer pixel width
     * @param height         current framebuffer pixel height
     * @param hasSurface     whether the dedicated HUD offscreen surface currently exists
     */
    public static boolean shouldRedraw(boolean bypassThrottle, int width, int height, boolean hasSurface) {
        return shouldRedrawAt(bypassThrottle, false, width, height, hasSurface, System.nanoTime());
    }

    public static boolean shouldRedraw(boolean bypassThrottle, boolean idle,
                                       int width, int height, boolean hasSurface) {
        return shouldRedrawAt(bypassThrottle, idle, width, height, hasSurface, System.nanoTime());
    }

    static boolean shouldRedrawAt(boolean bypassThrottle, int width, int height,
                                  boolean hasSurface, long nowNanos) {
        return shouldRedrawAt(bypassThrottle, false, width, height, hasSurface, nowNanos);
    }

    static boolean shouldRedrawAt(boolean bypassThrottle, boolean idle, int width, int height,
                                  boolean hasSurface, long nowNanos) {
        return shouldRedrawAt(bypassThrottle, idle, width, height, hasSurface, nowNanos, null);
    }

    static boolean shouldRedrawAt(boolean bypassThrottle, boolean idle, int width, int height,
                                  boolean hasSurface, long nowNanos, HudFrameClock clock) {
        if (!idle) {
            idleSinceNanos = 0L;
        } else if (idleSinceNanos == 0L) {
            idleSinceNanos = nowNanos;
        }
        boolean forced = HUD_INTERVAL_NANOS <= 0L || bypassThrottle || !valid || dirty || !hasSurface
                || width != cachedWidth || height != cachedHeight;
        long interval = HUD_INTERVAL_NANOS;
        if (idle && idleSinceNanos != 0L && (nowNanos - idleSinceNanos) >= IDLE_HOLD_NANOS) {
            interval = Math.max(interval, IDLE_INTERVAL_NANOS);
        }
        if (clock != null) return clock.baseDue(nowNanos, interval, forced);
        return forced || (nowNanos - lastDrawNanos) >= interval;
    }

    /**
     * Records the start of a HUD redraw and returns the wall-clock delta in
     * {@code RenderSystem.getFrameDeltaTime()} units (10ms = 1.0) so frame-rate-independent
     * HUD animations advance at the exact same speed under throttling.
     */
    public static double beginDraw(int width, int height, double fallbackDelta) {
        return beginDrawAt(width, height, fallbackDelta, System.nanoTime());
    }

    static double beginDrawAt(int width, int height, double fallbackDelta, long nowNanos) {
        double delta = lastDrawNanos == 0L
                ? fallbackDelta
                : ((double) (nowNanos - lastDrawNanos)) / 10_000_000.0;
        if (delta <= 0.0 || delta > 20.0) {
            delta = fallbackDelta;
        }
        lastDrawNanos = nowNanos;
        cachedWidth = width;
        cachedHeight = height;
        dirty = false;
        return delta;
    }

    /** Marks the cached HUD surface as containing a completed frame. */
    public static void markValid() {
        valid = true;
    }

    public static boolean isValid(int width, int height) {
        return valid && width == cachedWidth && height == cachedHeight;
    }

    static void resetForTest() {
        playerListVisible = false;
        lastDrawNanos = 0L;
        idleSinceNanos = 0L;
        cachedWidth = 0;
        cachedHeight = 0;
        valid = false;
        dirty = true;
    }
}

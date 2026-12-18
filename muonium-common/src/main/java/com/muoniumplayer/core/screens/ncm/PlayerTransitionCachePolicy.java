package com.muoniumplayer.core.screens.ncm;

/** 转场缓存的纯数据预算；运动中不重拍，稳定帧的捕获也必须节流。 */
final class PlayerTransitionCachePolicy {
    static final long MAX_PIXELS = 4_194_304L;
    static final long CAPTURE_INTERVAL_NANOS = 250_000_000L;
    static final long MAX_AGE_NANOS = 750_000_000L;
    private static final long IDLE_DELAY_NANOS = 450_000_000L;
    private long stillSince, stillGeneration, stillUploads;
    private boolean tracking, idleImage;
    private long lastCaptureNanos;
    private boolean captured;
    private double compositeNanos;

    // Include the scrollbar and a small margin around clipped hit targets. Unknown
    // coordinates on the first frame must always invalidate the previous hover.
    static boolean nearViewport(double mouseX, double mouseY, double x, double y, double w, double h) {
        return !(w > 0 && h > 0 && Double.isFinite(mouseX) && Double.isFinite(mouseY))
                || (mouseX >= x - 8 && mouseX <= x + w + 8 && mouseY >= y - 8 && mouseY <= y + h + 8);
    }

    boolean canCapture(long now, int width, int height) {
        return width > 0 && height > 0 && (long) width * height <= MAX_PIXELS
                && (!this.captured || now - this.lastCaptureNanos >= CAPTURE_INTERVAL_NANOS);
    }

    // A transition snapshot may contain an early hover, scroll or cover fade frame.
    // Never promote that image to the stationary path, even if its age is valid.
    boolean settled(long now, long generation, long uploads, boolean eligible) {
        if (!eligible || !tracking || generation != stillGeneration || uploads != stillUploads
                || now < stillSince) {
            tracking = eligible;
            stillSince = now;
            stillGeneration = generation;
            stillUploads = uploads;
            idleImage = false;
            return false;
        }
        return now - stillSince >= IDLE_DELAY_NANOS;
    }

    boolean canReuseIdle(long now) {
        return idleImage && isFresh(now);
    }

    void captured(long now) {
        captured(now, false);
    }

    void captured(long now, boolean idle) {
        idleImage = idle && tracking;
        this.lastCaptureNanos = now;
        this.captured = true;
    }

    boolean isFresh(long now) {
        return this.captured && now >= this.lastCaptureNanos
                && now - this.lastCaptureNanos <= MAX_AGE_NANOS;
    }

    void observeComposite(long nanos) {
        this.compositeNanos = this.compositeNanos == 0.0 ? Math.max(0L, nanos)
                : this.compositeNanos * .85 + Math.max(0L, nanos) * .15;
    }

    boolean canSoften(long pixels, double frameMillis) {
        // 不用世界 FPS 单独降级；同时出现长帧和本层提交昂贵才摘掉附加采样。
        return pixels <= MAX_PIXELS / 2 && !(frameMillis > 40.0 && this.compositeNanos > 2_000_000.0);
    }

    void reset() {
        this.lastCaptureNanos = 0L;
        this.captured = false;
        tracking = idleImage = false;
        this.compositeNanos = 0.0;
    }
}

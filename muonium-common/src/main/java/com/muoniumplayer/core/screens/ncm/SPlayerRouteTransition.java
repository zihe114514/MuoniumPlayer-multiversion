package com.muoniumplayer.core.screens.ncm;

/**
 * SPlayer-style route transition state machine matching SPlayer-Next's {@code MainLayout.vue},
 * {@code global.css} ({@code .route-fade-*}), and {@code view-transitions.css}.
 *
 * <ul>
 *   <li>Default routes run sequential {@code mode="out-in"} opacity transitions with zero
 *       horizontal slide: previous panel fades out ({@code 100ms} ease at default 3.0x speed),
 *       then next panel fades in ({@code 180ms} ease at default 3.0x speed).</li>
 *   <li>Active cover-hero relays ({@code PlaylistCoverHero}) swap the root immediately with zero
 *       root slide or {@code out-in} wait while the shared cover morphs for {@code 320ms}
 *       using the shared cover curve.</li>
 *   <li>Interrupting during {@code OUT} preserves the outgoing alpha continuously instead of
 *       flashing back to full brightness or double-animating a hidden intermediate panel.</li>
 * </ul>
 */
final class SPlayerRouteTransition {

    enum Phase {
        IDLE,
        OUT,
        IN,
        COVER_HERO
    }

    /** At default {@code playerUiSwitchSpeed = 3.0}, 300 / 3 = 100ms leave. */
    static final double LEAVE_BASE_MS = 300.0;
    /** At default {@code playerUiSwitchSpeed = 3.0}, 540 / 3 = 180ms enter. */
    static final double ENTER_BASE_MS = 540.0;

    private static final float MIN_VISIBLE_ALPHA = .02f;

    private Phase phase = Phase.IDLE;
    private float leaveFromAlpha;
    private double progress;
    private boolean leaveJustCompleted;

    private double leaveStart, leaveEnd;

    void captureDirection(boolean previousBack, boolean nextBack) {
        if (isLeaving()) return;
        leaveStart = enterOffset(previousBack);
        leaveEnd = SPlayerStyle.px(nextBack ? 6 : -6);
    }

    double leaveOffset() {
        if (!isLeaving()) return 0;
        return leaveStart + (leaveEnd - leaveStart) * TransitionCurveCache.EASE_IN.at(progress);
    }

    double enterOffset(boolean back) {
        // Keep shared cover endpoints fixed even during reverse navigation.
        if (phase != Phase.IN) return 0;
        return SPlayerStyle.px(back ? -12 : 12) * (1 - TransitionCurveCache.MOTION_LAGGING.at(progress));
    }

    Phase phase() {
        return this.phase;
    }

    boolean isRunning() {
        return this.phase != Phase.IDLE;
    }

    boolean isLeaving() {
        return this.phase == Phase.OUT;
    }

    boolean isCoverHero() {
        return this.phase == Phase.COVER_HERO;
    }

    /** Begin or retarget a route switch. */
    void begin(boolean hasPrevious, float previousAlpha, boolean soloFade, boolean coverHeroActive) {
        this.leaveJustCompleted = false;
        if (coverHeroActive) {
            this.phase = Phase.COVER_HERO;
            this.leaveFromAlpha = 0f;
            this.progress = 0.0;
            return;
        }
        if (this.phase == Phase.OUT && !soloFade && hasPrevious) {
            // Previous page is already fading out cleanly; keep its outgoing curve uninterrupted.
            return;
        }
        if (!hasPrevious || soloFade || previousAlpha <= MIN_VISIBLE_ALPHA) {
            this.phase = Phase.IN;
            this.leaveFromAlpha = 0f;
            this.progress = 0.0;
            return;
        }
        this.phase = Phase.OUT;
        this.leaveFromAlpha = clamp01(previousAlpha);
        this.progress = 0.0;
    }

    /** Promote an immediately preceding navigation into a cover-hero relay (e.g. navigateBack). */
    void activateCoverHero() {
        this.leaveJustCompleted = false;
        this.phase = Phase.COVER_HERO;
        this.leaveFromAlpha = 0f;
        this.progress = 0.0;
    }

    void reset() {
        this.phase = Phase.IDLE;
        this.leaveFromAlpha = 0f;
        this.progress = 1.0;
        this.leaveJustCompleted = false;
    }

    /** Advance clocks by bounded frame delta; carries overshoot past OUT cleanly into IN. */
    void step(double stepMillis, double speedSetting) {
        if (this.phase == Phase.IDLE || stepMillis <= 0.0) return;
        double speed = Math.max(.30, speedSetting);
        if (this.phase == Phase.OUT) {
            double leaveMillis = LEAVE_BASE_MS / speed;
            double next = this.progress + stepMillis / leaveMillis;
            if (next >= 1.0) {
                double remainingMillis = (next - 1.0) * leaveMillis;
                this.leaveJustCompleted = true;
                this.leaveFromAlpha = 0f;
                this.phase = Phase.IN;
                double enterMillis = ENTER_BASE_MS / speed;
                this.progress = Math.min(1.0, remainingMillis / enterMillis);
                if (this.progress >= 1.0) {
                    this.phase = Phase.IDLE;
                }
            } else {
                this.progress = next;
            }
            return;
        }
        if (this.phase == Phase.IN) {
            double enterMillis = ENTER_BASE_MS / speed;
            this.progress = Math.min(1.0, this.progress + stepMillis / enterMillis);
            if (this.progress >= 1.0) {
                this.phase = Phase.IDLE;
            }
            return;
        }
        double coverMillis = TransitionCurveCache.playlistMillis(speed);
        this.progress = Math.min(1.0, this.progress + stepMillis / coverMillis);
        if (this.progress >= 1.0) {
            this.phase = Phase.IDLE;
        }
    }

    boolean consumeCompletedLeave() {
        boolean result = this.leaveJustCompleted;
        this.leaveJustCompleted = false;
        return result;
    }

    float oldAlpha() {
        if (this.phase != Phase.OUT) return 0f;
        double eased = cssEase(this.progress);
        return clamp01((float) (this.leaveFromAlpha * (1.0 - eased)));
    }

    float newAlpha() {
        if (this.phase == Phase.OUT) return 0f;
        if (this.phase == Phase.IN) return clamp01((float) cssEase(this.progress));
        return 1f;
    }

    double coverEased() {
        if (this.phase == Phase.COVER_HERO) return TransitionCurveCache.COVER.at(this.progress);
        if (this.phase == Phase.OUT) return 0.0;
        if (this.phase == Phase.IN) return cssEase(this.progress);
        return 1.0;
    }

    static double cssEase(double t) {
        return cubicBezier(t, 0.25, 0.1, 0.25, 1.0);
    }

    private static double cubicBezier(double x, double x1, double y1, double x2, double y2) {
        if (x <= 0.0) return 0.0;
        if (x >= 1.0) return 1.0;
        double t = x;
        for (int i = 0; i < 6; i++) {
            double currentX = sampleBezier(t, x1, x2);
            double err = currentX - x;
            if (Math.abs(err) < 1e-5) break;
            double dx = sampleBezierDerivative(t, x1, x2);
            if (Math.abs(dx) < 1e-6) break;
            t -= err / dx;
            if (t < 0.0) t = 0.0;
            else if (t > 1.0) t = 1.0;
        }
        return sampleBezier(t, y1, y2);
    }

    private static double sampleBezier(double t, double p1, double p2) {
        double u = 1.0 - t;
        return 3.0 * u * u * t * p1 + 3.0 * u * t * t * p2 + t * t * t;
    }

    private static double sampleBezierDerivative(double t, double p1, double p2) {
        double u = 1.0 - t;
        return 3.0 * u * u * p1 + 6.0 * u * t * (p2 - p1) + 3.0 * t * t * (1.0 - p2);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}

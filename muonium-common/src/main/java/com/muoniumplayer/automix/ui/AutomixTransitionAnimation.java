package com.muoniumplayer.automix.ui;

import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaShapes;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;

/**
 * Automix 过渡时钟与视觉：圆环覆盖层 / 灵动岛内的滚动曲线。
 *
 * <p>两段曲目共用同一个圆环。其移动的接缝才是真正的交接时钟：淡出的弧线
 * 与音频淡出在完全相同的真实时间跨度内消失，同时淡入的强调弧线在其后方
 * 增长。外部 tick 标记计划的交接点，整个圆环以当前播放曲目测得的节拍呼吸。</p>
 *
 * <p>该覆盖层刻意保持自包含且对输入透明。它仅采样由 {@code CloudMusic}
 * 启动的淡出，因此丢帧或界面切换都不会使接缝偏离音频。</p>
 */
public final class AutomixTransitionAnimation {
    private static final long ENTER_NANOS = 760_000_000L;
    private static final long EXIT_NANOS = 700_000_000L;
    private static final long DISMISS_NANOS = 520_000_000L;
    private static final long MIN_DURATION_MILLIS = 5_000L;
    public static final long MIN_ISLAND_DURATION_MILLIS = 800L;
    private static final float RING_RADIUS = 66f;

    private static final Object LOCK = new Object();
    private static Run active;
    private static boolean paused;
    private static long pauseStartedAt;
    private static long pausedNanos;
    private static boolean dismissed;
    private static long dismissedAt;

    private AutomixTransitionAnimation() {
    }

    /** 为真正的 Folia 融合启动动画。更短/普通的融合保持无装饰。 */
    public static void start(long durationMillis, double crossover, double periodMillis) {
        start(durationMillis, crossover, periodMillis, null);
    }

    /** 启动与实际 AutomixPlan 同源的动画；曲线样式直接使用这份不可变快照。 */
    public static void start(long durationMillis, double crossover, double periodMillis,
                             AutomixTransitionCurve curve) {
        boolean island = curve != null && AutomixSettings.getTransitionAnimationStyle()
                == AutomixSettings.TransitionAnimationStyle.CURVE;
        if (durationMillis < (island ? MIN_ISLAND_DURATION_MILLIS : MIN_DURATION_MILLIS)) return;
        synchronized (LOCK) {
            active = new Run(System.nanoTime(), durationMillis,
                    clamp(crossover, .15, .85), clamp(periodMillis, 120.0, 4_000.0), curve);
            paused = false;
            pauseStartedAt = 0L;
            pausedNanos = 0L;
            dismissed = false;
            dismissedAt = 0L;
        }
    }

    /** 在 HUD 设置中演示当前样式，不改动音频。 */
    public static void preview() {
        start(10_000L, .55, 500.0,
                AutomixTransitionCurve.preview());
    }

    /** 启动短暂的中断淡出；用于交接被替换或取消时。 */
    public static void cancel() {
        synchronized (LOCK) {
            if (active == null || dismissed) return;
            dismissed = true;
            dismissedAt = System.nanoTime();
        }
    }

    /** 随音频播放台一起暂停视觉时钟，而不是让它在暂停期间继续运行。 */
    public static void setPaused(boolean value) {
        synchronized (LOCK) {
            if (active == null || paused == value) return;
            long now = System.nanoTime();
            if (value) {
                paused = true;
                pauseStartedAt = now;
            } else {
                paused = false;
                if (pauseStartedAt > 0L) pausedNanos += Math.max(0L, now - pauseStartedAt);
                pauseStartedAt = 0L;
            }
        }
    }

    /** 宿主在开绘制帧之前判断圆环是否真的占用顶层通道；同时回收已结束的视觉时钟。 */
    public static boolean hasStandaloneOverlay() {
        if (DownloadDynamicIsland.getStyle() == DownloadDynamicIsland.DynamicIslandStyle.PULSE
                || DownloadDynamicIsland.getStyle() == DownloadDynamicIsland.DynamicIslandStyle.CLASSIC_CARD) return false;
        Snapshot current = snapshot();
        return current != null && AutomixSettings.getTransitionAnimationStyle()
                != AutomixSettings.TransitionAnimationStyle.CURVE;
    }

    /** 圆环仍是独立覆盖层；曲线只由灵动岛画布绘制，绝不再在屏幕中央弹面板。 */
    public static void render() {
        if (DownloadDynamicIsland.getStyle() == DownloadDynamicIsland.DynamicIslandStyle.PULSE
                || DownloadDynamicIsland.getStyle() == DownloadDynamicIsland.DynamicIslandStyle.CLASSIC_CARD) return;
        Snapshot snapshot = snapshot();
        if (snapshot == null || AutomixSettings.getTransitionAnimationStyle()
                == AutomixSettings.TransitionAnimationStyle.CURVE) return;
        // 与灵动岛/频谱同一轴：布局轴几何 + 自带 correction 矩阵层，物理占屏比与
        // GUI Scale 档位无关。owned 守卫防嵌套（NCMScreen 括号内不重复进出）。
        boolean ownedLayout = !RenderSystem.FIXED_SCALE;
        if (ownedLayout) WindowAdaptiveScale.beginForced();
        try {
            com.muoniumplayer.api.OpenAPI api = com.muoniumplayer.core.interfaces.SharedConstants.api;
            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().scale(WindowAdaptiveScale.correctionX(),
                    WindowAdaptiveScale.correctionY(), 1);
            try {
                draw(snapshot);
            } finally {
                api.getGLStateManager().popMatrix();
            }
        } finally {
            if (ownedLayout) WindowAdaptiveScale.end();
        }
    }

    /** 同一份暂停/取消/退场时钟的只读帧，供灵动岛参与其自身布局与裁剪。 */
    public static AutomixIslandRenderer.Frame islandFrame() {
        if (AutomixSettings.getTransitionAnimationStyle()
                != AutomixSettings.TransitionAnimationStyle.CURVE) return null;
        Snapshot snapshot = snapshot();
        if (snapshot == null || snapshot.run.curve == null) return null;
        return new AutomixIslandRenderer.Frame(snapshot.run.curve,
                clamp(snapshot.elapsed / (double) snapshot.total, 0.0, 1.0),
                snapshot.elapsed / 1_000_000_000.0, snapshot.opacity);
    }

    private static Snapshot snapshot() {
        synchronized (LOCK) {
            if (!AutomixSettings.isTransitionAnimationEnabled()) {
                active = null;
                return null;
            }
            Run run = active;
            if (run == null) return null;
            long now = System.nanoTime();
            long elapsed = elapsedNanos(run, now);
            long total = run.durationMillis * 1_000_000L;
            double opacity = transitionOpacity(elapsed, total);
            if (dismissed) {
                double left = 1.0 - clamp((now - dismissedAt) / (double) DISMISS_NANOS, 0.0, 1.0);
                opacity *= smooth(left);
                if (left <= 0.0) {
                    active = null;
                    return null;
                }
            } else if (elapsed >= total + EXIT_NANOS) {
                active = null;
                return null;
            }
            return new Snapshot(run, elapsed, total, opacity);
        }
    }

    private static void draw(Snapshot snapshot) {
        Canvas canvas = SkijaGfx.canvas();
        if (!SkijaGfx.active() || canvas == null) return;
        // 布局轴（render() 已进布局括号）：圆环居中在布局视口，物理位置恒定。
        double width = RenderSystem.getLayoutWidth();
        double height = RenderSystem.getLayoutHeight();
        if (width <= 0.0 || height <= 0.0) return;

        double size = Math.max(104.0, Math.min(168.0, Math.min(width, height) * .42));
        double scale = size / 200.0;
        double elapsedSeconds = snapshot.elapsed / 1_000_000_000.0;
        double totalSeconds = snapshot.total / 1_000_000_000.0;
        double progress = clamp(elapsedSeconds / Math.max(.001, totalSeconds), 0.0, 1.0);
        double enterScale = .86 + .14 * smooth(Math.min(1.0,
                snapshot.elapsed / (double) ENTER_NANOS));
        double exitScale = snapshot.elapsed <= snapshot.total ? 1.0 : 1.0 + .06 * smooth(
                (snapshot.elapsed - snapshot.total) / (double) EXIT_NANOS);
        double breath = 1.0 + .018 * Math.sin(2.0 * Math.PI * elapsedSeconds
                / Math.max(.12, snapshot.run.periodMillis / 1000.0));
        int accent = NCMTheme.getAccentColor();
        if ((accent >>> 24) == 0) accent = 0xFF5FD3E8;

        int track = alpha(0xFFFFFFFF, .09 * snapshot.opacity);
        int neutral = alpha(0xFFFFFFFF, .42 * snapshot.opacity);
        int accentPaint = alpha(accent, snapshot.opacity);
        int accentSoft = alpha(accent, .23 * snapshot.opacity);
        double headAngle = Math.toRadians(-90.0 + progress * 360.0);
        double seamX = 100.0 + Math.cos(headAngle) * RING_RADIUS;
        double seamY = 100.0 + Math.sin(headAngle) * RING_RADIUS;
        double swapProgress = snapshot.run.crossover;
        double swapSeconds = totalSeconds * swapProgress;
        double before = elapsedSeconds <= swapSeconds
                ? smooth(elapsedSeconds / Math.max(.001, swapSeconds))
                : 1.0 - smooth((elapsedSeconds - swapSeconds) / Math.max(.001, totalSeconds - swapSeconds));
        double bloom = (.18 + .28 * before) * snapshot.opacity;
        double tickPulse = Math.max(0.0, 1.0 - Math.abs(elapsedSeconds - swapSeconds) / .9);
        double swapAngle = Math.toRadians(-90.0 + swapProgress * 360.0);
        double tickX = Math.cos(swapAngle);
        double tickY = Math.sin(swapAngle);

        SkijaGfx.pushAttrib();
        canvas.save();
        try {
            SkijaGfx.setBlendMode(BlendMode.SRC_OVER);
            canvas.translate((float) (width * .5), (float) (height * .5));
            canvas.scale((float) (scale * breath * enterScale * exitScale),
                    (float) (scale * breath * enterScale * exitScale));
            canvas.translate(-100f, -100f);

            // 柔和的辉光在交接处汇聚，并在淡入的后半段释放。
            SkijaShapes.radialRing(100.0, 100.0, 0.0, RING_RADIUS * 1.48,
                    alpha(accent, bloom), 0x00000000);

            drawArc(canvas, 0.0, 360.0, track, 1.25f);
            drawArc(canvas, -90.0 + progress * 360.0, 360.0 * (1.0 - progress), neutral, 1.5f);
            drawArc(canvas, -90.0, 360.0 * progress, accentPaint, 2.25f);
            // 接缝头部带一段流光尾迹：听感进入交叠时，视觉上也有明确的「正在前进」方向。
            double trailSweep = 18.0 + 16.0 * tickPulse;
            drawArc(canvas, -90.0 + progress * 360.0 - trailSweep, trailSweep,
                    alpha(accent, (.16 + .28 * tickPulse) * snapshot.opacity), 4.4f);

            // 十枚轻量轨道粒子围绕圆环缓慢运行；靠近接缝时亮起，形成从「预告」到「切入」的细节层。
            try (Paint particle = new Paint()) {
                particle.setAntiAlias(true);
                for (int index = 0; index < 10; index++) {
                    double particleAngle = Math.toRadians(-90.0 + progress * 360.0
                            + index * 36.0 + elapsedSeconds * (8.0 + index * .35));
                    double distance = RING_RADIUS + 9.0 + 1.8 * Math.sin(elapsedSeconds * 3.0 + index);
                    double closeness = .5 + .5 * Math.cos(Math.toRadians(index * 36.0));
                    double particleAlpha = (.08 + .22 * closeness + .18 * tickPulse * closeness)
                            * snapshot.opacity;
                    particle.setColor(alpha(accent, particleAlpha));
                    float radius = (float) (1.0 + .8 * closeness + .5 * tickPulse * closeness);
                    canvas.drawCircle((float) (100.0 + Math.cos(particleAngle) * distance),
                            (float) (100.0 + Math.sin(particleAngle) * distance), radius, particle);
                }
            }

            // 交接关键帧产生一次克制的内环闪光，让「两首歌正在交换位置」有明确的视觉落点。
            if (tickPulse > .0) {
                SkijaShapes.radialRing(100.0, 100.0, RING_RADIUS * .55,
                        RING_RADIUS * (.78 + .08 * tickPulse),
                        alpha(accent, .02 * snapshot.opacity),
                        alpha(accent, (.22 + .24 * tickPulse) * snapshot.opacity));
            }

            try (Paint tick = new Paint()) {
                tick.setAntiAlias(true);
                tick.setMode(PaintMode.STROKE);
                tick.setStrokeWidth(1.5f);
                tick.setStrokeCap(PaintStrokeCap.ROUND);
                tick.setColor(alpha(accent, (.22 + .63 * tickPulse) * snapshot.opacity));
                double scaleTick = 1.0 + .35 * tickPulse;
                canvas.drawLine(
                        (float) (100.0 + tickX * (RING_RADIUS + 8.0)),
                        (float) (100.0 + tickY * (RING_RADIUS + 8.0)),
                        (float) (100.0 + tickX * (RING_RADIUS + 8.0 + 7.0 * scaleTick)),
                        (float) (100.0 + tickY * (RING_RADIUS + 8.0 + 7.0 * scaleTick)),
                        tick);
            }

            try (Paint glow = new Paint(); Paint head = new Paint()) {
                glow.setAntiAlias(true);
                glow.setColor(accentSoft);
                try (MaskFilter blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, 5.0f, true)) {
                    glow.setMaskFilter(blur);
                    canvas.drawCircle((float) seamX, (float) seamY, 7.0f, glow);
                }
                head.setAntiAlias(true);
                head.setColor(accentPaint);
                canvas.drawCircle((float) seamX, (float) seamY, 2.6f, head);
            }
        } finally {
            canvas.restore();
            SkijaGfx.popAttrib();
        }
    }

    private static void drawArc(Canvas canvas, double startAngle, double sweepAngle,
                                int color, float width) {
        if (sweepAngle <= .01 || (color >>> 24) == 0) return;
        try (Paint paint = new Paint()) {
            paint.setAntiAlias(true);
            paint.setMode(PaintMode.STROKE);
            paint.setStrokeCap(PaintStrokeCap.ROUND);
            paint.setStrokeWidth(width);
            paint.setColor(color);
            canvas.drawArc(100f - RING_RADIUS, 100f - RING_RADIUS,
                    100f + RING_RADIUS, 100f + RING_RADIUS,
                    (float) startAngle, (float) sweepAngle, false, paint);
        }
    }

    private static long elapsedNanos(Run run, long now) {
        long elapsed = now - run.startedAt;
        if (paused && pauseStartedAt > 0L) elapsed -= Math.max(0L, now - pauseStartedAt);
        return Math.max(0L, elapsed - pausedNanos);
    }

    private static double transitionOpacity(long elapsed, long total) {
        double enter = smooth(Math.min(1.0, elapsed / (double) Math.min(ENTER_NANOS, total / 4L)));
        if (elapsed >= total) {
            return smooth(Math.max(0.0, 1.0 - (elapsed - total) / (double) EXIT_NANOS));
        }
        return enter;
    }

    private static int alpha(int argb, double alpha) {
        int sourceAlpha = (argb >>> 24) & 0xFF;
        int value = (int) Math.round(sourceAlpha * clamp(alpha, 0.0, 1.0));
        return (value << 24) | (argb & 0x00FFFFFF);
    }

    private static double smooth(double value) {
        double t = clamp(value, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp(double value, double minimum, double maximum) {
        if (Double.isNaN(value)) return minimum;
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static final class Run {
        final long startedAt;
        final long durationMillis;
        final double crossover;
        final double periodMillis;
        final AutomixTransitionCurve curve;

        Run(long startedAt, long durationMillis, double crossover, double periodMillis,
            AutomixTransitionCurve curve) {
            this.startedAt = startedAt;
            this.durationMillis = durationMillis;
            this.crossover = crossover;
            this.periodMillis = periodMillis;
            this.curve = curve;
        }
    }

    private static final class Snapshot {
        final Run run;
        final long elapsed;
        final long total;
        final double opacity;

        Snapshot(Run run, long elapsed, long total, double opacity) {
            this.run = run;
            this.elapsed = elapsed;
            this.total = total;
            this.opacity = opacity;
        }
    }
}

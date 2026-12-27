package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.utils.logging.LogManager;
import com.muoniumplayer.render.skija.GlGlyphWorker;
import com.muoniumplayer.render.skija.GlLyricBatch;

import java.util.List;

/**
 * 3D 世界歌词渲染编排 —— 帧循环、宿主调用契约与逐字绘制流程。
 *
 * <p>与宿主的契约（树侧 WorldBillboard 实现）：</p>
 * <ul>
 *   <li>{@link Host#pushBillboard} 建立相机相对的公告牌平面；</li>
 *   <li>{@link Host#drawPixelText} 提交像素字，{@link Host#drawSmoothGlyph} 分别指定墨色与晕色；</li>
 *   <li>{@link Host#popBillboard()} 还原矩阵。合批和最终提交时机由各树宿主负责。</li>
 * </ul>
 *
 * <p>坐标口径：push 之后画的是「文字像素坐标」，一行字的 y 是
 * 字的<b>顶部</b>（MC 字体口径），平面中心是原点、行高 {@code WorldLyricsState.LINE_H}。</p>
 */
public final class WorldLyricsRenderer {

    /** 与树侧共用的诊断开关。无可见行提示由 traceThrottled 限频。 */
    static final boolean TRACE = Boolean.getBoolean("muonium.debug.worldLyrics");
    private static long lastTraceNanos;

    private WorldLyricsRenderer() {
    }

    /** trace 节流：同一秒内不重复打。 */
    private static boolean traceThrottled() {
        long now = System.nanoTime();
        if (now - lastTraceNanos < 1_000_000_000L) return true;
        lastTraceNanos = now;
        return false;
    }

    /** 同步绘入当前槽的 Skia 表面，返回转换区域。调用结束后不得再使用借来的画布。 */
    @FunctionalInterface
    public interface CanvasDraw {
        HuiguangTrailCanvas.InkBounds draw(io.github.humbleui.skija.Canvas canvas);
    }

    /** 同步消费本行的数值副本。返回 false 时不得已提交几何，共享层会改用完整 Picture。 */
    public interface StrokeHost {
        /** 只在有足够前奏且没有可见行时调用。每次最多推进一项，不得发布画布。 */
        default void prepareTrailStrokes() {}

        boolean drawTrailStrokes(HuiguangTrailCanvas.Strokes strokes, int w, int h,
                                 float planeX, float planeY, float planeW, float planeH, int slot);
    }

    @FunctionalInterface
    public interface BlossomDraw extends CanvasDraw {
        /** 返回值归当前 GPU 行槽所有，随该槽的源表面关闭。 */
        static io.github.humbleui.skija.Surface primeMasks(io.github.humbleui.skija.Surface surface,
                                                           io.github.humbleui.skija.Surface scratch) {
            return BlossomCanvas.MASKS.prime(surface, scratch);
        }
    }

    /** 在原线程立即执行绘制。只有尚未提交世界几何时才能返回 false 或抛出 DrawFailed，允许当帧改用 Picture。 */
    public interface BlossomHost {
        final class DrawFailed extends RuntimeException {
            public DrawFailed(Throwable cause) { super(cause); }
        }

        boolean drawBlossomCanvas(BlossomDraw draw, int w, int h, float planeX, float planeY,
                                  float planeW, float planeH, float alpha, int slot);
    }

    /** 只允许为尚未使用的行槽准备容量，不能提交几何或标记为可复用内容。 */
    public interface BlossomWarmup {
        void prepareBlossomCanvas(int width, int height, int slot);
    }

    /** 仅在当前公告牌矩阵有效时使用。宿主不能确认整个平面在画面外时必须返回 false。 */
    public interface CanvasVisibility {
        boolean outsideCanvas(float x, float y, float width, float height);
    }

    /** 同步写入本帧的顶点缓冲。不可持有按字复用的采样数组。 */
    public interface RibbonHost {
        void ribbon(float[] xs, float[] ys, float dx, float dy, int rgb, float alpha);
    }

    /** 各版本树的 WorldBillboard 实现此契约。 */
    public interface Host {
        /**
         * 公告牌矩阵 push：移到镜头相对坐标 (rx,ry,rz)，
         * 绕 Y 转 -yaw、绕 X 转 pitch，再 scale(-s,-s,s) 翻成文字坐标。
         */
        void pushBillboard(double rx, double ry, double rz,
                           double yawDeg, double pitchDeg, float scale);

        void popBillboard();

        /** 原版像素字一批（y 是字顶；阴影按原版规则拆开单独画）。 */
        void drawPixelText(String text, float x, float y, int argb, boolean shadow);

        /**
         * 像素字和行级辉光模式使用的垫底光晕。宿主必须提供四参数入口，
         * 需要独立纹理槽时再覆写带槽位的入口。
         * @param text      已显现前缀（逐字渐显期间光晕跟着已出的字走）
         * @param widthPx   行宽（设计像素，MC 字体量）
         * @param glowColor 光晕颜色（低 24 位）
         * @param alpha     整行 alpha（进出场乘数）
         */
        void drawGlowBackdrop(String text, float widthPx, int glowColor, float alpha);

        /**
         * 带槽位的行级光晕。26.x 的几何提交是延迟展开的，同一帧可能有多行
         * （活跃行 + 淡出行）同时需要垫光晕 —— 共用一张纹理时后一行的像素会
         * 覆盖先提交 quad 的内容。宿主按 slot 各持一张纹理；即时发射顶点的
         * 实现可以忽略 slot。
         */
        default void drawGlowBackdrop(String text, float widthPx,
                                      int glowColor, float alpha, int slot) {
            drawGlowBackdrop(text, widthPx, glowColor, alpha);
        }

        /** 原版像素字宽。 */
        float pixelWidth(String text);

        /** 原版单字符宽。 */
        float pixelCharWidth(char c);

        /**
         * 平滑字体单字（纹理烘焙档）。(x, y) 是字的顶部；rot/dx/dy/sc 是姿态
         * 四量（0/0/0/1 = 不动），宿主在纹理四边形上实现旋转/位移/缩放；
         * glowMul 是发光强度乘数，包含动效及环境亮度的调制。
         * alpha 是顶点透明度。
         *
         * 简写入口使用白色晕格和传入的墨色，按强度阈值决定是否绘制晕层。
         * 完整入口由渲染层逐字传入以下参数：
         * glowOn 决定是否绘制晕层，关闭时仍画墨格；
         * glowColorRgb 指定晕色，inkRgb 指定墨色。
         * 两者都使用低 24 位颜色。
         */
        default void drawSmoothGlyph(char c, float x, float y, float sizePx,
                                     int rgb, float alpha, float rot, float dx, float dy, float sc,
                                     float glowMul) {
            drawSmoothGlyph(c, x, y, sizePx, rgb, alpha, rot, dx, dy, sc,
                    glowMul, glowMul > 0.02f, 0xFFFFFF, rgb & 0xFFFFFF);
        }

        /** 晕/墨分离的完整入口：晕色与晕开关逐字由渲染层决定（见上）。 */
        void drawSmoothGlyph(char c, float x, float y, float sizePx,
                             int rgb, float alpha, float rot, float dx, float dy, float sc,
                             float glowMul, boolean glowOn, int glowColorRgb, int inkRgb);

        /** 使用描边图集绘制空心装饰字。 */
        default void drawOutlinedGlyph(char c, float x, float y, float sizePx,
                                       int rgb, float alpha, float rot, float dx, float dy, float sc,
                                       float strokeWidthPx) {
        }

        /** 用顶点颜色给字形遮罩着色，绘制色散副本。 */
        default void drawTintedGlyph(char c, float x, float y, float sizePx,
                                     int rgb, float alpha, float rot, float dx, float dy, float sc) {
        }

        /**
         * 绘光拖尾（径迹）：把一条折线画成圆头描边（folia trackLayer 的
         * stroke(width 1.2, round, round) 等价物）。xs/ys 是折线顶点（文字像素
         * 坐标、公告牌平面系），count 为点数；argb 已含整条径迹的透明度；
         * widthPx 是描边宽（设计像素）。
         *
         * <p>宿主可用圆头三角带或预烘彗尾纹理实现；不允许时留空实现
         * （只丢拖尾，不丢字）。宿主收到时仍处于当前 pushBillboard 的矩阵内。</p>
         */
        default void drawTrail(float[] xs, float[] ys, int count,
                               int argb, float widthPx) {
        }

        /**
         * CPU 拖尾上传入口。GPU 不可用或拒绝本帧时，整行四层描边合成一张位图提交。
         *
         * <p>px 为按行连续的直通 ABGR，尺寸为 w×h。planeX、planeY 和宽高使用公告牌设计像素。
         * slot 按可见行提交顺序分配，不固定绑定当前行；同帧不同槽不能相互覆盖。</p>
         * <p>宿主实现：尺寸不变时复用纹理只重传像素；<b>吃下了本帧像素（quad
         * 已提交）返回 true</b>，纹理创建失败/熔断/暂不支持返回 false —— 渲染层
         * 据此降级：连续失败时停用画布通路、退回 {@link #drawTrail} quad 带，
         * 不再每帧白做光栅化。调用时仍处于当前 pushBillboard 的矩阵内。</p>
         */
        default boolean drawTrailCanvas(int[] px, int w, int h,
                                        float planeX, float planeY,
                                        float planeW, float planeH, float alpha,
                                        int slot) {
            return false;
        }

        /** 宿主是否能同步消费 GPU 拖尾录制结果。 */
        default boolean supportsGpuTrailCanvas() {
            return false;
        }

        default boolean supportsSonnetCanvas() {
            return false;
        }

        /** 同步消费商籁场景，目标纹理由宿主持有。 */
        default boolean drawSonnetCanvas(io.github.humbleui.skija.Picture picture, int w, int h,
                                         float x, float y, float width, float height, float alpha) {
            return false;
        }

        default void beginTrailBatch() {
        }

        default void endTrailBatch() {
        }

        /** 用原绘制矩形提交上次成功上传的拖尾纹理，公告牌变换仍跟随当前相机。 */
        default boolean reuseTrailCanvas(int w, int h, float planeX, float planeY,
                                         float planeW, float planeH, float alpha, int slot) {
            return false;
        }

        /** 宿主必须同步使用绘图命令，返回后调用方立即关闭。 */
        default boolean drawGpuTrailCanvas(io.github.humbleui.skija.Picture picture, int w, int h,
                                           float planeX, float planeY, float planeW, float planeH,
                                           float alpha, int slot) {
            return false;
        }

        /**
         * 绘光逐字光晕（folia halos：每字一枚径向渐变柔光点垫在字下）。
         * (cx, cy) 是字心（文字像素坐标、公告牌平面系），sizePx 是光晕正方形
         * 边长（设计像素，folia ≈ fontPx×2.2~3.0），argb 已含整体透明度。
         * 宿主用径向渐变柔光贴图实现；不允许时留空实现（只丢光晕，不丢字）。
         * 调用时仍处于当前 pushBillboard 的矩阵内。
         */
        default void drawHalo(float cx, float cy, float sizePx, int argb) {
        }

        /**
         * 绘光四芒闪点（folia stars）：点亮瞬间的星芒爆闪精灵（四长芒+四短芒），
         * 画在字的<b>上面</b>一层。(cx, cy) 字心附近错落位（文字像素坐标）、
         * sizePx 星芒边长、rotDeg 贴图旋转角（随包络自转，folia star.rotation）、
         * argb 已含整体透明度。宿主用星芒贴图实现；
         * 不允许时留空实现（只丢星芒，不丢字）。调用时仍处于当前 pushBillboard 内。
         */
        default void drawStar(float cx, float cy, float sizePx, float rotDeg, int argb) {
        }

        /**
         * 绘光十字爆闪的一层（folia crossBurst 的竖/横光柱 glow+core、白闪、
         * 冲击环都由宿主用「条纹贴图旋转 0°/90°」+「径向点贴图」组合实现；
         * 本契约按层调用：cx/cy 层中心（文字像素坐标）、width/height 层尺寸
         * （width 沿条纹方向）、rotDeg 条纹旋转角（0=水平条纹、90=竖直条纹）、
         * argb 已含该层的 alpha 与颜色。宿主在 streak 纹理上按 (width, height)
         * 拉伸绘制；不允许时留空实现（只丢爆闪，不丢字）。
         * 调用时仍处于当前 pushBillboard 内。
         */
        default void drawBurstLayer(float cx, float cy, float width, float height,
                                    float rotDeg, int argb) {
        }

        /**
         * 绘光十字爆闪的冲击环（folia bokeh 环）：环心贴图 quad，(cx, cy) 环心、
         * sizePx 环外径（正方形边长）、argb 已含整体透明度。宿主用环形贴图实现；
         * 不允许时留空实现（只丢环，不丢字）。调用时仍处于当前 pushBillboard 内。
         */
        default void drawRing(float cx, float cy, float sizePx, int argb) {
        }

        /**
         * 相机位置的环境亮度，范围 0..1。整帧共用一次采样；默认值表示明亮环境。
         */
        default float worldLightLevel() {
            return 1f;
        }

        /** 平滑字体的单字宽（同字号）。 */
        float smoothCharWidth(char c, float sizePx);
    }

    /** 连续绘制失败熔断阈值；只锁定当前共享渲染样式，不触碰宿主的独立锁。 */
    private static final int MAX_CONSECUTIVE_FAILURES = 60;
    private static int consecutiveFailures;
    private static int lastStyle = -1;
    private static boolean sonnetCanvasFailed;

    /**
     * 每帧入口。连续 {@value #MAX_CONSECUTIVE_FAILURES} 帧失败时暂停当前样式，
     * 切换样式或重新开启世界歌词后可重试。
     */
    public static boolean render(WorldLyricsState state, WorldLyricsState.CameraView camera,
                              WorldLyricsSettings settings, Host host, long nowNanos) {
        int style = (settings.styleModern ? 16 : 0) | (settings.sonnet ? 8 : 0)
                | (settings.huiguang ? 4 : 0) | (settings.cadenza ? 2 : 0) | (settings.wordPop ? 1 : 0);
        if (style != lastStyle) {
            lastStyle = style;
            clearBrokenLatch();
        }
        // 帧边界：重置字形图集的帧内烘焙预算。图集自己认不出帧（曾在内部拿
        // nanoTime 当帧标记，条件恒真、预算从未生效），这里每帧一次是唯一可靠
        // 的重置点 —— 见 LyricGlyphAtlas.beginFrame。
        try {
            if (broken) return false;
            LyricGlyphAtlas.beginFrame();
            renderGuarded(state, camera, settings, host, nowNanos);
            consecutiveFailures = 0;
            return true;
        } catch (Throwable t) {
            if (consecutiveFailures == 0) {
                LogManager.getLogger("MuoniumPlayer/WorldLyrics").warn("3D 歌词渲染失败，本帧跳过", t);
            }
            consecutiveFailures++;
            if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                System.out.println("[MuoniumPlayer/WorldLyrics] 连续 " + consecutiveFailures
                        + " 帧渲染失败，当前样式已停用（切换样式或重新开启 3D 歌词可重试）");
                consecutiveFailures = 0;
                broken = true;
            }
            return false;
        }
    }

    /** 共享编排器的停用旗标，不影响 Bridge 是否继续接收帧。 */
    private static volatile boolean broken;

    /**
     * 用户自恢复口：清掉连续失败锁与停用旗标。Bridge 在「更激进的适配」开关刚被
     * 关掉时调用 —— HUD 阶段的绘制环境与世界阶段不同，可能造成连续失败把这里
     * 锁死；用户关掉开关回到世界阶段路径时应立即恢复，而不是重启游戏。
     */
    public static void clearBrokenLatch() {
        broken = false;
        consecutiveFailures = 0;
        sonnetCanvasFailed = false;
    }

    /** 渲染线程在退出世界、禁用歌词或关闭 Skija 前释放资源。 */
    public static void releaseResources() {
        clearBrokenLatch();
        WorldLyricsState.get().discardPreparedLine();
        BlossomCanvas.release();
        warmMain = warmSecondary = warmCombined = null;
        releaseTrails();
        trailCanvasDisabled = false;
        trailCanvasFailStreak = 0;
        cachedPalette = cachedCoverLut = null;
        LyricGlyphAtlas.cancelPrewarm();
        GpuTextGlow.releaseGlFields();
        RowGlowSprite.close();
        SonnetCanvasRenderer.release();
    }

    private static final long TRAIL_INTERVAL_NANOS = animationIntervalNanos("muonium.lyrics3d.trailFps");

    /** 默认跟随游戏渲染帧。只在用户显式指定正数时限制离屏画布的更新频率。 */
    static long animationIntervalNanos(String property) {
        int fps = Integer.getInteger(property, 0);
        return fps > 0 ? 1_000_000_000L / fps : 0L;
    }

    /** 同一播放时刻可以复用。回拖、跳转与时钟倒退不应等到下个刷新周期。 */
    static boolean reuseAnimationTime(long previousMs, long currentMs, long previousNanos,
                                      long nowNanos, long intervalNanos) {
        if (currentMs == previousMs) return true;
        return intervalNanos > 0 && currentMs > previousMs && currentMs - previousMs < 100
                && nowNanos >= previousNanos && nowNanos - previousNanos < intervalNanos;
    }

    // 缓存只登记成功提交的纹理。位置与尺寸必须来自同一帧，否则网格原点变化会让旧图整块跳动。
    private static final class TrailSlot {
        Host host;
        WorldLyricsState.SpawnedLine owner;
        int fontGeneration;
        long nanos, elapsedMs;
        float alpha;
        int inkRgb, glowMode, glowRgb;
        int[] palette;
        String keywords;
        float x, y, width, height;
        int pixelWidth, pixelHeight;

        void clear() {
            host = null;
            owner = null;
            palette = null;
            keywords = null;
        }

        boolean reuse(Host current, WorldLyricsState.Row row, int index, long now, long elapsed,
                      WorldLyricsSettings settings, int ink) {
            return host == current && owner == row.floating
                    && reuseAnimationTime(elapsedMs, elapsed, nanos, now, TRAIL_INTERVAL_NANOS)
                    && fontGeneration == LyricGlyphAtlas.fontGeneration() && alpha == row.alpha
                    && inkRgb == ink && glowMode == (settings.glowEnabled ? settings.glowColorMode : -1)
                    && glowRgb == settings.glowColorRgb && keywords == settings.keywordColors
                    && palette == (settings.coverColorGradient ? settings.coverPalette() : null)
                    && current.reuseTrailCanvas(pixelWidth, pixelHeight, x, y, width, height, 1f, index);
        }
    }

    private static final TrailSlot[] TRAIL_SLOTS = {new TrailSlot(), new TrailSlot(), new TrailSlot(), new TrailSlot()};

    private static boolean trailCanvasUsed;

    private static void releaseTrails() {
        // 未启用绘光时不触发画布类的原生画笔初始化。
        if (trailCanvasUsed) {
            HuiguangTrailCanvas.close();
            trailCanvasUsed = false;
        }
        for (TrailSlot slot : TRAIL_SLOTS) slot.clear();
        spotRow = null;
        spotLastElapsedMs = Long.MIN_VALUE;
    }

    /** 离开世界后仍由 GUI 心跳回收闲置资源。 */
    public static void releaseIdleResources() {
        long now = System.nanoTime();
        GlLyricBatch.releaseIfIdle(now);
        LyricGlyphAtlas.releaseIfIdle(now);
        RowGlowSprite.releaseIfIdle(now);
        BlossomCanvas.releaseIdle(now);
        GpuTextGlow.releaseIdleGlFields(now);
        SonnetCanvasRenderer.releaseIfIdle(now);
        preparePlaybackWorkers();
        if (GlGlyphWorker.available()) LyricGlyphAtlas.prepareWindow(now);
    }

    /** The HUD can be cached or hidden for the entire intro. Advance worker startup from
     * the empty world pass too, without allocating atlas pages or priming the window GL pipeline. */
    public static void preparePlaybackWorkers() {
        var atlas = LyricGlyphAtlas.host();
        if (atlas != null && WorldLyricsSettings.prepareTrails()) LyricGlyphAtlas.prepareEffectMasks();
        if (atlas != null && WorldLyricsSettings.prepareEffects() && atlas.preparesGpuGlow()) {
            GlGlyphWorker.tick();
        } else GlGlyphWorker.stop();
    }

    private static void renderGuarded(WorldLyricsState state, WorldLyricsState.CameraView camera,
                                      WorldLyricsSettings settings, Host host, long nowNanos) {
        if (broken || !settings.enabled || !WorldLyricsState.hasLyrics() || camera == null || host == null) {
            state.discardPreparedLine();
            LyricGlyphAtlas.cancelPrewarm();
            SonnetCanvasRenderer.release();
            return;
        }
        // 一次取整份快照：分开调 getSnapshot()/positionMsNow() 可能跨切歌边界，
        // 「上一首的 playing」配上「下一首的 position」会把换行判定搅乱。
        com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot snap =
                com.muoniumplayer.core.ncm.music.CloudMusic.getSnapshot();
        renderSnapshot(state, camera, settings, host, nowNanos, snap);
    }

    /** 当前曲目校验后的实际渲染入口，所有行使用同一份播放快照。 */
    static void renderSnapshot(WorldLyricsState state, WorldLyricsState.CameraView camera,
                               WorldLyricsSettings settings, Host host, long nowNanos,
                               com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot snap) {
        WorldLyricsState.Frame frame = state.update(camera, settings, nowNanos,
                snap.playing, snap.positionMs);
        boolean async = snap.playing && settings.styleModern && !settings.sonnet
                && (settings.huiguang || settings.cadenza) && settings.glowEnabled && settings.glowStrength > .02f
                && settings.glowMode() == WorldLyricsState.GLOW_CLASSIC
                && settings.glowTier == TextGlow.GLOW_TIER_ULTRA;
        var atlas = LyricGlyphAtlas.host();
        if (async && atlas != null && atlas.supportsGpuGlow()) GlGlyphWorker.tick();
        if (!settings.blossom || !settings.styleModern) BlossomCanvas.release();
        LyricLine nextFlower = null;
        host.beginTrailBatch();
        try {
            // 商籁有独立的前导和收尾，即使没有活动行也必须先处理完整场景。
            if (renderSonnetCanvas(frame, camera, settings, host, snap, nowNanos)) {
                state.discardPreparedLine();
                LyricGlyphAtlas.cancelPrewarm();
                releaseTrails();
                return;
            }
            LyricLine upcoming = settings.styleModern ? state.upcomingLyric() : null;
            boolean flower = settings.styleModern && settings.blossom && host.supportsGpuTrailCanvas();
            // 前奏或间奏没有可见行时，照常分帧准备即将显示的字。暂停和远期歌词不占用预算。
            boolean early = snap.playing && !settings.sonnet && upcoming != null
                    && upcoming.timestamp > snap.positionMs && upcoming.timestamp - snap.positionMs <= 1800;
            boolean protectEntry = early && async && atlas != null
                    && atlas.supportsInkTint() && atlas.acceptsBorrowedPixels() && GlGlyphWorker.available()
                    && (settings.huiguang && state.deferHuiguangWarmup(snap.positionMs, upcoming, settings)
                        || state.deferSharedGlowWarmup(snap.positionMs, upcoming, settings));
            if (early && (flower || settings.huiguang || settings.cadenza)) {
                if (!protectEntry && !state.deferNextWarmup(snap.positionMs, upcoming.timestamp, flower)) {
                    state.prepareUpcoming(upcoming, settings, host,
                            settings.coverColorGradient ? coverGradientLut(settings.coverPalette()) : null);
                    if (flower) {
                        nextFlower = upcoming;
                        if (!settings.huiguang && !settings.cadenza && host instanceof BlossomWarmup warmup) {
                            state.prepareBlossomCanvas(warmup, frame, upcoming.timestamp - snap.positionMs, nowNanos);
                        }
                    }
                }
            } else state.discardPreparedLine();
            if (flower) {
                upcoming = null;
                early = false;
            }
            if (frame == null || frame.rows.isEmpty()) {
                if (early && settings.huiguang && settings.huiguangTrails && upcoming.timestamp - snap.positionMs > 600
                        && host instanceof StrokeHost strokes) strokes.prepareTrailStrokes();
                if (early) prewarmNextLine(upcoming, settings, inkColor(settings), nightLevel(host),
                        upcoming.timestamp - snap.positionMs, state.upcomingEndMs());
                else LyricGlyphAtlas.cancelPrewarm();
                releaseTrails();
                if (TRACE && !traceThrottled()) {
                    System.out.println("[WorldLyrics/trace] hasLyrics=true 但本帧无行可画"
                            + "（playing=" + snap.playing + " posMs=" + snap.positionMs + "）");
                }
                return;
            }

            // 亮度来自相机而非公告牌。各行及预热用同一套环境和配色，避免换行时重复查世界。
            int inkRgb = inkColor(settings);
            int[] coverLut = settings.coverColorGradient ? coverGradientLut(settings.coverPalette()) : null;
            if (settings.styleModern && (settings.huiguang || settings.cadenza)) {
                LyricGlyphAtlas.protectLines(frame, upcoming, settings, snap.positionMs);
            }
            LyricLine live = async && GlGlyphWorker.available() ? state.justStarted(snap.positionMs) : null;
            float night = 0f;
            int canvasSlot = 0;
            for (int i = 0; i < frame.rows.size(); i++) {
                WorldLyricsState.Row row = frame.rows.get(i);
                if (row.alpha <= 0.01f) continue;
                if (canvasSlot == 0) {
                    night = nightLevel(host);
                    if (live != null) LyricGlyphAtlas.acceptVisible(live, state.activeEndMs(), settings,
                            inkRgb, night, coverLut);
                }
                drawRow(row, settings, host, snap.positionMs, nowNanos, canvasSlot++, inkRgb, coverLut, night);
            }
            boolean anyDrawn = canvasSlot != 0;
            // No intro or a seek can leave the current line only partially warm. Visible draws
            // have first claim on the frame budget. Never steal the next line's short lead.
            boolean deferNext = anyDrawn && upcoming != null
                    && (protectEntry || state.deferNextWarmup(snap.positionMs, upcoming.timestamp, false));
            if (deferNext) {
                if (live != null) LyricGlyphAtlas.finishVisible(live, state.activeEndMs(), settings, inkRgb, night, coverLut);
                if (protectEntry && settings.glowBasis() && live != null && snap.positionMs - live.timestamp >= 40) {
                    String secondary = settings.huiguang && settings.translation != WorldLyricsState.TRANSLATION_OFF
                            ? WorldLyricsState.secondaryText(upcoming) : null;
                    LyricGlyphAtlas.measureAhead(warmText(upcoming.lyric, secondary));
                }
            } else if (live == null || !anyDrawn || early || !LyricGlyphAtlas.finishVisible(live, state.activeEndMs(), settings,
                    inkRgb, night, coverLut)) {
                prewarmNextLine(anyDrawn || early ? upcoming : null,
                        settings, inkRgb, !anyDrawn && early ? nightLevel(host) : night,
                        upcoming != null && snap.playing ? upcoming.timestamp - snap.positionMs : 0, state.upcomingEndMs());
            }
            if (!anyDrawn || !settings.styleModern || !settings.huiguang || !settings.huiguangTrails || settings.sonnet) {
                releaseTrails();
            } else {
                for (int i = canvasSlot; i < TRAIL_SLOTS.length; i++) TRAIL_SLOTS[i].clear();
            }
        } finally {
            host.endTrailBatch();
            // 当前句先交给 GPU，再为下一句提取字形。低帧率和短句按剩余时间增大批次。
            if (nextFlower != null && host.supportsGpuTrailCanvas()) {
                String text = warmText(nextFlower, settings);
                BlossomCanvas.prewarm(text, settings.translationEffects ? text.length() : nextFlower.lyric.length(),
                        nowNanos, nextFlower.timestamp - snap.positionMs);
                if (host instanceof LyricScene scene) BlossomCanvas.MASKS.stage(scene.flowers());
            }
        }
    }

    private static int inkColor(WorldLyricsSettings settings) {
        int[] palette = settings.coverPalette();
        return palette != null ? palette[0] & 0xFFFFFF
                : settings.colorCustom ? settings.colorRgb : WorldLyricsState.TEXT_RGB;
    }

    private static float nightLevel(Host host) {
        float light = Math.max(0f, Math.min(1f, host.worldLightLevel()));
        return Math.round((1f - light) * 4f) / 4f;
    }

    static float ambientGlow(float night) {
        return 0.45f + 0.55f * night;
    }

    private static String warmMain, warmSecondary, warmCombined;

    /** 淡入译文会在同一帧出现整行新字。纯色模式统一分帧预热，逐字布局仍只读原始主行。 */
    static String warmText(LyricLine next, WorldLyricsSettings settings) {
        String text = next == null ? null : next.lyric;
        if (text == null || text.isEmpty() || settings.translation == WorldLyricsState.TRANSLATION_OFF
                || settings.huiguang || settings.cadenza || settings.sonnet
                || (!settings.blossom && settings.coverColorGradient && settings.coverPalette() != null)) return text;
        String secondary = WorldLyricsState.secondaryText(next);
        return warmText(text, secondary);
    }

    static String warmText(String text, String secondary) {
        if (secondary == null || secondary.isBlank() || text.length() + secondary.length() > 512) return text;
        if (text != warmMain || !secondary.equals(warmSecondary)) {
            warmMain = text;
            warmSecondary = secondary;
            warmCombined = text + secondary;
        }
        return warmCombined;
    }

    static void prewarmNextLine(LyricLine next, WorldLyricsSettings settings, int inkRgb, float night, long leadMs,
                                long endMs) {
        String text = warmText(next, settings);
        if (text == null || text.isEmpty()) {
            LyricGlyphAtlas.cancelPrewarm();
            return;
        }
        // 与正式绘制的亮档使用同一环境系数。行级辉光只预热墨格。
        boolean glowOn = settings.glowEnabled && settings.glowStrength > 0.02f
                && settings.glowMode() != WorldLyricsState.GLOW_BLOOM;
        int rgb = glowOn ? resolveGlowColor(settings, inkRgb, 0, 0) : 0;
        LyricGlyphAtlas.prewarmUpcomingCells(text, inkRgb, glowOn,
                settings.glowStrength * ambientGlow(night), settings.glowSpread, rgb, settings.glowTier,
                settings.coverColorGradient ? coverGradientLut(settings.coverPalette()) : null,
                settings, night, next, endMs, leadMs);
    }

    private static boolean renderSonnetCanvas(WorldLyricsState.Frame frame, WorldLyricsState.CameraView camera,
                                              WorldLyricsSettings settings, Host host,
                                              com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot snap,
                                              long nowNanos) {
        if (!settings.sonnet || !settings.styleModern) {
            sonnetCanvasFailed = false;
            SonnetCanvasRenderer.release();
            return false;
        }
        if (sonnetCanvasFailed) return false;
        try {
            return SonnetCanvasRenderer.render(frame, camera, settings, host, snap, nowNanos);
        } catch (RuntimeException | LinkageError failure) {
            sonnetCanvasFailed = true;
            try {
                SonnetCanvasRenderer.release();
            } catch (RuntimeException | LinkageError cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            LogManager.getLogger("MuoniumPlayer/WorldLyrics").warn("商籁 GPU 画布失败，改用逐字商籁（切换样式后可重试）", failure);
            return false;
        }
    }

    static WorldLyricsState.PixelWidthOf smoothMetrics(Host host) {
        return s -> {
            float total = 0f;
            for (int i = 0; i < s.length(); i++) {
                float w = host.smoothCharWidth(s.charAt(i), WorldLyricsState.LYRIC_SIZE);
                total += w > 0f ? w : host.pixelWidth(String.valueOf(s.charAt(i)));
            }
            return total;
        };
    }

    /** 画一句（帧布局 + 逐字形布局的精化版）。canvasSlot 是拖尾画布槽位。 */
    private static void drawRow(WorldLyricsState.Row row, WorldLyricsSettings settings,
                                Host host, long songNowMs, long nowNanos, int canvasSlot,
                                int inkRgb, int[] coverLut, float huiguangNight) {
        // 镜头相对坐标 rx/ry/rz = 世界坐标 − 相机位置。
        // 共享层只减去相机位置。具体矩阵和提交阶段由各树宿主处理，
        // 此处不能再将相机旋转施加到相对坐标上。
        host.pushBillboard(
                row.x - row.camX, row.y - row.camY, row.z - row.camZ,
                row.yawDeg, row.pitchDeg, row.scale);
        try {
            // 渲染风格：现代化（Skija 字形图集 + 烘焙发光）或原版像素字。
            // 只换绘制通道 —— billboard 矩阵、逐字时序、特效数学完全共享。
            boolean smooth = settings.styleModern;
            WorldLyricsState.SpawnedLine f = row.floating;
            // 量宽必须与绘制通道同源：现代档的字形 advance 是烘焙字体的（一个汉字约
            // 10 设计像素），原版档是 MC 像素字体的（一个汉字 9px）。布局若固定用
            // MC 字体量、字却按烘焙 advance 画，相邻字形会叠在一起 —— 量宽跟着风格走。
            WorldLyricsState.PixelWidthOf widthOf = !smooth ? host::pixelWidth
                    : LyricGlyphAtlas.isFunctional() ? WorldLyricsState.smoothMetrics(f, host) : smoothMetrics(host);
            // 文字 PV 动效仅在现代化引擎生效。旧配置多开时按商籁 > 绘光 > 心象解析；
            // 设置界面是互斥单选，新写入不会出现冲突。
            boolean sonnet = settings.sonnet && smooth;
            boolean huiguang = settings.huiguang && smooth && !sonnet;
            boolean cadenza = settings.cadenza && smooth && !huiguang && !sonnet;
            if (smooth && settings.blossom && !huiguang && !sonnet && !cadenza
                    && BlossomCanvas.render(host, row, widthOf, settings, inkRgb, coverLut,
                            huiguangNight, songNowMs, nowNanos, canvasSlot)) return;
            int[] keywordMatch = huiguang && coverLut == null ? matchKeywords(f, settings.keywordColors) : null;
            WorldLyricsState.LyricGlyphs glyphs = WorldLyricsState.buildGlyphsForRender(
                    f, songNowMs, row.alpha, settings.wordPop, !row.active, widthOf,
                    cadenza, huiguang, sonnet, keywordMatch, coverLut);
            if (huiguang) {
                // 十字爆闪提亮的预计算（folia burstLightBoost，叠加封顶 0.45）：
                // 光斑/光晕 alpha 都会吃到它
                float burstBoost = 0f;
                float[] bursts = glyphs.huiguangBursts;
                if (bursts != null && bursts.length > 0) {
                    for (int bi = 0; bi < bursts.length / 4; bi++) {
                        float agePre = (glyphs.huiguangElapsedMs - bursts[bi * 4 + 1]) / 1000f;
                        if (agePre < 0f || agePre > HuiguangMotion.BURST_DURATION_S) continue;
                        burstBoost += HuiguangMotion.burstLightBoost(agePre);
                    }
                    burstBoost = Math.min(0.45f, burstBoost);
                }
                // ---- 追字光斑（folia spots：每句一枚、最底层，仅 active 句）：
                //      位置取排版路径（layout + 整句绕行，不含逐字飞行/呼吸 ——
                //      folia 用 flow spots，光斑始终沿行心线走）+ 对过去 ~0.3s 的
                //      指数平滑（folia 8 样本平均）；尺寸 5×字号、沿行进方向拉长
                //      ×1.6（两枚错位圆近似椭圆）、alpha 0.07、唱后 0.6s 淡出。
                long spotElapsed = glyphs.huiguangElapsedMs;
                // 光斑默认只在主字形上走（截到第一个负相位键）。副行特效开 =
                // 逐字点亮档副行的 appearAt（主行演唱进度的映射轴）单调递增接在
                // 主行之后，光斑唱完主行顺势爬进副行、与扫光同步 —— 放行全部字形。
                // 整行淡入档副行 appearAt 恒 0（会污染窗口端点），恒截断。
                int spotCount = 0;
                int spotCountLimit = glyphs.glyphs.size();
                if (!f.transEffects) {
                    while (spotCount < spotCountLimit
                            && glyphs.glyphs.get(spotCount).k >= 0) spotCount++;
                }
                if (row.active && spotCount > 0 && glyphs.huiguangLayout != null) {
                    float firstA = glyphs.appearAt(0);
                    float lastA = glyphs.appearAt(spotCount - 1);
                    if (spotElapsed >= firstA - 250L && spotElapsed <= lastA + 600L) {
                        int gi = 0;
                        while (gi + 1 < spotCount && glyphs.appearAt(gi + 1) <= spotElapsed) gi++;
                        WorldLyricsState.LyricGlyph a = glyphs.glyphs.get(gi);
                        WorldLyricsState.LyricGlyph b = glyphs.glyphs.get(Math.min(gi + 1, spotCount - 1));
                        float aAt = glyphs.appearAt(gi);
                        float bAt = glyphs.appearAt(Math.min(gi + 1, spotCount - 1));
                        float t = bAt > aAt ? (spotElapsed - aAt) / (bAt - aAt) : 0f;
                        t = Math.max(0f, Math.min(1f, t));
                        // 排版路径坐标（layout 中心 + 整句绕行；不含逐字微动）
                        float wA = widthOf.charWidth(a.c) * layoutScaleOf(glyphs, gi);
                        float wB = widthOf.charWidth(b.c) * layoutScaleOf(glyphs, Math.min(gi + 1, spotCount - 1));
                        float tx = (a.x + wA * 0.5f) + ((b.x + wB * 0.5f) - (a.x + wA * 0.5f)) * t
                                + glyphs.huiguangDriftX;
                        float ty = (a.y + WorldLyricsState.LYRIC_SIZE * 0.5f)
                                + ((b.y + WorldLyricsState.LYRIC_SIZE * 0.5f)
                                        - (a.y + WorldLyricsState.LYRIC_SIZE * 0.5f)) * t
                                + glyphs.huiguangDriftY;
                        // 0.3s 指数平滑（folia resolveSpotX 的 8 样本平均等价）；
                        // 歌曲时间驱动（暂停冻结），seek 大跳直接贴合
                        float dt = Math.max(0f, Math.min(200f, spotElapsed - spotLastElapsedMs));
                        if (spotRow != row.floating || spotElapsed < spotLastElapsedMs - 400L
                                || spotLastElapsedMs == Long.MIN_VALUE) {
                            spotSmoothX = tx;
                            spotSmoothY = ty;
                        } else {
                            float k = 1f - (float) Math.exp(-dt / 120f);
                            spotSmoothX += (tx - spotSmoothX) * k;
                            spotSmoothY += (ty - spotSmoothY) * k;
                        }
                        spotRow = row.floating;
                        spotLastElapsedMs = spotElapsed;
                        // 进出渐变：唱前 0.3s 淡入、唱后 0.6s 淡出（folia 同款）
                        float fadeIn = Math.max(0f, Math.min(1f, (spotElapsed - firstA + 250f) / 300f));
                        float fadeOut = 1f - Math.max(0f, Math.min(1f, (spotElapsed - lastA - 150f) / 600f));
                        float spotA = row.alpha * (0.10f + 0.5f * burstBoost) * fadeIn * fadeOut;
                        if (spotA > 0.008f) {
                            // 光斑跟随发光颜色模式（跟随字色档：光斑跟着当前字走）
                            int aInk = a.ink(inkRgb);
                            int glowColor = settings.glowEnabled
                                    ? resolveGlowColor(settings, aInk, a.keywordRgb, a.rgbOverride)
                                    : aInk;
                            int argb = ((int) (Math.min(1f, spotA) * 255f) << 24) | (glowColor & 0xFFFFFF);
                            // 椭圆 = 两枚错位圆（沿 x 各偏 0.3×半径），等效 ×1.6 拉长
                            float r = WorldLyricsState.LYRIC_SIZE * 2.5f;
                            host.drawHalo(spotSmoothX - r * 0.3f, spotSmoothY, r * 1.15f, argb);
                            host.drawHalo(spotSmoothX + r * 0.3f, spotSmoothY, r * 1.15f, argb);
                        }
                    }
                }
                // ---- 十字爆闪（folia crossBurst 完整版）：句身触发表 + 包络求值，
                //      白闪/竖光柱/横光柱/冲击环五层全画；同时累计光场提亮（folia
                //      burstLightBoost，叠加封顶 0.45），加到追字光斑与逐字光晕的
                //      alpha 上 —— 一串十字连炸时整句呼吸式增亮。
                if (bursts != null && bursts.length > 0) {
                    BURST_POSE[0] = 0f;
                    for (int bi = 0; bi < bursts.length / 4; bi++) {
                        int charIdx = (int) bursts[bi * 4];
                        float ageS = (glyphs.huiguangElapsedMs - bursts[bi * 4 + 1]) / 1000f;
                        if (ageS < 0f || ageS > HuiguangMotion.BURST_DURATION_S) continue;
                        if (charIdx >= glyphs.glyphs.size()) continue;
                        WorldLyricsState.LyricGlyph anchor = glyphs.glyphs.get(charIdx);
                        float anchorW = widthOf.charWidth(anchor.c);
                        float length = WorldLyricsState.LYRIC_SIZE * bursts[bi * 4 + 2]
                                * layoutScaleOf(glyphs, charIdx);
                        // anchor.x/y 已含 orbit+breath+崩解（buildGlyphs 加过）——
                        // 这里不能再加 huiguangDrift（否则 orbit 双加，十字绕字漂移）
                        float bx = anchor.x + anchorW * 0.5f;
                        float by = anchor.y + WorldLyricsState.LYRIC_SIZE * 0.5f
                                + bursts[bi * 4 + 3] * WorldLyricsState.LYRIC_SIZE;
                        HuiguangMotion.burstPose(ageS, length, BURST_POSE);
                        float env = BURST_POSE[0];
                        if (env < 0.01f) continue;
                        int anchorInk = anchor.ink(inkRgb);
                        int glowColor = settings.glowEnabled
                                ? resolveGlowColor(settings, anchorInk, anchor.keywordRgb, anchor.rgbOverride)
                                : anchorInk;
                        // 关键字字的爆闪染色（folia keywordBurstColor 0.7 权重）
                        int burstBase = glowColor & 0xFFFFFF;
                        if (anchor.keywordRgb != 0 && anchor.rgbOverride == 0) {
                            burstBase = keywordLight(burstBase, anchor.keywordRgb, 0.7f);
                        }
                        int glowTint = HuiguangMotion.dimRgb(burstBase, 1.1f);
                        int coreTint = mixRgb(glowTint, 0xFFFFFF, 0.75f);
                        int layerA = (int) (255f * Math.min(1f, row.alpha));
                        // 竖光柱（glow + core）：交点系原点在光柱 0.42L 上段（拉丁十字）
                        float colX = bx;
                        float colY = by - length * 0.2f;
                        if (BURST_POSE[1] > 0.5f) {
                            host.drawBurstLayer(colX, colY, BURST_POSE[1],
                                    Math.max(1f, length * 0.10f * BURST_POSE[6]),
                                    90f, (int) (layerA * 0.6f * env) << 24 | (glowTint & 0xFFFFFF));
                            host.drawBurstLayer(colX, colY, BURST_POSE[1],
                                    Math.max(1f, length * 0.02f * BURST_POSE[6]),
                                    90f, (int) (layerA * 1f * env) << 24 | (coreTint & 0xFFFFFF));
                        }
                        // 横光条（glow + core）：交点在光柱上段
                        float rowY = by - length * 0.42f;
                        if (BURST_POSE[2] > 0.5f) {
                            // 横条还有 30ms 的二段淡入（邻行槽位间隙的观感保护）
                            float hFade = Math.max(0f, Math.min(1f, (ageS - 0.02f) / 0.03f));
                            host.drawBurstLayer(bx, rowY, BURST_POSE[2],
                                    Math.max(1f, length * 0.09f * BURST_POSE[6]),
                                    0f, (int) (layerA * 0.55f * env * hFade) << 24 | (glowTint & 0xFFFFFF));
                            host.drawBurstLayer(bx, rowY, BURST_POSE[2],
                                    Math.max(1f, length * 0.018f * BURST_POSE[6]),
                                    0f, (int) (layerA * 0.95f * env * hFade) << 24 | (coreTint & 0xFFFFFF));
                        }
                        // 白闪（点贴图）
                        float flashA = (float) Math.exp(-ageS / 0.07f);
                        if (flashA > 0.03f) {
                            host.drawHalo(bx, rowY, BURST_POSE[3],
                                    (int) (layerA * flashA) << 24 | (coreTint & 0xFFFFFF));
                        }
                        // 冲击环（folia bokeh 环：真环贴图，扩散时 alpha 反比消失）
                        if (BURST_POSE[5] > 0.02f) {
                            host.drawRing(bx, rowY, BURST_POSE[4],
                                    (int) (layerA * BURST_POSE[5]) << 24 | (glowTint & 0xFFFFFF));
                        }
                    }
                }
                // 新画布与复用画布都在逐字光晕之后、文字之前提交，保持混合次序。
                for (int gi = 0; gi < glyphs.glyphs.size(); gi++) {
                    WorldLyricsState.LyricGlyph g = glyphs.glyphs.get(gi);
                    float haloA = Math.min(1f, g.alpha)
                            * g.huiguangLit * (0.10f + 0.12f * g.huiguangFlash)
                            + Math.min(1f, g.alpha) * burstBoost * 0.3f;
                    if (haloA > 0.012f) {
                        float w = widthOf.charWidth(g.c);
                        float haloSize = WorldLyricsState.LYRIC_SIZE
                                * (1.7f + 0.5f * g.huiguangLit + 0.4f * g.huiguangFlash);
                        int gInk = g.ink(inkRgb);
                        int glowColor = settings.glowEnabled
                                ? resolveGlowColor(settings, gInk, g.keywordRgb, g.rgbOverride)
                                : gInk;
                        int argb = ((int) (Math.min(1f, haloA) * 255f) << 24) | (glowColor & 0xFFFFFF);
                        host.drawHalo(g.x + w * 0.5f, g.y + WorldLyricsState.LYRIC_SIZE * 0.5f,
                                haloSize, argb);
                    }
                }
                drawTrails(host, row, glyphs, widthOf, settings, inkRgb, nowNanos, canvasSlot);
            }
            // ---- 行级光晕垫底 ----
            // 两种发光形态共用「已显现前缀」的收集：
            //   * 经典形态只在原版像素字样式下画（现代样式已有逐字晕格，行级会重复）；
            //   * 辉光形态两种样式都画 —— 它就是现代样式缺的那层大范围柔光，
            //     且逐字晕格已在下面被抑制，不会有第二套叠上来。
            boolean bloomGlow = settings.glowMode() == WorldLyricsState.GLOW_BLOOM;
            // 直绘场景以实际发光几何生成局部 HDR 辉光，不再预先烘焙整行文字前缀。
            boolean wantBackdrop = !(host instanceof LyricScene) && settings.glowEnabled && settings.glowStrength > 0.02f
                    && glyphs.glyphs.size() > 0 && (bloomGlow || !smooth);
            if (wantBackdrop) {
                float right = updateBackdropPrefix(f, glyphs.glyphs, widthOf);
                if (!f.backdropText.isEmpty()) {
                    // 行级晕跟随发光颜色模式；跟随字色档用行首字的墨色派生
                    // （无关键字/渐变的像素档够用）。
                    // 行级垫底同样吃白天过曝抑制（白天 0.45 倍、夜晚全量）——
                    // 它是辉光形态下唯一的晕层，不吃调制白天整团白得更狠。
                    int backdropInk = glyphs.glyphs.get(0).ink(inkRgb);
                    host.drawGlowBackdrop(f.backdropText, right,
                            resolveGlowColor(settings, backdropInk,
                                    glyphs.glyphs.get(0).keywordRgb,
                                    glyphs.glyphs.get(0).rgbOverride) & 0xFFFFFF,
                            row.alpha * ambientGlow(huiguangNight), canvasSlot);
                }
            }
            for (int gi = 0; gi < glyphs.glyphs.size(); gi++) {
                WorldLyricsState.LyricGlyph g = glyphs.glyphs.get(gi);
                // g.pop 恒生效的弹性缩放（入场飞入回弹 / word pop 回弹 / 出场收拢），
                // 宿主绕字中心应用 —— withWiggle 的 pop 通路。
                if (smooth) {
                    // 心象保留唱到时提亮，开启渐变时不再用固定块色覆盖封面。
                    int rgb = g.ink(inkRgb);
                    float glowMul = cadenza && g.tokenRgb != 0 ? CadenzaMotion.glowMultiplier(g.tokenActive) : 1f;
                    if (g.tokenRgb != 0) {
                        if (!g.gradient) rgb = g.tokenRgb & 0xFFFFFF;
                        if (g.tokenActive) rgb = CadenzaMotion.brighten(rgb, CadenzaMotion.ACTIVE_BRIGHTEN);
                    }
                    // 本字晕层颜色：跟随字色档 = 字墨色提亮（晕比墨亮一档，光从字里
                    // 长出来）；自定义色板档 = 设置色原样。晕开关 = 发光总开关 && 强度>0
                    // && glowMul 未被压到近零（心象未唱块 0.35 仍有晕，0 就没有）。
                    // 辉光形态下行级金字塔接管发光，逐字晕格关掉 —— 两套叠在一起会
                    // 变成「亮环裹着一团柔光」，两种观感互相污染。
                    boolean glowOn = !bloomGlow && settings.glowEnabled
                            && settings.glowStrength > 0.02f
                            && glowMul > 0.02f;
                    int glowColor = glowOn
                            ? resolveGlowColor(settings, rgb, g.keywordRgb, g.rgbOverride)
                            : 0;
                    // 白天过曝抑制：加色晕在亮天空上把亮度加到饱和（整团白）。
                    // 夜色系数从 0 到 1 按 0.25 量化，调制晕能量 ——
                    // 白天 0.45 倍收敛、夜晚全量，黄昏/黎明随档平滑。
                    // 放在心象分档之后：任何分支定下的基础能量统一吃环境调制。
                    glowMul *= ambientGlow(huiguangNight);
                    if (huiguang) {
                        // ---- 卡拉OK双色：冷暗档 / 暖亮档两张烘焙格，顶点 alpha 交叉淡化
                        //      （folia tint 混色的 alpha 通道等价物）。每字恰好两格 ——
                        //      早期按点亮进度量化 9 档墨色，一次换句要烘几十格、烘焙
                        //      预算撑不住时肉眼可见地退回原版像素字，已废弃。
                        //      冷暗档随环境光调制：白天暗墨（亮背景靠暗度对比），
                        //      夜晚自发光冰蓝（暗背景靠亮度对比）—— 夜色系数取五个值，
                        //      黄昏/黎明平滑过渡且图集缓存键不抖动。
                        float lit = g.huiguangLit;
                        // 回拖至淡出句起点之前，旧句不再参与未唱压暗。
                        if (glyphs.huiguangElapsedMs < 0f) lit = 1f;
                        // 翻译副行（k<0）：特效开 = 走自身 lit（卡拉OK扫光爬进副行，
                        // 与主行同步推进，扫光经过就是暖白满亮）；关 = 恒走暗档
                        //（原克制语义：副行只叙事不参与点亮）。
                        if (g.k < 0 && !f.transEffects) lit = 0f;
                        // 关键字着色（folia keywordLight）：点亮后字身按 0.6 混入
                        // 关键字色相（先拉满亮度只取色相，再归一回光色亮度），保证
                        // 「仍是发光体」
                        int full = rgb;
                        // 渐变时色相已由封面决定，关键字不再叠加染色。
                        if (g.keywordRgb != 0 && !g.gradient) {
                            full = keywordLight(full, g.keywordRgb, 0.6f);
                        }
                        // folia「未点亮的字保持冷色」：暗档从未混色 inkRgb 派生，
                        // 只有亮档走关键字混色 —— 未唱关键字字不带淡色相
                        int dim = huiguangUnlitInk(rgb, huiguangNight);
                        // 翻译副行特效关时豁免「未唱压暗」（UNLIT_DIM 0.45 会把
                        // 副行压成看不清，用户实测）：只取夜色冰蓝成分保色调对比。
                        // 特效开时走正常暗档 —— 扫光经过前是未唱冷色，语义完整。
                        if (g.k < 0 && !f.transEffects) {
                            dim = translationInk(rgb, huiguangNight);
                        }
                        if (lit < 0.999f) {
                            float da = Math.min(1f, g.alpha * (1f + 0.45f * huiguangNight)) * (1f - lit);
                            if (da > 0.02f) {
                                // 未唱字的发光档压到近零：冷暗档不发光（未唱=不发光），
                                // 只在夜晚保留极低的环境晕（冰蓝靠亮度对比即可）
                                host.drawSmoothGlyph(g.c, g.x, g.y, WorldLyricsState.LYRIC_SIZE,
                                        dim, da, g.rot, g.dx, g.dy, g.pop, 0.06f * huiguangNight,
                                        glowOn && huiguangNight > 0.01f, glowColor, dim);
                            }
                        }
                        if (lit > 0.001f) {
                            float fa = g.alpha * lit;
                            if (fa > 0.02f) {
                                // 飞行白化（folia hot 色 += flying×0.25 的等价物）：
                                // 飞行中的字提高发光烘焙乘数，像带电粒子。
                                // 亮档晕色重新解析：full 是「关键字混色后的墨色」，
                                // 跟随字色档的晕要跟着它走。
                                // 同样吃白天过曝抑制（与暗档同一环境调制口径）。
                                float glow = (1f + (g.flyingWhite ? 0.25f : 0f))
                                        * ambientGlow(huiguangNight);
                                boolean on = glowOn && glowMul > 0.02f;
                                int litGlow = !on ? 0 : full == rgb ? glowColor
                                        : resolveGlowColor(settings, full, g.keywordRgb, g.rgbOverride);
                                host.drawSmoothGlyph(g.c, g.x, g.y, WorldLyricsState.LYRIC_SIZE,
                                        full, fa, g.rot, g.dx, g.dy, g.pop, glow, on, litGlow,
                                        full);
                            }
                        }
                        // ---- 四芒闪点（folia stars 一比一校准）：逐字大小差
                        //      0.65~1.35 字号 ×(0.8+0.5flash)、静态转角 ±0.25rad +
                        //      随包络旋转（熄得越快转得越多）、位置上偏（多在字上半）。
                        if (g.huiguangFlash > 0.02f) {
                            float jitter = WorldLyricsState.seededJitter(g.k, 0L, 71, glyphs.seed);
                            float u = jitter * 0.5f + 0.5f;
                            float starBase = 0.65f + u * 0.7f;
                            float starSize = WorldLyricsState.LYRIC_SIZE * starBase
                                    * (0.8f + 0.5f * g.huiguangFlash);
                            float rotDeg = (float) Math.toDegrees(
                                    WorldLyricsState.seededJitter(g.k, 0L, 85, glyphs.seed) * 0.25f)
                                    * (1f + (1f - g.huiguangFlash) * 0.6f);
                            float cx = g.x + WorldLyricsState.LYRIC_SIZE * 0.5f
                                    + jitter * 0.22f * WorldLyricsState.LYRIC_SIZE;
                            float u2 = WorldLyricsState.seededJitter(g.k, 0L, 71, glyphs.seed + 1) * 0.5f + 0.5f;
                            float cy = g.y + WorldLyricsState.LYRIC_SIZE * 0.5f
                                    + (-0.62f + (float) Math.pow(u2, 1.4f) * 0.9f) * WorldLyricsState.LYRIC_SIZE;
                            int starGlow = glowOn ? glowColor : settings.glowEnabled
                                    ? resolveGlowColor(settings, rgb, g.keywordRgb, g.rgbOverride) : rgb;
                            int argb = ((int) (Math.min(1f, row.alpha * g.huiguangFlash * 0.55f) * 255f) << 24)
                                    | (starGlow & 0xFFFFFF);
                            host.drawStar(cx, cy, starSize, rotDeg, argb);
                        }
                        continue;
                    }
                    if (sonnet) {
                        if (!g.gradient && g.sonnetHero && g.sonnetActive) {
                            rgb = CadenzaMotion.brighten(rgb, 0.18);
                        }
                        float sonnetGlowMul = glowMul * g.sonnetGlow;
                        boolean sonnetGlowOn = glowOn && sonnetGlowMul > 0.02f;
                        int sonnetGlowColor = sonnetGlowOn
                                ? resolveGlowColor(settings, rgb, g.keywordRgb, g.rgbOverride)
                                : 0;
                        int sonnetAccent = mixRgb(rgb, 0x8DEBFF, 0.52f) & 0xFFFFFF;
                        float centerX = g.x + widthOf.charWidth(g.c)
                                * g.pop * 0.5f;
                        float centerY = g.y + WorldLyricsState.LYRIC_SIZE * g.pop * 0.5f;

                        if (settings.sonnetGlyphEffects) {
                            if (g.sonnetHero) {
                                drawSonnetHeroOutline(host, g, sonnetAccent);
                            }
                            drawSonnetChromaticFringe(host, g, rgb);
                        }

                        if (settings.sonnetDecorations && g.sonnetDecorationOwner
                                && g.sonnetGuideAlpha > 0.02f && g.sonnetGuideProgress > 0.01f) {
                            drawSonnetDecorations(host, g, sonnetAccent);
                        }

                        // Text-only kinetic streak and afterimage; no scene or background pass.
                        if (g.sonnetTrailOwner && g.sonnetTrailAlpha > 0.02f) {
                            TRAIL_XS[0] = centerX + g.dx;
                            TRAIL_YS[0] = centerY + g.dy;
                            TRAIL_XS[1] = centerX + g.dx + g.sonnetEchoDx;
                            TRAIL_YS[1] = centerY + g.dy + g.sonnetEchoDy;
                            int trailArgb = ((int) (Math.min(1f,
                                    g.alpha * g.sonnetTrailAlpha * 0.75f) * 255f) << 24)
                                    | sonnetAccent;
                            host.drawTrail(TRAIL_XS, TRAIL_YS, 2, trailArgb,
                                    WorldLyricsState.LYRIC_SIZE * 0.12f);
                        }
                        if (g.sonnetEchoAlpha > 0.02f) {
                            if (settings.sonnetGlyphEffects && g.sonnetSemiHero) {
                                drawSonnetHollowEchoes(host, g, sonnetAccent);
                            } else {
                                host.drawSmoothGlyph(g.c, g.x, g.y, WorldLyricsState.LYRIC_SIZE,
                                        sonnetAccent, g.alpha * g.sonnetEchoAlpha,
                                        g.rot, g.dx + g.sonnetEchoDx, g.dy + g.sonnetEchoDy,
                                        g.pop * 0.98f, sonnetGlowMul * 0.28f,
                                        false, 0, sonnetAccent);
                            }
                        }
                        if (g.sonnetTrailOwner && g.sonnetSpark > 0.02f) {
                            float starSize = WorldLyricsState.LYRIC_SIZE
                                    * (0.68f + 0.52f * g.sonnetSpark);
                            int starArgb = ((int) (Math.min(1f,
                                    row.alpha * g.sonnetSpark * 0.62f) * 255f) << 24)
                                    | 0xFFFFFF;
                            host.drawStar(centerX + g.dx, centerY + g.dy, starSize,
                                    g.rot + g.k * 17f, starArgb);
                        }
                        host.drawSmoothGlyph(g.c, g.x, g.y, WorldLyricsState.LYRIC_SIZE,
                                rgb, g.alpha, g.rot, g.dx, g.dy, g.pop, sonnetGlowMul,
                                sonnetGlowOn, sonnetGlowColor,
                                rgb & 0xFFFFFF);
                        continue;
                    }
                    host.drawSmoothGlyph(g.c, g.x, g.y, WorldLyricsState.LYRIC_SIZE,
                            rgb, g.alpha, g.rot, g.dx, g.dy, g.pop, glowMul,
                            glowOn && glowMul > 0.02f, glowColor,
                            rgb & 0xFFFFFF);
                } else {
                    int pxRgb = g.ink(inkRgb);
                    int argb = ((int) (g.alpha * 255f) << 24) | pxRgb;
                    // 阴影由宿主按原版规则拆开画（原版 pixelText 的做法）
                    host.drawPixelText(String.valueOf(g.c), g.x, g.y, argb, true);
                }
            }
        } finally {
            host.popBillboard();
        }
    }

    /** 每帧复核显现、间隙与右缘；只有内容变化才分配字符串，不借用可变的字形 scratch。 */
    static float updateBackdropPrefix(WorldLyricsState.SpawnedLine line, List<WorldLyricsState.LyricGlyph> glyphs,
                                      WorldLyricsState.PixelWidthOf metrics) {
        String previous = line.backdropText;
        StringBuilder changed = null;
        float right = 0;
        int count = 0;
        for (int i = 0; i < glyphs.size(); i++) {
            WorldLyricsState.LyricGlyph glyph = glyphs.get(i);
            if (glyph.alpha <= .02f) continue;
            if (count > 0 && glyph.x > right + .5f) break;
            if (changed == null && (count >= previous.length() || previous.charAt(count) != glyph.c)) {
                changed = new StringBuilder(glyphs.size()).append(previous, 0, count);
            }
            if (changed != null) changed.append(glyph.c);
            right = glyph.x + metrics.charWidth(glyph.c);
            count++;
        }
        if (changed != null) line.backdropText = changed.toString();
        else if (count < previous.length()) line.backdropText = previous.substring(0, count);
        return right;
    }

    /** 只给有可见笔画的行分配画布。复用时连包围盒和轨迹都不必重算。 */
    static void drawTrails(Host host, WorldLyricsState.Row row, WorldLyricsState.LyricGlyphs glyphs,
                           WorldLyricsState.PixelWidthOf metrics, WorldLyricsSettings settings,
                           int inkRgb, long nowNanos, int canvasSlot) {
        if (!settings.huiguangTrails) return;
        long elapsed = glyphs.huiguangElapsedMs;
        TrailSlot slot = canvasSlot >= 0 && canvasSlot < TRAIL_SLOTS.length ? TRAIL_SLOTS[canvasSlot] : null;
        if (elapsed <= 0 || elapsed > HuiguangMotion.ENTRY_WINDOW_MS + HuiguangMotion.TRACK_TIME_S * 1000f
                || glyphs.huiguangFlights.isEmpty()) {
            if (slot != null) slot.clear();
            return;
        }
        RibbonHost direct = host instanceof RibbonHost sink ? sink : null;
        if (slot != null && direct == null) {
            if (!trailCanvasDisabled && slot.reuse(host, row, canvasSlot, nowNanos, elapsed, settings, inkRgb)) return;
            // 本轮可能没有有效笔画或上传失败，不能继续引用之前的纹理。
            slot.clear();
            if (!trailCanvasDisabled && row.alpha * HuiguangMotion.TRAIL_ALPHA <= .01f) return;
        }

        boolean attempted = false, canvas = false, gpu = false;
        HuiguangTrailCanvas.Strokes strokes = null;
        int count = HuiguangMotion.TRACK_SAMPLES + 1;
        float fontPx = WorldLyricsState.LYRIC_SIZE;
        TRAIL_SAMPLES.prepare(elapsed, HuiguangMotion.ENTRY_WINDOW_MS);
        for (int gi = 0; gi < glyphs.huiguangFlights.size(); gi++) {
            HuiguangMotion.Flight flight = glyphs.huiguangFlights.get(gi);
            if (!TRAIL_SAMPLES.moving(flight)) continue;
            float strength = TRAIL_SAMPLES.sample(flight, fontPx, TRAIL_XS, TRAIL_YS);
            if (strength <= HuiguangMotion.TRAIL_MIN_STRENGTH) continue;
            float alpha = Math.min(1f, row.alpha * HuiguangMotion.TRAIL_ALPHA * strength);
            if (direct == null && !attempted && !trailCanvasDisabled && slot != null) {
                if (alpha <= 0.01f) continue;
                attempted = true;
                if (fitTrailCanvas(slot, glyphs, metrics)) {
                    if (host instanceof CanvasVisibility view
                            && view.outsideCanvas(slot.x, slot.y, slot.width, slot.height)) return;
                    trailCanvasUsed = true;
                    boolean accelerated = host.supportsGpuTrailCanvas();
                    if (accelerated && host instanceof StrokeHost) {
                        strokes = HuiguangTrailCanvas.beginStrokes(slot.width, slot.height, slot.x, slot.y,
                                glyphs.huiguangFlights.size());
                    }
                    gpu = strokes != null || accelerated && HuiguangTrailCanvas.beginRecording(
                            slot.width, slot.height, slot.x, slot.y);
                    canvas = gpu || HuiguangTrailCanvas.begin(slot.width, slot.height, slot.x, slot.y);
                }
            }
            WorldLyricsState.LyricGlyph glyph = glyphs.glyphs.get(gi);
            float dx = glyph.trailShiftX, dy = glyph.trailShiftY;
            // The main line already evaluated this motion. Translation has a separate flight.
            if (glyph.k < 0) {
                HuiguangMotion.glyphBreathInto(elapsed / 1000f, fontPx, flight.wobblePhase, TRAIL_BREATH);
                dx = glyphs.huiguangDriftX + TRAIL_BREATH[0];
                dy = glyphs.huiguangDriftY + TRAIL_BREATH[1];
            }
            int ink = glyph.ink(inkRgb);
            int base = settings.glowEnabled ? resolveGlowColor(settings, ink, glyph.keywordRgb, glyph.rgbOverride) : ink;
            int rgb = HuiguangMotion.dimRgb(base, 1.3f);
            if (direct != null) {
                direct.ribbon(TRAIL_XS, TRAIL_YS, dx, dy, rgb, alpha);
                continue;
            }
            if (strokes != null) {
                HuiguangTrailCanvas.appendStroke(TRAIL_XS, TRAIL_YS, dx, dy, rgb, alpha);
                continue;
            }
            for (int i = 0; i < count; i++) {
                TRAIL_XS[i] += dx;
                TRAIL_YS[i] += dy;
            }
            if (canvas) {
                HuiguangTrailCanvas.strokeTrail(TRAIL_XS, TRAIL_YS, count, rgb, alpha, fontPx);
            } else {
                host.drawTrail(TRAIL_XS, TRAIL_YS, count, ((int) (alpha * 255f) << 24) | rgb, fontPx * 0.18f);
            }
        }
        if (!canvas) return;
        boolean accepted = strokes != null && ((StrokeHost) host).drawTrailStrokes(strokes, slot.pixelWidth,
                slot.pixelHeight, slot.x, slot.y, slot.width, slot.height, canvasSlot);
        if (!accepted) {
            try (io.github.humbleui.skija.Picture picture = strokes != null ? strokes.fallbackPicture()
                    : gpu ? HuiguangTrailCanvas.finishRecording() : null) {
                accepted = presentTrailCanvas(host, picture, canvasSlot);
            }
        }
        if (accepted) {
            slot.host = host;
            slot.owner = row.floating;
            slot.fontGeneration = LyricGlyphAtlas.fontGeneration();
            slot.alpha = row.alpha;
            slot.inkRgb = inkRgb;
            slot.glowMode = settings.glowEnabled ? settings.glowColorMode : -1;
            slot.glowRgb = settings.glowColorRgb;
            slot.keywords = settings.keywordColors;
            slot.palette = settings.coverColorGradient ? settings.coverPalette() : null;
            slot.nanos = nowNanos;
            slot.elapsedMs = elapsed;
            trailCanvasFailStreak = 0;
        } else if (++trailCanvasFailStreak >= 30) {
            trailCanvasDisabled = true;
            trailCanvasFailStreak = 0;
            if (TRACE) System.out.println("[WorldLyrics/trace] 拖尾画布连续上屏失败，改用逐字带状几何");
        }
    }

    /** 字框、起点及两个贝塞尔控制点共同定界，预留描边和微动的外扩空间。 */
    private static boolean fitTrailCanvas(TrailSlot slot, WorldLyricsState.LyricGlyphs glyphs,
                                          WorldLyricsState.PixelWidthOf metrics) {
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 0; i < glyphs.glyphs.size(); i++) {
            WorldLyricsState.LyricGlyph g = glyphs.glyphs.get(i);
            minX = Math.min(minX, g.x);
            minY = Math.min(minY, g.y);
            maxX = Math.max(maxX, g.x + metrics.charWidth(g.c));
            maxY = Math.max(maxY, g.y + WorldLyricsState.LYRIC_SIZE);
            HuiguangMotion.Flight f = glyphs.huiguangFlights.get(i);
            if (f == null || !f.valid) continue;
            minX = Math.min(minX, Math.min(f.fromX, Math.min(f.c1x, f.c2x)));
            minY = Math.min(minY, Math.min(f.fromY, Math.min(f.c1y, f.c2y)));
            maxX = Math.max(maxX, Math.max(f.fromX, Math.max(f.c1x, f.c2x)));
            maxY = Math.max(maxY, Math.max(f.fromY, Math.max(f.c1y, f.c2y)));
        }
        float pad = WorldLyricsState.LYRIC_SIZE * 2f;
        slot.x = (float) Math.floor((minX - pad) / 8f) * 8f;
        slot.y = (float) Math.floor((minY - pad) / 8f) * 8f;
        slot.width = (float) Math.ceil((maxX + pad - slot.x) / 8f) * 8f;
        slot.height = (float) Math.ceil((maxY + pad - slot.y) / 8f) * 8f;
        float ss = HuiguangTrailCanvas.superSample();
        slot.pixelWidth = (int) Math.ceil(slot.width * ss);
        slot.pixelHeight = (int) Math.ceil(slot.height * ss);
        return slot.pixelWidth > 0 && slot.pixelHeight > 0 && slot.pixelWidth <= 1600 && slot.pixelHeight <= 1600;
    }

    /** GPU 拒绝时，同帧将同一份绘图命令回放到 CPU 位图。 */
    static boolean presentTrailCanvas(Host host, io.github.humbleui.skija.Picture picture, int slot) {
        int width = HuiguangTrailCanvas.canvasWidth();
        int height = HuiguangTrailCanvas.canvasHeight();
        if (picture != null) {
            try {
                if (host.drawGpuTrailCanvas(picture, width, height,
                        HuiguangTrailCanvas.offX(), HuiguangTrailCanvas.offY(),
                        HuiguangTrailCanvas.planeW(), HuiguangTrailCanvas.planeH(), 1f, slot)) return true;
            } catch (Throwable failure) {
                // 仅 GPU 加速失败，本帧仍可回放原始命令。
            }
            if (!HuiguangTrailCanvas.rasterize(picture)) return false;
        }
        int[] pixels = HuiguangTrailCanvas.readPixelsAbgr();
        return pixels != null && host.drawTrailCanvas(pixels, width, height,
                HuiguangTrailCanvas.offX(), HuiguangTrailCanvas.offY(),
                HuiguangTrailCanvas.planeW(), HuiguangTrailCanvas.planeH(), 1f, slot);
    }

    /** Split lines（拆句已由解析层实现，这里保留入口给渲染层开关用）。 */
    public static List<LyricLine> split(LyricLine line, boolean enabled) {
        return SplitLines.split(line, enabled);
    }

    // ==================== 绘光（Huiguang）渲染辅助 ====================

    /** 径迹折线的采样缓冲（TRACK_SAMPLES+1 点；渲染线程单线程使用）。 */
    private static final HuiguangMotion.TrailSamples TRAIL_SAMPLES = new HuiguangMotion.TrailSamples();
    private static final float[] TRAIL_XS = new float[HuiguangMotion.TRACK_SAMPLES + 1];
    /** 逐字呼吸的复用输出（glyphBreathInto；渲染线程单线程）。 */
    private static final float[] TRAIL_BREATH = new float[2];
    private static final float[] TRAIL_YS = new float[HuiguangMotion.TRACK_SAMPLES + 1];

    /** 未唱字夜晚档的冰蓝色（月光霜感，暗背景上自发光可读）。 */
    private static final int HUIGUANG_ICE_RGB = 0xA9D6F2;

    /** 十字爆闪包络缓冲（burstPose 输出 7 分量；渲染线程单线程）。 */
    private static final float[] BURST_POSE = new float[7];

    // 追字光斑的指数平滑状态（渲染线程单线程；按句身份切换、暂停冻结）
    private static WorldLyricsState.SpawnedLine spotRow;
    private static long spotLastElapsedMs = Long.MIN_VALUE;
    private static float spotSmoothX, spotSmoothY;

    // 拖尾画布通路的降级状态（渲染线程单线程）：宿主未实现/熔断时连续
    // 上屏失败达阈值即停用画布通路，退回 quad 带并省掉每帧光栅化
    private static boolean trailCanvasDisabled;
    private static int trailCanvasFailStreak;

    /** 绘光排版第 gi 个非空白字符的词级字号倍率（layout 数组 4 步长的第 4 通道）。 */
    private static float layoutScaleOf(WorldLyricsState.LyricGlyphs glyphs, int gi) {
        return glyphs.huiguangLayoutScales != null && gi < glyphs.huiguangLayoutScales.length
                ? glyphs.huiguangLayoutScales[gi] : 1f;
    }

    /**
     * 未唱字的冷暗档墨色（随环境光调制）：白天 = 原暗墨（亮背景靠暗度对比，
     * 观感与旧版一致）；夜晚 = 自发光冰蓝（暗背景靠亮度对比，folia 里未唱字
     * 被光场照亮的等价物）。night 已 4 档量化 —— 图集缓存键含颜色，量化保证
     * 黄昏/黎明平滑过渡时缓存键不抖动（每字 ≤5 档冷暗格 + 1 档暖亮格）。
     */
    static int translationInk(int ink, float night) {
        return mixRgb(ink, HUIGUANG_ICE_RGB, night * .55f);
    }

    static int huiguangUnlitInk(int ink, float night) {
        int dim = HuiguangMotion.dimRgb(ink, HuiguangMotion.UNLIT_DIM);
        if (night <= 0.01f) return dim;
        // 夜色冰蓝：冷色为主、混入少量墨色保色调（亮度 ≈0.76，暗夜里清晰可读）
        int ice = mixRgb(ink, HUIGUANG_ICE_RGB, 0.55f);
        return mixRgb(dim, ice, night);
    }

    /** 按通道线性混色（t=0 → a，t=1 → b）。 */
    private static int mixRgb(int a, int b, float t) {
        int r = (int) (((a >> 16) & 0xFF) + (((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * t);
        int g = (int) (((a >> 8) & 0xFF) + (((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * t);
        int b2 = (int) ((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * t);
        return (r << 16) | (g << 8) | b2;
    }

    private static final float[] SONNET_DECOR_XS = new float[10];
    private static final float[] SONNET_DECOR_YS = new float[10];

    static void drawSonnetDecorations(Host host, WorldLyricsState.LyricGlyph glyph,
                                      int accentRgb) {
        float centerX = glyph.sonnetDecorX + glyph.dx;
        float centerY = glyph.sonnetDecorY + glyph.dy;
        float radians = (float) Math.toRadians(glyph.rot);
        float cos = (float) Math.cos(radians);
        float sin = (float) Math.sin(radians);
        float halfWidth = Math.max(WorldLyricsState.LYRIC_SIZE * 0.38f,
                glyph.sonnetDecorWidth * 0.5f);
        float halfHeight = Math.max(WorldLyricsState.LYRIC_SIZE * 0.32f,
                glyph.sonnetDecorHeight * 0.5f);
        float pad = WorldLyricsState.LYRIC_SIZE * 0.16f;

        if (glyph.sonnetGuideAlpha > 0.02f && glyph.sonnetGuideProgress > 0.01f) {
            drawSonnetGuide(host, glyph, accentRgb, centerX, centerY, cos, sin,
                    halfWidth, halfHeight, pad);
        }
    }

    private static void drawSonnetHeroOutline(Host host, WorldLyricsState.LyricGlyph glyph,
                                              int accentRgb) {
        float scale = 2.25f;
        float x = glyph.sonnetDecorX + (glyph.x - glyph.sonnetDecorX) * scale
                - glyph.sonnetDecorDirection * WorldLyricsState.LYRIC_SIZE * 0.16f;
        float y = glyph.sonnetDecorY + (glyph.y - glyph.sonnetDecorY) * scale
                - WorldLyricsState.LYRIC_SIZE * 0.36f;
        float alpha = glyph.alpha * (glyph.sonnetActive ? 0.22f : 0.15f);
        host.drawOutlinedGlyph(glyph.c, x, y, WorldLyricsState.LYRIC_SIZE,
                mixRgb(accentRgb, 0xFFFFFF, 0.14f), alpha,
                glyph.rot - 5.5f, 0f, 0f, glyph.pop * scale, 0.78f);
    }

    private static void drawSonnetChromaticFringe(Host host, WorldLyricsState.LyricGlyph glyph,
                                                  int rgb) {
        float strength = glyph.sonnetHero ? 0.44f : glyph.sonnetSemiHero ? 0.30f : 0.12f;
        float offset = WorldLyricsState.LYRIC_SIZE * glyph.pop
                * (glyph.sonnetHero ? 0.026f : glyph.sonnetSemiHero ? 0.014f : 0.008f);
        int red = mixRgb(rgb & 0xFFFFFF, 0xFF245E, 0.72f);
        int cyan = mixRgb(rgb & 0xFFFFFF, 0x20E8FF, 0.72f);
        host.drawTintedGlyph(glyph.c, glyph.x - offset, glyph.y, WorldLyricsState.LYRIC_SIZE,
                red, glyph.alpha * strength, glyph.rot, 0f, 0f, glyph.pop);
        host.drawTintedGlyph(glyph.c, glyph.x + offset, glyph.y, WorldLyricsState.LYRIC_SIZE,
                cyan, glyph.alpha * strength, glyph.rot, 0f, 0f, glyph.pop);
    }

    private static void drawSonnetHollowEchoes(Host host, WorldLyricsState.LyricGlyph glyph,
                                               int accentRgb) {
        float radians = (float) Math.toRadians(glyph.rot);
        float normalX = -(float) Math.sin(radians) * glyph.sonnetDecorDirection;
        float normalY = (float) Math.cos(radians) * glyph.sonnetDecorDirection;
        float near = WorldLyricsState.LYRIC_SIZE * glyph.pop * 0.48f;
        float far = WorldLyricsState.LYRIC_SIZE * glyph.pop * 0.82f;
        float baseX = glyph.x + glyph.sonnetEchoDx;
        float baseY = glyph.y + glyph.sonnetEchoDy;
        float alpha = glyph.alpha * glyph.sonnetEchoAlpha;
        host.drawOutlinedGlyph(glyph.c, baseX + normalX * near, baseY + normalY * near,
                WorldLyricsState.LYRIC_SIZE, accentRgb, alpha * 0.78f,
                glyph.rot, 0f, 0f, glyph.pop, 0.62f);
        host.drawOutlinedGlyph(glyph.c, baseX + normalX * far, baseY + normalY * far,
                WorldLyricsState.LYRIC_SIZE, accentRgb, alpha * 0.42f,
                glyph.rot, 0f, 0f, glyph.pop, 0.62f);
    }

    private static void drawSonnetGuide(Host host, WorldLyricsState.LyricGlyph glyph,
                                        int accentRgb, float centerX, float centerY,
                                        float cos, float sin, float halfWidth,
                                        float halfHeight, float pad) {
        float side = glyph.sonnetDecorDirection;
        float x0 = -side * halfWidth * 0.72f;
        float y0 = -halfHeight - pad - WorldLyricsState.LYRIC_SIZE * 0.32f;
        int count = writeSonnetCurve(centerX, centerY, cos, sin,
                x0, y0, -side * halfWidth * 0.24f,
                y0 - WorldLyricsState.LYRIC_SIZE * 0.58f,
                side * halfWidth * 0.22f, y0 + WorldLyricsState.LYRIC_SIZE * 0.34f,
                side * halfWidth * 0.72f, y0, glyph.sonnetGuideProgress);
        int guideArgb = withAlpha(accentRgb, glyph.sonnetGuideAlpha * 0.82f);
        host.drawTrail(SONNET_DECOR_XS, SONNET_DECOR_YS, count, guideArgb,
                WorldLyricsState.LYRIC_SIZE * 0.075f);
        host.drawStar(SONNET_DECOR_XS[count - 1], SONNET_DECOR_YS[count - 1],
                WorldLyricsState.LYRIC_SIZE * 0.34f, glyph.rot + 24f, guideArgb);
        float burst = glyph.sonnetGuideProgress * WorldLyricsState.LYRIC_SIZE * 0.28f;
        float particleAlpha = glyph.sonnetGuideAlpha * (1f - glyph.sonnetGuideProgress * 0.35f);
        drawSonnetParticle(host, centerX, centerY, cos, sin,
                -side * (halfWidth * 0.64f + burst), y0 - burst * 0.45f,
                WorldLyricsState.LYRIC_SIZE * 0.15f, glyph.rot - 35f,
                withAlpha(accentRgb, particleAlpha * 0.68f));
        drawSonnetParticle(host, centerX, centerY, cos, sin,
                side * (halfWidth * 0.64f + burst * 0.7f), y0 + burst * 0.25f,
                WorldLyricsState.LYRIC_SIZE * 0.12f, glyph.rot + 48f,
                withAlpha(0xFFFFFF, particleAlpha * 0.82f));
    }

    private static int writeSonnetCurve(float centerX, float centerY, float cos, float sin,
                                        float x0, float y0, float x1, float y1,
                                        float x2, float y2, float x3, float y3,
                                        float progress) {
        float end = Math.max(0f, Math.min(1f, progress));
        int count = 0;
        for (int i = 0; i <= 8; i++) {
            float t = i / 8f;
            if (t >= end) break;
            setSonnetPoint(count++, centerX, centerY, cos, sin,
                    cubic(x0, x1, x2, x3, t), cubic(y0, y1, y2, y3, t));
        }
        setSonnetPoint(count++, centerX, centerY, cos, sin,
                cubic(x0, x1, x2, x3, end), cubic(y0, y1, y2, y3, end));
        return count;
    }

    private static float cubic(float a, float b, float c, float d, float t) {
        float u = 1f - t;
        return u * u * u * a + 3f * u * u * t * b + 3f * u * t * t * c + t * t * t * d;
    }
    private static void drawSonnetParticle(Host host, float centerX, float centerY,
                                           float cos, float sin, float x, float y,
                                           float size, float rotation, int argb) {
        host.drawStar(centerX + x * cos - y * sin,
                centerY + x * sin + y * cos, size, rotation, argb);
    }

    private static void setSonnetPoint(int index, float centerX, float centerY,
                                       float cos, float sin, float x, float y) {
        SONNET_DECOR_XS[index] = centerX + x * cos - y * sin;
        SONNET_DECOR_YS[index] = centerY + x * sin + y * cos;
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = (int) (Math.max(0f, Math.min(1f, alpha)) * 255f);
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    /**
     * 本字的晕层颜色（发光颜色模式解析，逐字调用）。
     *
     * <p>跟随字色档（mode 0）：晕 = 字墨色提亮到近白（「光从字里长出来」，
     * 与文字色/封面渐变/心象块色/关键字染色全部联动）；关键字字再按 0.7 混入
     * 关键字色相（与爆闪/光斑的 keywordLight 权重一致）。自定义色板档（mode 1）：
     * 设置色原样，关键字不染色 —— 色板是用户的明确意图。</p>
     *
     * @param ink         本字墨色（rgbOverride/块色/渐变已解析完的最终墨色）
     * @param keywordRgb  关键字色（0 = 无）
     * @param rgbOverride 原始 override（0 = 无；非 0 时关键字不再叠加，与墨色同规则）
     */
    static int resolveGlowColor(WorldLyricsSettings settings, int ink, int keywordRgb, int rgbOverride) {
        if (settings.glowColorMode != 0) {
            return settings.glowColorRgb & 0xFFFFFF;
        }
        // 字墨色 → 近白提亮：白墨字晕仍白、蓝墨字晕淡蓝白，恒比墨亮一档。
        // GLOW_FROM_INK_T = 0.62：留 38% 墨色，晕不至于全白失去联动感。
        int glow = mixRgb(ink & 0xFFFFFF, 0xFFFFFF, GLOW_FROM_INK_T);
        if (keywordRgb != 0 && rgbOverride == 0) {
            glow = keywordLight(glow, keywordRgb, 0.7f);
        }
        return glow;
    }

    /** 跟随字色档：晕色 = 墨色向白提亮的比例（见 resolveGlowColor）。 */
    private static final float GLOW_FROM_INK_T = 0.62f;
    // ==================== 封面取色 / 封面渐变 ====================

    // 色板快照变更时才重算 32 档渐变；手动改色不依赖后台封面的版本号。
    private static int[] cachedPalette, cachedCoverLut;

    static int[] coverGradientLut(int[] palette) {
        if (palette == null || palette.length == 0) return null;
        if (cachedPalette != palette) {
            cachedCoverLut = buildCoverLut(palette);
            cachedPalette = palette;
        }
        return cachedCoverLut;
    }
    private static int[] buildCoverLut(int[] colors) {
        int levels = 32;
        int[] lut = new int[levels];
        if (colors.length == 1) {
            java.util.Arrays.fill(lut, colors[0] & 0xFFFFFF);
            return lut;
        }
        for (int i = 0; i < levels; i++) {
            float at = (float) i / (levels - 1) * (colors.length - 1);
            int index = Math.min(colors.length - 2, (int) at);
            float t = at - index;
            int a = colors[index] & 0xFFFFFF;
            int b = colors[index + 1] & 0xFFFFFF;
            int r = (int) (((a >> 16 & 255) * (1f - t) + (b >> 16 & 255) * t) + 0.5f);
            int g = (int) (((a >> 8 & 255) * (1f - t) + (b >> 8 & 255) * t) + 0.5f);
            int b2 = (int) (((a & 255) * (1f - t) + (b & 255) * t) + 0.5f);
            lut[i] = (r << 16) | (g << 8) | b2;
        }
        return lut;
    }


    // ==================== 绘光关键字着色（folia keywordColors 完整版） ====================

    /** 关键字表解析缓存（按设置字符串；渲染线程单线程）。 */
    private static String cachedKeywordSpec = "";
    private static String[] cachedKeywordWords = new String[0];
    private static int[] cachedKeywordColors = new int[0];

    /** 解析「词:RRGGBB,词:RRGGBB,…」设置串；非法项跳过，最多 12 项（烘焙预算护栏）。 */
    private static void parseKeywordTable(String spec) {
        if (!spec.equals(cachedKeywordSpec)) {
            java.util.ArrayList<String> words = new java.util.ArrayList<>();
            java.util.ArrayList<Integer> colors = new java.util.ArrayList<>();
            for (String item : spec.split(",")) {
                String part = item.trim();
                int colon = part.lastIndexOf(':');
                if (colon <= 0 || colon + 1 >= part.length() || words.size() >= 12) continue;
                try {
                    String hex = part.substring(colon + 1).trim();
                    if (hex.startsWith("0x") || hex.startsWith("0X")) hex = hex.substring(2);
                    int rgb = Integer.parseInt(hex, 16) & 0xFFFFFF;
                    String word = part.substring(0, colon).trim();
                    if (!word.isEmpty()) {
                        words.add(word);
                        colors.add(rgb);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            cachedKeywordSpec = spec;
            cachedKeywordWords = words.toArray(new String[0]);
            cachedKeywordColors = new int[colors.size()];
            for (int i = 0; i < colors.size(); i++) cachedKeywordColors[i] = colors.get(i);
        }
    }

    /** 在非空白字符流上匹配，优先保留长词，同长优先靠左，再按配置顺序决定。 */
    static int[] matchKeywords(WorldLyricsState.SpawnedLine f, String spec) {
        if (spec == null || spec.isEmpty()) return null;
        parseKeywordTable(spec);
        if (cachedKeywordWords.length == 0) return null;
        // 句身文本不变，只有换表才需要重新匹配。
        if (f.cachedKeywordResult != null && f.cachedKeywordSpecRef == cachedKeywordSpec) {
            return f.cachedKeywordResult;
        }
        // 整句非空白字符流
        StringBuilder text = new StringBuilder();
        for (String line : f.lines) {
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (!Character.isWhitespace(c)) text.append(c);
            }
        }
        f.cachedKeywordSpecRef = cachedKeywordSpec;
        f.cachedKeywordResult = matchKeywords(text.toString(), spec);
        return f.cachedKeywordResult;
    }

    static int[] matchKeywords(String flat, String spec) {
        if (spec == null || spec.isEmpty()) return null;
        parseKeywordTable(spec);
        String[] words = cachedKeywordWords;
        int[] colors = cachedKeywordColors;
        if (words.length == 0) return null;
        int[] out = new int[flat.length()];
        // 先保留重叠候选，再按区间排序裁决；不能在扫描单个词时就占用字符。
        java.util.ArrayList<int[]> spans = new java.util.ArrayList<>();   // {start, end, colorIdx}
        for (int w = 0; w < words.length; w++) {
            String word = words[w];
            int from = 0;
            while (from + word.length() <= flat.length()) {
                int at = flat.indexOf(word, from);
                if (at < 0) break;
                spans.add(new int[] {at, at + word.length(), w});
                from = at + 1;
            }
        }
        // 长词优先（稳定）：相交冲突时长词吃掉短词
        spans.sort((a, b) -> {
            int la = a[1] - a[0], lb = b[1] - b[0];
            return la != lb ? Integer.compare(lb, la) : Integer.compare(a[0], b[0]);
        });
        boolean[] taken = new boolean[flat.length()];
        for (int[] span : spans) {
            boolean free = true;
            for (int i = span[0]; i < span[1] && free; i++) {
                if (taken[i]) free = false;
            }
            if (!free) continue;
            for (int i = span[0]; i < span[1]; i++) {
                taken[i] = true;
                out[i] = colors[span[2]];
            }
        }
        return out;
    }

    /**
     * folia keywordLight 一比一：关键字色先拉到满亮度只取色相，与光色按 amount
     * 混，再把混合结果归一回光色亮度——「关键字染色后仍是发光体」。
     */
    static int keywordLight(int light, int keyword, float amount) {
        int kr = (keyword >> 16) & 0xFF, kg = (keyword >> 8) & 0xFF, kb = keyword & 0xFF;
        int peak = Math.max(kr, Math.max(kg, kb));
        float hr = peak > 0 ? kr / (float) peak : 1f;
        float hg = peak > 0 ? kg / (float) peak : 1f;
        float hb = peak > 0 ? kb / (float) peak : 1f;
        int lr = (light >> 16) & 0xFF, lg = (light >> 8) & 0xFF, lb = light & 0xFF;
        float mr = lr + (hr * 255f - lr) * amount;
        float mg = lg + (hg * 255f - lg) * amount;
        float mb = lb + (hb * 255f - lb) * amount;
        float mixedPeak = Math.max(mr, Math.max(mg, mb));
        float target = Math.max(lr, Math.max(lg, lb));
        if (mixedPeak > 1e-3f) {
            float s = target / mixedPeak;
            mr *= s;
            mg *= s;
            mb *= s;
        }
        return (((int) mr) << 16) | (((int) mg) << 8) | ((int) mb);
    }
}

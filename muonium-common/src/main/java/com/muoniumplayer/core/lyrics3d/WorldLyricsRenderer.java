package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.utils.logging.LogManager;
import com.muoniumplayer.core.utils.logging.Logger;

import java.util.List;

/**
 * 3D 世界歌词渲染编排 —— 帧循环、宿主调用契约与逐字绘制流程。
 *
 * <p>与宿主的契约（树侧 WorldBillboard 实现）：</p>
 * <ul>
 *   <li>{@link Host#pushBillboard(rx, ry, rz, yaw, pitch, scale)} —— 公告牌矩阵：
 *       translate → rotateY(-yaw) → rotateX(pitch)
 *       → scale(-s,-s,s)。之后宿主按「MC 字体坐标」画字（x 右、y 下、原点是平面中心）；</li>
 *   <li>{@link Host#drawPixelText(text, x, y, argb, shadow)} —— 原版字体一批
 *       （原版 vanillaText 口径：阴影单独画在字前，SEE_THROUGH + FULL_BRIGHT）；</li>
 *   <li>{@link Host#drawSmoothGlyph(c, x, y, baselinePx, sizePx, rgb, alpha, rot, dx, dy, sc)}
 *       —— 平滑字体单字（纹理烘焙档）；</li>
 *   <li>{@link Host#popBillboard()}。</li>
 * </ul>
 *
 * <p>坐标口径：push 之后画的是「文字像素坐标」，一行字的 y 是
 * 字的<b>顶部</b>（MC 字体口径），平面中心是原点、行高 {@code WorldLyricsState.LINE_H}。</p>
 */
public final class WorldLyricsRenderer {

    /** 诊断开关（与树侧同一个 -D 属性）。trace 每帧最多一行，避免刷爆日志。 */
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

    /** 宿主能力。树侧实现（1.21.1 的 WorldBillboard）。 */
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
         * 原版样式的行级光晕（辉光开关开 + 现代档关时由渲染层调用）：
         * 在当前公告牌平面内、文字之前画一个光晕 quad 垫底。
         *
         * @param text      已显现前缀（逐字渐显期间光晕跟着已出的字走）
         * @param widthPx   行宽（设计像素，MC 字体量）
         * @param glowColor 光晕颜色（低 24 位）
         * @param alpha     整行 alpha（进出场乘数）
         */
        default void drawGlowBackdrop(String text, float widthPx,
                                      int glowColor, float alpha) {
            drawGlowBackdrop(text, widthPx, glowColor, alpha, 0);
        }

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
         * glowMul 是发光强度乘数（简洁模式恒 1；心象模式下正在唱的块 1、
         * 其余块 0.35 —— 宿主据此选发光烘焙档），alpha 是顶点透明度。
         *
         * @param glowColorRgb 晕格的发光颜色（低 24 位）——由渲染层按发光颜色
         *                     模式逐字解析后传入（跟随字色/自定义色板），
         *                     宿主不再读全局设置
         * @param glowOn       本字是否画晕层。false = 宿主零开销跳过晕格
         *                     （发光关/强度≈0/未唱字压晕档），墨格照画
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

        /** Hollow glyph outline from the cached Skija stroke atlas; optional typography accent. */
        default void drawOutlinedGlyph(char c, float x, float y, float sizePx,
                                       int rgb, float alpha, float rot, float dx, float dy, float sc,
                                       float strokeWidthPx) {
        }

        /** Vertex-tinted filled glyph mask for chromatic fringe copies. */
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
         * 绘光拖尾画布上屏（Skija 光栅化版拖尾的首选通路）：渲染层把整句所有
         * 飞行径迹用 Skija Path 画进一块 CPU 位图（三层辉光 + 沿程渐变 + 圆头
         * 圆接 + 超采样 AA），每帧把像素交给宿主上传纹理、以<b>一个 quad</b> 覆盖
         * 句字面区域 —— 取代逐字 {@link #drawTrail} quad 带的硬边锯齿。
         *
         * <p>px 是直通 ARGB（a&lt;&lt;24|r&lt;&lt;16|g&lt;&lt;8|b）行主序、尺寸 w×h；
         * (planeX, planeY) 是该区域左上角的文字像素坐标（公告牌平面系）、
         * planeW/planeH 是区域尺寸（设计像素，= w/h ÷ 超采样倍率）；alpha 是
         * 整体透明度乘子（径迹各自的 alpha 已烘进像素，通常传 1）。
         * <b>slot</b> 是本行画布槽位（active 行 0、淡出行 1、2、…按淡出行序号）：
         * 同一帧可能有两行都处于拖尾窗口（短句/seek），而 26 系宿主的几何提交
         * 是延迟展开的 —— 若所有行共用一张纹理，后上传的行会覆盖先提交 quad
         * 的像素，拖尾整块串位。宿主按 slot 各持一张纹理（或忽略 slot ——
         * 即时发射顶点的实现不受影响）。</p>
         *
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

        /** True only when GPU execution and same-frame CPU replay are available. */
        default boolean supportsGpuTrailCanvas() {
            return false;
        }

        default boolean supportsSonnetCanvas() {
            return false;
        }

        /** Synchronously consumes the full Sonnet scene; the host owns the destination texture. */
        default boolean drawSonnetCanvas(io.github.humbleui.skija.Picture picture, int w, int h,
                                         float x, float y, float width, float height, float alpha) {
            return false;
        }

        default void beginTrailBatch() {
        }

        default void endTrailBatch() {
        }

        /** Reuses the previously uploaded trail texture quad when throttled. */
        default boolean reuseTrailCanvas(int w, int h, float planeX, float planeY,
                                         float planeW, float planeH, float alpha, int slot) {
            return false;
        }

        /** Picture is consumed synchronously; the caller closes it after this method returns. */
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
         * 歌词公告牌所在环境的感知亮度 0..1（1 = 明亮白天/有光源，0 = 漆黑深夜）。
         * 绘光模式用它调制未唱字的可见性：白天冷暗档靠暗度对比，夜晚切自发光
         * 冰蓝靠亮度对比（folia 里未唱字被光场照亮的 3D 等价物）。
         * 宿主按各自版本的 API 采样（天空暗度 + 公告牌处方块光）；默认 1 = 白天。
         */
        default float worldLightLevel() {
            return 1f;
        }

        /** 平滑字体的单字宽（同字号）。 */
        float smoothCharWidth(char c, float sizePx);

        /**
         * 同页字形合批（性能）：flush 前的 drawSmoothGlyph 只入缓冲不收批，
         * flush 时把同一图集页的字形一次 endBatch —— 一句 40 字从 ~120 次
         * flush 降到每页 1 次。宿主不实现时 drawSmoothGlyph 仍逐字收批
         * （行为不变，只是慢）。pageKey 由宿主定义（页句柄即可）。
         */
        default void flushGlyphBatch(Object pageKey) {
        }

    }

    /** 连续绘制失败熔断阈值；只锁定当前共享渲染样式，不触碰宿主的独立锁。 */
    private static final int MAX_CONSECUTIVE_FAILURES = 60;
    private static int consecutiveFailures;
    private static int lastStyle = -1;
    private static boolean sonnetCanvasFailed;
    private static final Logger LOGGER = LogManager.getLogger("MuoniumPlayer/WorldLyrics");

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
                LOGGER.warn("3D 歌词渲染失败，本帧跳过", t);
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

    /** Render-thread teardown before Skija shutdown, on world exit, or when lyrics are disabled. */
    public static void releaseResources() {
        clearBrokenLatch();
        invalidateTrailCache();
        RowGlowSprite.close();
        SonnetCanvasRenderer.release();
    }

    private static final int TRAIL_FPS_CAP = Math.max(0, Integer.getInteger("muonium.lyrics3d.trailFps", 60));
    private static final long TRAIL_INTERVAL_NANOS = TRAIL_FPS_CAP > 0 ? 1_000_000_000L / TRAIL_FPS_CAP : 0L;
    private static final int MAX_TRAIL_SLOTS = 4;
    private static final Object[] trailSlotOwner = new Object[MAX_TRAIL_SLOTS];
    private static final long[] trailSlotNanos = new long[MAX_TRAIL_SLOTS];
    private static final int[] trailSlotW = new int[MAX_TRAIL_SLOTS];
    private static final int[] trailSlotH = new int[MAX_TRAIL_SLOTS];
    private static final boolean[] trailSlotCached = new boolean[MAX_TRAIL_SLOTS];

    private static void invalidateTrailCache() {
        java.util.Arrays.fill(trailSlotCached, false);
        java.util.Arrays.fill(trailSlotOwner, null);
    }

    /** GUI heartbeat also runs after the last world frame (e.g. title screen). */
    public static void releaseIdleResources() {
        long now = System.nanoTime();
        RowGlowSprite.releaseIfIdle(now);
        SonnetCanvasRenderer.releaseIfIdle(now);
    }

    private static void renderGuarded(WorldLyricsState state, WorldLyricsState.CameraView camera,
                                      WorldLyricsSettings settings, Host host, long nowNanos) {
        if (broken || !settings.enabled || !WorldLyricsState.hasLyrics() || camera == null || host == null) {
            SonnetCanvasRenderer.release();
            return;
        }
        // 一次取整份快照：分开调 getSnapshot()/positionMsNow() 可能跨切歌边界，
        // 「上一首的 playing」配上「下一首的 position」会把换行判定搅乱。
        com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot snap =
                com.muoniumplayer.core.ncm.music.CloudMusic.getSnapshot();
        renderSnapshot(state, camera, settings, host, nowNanos, snap);
    }

    /** The live dispatch after the track/snapshot gate; also exercised by the native integration probe. */
    static void renderSnapshot(WorldLyricsState state, WorldLyricsState.CameraView camera,
                               WorldLyricsSettings settings, Host host, long nowNanos,
                               com.muoniumplayer.core.ncm.music.CloudMusic.PlaybackSnapshot snap) {
        WorldLyricsState.Frame frame = state.update(camera, settings, nowNanos,
                snap.playing, snap.positionMs);
        host.beginTrailBatch();
        try {
            // Sonnet owns a multi-line scene, including guides BEFORE its first lyric and cleanup AFTER
            // the last line. The legacy active/fading-row gate must never truncate that scene timeline.
            if (renderSonnetCanvas(frame, camera, settings, host, snap, nowNanos)) {
                HuiguangTrailCanvas.close();
                invalidateTrailCache();
                return;
            }
            if (frame == null || frame.rows.isEmpty()) {
                invalidateTrailCache();
                if (TRACE && !traceThrottled()) {
                    System.out.println("[WorldLyrics/trace] hasLyrics=true 但本帧无行可画"
                            + "（playing=" + snap.playing + " posMs=" + snap.positionMs + "）");
                }
                return;
            }

            long songNowMs = snap.positionMs;

            // 淡出中的先画（下层），active 后画（上层）。
            // 画布槽位：active 行 0、淡出行从 1 起 —— 同帧两行都进拖尾窗口时
            //（短句/seek），26 系延迟提交的宿主按槽位各持纹理，后上传不串位。
            boolean anyDrawn = false;
            int canvasSlot = 0;
            for (int i = 0; i < frame.rows.size(); i++) {
                WorldLyricsState.Row row = frame.rows.get(i);
                if (row.alpha <= 0.01f) continue;
                anyDrawn = true;
                drawRow(row, settings, host, songNowMs, nowNanos, canvasSlot);
                canvasSlot++;
            }
            // Same gate as the per-glyph Ultra glow cells (drawRow: modern style, glow on, not the
            // row-level bloom form). The atlas itself skips frames that already baked anything.
            if (anyDrawn && settings.styleModern) {
                String upcoming = state.upcomingLyricText();
                if (upcoming != null && !upcoming.isEmpty()) {
                    boolean glowOn = settings.glowEnabled && settings.glowStrength > 0.02f
                            && settings.glowMode() != WorldLyricsState.GLOW_BLOOM;
                    if (glowOn && settings.glowTier == com.muoniumplayer.core.rendering.font.TextGlow.GLOW_TIER_ULTRA) {
                        LyricGlyphAtlas.prewarmBloomFields(upcoming, settings.glowSpread);
                    }
                    int baseInkRgb = settings.colorCustom ? settings.colorRgb : WorldLyricsState.TEXT_RGB;
                    int coverMain = coverMainColor(settings);
                    if (coverMain >= 0) baseInkRgb = coverMain;
                    int prewarmGlowRgb = glowOn ? resolveGlowColor(settings, baseInkRgb, 0, 0) : 0;
                    LyricGlyphAtlas.prewarmUpcomingCells(upcoming, baseInkRgb, glowOn,
                            settings.glowStrength, settings.glowSpread, prewarmGlowRgb, settings.glowTier);
                }
            }
            if (!anyDrawn || !settings.huiguang) {
                // 拖尾画布生命周期回收：本帧无行可画或绘光已关，Skija 位图
                // 不再留着常驻（64KB~几百 KB），下一帧需要时 begin 会重建
                HuiguangTrailCanvas.close();
                invalidateTrailCache();
            }
        } finally {
            host.endTrailBatch();
        }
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
            LOGGER.warn("商籁 GPU 画布失败，改用逐字商籁（切换样式后可重试）", failure);
            return false;
        }
    }

    /** 画一句（帧布局 + 逐字形布局的精化版）。canvasSlot 是拖尾画布槽位。 */
    private static void drawRow(WorldLyricsState.Row row, WorldLyricsSettings settings,
                                Host host, long songNowMs, long nowNanos, int canvasSlot) {
        // 镜头相对坐标 rx/ry/rz = 世界坐标 − 相机位置。
        // 视图矩阵已被 Bridge 换成单位矩阵、相机旋转在 basePose 里，所以顶点必须
        // 用「相对眼睛、未旋转」的坐标 —— 传世界坐标就是几万格外的视锥外。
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
            WorldLyricsState.PixelWidthOf widthOf = smooth
                    ? s -> {
                        float total = 0f;
                        for (int i = 0; i < s.length(); i++) {
                            float w = host.smoothCharWidth(s.charAt(i), WorldLyricsState.LYRIC_SIZE);
                            total += w > 0f ? w : host.pixelWidth(String.valueOf(s.charAt(i)));
                        }
                        return total;
                    }
                    : host::pixelWidth;
            if (smooth && LyricGlyphAtlas.isFunctional()) {
                widthOf = WorldLyricsState.cachedTextMetrics(f, widthOf, host, LyricGlyphAtlas.fontGeneration());
            }
            // 文字 PV 动效仅在现代化引擎生效。旧配置多开时按商籁 > 绘光 > 心象解析；
            // 设置界面是互斥单选，新写入不会出现冲突。
            boolean sonnet = settings.sonnet && smooth;
            boolean huiguang = settings.huiguang && smooth && !sonnet;
            boolean cadenza = settings.cadenza && smooth && !huiguang && !sonnet;
            // 关键字表解析（按设置字符串缓存）+ 本句匹配（folia
            // resolveGlyphKeywordColors 的字符区间精确命中）
            parseKeywordTable(settings.keywordColors);
            int[] keywordMatch = huiguang ? matchKeywords(f) : null;
            // 封面取色/渐变（每帧一次组装，帧内共享）：主色/渐变 LUT 均为 null 时
            // 走原配色。快照空（封面未就绪/提取为空）回落原配置色。
            int[] coverLut = coverGradientLut(settings);
            int coverMain = coverMainColor(settings);
            WorldLyricsState.LyricGlyphs glyphs = WorldLyricsState.buildGlyphsForRender(
                    f, songNowMs, row.alpha, settings.wordPop, !row.active, widthOf,
                    cadenza, huiguang, sonnet, keywordMatch, coverLut);
            // 心象模式的分块配色基准色：取色器自定义过的色原样用，没动过时纯白
            //（TEXT_RGB）—— 块的 hero/柔色/白三层关系在 CadenzaMotion.tokenColor
            // 里按基准色派生。
            int baseRgb = settings.colorCustom
                    ? settings.colorRgb
                    : WorldLyricsState.TEXT_RGB;

                // 文字颜色：取色器自定义过的色原样显示；没动过取色器时用默认纯白。
                // 「是否自定义」必须是独立旗标 —— 0xFFFFFF 本身是合法的自定义色，
                // 以前拿值当旗标会丢失「自定义白」与「默认白」的区分。
                int inkRgb = baseRgb;
                if (coverMain >= 0) inkRgb = coverMain;
            // 夜色系数 0..1（4 档量化）：宿主采样世界亮度，调制未唱字的
            // 冷暗档（白天暗墨 / 夜晚自发光冰蓝）与发光档
            float huiguangNight = 1f - Math.max(0f, Math.min(1f, host.worldLightLevel()));
            huiguangNight = Math.round(huiguangNight * 4f) / 4f;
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
                        float wA = host.smoothCharWidth(a.c, WorldLyricsState.LYRIC_SIZE) * layoutScaleOf(glyphs, gi);
                        float wB = host.smoothCharWidth(b.c, WorldLyricsState.LYRIC_SIZE) * layoutScaleOf(glyphs, Math.min(gi + 1, spotCount - 1));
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
                            int aInk = a.rgbOverride != 0 ? a.rgbOverride
                                    : (a.tokenRgb != 0 ? a.tokenRgb & 0xFFFFFF : (inkRgb & 0xFFFFFF));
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
                        float anchorW = host.smoothCharWidth(anchor.c, WorldLyricsState.LYRIC_SIZE);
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
                        int anchorInk = anchor.rgbOverride != 0 ? anchor.rgbOverride
                                : (anchor.tokenRgb != 0 ? anchor.tokenRgb & 0xFFFFFF : (inkRgb & 0xFFFFFF));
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
                // ---- 拖尾画布包围盒（帧内定长）：覆盖落点排版 + 各字飞行起点
                //      （旧句位/预摆槽位 —— 径迹回溯最远可达 from 点）+ 笔画 blur
                //      外扩。尺寸帧内不变 → Skija 位图与宿主纹理只重绘不重建；
                //      8px 网格量化吸收呼吸/绕行的亚像素抖动，避免逐帧 resize。
                //      只在径迹存活窗口内分配/上传（folia drawTracks 的「彻底消失」
                //      条款同样约束画布：窗口外整帧零成本，不画空气 quad）。
                boolean trailCanvasActive = false;
                boolean trailCanvasReused = false;
                boolean gpuTrailCanvas = false;
                float trailBx0 = 0f, trailBy0 = 0f, trailBw = 0f, trailBh = 0f;
                int trailCw = 0, trailCh = 0;
                boolean trailWindow = glyphs.huiguangElapsedMs
                        <= HuiguangMotion.ENTRY_WINDOW_MS
                                + HuiguangMotion.TRACK_TIME_S * 1000f;
                if (trailWindow && !trailCanvasDisabled
                        && !glyphs.huiguangFlights.isEmpty()) {
                    float tMinX = Float.MAX_VALUE, tMinY = Float.MAX_VALUE;
                    float tMaxX = -Float.MAX_VALUE, tMaxY = -Float.MAX_VALUE;
                    for (int gi = 0; gi < glyphs.glyphs.size(); gi++) {
                        WorldLyricsState.LyricGlyph g = glyphs.glyphs.get(gi);
                        float gw = host.smoothCharWidth(g.c, WorldLyricsState.LYRIC_SIZE);
                        tMinX = Math.min(tMinX, g.x);
                        tMinY = Math.min(tMinY, g.y);
                        tMaxX = Math.max(tMaxX, g.x + gw);
                        tMaxY = Math.max(tMaxY, g.y + WorldLyricsState.LYRIC_SIZE);
                        if (gi < glyphs.huiguangFlights.size()) {
                            HuiguangMotion.Flight fl = glyphs.huiguangFlights.get(gi);
                            if (fl != null && fl.valid) {
                                tMinX = Math.min(tMinX, fl.fromX);
                                tMinY = Math.min(tMinY, fl.fromY);
                                tMaxX = Math.max(tMaxX, fl.fromX);
                                tMaxY = Math.max(tMaxY, fl.fromY);
                                // 贝塞尔控制点一并纳入：曲线可越过 from∪to 凸包
                                // 外最多 ~4.8 字号（c1 lobe），只兜 from 点 + 2 字号
                                // pad 的话弧线拖尾会被画布平口裁掉
                                tMinX = Math.min(tMinX, fl.c1x);
                                tMinY = Math.min(tMinY, fl.c1y);
                                tMaxX = Math.max(tMaxX, fl.c1x);
                                tMaxY = Math.max(tMaxY, fl.c1y);
                                tMinX = Math.min(tMinX, fl.c2x);
                                tMinY = Math.min(tMinY, fl.c2y);
                                tMaxX = Math.max(tMaxX, fl.c2x);
                                tMaxY = Math.max(tMaxY, fl.c2y);
                            }
                        }
                    }
                    float pad = WorldLyricsState.LYRIC_SIZE * 2f;
                    float bx0 = (float) Math.floor((tMinX - pad) / 8f) * 8f;
                    float by0 = (float) Math.floor((tMinY - pad) / 8f) * 8f;
                    float bw = (float) Math.ceil((tMaxX + pad - bx0) / 8f) * 8f;
                    float bh = (float) Math.ceil((tMaxY + pad - by0) / 8f) * 8f;
                    // 尺寸安全阀按**画布设备像素**（设计×2 超采样）封顶：SS=2 下
                    // 1600 设计 px 是 3200² 设备 = 10.2M px ≈ 40MB 纹理 + 单帧
                    // 上百 MB 瞬时分配，必须拦；正常句 ≤600 设计 → 1200² 设备
                    float ss = HuiguangTrailCanvas.superSample();
                    if (bw * ss <= 1600f && bh * ss <= 1600f) {
                        trailBx0 = bx0; trailBy0 = by0; trailBw = bw; trailBh = bh;
                        trailCw = Math.max(8, (int) Math.ceil(bw * ss));
                        trailCh = Math.max(8, (int) Math.ceil(bh * ss));
                        if (TRAIL_INTERVAL_NANOS > 0L && canvasSlot >= 0 && canvasSlot < MAX_TRAIL_SLOTS
                                && trailSlotCached[canvasSlot]
                                && trailSlotOwner[canvasSlot] == row.floating
                                && trailSlotW[canvasSlot] == trailCw
                                && trailSlotH[canvasSlot] == trailCh
                                && nowNanos > 0L && trailSlotNanos[canvasSlot] > 0L
                                && (nowNanos - trailSlotNanos[canvasSlot]) < TRAIL_INTERVAL_NANOS
                                && host.reuseTrailCanvas(trailCw, trailCh, bx0, by0, bw, bh, 1f, canvasSlot)) {
                            trailCanvasReused = true;
                        } else {
                            gpuTrailCanvas = host.supportsGpuTrailCanvas()
                                    && HuiguangTrailCanvas.beginRecording(bw, bh, bx0, by0);
                            trailCanvasActive = gpuTrailCanvas || HuiguangTrailCanvas.begin(bw, bh, bx0, by0);
                        }
                    }
                }
                // ---- 绘光预通道：径迹 + 逐字光晕（folia 层序 spots<track<halos<glyphs：
                //      两层都垫在所有字的下面，跨字重叠时光晕不会盖住相邻字形）----
                for (int gi = 0; gi < glyphs.glyphs.size(); gi++) {
                    WorldLyricsState.LyricGlyph g = glyphs.glyphs.get(gi);
                    HuiguangMotion.Flight fl = !glyphs.huiguangFlights.isEmpty()
                            ? glyphs.huiguangFlights.get(gi) : null;
                    // 径迹只在飞行窗口内 + 收拢等待期（TRACK_TIME）内存在 ——
                    // folia drawTracks 的「彻底消失」条款：超出后即使 wobble 还在
                    // 微振也整条不画（否则折线底噪让 strength 恒 >0.05，径迹永不清除）。
                    boolean trailAlive = glyphs.huiguangElapsedMs
                            <= HuiguangMotion.ENTRY_WINDOW_MS
                                    + HuiguangMotion.TRACK_TIME_S * 1000f;
                        if (!trailCanvasReused && fl != null && fl.valid && trailAlive) {
                            int n = HuiguangMotion.TRACK_SAMPLES + 1;
                            // 一次采样同时得到绘制点和无抖动路径强度：原先这里先
                            // 求 21 点拖尾，再用同一时刻完整回溯 21 点算强度，换句时
                            // 每个飞行字重复做一遍贝塞尔求值。
                            float strength = HuiguangMotion.trailPointsAndStrength(fl,
                                    glyphs.huiguangElapsedMs, HuiguangMotion.ENTRY_WINDOW_MS,
                                    WorldLyricsState.LYRIC_SIZE, TRAIL_XS, TRAIL_YS);
                            // 径迹点补上本句恒定绕行 + 本字呼吸（与字形同一套微动）——
                            // 拖尾才能一直连着正在漂移的字
                            float[] br = TRAIL_BREATH;
                            HuiguangMotion.glyphBreathInto(glyphs.huiguangElapsedMs / 1000f,
                                    WorldLyricsState.LYRIC_SIZE, fl.wobblePhase, br);
                            for (int ti = 0; ti < n; ti++) {
                                TRAIL_XS[ti] += glyphs.huiguangDriftX + br[0];
                                TRAIL_YS[ti] += glyphs.huiguangDriftY + br[1];
                            }
                            if (n > 1) {
                            // 强度按无 wobble 的 pose 折线判定（静止字恒 0、收尾自然
                            // 衰减归零）；带 wobble 的 TRAIL_XS/YS 只用于绘制顶点。
                            if (strength > HuiguangMotion.TRAIL_MIN_STRENGTH) {
                                // Skija 光栅化：折线进共享画布（多层辉光 + 沿程渐变 +
                                // 圆头圆接，Skija AA 无锯齿），帧尾整块上屏
                                // 拖尾色：跟随发光颜色模式（发光关则跟随字色）
                                int gTrailInk = g.rgbOverride != 0 ? g.rgbOverride : (inkRgb & 0xFFFFFF);
                                int trailBase = settings.glowEnabled
                                        ? resolveGlowColor(settings, gTrailInk, g.keywordRgb, g.rgbOverride)
                                        : gTrailInk;
                                int trailRgb = HuiguangMotion.dimRgb(trailBase, 1.3f);
                                float trailA = Math.min(1f,
                                        row.alpha * HuiguangMotion.TRAIL_ALPHA * strength);
                                if (trailCanvasActive) {
                                    HuiguangTrailCanvas.strokeTrail(TRAIL_XS, TRAIL_YS, n,
                                            trailRgb, trailA, WorldLyricsState.LYRIC_SIZE);
                                } else {
                                    // 画布不可用（宿主未实现上屏 / 超尺寸安全阀）→
                                    // 退回逐字 quad 带通路（保底有拖尾，只是硬边）。
                                    // 宽度对齐画布中间层（0.18×字号），不能用
                                    // TRAIL_WIDTH_PX —— 那是相对字高的 0.32px 口径，
                                    // 乘出来 3.2px 是胖带子，降级观感跳变
                                    host.drawTrail(TRAIL_XS, TRAIL_YS, n,
                                            ((int) (trailA * 255f) << 24) | (trailRgb & 0xFFFFFF),
                                            WorldLyricsState.LYRIC_SIZE * 0.18f);
                                }
                            }
                        }
                    }
                    // 逐字光晕（folia halos：每字一枚径向渐变柔光点垫在字下）。
                    // folia haloAlpha = glyphAlpha × lit × (0.03 + 0.14illum + 0.08flash)、
                    // size = fontPx × (2.2 + 0.8illum)；本仓库无光场，illumination 以
                    // 点亮进度 lit、闪点以 flash 代入 —— 未唱字留底晕，唱到时晕随点亮
                    // 涨大变亮、闪点瞬间再增亮一拍。
                    // folia haloAlpha = glyphAlpha × lit × (0.03+0.14illum+0.08flash)：
                    // 满打满算 ~0.25 且通常远低，未唱字（lit=0）无光晕。本仓库贴图
                    // 无 bloom 加持取同档下限：lit 满时 ~0.14、闪点 +0.12。尺寸收紧
                    // 到 1.7~2.4 字号 —— 早期 0.22 常驻底晕 + 3.5 字号大圆盘，相邻
                    // 字的光晕叠成一层奶雾盖住字形（用户反馈的观感问题）。
                    float haloA = Math.min(1f, g.alpha)
                            * g.huiguangLit * (0.10f + 0.12f * g.huiguangFlash)
                            + Math.min(1f, g.alpha) * burstBoost * 0.3f;
                    if (haloA > 0.012f) {
                        float w = host.smoothCharWidth(g.c, WorldLyricsState.LYRIC_SIZE);
                        float haloSize = WorldLyricsState.LYRIC_SIZE
                                * (1.7f + 0.5f * g.huiguangLit + 0.4f * g.huiguangFlash);
                        int gInk = g.rgbOverride != 0 ? g.rgbOverride
                                : (g.tokenRgb != 0 ? g.tokenRgb & 0xFFFFFF : (inkRgb & 0xFFFFFF));
                        int glowColor = settings.glowEnabled
                                ? resolveGlowColor(settings, gInk, g.keywordRgb, g.rgbOverride)
                                : gInk;
                        int argb = ((int) (Math.min(1f, haloA) * 255f) << 24) | (glowColor & 0xFFFFFF);
                        host.drawHalo(g.x + w * 0.5f, g.y + WorldLyricsState.LYRIC_SIZE * 0.5f,
                                haloSize, argb);
                    }
                }
                // ---- 拖尾画布上屏：整块位图作为一个 quad 铺在句字面上
                //      （folia trackLayer 一次收批的等价物 —— 一条纹理一次收批，
                //      取代逐字 quad 带的几十次收批；各径迹的 alpha 已烘进像素）。
                //      宿主不吃下（未实现/熔断）→ 累计失败并停用画布通路：
                //      之后整帧直接走 quad 带，不再每帧白做光栅化与像素拷贝。
                if (trailCanvasActive) {
                    boolean accepted;
                    if (gpuTrailCanvas) {
                        try (io.github.humbleui.skija.Picture picture = HuiguangTrailCanvas.finishRecording()) {
                            accepted = presentTrailCanvas(host, picture, canvasSlot);
                        }
                    } else {
                        accepted = presentTrailCanvas(host, null, canvasSlot);
                    }
                    if (canvasSlot >= 0 && canvasSlot < MAX_TRAIL_SLOTS) {
                        trailSlotCached[canvasSlot] = accepted;
                        if (accepted) {
                            trailSlotOwner[canvasSlot] = row.floating;
                            trailSlotW[canvasSlot] = trailCw;
                            trailSlotH[canvasSlot] = trailCh;
                            trailSlotNanos[canvasSlot] = nowNanos;
                        }
                    }
                    if (accepted) {
                        trailCanvasFailStreak = 0;
                    } else if (++trailCanvasFailStreak >= 30) {
                        // 约 0.5s 内一次都没上屏成功 → 宿主不支持/已熔断，
                        // 停用画布通路（ quad 带接管），避免每帧白做光栅化
                        trailCanvasDisabled = true;
                        trailCanvasFailStreak = 0;
                        if (TRACE) {
                            System.out.println("[WorldLyrics/trace] 拖尾画布连续上屏失败，"
                                    + "停用画布通路并退回 quad 带");
                        }
                    }
                }
            }
            // ---- 行级光晕垫底 ----
            // 两种发光形态共用「已显现前缀」的收集：
            //   * 经典形态只在原版像素字样式下画（现代样式已有逐字晕格，行级会重复）；
            //   * 辉光形态两种样式都画 —— 它就是现代样式缺的那层大范围柔光，
            //     且逐字晕格已在下面被抑制，不会有第二套叠上来。
            boolean bloomGlow = settings.glowMode() == WorldLyricsState.GLOW_BLOOM;
            boolean wantBackdrop = settings.glowEnabled && settings.glowStrength > 0.02f
                    && glyphs.glyphs.size() > 0 && (bloomGlow || !smooth);
            if (wantBackdrop) {
                float right = updateBackdropPrefix(f, glyphs.glyphs, widthOf);
                if (!f.backdropText.isEmpty()) {
                    // 行级晕跟随发光颜色模式；跟随字色档用行首字的墨色派生
                    // （无关键字/渐变的像素档够用）。
                    // 行级垫底同样吃白天过曝抑制（白天 0.45 倍、夜晚全量）——
                    // 它是辉光形态下唯一的晕层，不吃调制白天整团白得更狠。
                    int backdropInk = glyphs.glyphs.get(0).rgbOverride != 0
                            ? glyphs.glyphs.get(0).rgbOverride : (inkRgb & 0xFFFFFF);
                    host.drawGlowBackdrop(f.backdropText, right,
                            resolveGlowColor(settings, backdropInk,
                                    glyphs.glyphs.get(0).keywordRgb,
                                    glyphs.glyphs.get(0).rgbOverride) & 0xFFFFFF,
                            row.alpha * (0.45f + 0.55f * huiguangNight), canvasSlot);
                }
            }
            for (int gi = 0; gi < glyphs.glyphs.size(); gi++) {
                WorldLyricsState.LyricGlyph g = glyphs.glyphs.get(gi);
                // g.pop 恒生效的弹性缩放（入场飞入回弹 / word pop 回弹 / 出场收拢），
                // 宿主绕字中心应用 —— withWiggle 的 pop 通路。
                if (smooth) {
                    // 封面渐变覆盖优先（含心象块色/关键字/主行统一墨色——色相已由封面决定）。
                    int rgb = g.rgbOverride != 0 ? g.rgbOverride : inkRgb;
                    float glowMul = 1f;
                    if (g.tokenRgb != 0) {
                        // 心象：块墨色 + 正在唱的块提亮（心象 ACTIVE_BRIGHTEN 一比一）。
                        rgb = g.tokenActive
                                ? CadenzaMotion.brighten(g.tokenRgb & 0xFFFFFF, CadenzaMotion.ACTIVE_BRIGHTEN)
                                : g.tokenRgb & 0xFFFFFF;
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
                    if (g.cadenzaGlow > 0f) {
                        // 心象：唱到的块用满档发光（块脉冲走 alpha 顶点色通道，
                        // 发光烘焙按两档强度分格 —— 见 drawSmoothGlyph 宿主侧）。
                        glowMul = 1f;
                    } else if (cadenza && g.tokenRgb != 0) {
                        // 心象下不在唱的块压低发光（与简洁模式「整行恒定发光」区分）。
                        glowMul = 0.35f;
                    }
                    // 白天过曝抑制：加色晕在亮天空上把亮度加到饱和（整团白）。
                    // 夜色系数（白天≈0 夜晚≈1，4 档量化）反相调制晕能量 ——
                    // 白天 0.45 倍收敛、夜晚全量，黄昏/黎明随档平滑。
                    // 放在心象分档之后：任何分支定下的基础能量统一吃环境调制。
                    glowMul *= 0.45f + 0.55f * huiguangNight;
                    if (huiguang) {
                        // ---- 卡拉OK双色：冷暗档 / 暖亮档两张烘焙格，顶点 alpha 交叉淡化
                        //      （folia tint 混色的 alpha 通道等价物）。每字恰好两格 ——
                        //      早期按点亮进度量化 9 档墨色，一次换句要烘几十格、烘焙
                        //      预算撑不住时肉眼可见地退回原版像素字，已废弃。
                        //      冷暗档随环境光调制：白天暗墨（亮背景靠暗度对比），
                        //      夜晚自发光冰蓝（暗背景靠亮度对比）—— 夜色系数 4 档量化，
                        //      黄昏/黎明平滑过渡且图集缓存键不抖动。
                        float lit = g.huiguangLit;
                        // 预摆预览（下一句未开唱，整行 elapsed<0）：lit 恒 0 会全走
                        // 暗档 —— 白天是 0.45 亮度墨色字挂在视野下方跟着视角走，
                        // 观感是「黑色透明影子」。folia 的邻行槽位是可见的亮字，
                        // 这里同样直接画亮档满色；唱到转正后照常走卡拉OK双色
                        if (glyphs.huiguangElapsedMs < 0f) lit = 1f;
                        // 翻译副行（k<0）：特效开 = 走自身 lit（卡拉OK扫光爬进副行，
                        // 与主行同步推进，扫光经过就是暖白满亮）；关 = 恒走暗档
                        //（原克制语义：副行只叙事不参与点亮）。
                        if (g.k < 0 && !f.transEffects) lit = 0f;
                        // 关键字着色（folia keywordLight）：点亮后字身按 0.6 混入
                        // 关键字色相（先拉满亮度只取色相，再归一回光色亮度），保证
                        // 「仍是发光体」
                        int full = g.rgbOverride != 0 ? g.rgbOverride : (inkRgb & 0xFFFFFF);
                        // 渐变时色相已由封面决定，关键字不再叠加染色。
                        if (g.keywordRgb != 0 && g.rgbOverride == 0) {
                            full = keywordLight(full, g.keywordRgb, 0.6f);
                        }
                        // folia「未点亮的字保持冷色」：暗档从未混色 inkRgb 派生，
                        // 只有亮档走关键字混色 —— 未唱关键字字不带淡色相
                        int dim = huiguangUnlitInk(inkRgb & 0xFFFFFF, huiguangNight);
                        // 翻译副行特效关时豁免「未唱压暗」（UNLIT_DIM 0.45 会把
                        // 副行压成看不清，用户实测）：只取夜色冰蓝成分保色调对比。
                        // 特效开时走正常暗档 —— 扫光经过前是未唱冷色，语义完整。
                        if (g.k < 0 && !f.transEffects) {
                            dim = mixRgb(inkRgb & 0xFFFFFF, HUIGUANG_ICE_RGB, huiguangNight * 0.55f);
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
                                        * (0.45f + 0.55f * huiguangNight);
                                boolean on = glowOn && glowMul > 0.02f;
                                int litGlow = on
                                        ? resolveGlowColor(settings, full, g.keywordRgb, g.rgbOverride)
                                        : 0;
                                host.drawSmoothGlyph(g.c, g.x, g.y, WorldLyricsState.LYRIC_SIZE,
                                        full, fa, g.rot, g.dx, g.dy, g.pop, glow, on, litGlow,
                                        g.rgbOverride != 0 ? g.rgbOverride : full);
                            }
                        }
                        // ---- 四芒闪点（folia stars 一比一校准）：逐字大小差
                        //      0.65~1.35 字号 ×(0.8+0.5flash)、静态转角 ±0.25rad +
                        //      随包络旋转（熄得越快转得越多）、位置上偏（多在字上半）。
                        if (g.huiguangFlash > 0.02f) {
                            float u = WorldLyricsState.seededJitter(g.k, 0L, 71, glyphs.seed) * 0.5f + 0.5f;
                            float starBase = 0.65f + u * 0.7f;
                            float starSize = WorldLyricsState.LYRIC_SIZE * starBase
                                    * (0.8f + 0.5f * g.huiguangFlash);
                            float rotDeg = (float) Math.toDegrees(
                                    WorldLyricsState.seededJitter(g.k, 0L, 85, glyphs.seed) * 0.25f)
                                    * (1f + (1f - g.huiguangFlash) * 0.6f);
                            float cx = g.x + WorldLyricsState.LYRIC_SIZE * 0.5f
                                    + WorldLyricsState.seededJitter(g.k, 0L, 71, glyphs.seed)
                                            * 0.22f * WorldLyricsState.LYRIC_SIZE;
                            float u2 = WorldLyricsState.seededJitter(g.k, 0L, 71, glyphs.seed + 1) * 0.5f + 0.5f;
                            float cy = g.y + WorldLyricsState.LYRIC_SIZE * 0.5f
                                    + (-0.62f + (float) Math.pow(u2, 1.4f) * 0.9f) * WorldLyricsState.LYRIC_SIZE;
                            int starInk = g.rgbOverride != 0 ? g.rgbOverride : (inkRgb & 0xFFFFFF);
                            int starGlow = settings.glowEnabled
                                    ? resolveGlowColor(settings, starInk, g.keywordRgb, g.rgbOverride)
                                    : starInk;
                            int argb = ((int) (Math.min(1f, row.alpha * g.huiguangFlash * 0.55f) * 255f) << 24)
                                    | (starGlow & 0xFFFFFF);
                            host.drawStar(cx, cy, starSize, rotDeg, argb);
                        }
                        continue;
                    }
                    if (sonnet) {
                        if (g.rgbOverride == 0 && g.sonnetHero && g.sonnetActive) {
                            rgb = CadenzaMotion.brighten(rgb, 0.18);
                        }
                        float sonnetGlowMul = glowMul * g.sonnetGlow;
                        boolean sonnetGlowOn = glowOn && sonnetGlowMul > 0.02f;
                        int sonnetGlowColor = sonnetGlowOn
                                ? resolveGlowColor(settings, rgb, g.keywordRgb, g.rgbOverride)
                                : 0;
                        int sonnetAccent = mixRgb(rgb, 0x8DEBFF, 0.52f) & 0xFFFFFF;
                        float centerX = g.x + host.smoothCharWidth(g.c, WorldLyricsState.LYRIC_SIZE)
                                * g.pop * 0.5f;
                        float centerY = g.y + WorldLyricsState.LYRIC_SIZE * g.pop * 0.5f;

                        if (settings.sonnetGlyphEffects) {
                            if (g.sonnetHero) {
                                drawSonnetHeroOutline(host, g, sonnetAccent);
                            }
                            drawSonnetChromaticFringe(host, g, rgb);
                        }

                        if (settings.sonnetDecorations && g.sonnetDecorationOwner
                                && ((g.sonnetGuideAlpha > 0.02f && g.sonnetGuideProgress > 0.01f)
                                || (g.sonnetFrameAlpha > 0.02f && g.sonnetFrameProgress > 0.01f))) {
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
                                g.rgbOverride != 0 ? g.rgbOverride : (rgb & 0xFFFFFF));
                        continue;
                    }
                    host.drawSmoothGlyph(g.c, g.x, g.y, WorldLyricsState.LYRIC_SIZE,
                            rgb, g.alpha, g.rot, g.dx, g.dy, g.pop, glowMul,
                            glowOn && glowMul > 0.02f, glowColor,
                            g.rgbOverride != 0 ? g.rgbOverride : (rgb & 0xFFFFFF));
                } else {
                    int pxRgb = g.rgbOverride != 0 ? g.rgbOverride : (inkRgb & 0xFFFFFF);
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

    /** GPU consumes no pixels; a rejected Picture is replayed by CPU in this same frame. */
    static boolean presentTrailCanvas(Host host, io.github.humbleui.skija.Picture picture, int slot) {
        int width = HuiguangTrailCanvas.canvasWidth();
        int height = HuiguangTrailCanvas.canvasHeight();
        if (picture != null) {
            try {
                if (host.drawGpuTrailCanvas(picture, width, height,
                        HuiguangTrailCanvas.offX(), HuiguangTrailCanvas.offY(),
                        HuiguangTrailCanvas.planeW(), HuiguangTrailCanvas.planeH(), 1f, slot)) return true;
            } catch (Throwable failure) {
                // Failure is local to GPU acceleration; preserve this frame via the raster path.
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
    private static int huiguangUnlitInk(int ink, float night) {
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
        if (glyph.sonnetFrameAlpha > 0.02f && glyph.sonnetFrameProgress > 0.01f) {
            drawSonnetFrame(host, glyph, accentRgb, centerX, centerY, cos, sin,
                    halfWidth + pad, halfHeight + pad);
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

    private static void drawSonnetFrame(Host host, WorldLyricsState.LyricGlyph glyph,
                                        int accentRgb, float centerX, float centerY,
                                        float cos, float sin, float halfWidth, float halfHeight) {
        int count = writeSonnetFrame(centerX, centerY, cos, sin, halfWidth, halfHeight,
                glyph.sonnetFrameProgress);
        host.drawTrail(SONNET_DECOR_XS, SONNET_DECOR_YS, count,
                withAlpha(accentRgb, glyph.sonnetFrameAlpha),
                WorldLyricsState.LYRIC_SIZE * 0.065f);
        int variant = Math.floorMod(glyph.k, 4);
        float ornamentSize = WorldLyricsState.LYRIC_SIZE * (variant == 1 ? 0.22f : 0.16f);
        float cornerAlpha = glyph.sonnetFrameAlpha * 0.9f;
        for (int i = 0; i < 4; i++) {
            float cornerX = i == 0 || i == 3 ? -halfWidth : halfWidth;
            float cornerY = i < 2 ? -halfHeight : halfHeight;
            drawSonnetParticle(host, centerX, centerY, cos, sin, cornerX, cornerY,
                    ornamentSize, glyph.rot + (variant == 3 ? 45f : i * 90f),
                    withAlpha(accentRgb, cornerAlpha));
        }
        if (variant == 2) {
            float sideSize = WorldLyricsState.LYRIC_SIZE * 0.12f;
            for (int i = 0; i < 4; i++) {
                float angle = (float) (Math.PI * 0.5 * i);
                drawSonnetParticle(host, centerX, centerY, cos, sin,
                        (float) Math.cos(angle) * halfWidth,
                        (float) Math.sin(angle) * halfHeight,
                        sideSize, glyph.rot + 45f,
                        withAlpha(0xFFFFFF, cornerAlpha * 0.8f));
            }
        }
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

    private static int writeSonnetFrame(float centerX, float centerY, float cos, float sin,
                                        float halfWidth, float halfHeight, float progress) {
        float distance = Math.max(0f, Math.min(1f, progress)) * 4f;
        int completedSides = Math.min(4, (int) distance);
        int count = 0;
        setSonnetFrameCorner(count++, 0, centerX, centerY, cos, sin, halfWidth, halfHeight);
        for (int i = 1; i <= completedSides; i++) {
            setSonnetFrameCorner(count++, i, centerX, centerY, cos, sin, halfWidth, halfHeight);
        }
        if (completedSides < 4) {
            float partial = distance - completedSides;
            if (partial > 0.001f) {
                float x0 = sonnetFrameX(completedSides, halfWidth);
                float y0 = sonnetFrameY(completedSides, halfHeight);
                float x1 = sonnetFrameX(completedSides + 1, halfWidth);
                float y1 = sonnetFrameY(completedSides + 1, halfHeight);
                float x = x0 + (x1 - x0) * partial;
                float y = y0 + (y1 - y0) * partial;
                setSonnetPoint(count++, centerX, centerY, cos, sin, x, y);
            }
        }
        return count;
    }

    private static void setSonnetFrameCorner(int index, int corner,
                                             float centerX, float centerY, float cos, float sin,
                                             float halfWidth, float halfHeight) {
        setSonnetPoint(index, centerX, centerY, cos, sin,
                sonnetFrameX(corner, halfWidth), sonnetFrameY(corner, halfHeight));
    }

    private static float sonnetFrameX(int corner, float halfWidth) {
        return corner == 0 || corner == 3 || corner == 4 ? -halfWidth : halfWidth;
    }

    private static float sonnetFrameY(int corner, float halfHeight) {
        return corner <= 1 || corner == 4 ? -halfHeight : halfHeight;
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

    /** 渐变 LUT 缓存（按快照 version + 档位组合；渲染线程单线程）。 */
    private static int cachedCoverVersion = -1;
    private static int cachedCoverMode = -1;
    private static boolean cachedCoverGradient;
    private static int[] cachedCoverLut;
    /** 主色缓存（同键）；-1 = 无封面色可用。 */
    private static int cachedCoverMain = -1;

    /**
     * 生效色板（4 色 0xRRGGBB，主色在前）：来源档为「自动提取」走封面快照，
     * 「手动」走 HudConfig 的 4 个手动 RGB 字段。快照/手动都不可用时返回 null。
     */
    static int[] effectiveCoverPalette(WorldLyricsSettings settings) {
        if (settings.coverColorMode == 0) return null;
        if (settings.coverColorMode == 1) {
            int[] snap = com.muoniumplayer.core.ncm.music.CoverGradientColors.snapshot();
            return snap != null && snap.length > 0 ? snap : null;
        }
        int[] manual = new int[] {
                HudConfig.worldLyricsCoverPaletteRgb0,
                HudConfig.worldLyricsCoverPaletteRgb1,
                HudConfig.worldLyricsCoverPaletteRgb2,
                HudConfig.worldLyricsCoverPaletteRgb3,
        };
        return manual;
    }

    /**
     * 色板 → 32 级渐变查找表：position∈[0,1] 在色序列上线性插值，单色直返。
     * 级数 = 同句 rgb 去重后的图集烘焙键数（缓存键含字色）——64 级会让一句话
     * 产生几十个新烘焙格，4 格/帧预算下后到的字要等好几帧才亮（渐变首帧的
     * 「逐字延迟」）。16→32 级：HDR bloom 晕格的晕色跟字色走，16 级下相邻字
     * 的晕色差被晕的可见半径放大出"色块接缝"；32 级减半且烘焙键仍受控
     * （晕格另有 4ms 毫秒闸 + LRU 兜底）。
     */
    private static int[] buildCoverLut(int[] colors) {
        int levels = 32;
        int[] lut = new int[levels];
        if (colors == null || colors.length == 0) return lut;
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

    /** 封面渐变 LUT（按快照 version+档位缓存；不可用时 null）。 */
    private static int[] coverGradientLut(WorldLyricsSettings settings) {
        if (!settings.coverColorGradient || settings.coverColorMode == 0) return null;
        int version = settings.coverColorMode == 1
                ? com.muoniumplayer.core.ncm.music.CoverGradientColors.version() : 0;
        if (version == cachedCoverVersion && cachedCoverMode == settings.coverColorMode
                && cachedCoverGradient && cachedCoverLut != null) {
            return cachedCoverLut;
        }
        int[] palette = effectiveCoverPalette(settings);
        cachedCoverLut = palette != null ? buildCoverLut(palette) : null;
        cachedCoverVersion = version;
        cachedCoverMode = settings.coverColorMode;
        cachedCoverGradient = true;
        return cachedCoverLut;
    }

    /** 封面主色（取色开、渐变关时的整句单色；不可用返回 -1 走原配色）。 */
    private static int coverMainColor(WorldLyricsSettings settings) {
        if (settings.coverColorMode == 0) return -1;
        int[] palette = effectiveCoverPalette(settings);
        return palette != null && palette.length > 0 ? palette[0] & 0xFFFFFF : -1;
    }

    // ==================== 绘光关键字着色（folia keywordColors 完整版） ====================

    /** 关键字表解析缓存（按设置字符串；渲染线程单线程）。 */
    private static String cachedKeywordSpec = "";
    private static String[] cachedKeywordWords = new String[0];
    private static int[] cachedKeywordColors = new int[0];

    /** 解析「词:RRGGBB,词:RRGGBB,…」设置串；非法项跳过，最多 12 项（烘焙预算护栏）。 */
    private static Object parseKeywordTable(String spec) {
        if (spec == null) spec = "";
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
        return new Object[] {cachedKeywordWords, cachedKeywordColors};
    }

    /**
     * 本句的关键字逐字匹配（folia resolveGlyphKeywordColors 的字符区间版）：
     * 整句非空白字符流上找关键字的完整命中（前后不能再与任何关键字续成更长
     * 命中——「花火」不染「火车」的火），命中区间按关键字色标记。
     */
    private static int[] matchKeywords(WorldLyricsState.SpawnedLine f) {
        String[] words = cachedKeywordWords;
        int[] colors = cachedKeywordColors;
        if (words.length == 0) return null;
        // 句身缓存（结果 = (lines, 表) 的纯函数）：每帧重建 StringBuilder/int[]
        // 是 R6 指出的可免分配 —— 表串引用不同或句不同才重算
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
        String flat = text.toString();
        int[] out = new int[flat.length()];
        // 区间语义（folia wordColoring）：先收集每个词的全部出现区间，命中区间
        // 被拒仅当存在「另一词」的出现与它相交（长词优先覆盖短词）—— 命中自身
        // 不参与相交判定（旧版的自我匹配让 ≥2 字词句中永不染色）。
        // words/colors 按「长度降序 + 原序稳定」排列调用（解析层已保证）。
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
        f.cachedKeywordSpecRef = cachedKeywordSpec;
        f.cachedKeywordResult = out;
        return out;
    }

    /**
     * folia keywordLight 一比一：关键字色先拉到满亮度只取色相，与光色按 amount
     * 混，再把混合结果归一回光色亮度——「关键字染色后仍是发光体」。
     */
    private static int keywordLight(int light, int keyword, float amount) {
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

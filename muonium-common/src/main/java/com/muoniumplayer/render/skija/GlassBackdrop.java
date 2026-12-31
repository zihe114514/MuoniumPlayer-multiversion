package com.muoniumplayer.render.skija;

import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.BackendTexture;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.ColorSpace;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.FilterTileMode;
import io.github.humbleui.skija.FramebufferFormat;
import io.github.humbleui.skija.GLTextureInfo;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.RuntimeEffect;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

/**
 * 背景取样：把<b>本帧游戏的最终画面</b>搞成一张 Skia 能采样的纹理，给玻璃材质当底。
 *
 * <h2>为什么非得自己拷一次</h2>
 * 本渲染层的 Skia 画在<b>自己的透明离屏</b>上，帧末才由 {@link SkijaHost#compositeFrame()} 盖回
 * 窗口默认帧缓冲（见 {@code GlSurfaceMixin} / {@code FramebufferMixin}）。因此
 * {@link SkijaEffects#backdropBlur} 那套 {@code saveLayer} 加 backdrop 只能糊到 Skia 自己
 * 已经画过的东西，<b>糊不到游戏画面</b>——桌面歌词那张毛玻璃卡片之所以成立，是因为要糊的内容
 * 本来就在同一个 Skia 图层里。想让玻璃面板透出的确实是「玩家此刻看到的画面」，只有一条路：
 * 把默认帧缓冲读出来，再作为一张图喂给 Skia。
 *
 * <h2>为什么采样点要挑在「我们的 HUD 还没上屏」那一刻</h2>
 * 延迟批处理的三棵树（1.21.11 / 26.2 / 26.3）上，那一刻就是帧末合成之前：窗口默认帧缓冲
 * （FBO 名 0）里正好是「世界 + 原版 GUI」的最终画面，而我们的 HUD 一个像素都还没盖上去。
 * 放到合成之后采，抄进去的背景就带上我们自己的界面，玻璃会变成「透自己」。即时合成的两棵
 * （1.20.1 / 1.21.1）没有这个时刻，改用 {@code beginFrame}，理由见 {@link #captureNow()}。
 *
 * <h2>为什么用 blit 而不是 glCopyTexImage2D</h2>
 * blit 是唯一能在 GPU 上<b>顺带缩小</b>的取法（读侧到写侧用 {@code GL_LINEAR}），而缩小本身就是
 * 一层廉价的预糊——玻璃底要的就是糊掉的画面，先降采样再糊比全分辨率糊便宜得多。
 * {@code glCopyTexImage2D} 只能 1:1。两者都是裸 GL 调用，五棵树通用，不碰 MC 的渲染 API，
 * 所以不随版本改名而变（对比 {@code ScreenCapture} 里那三条版本差异面）。
 *
 * <h2>没有读后写风险</h2>
 * 采集与 Skia 的绘制命令同属一个 GL 上下文、按提交顺序执行，而采集总是排在「本帧要用这张
 * 背景的绘制」之前（新树还额外排在上一次使用已经 flushAndSubmit 之后）。因此不需要双缓冲。
 *
 * <h2>坐标系</h2>
 * 默认帧缓冲是 GL 的左下原点，于是第 0 行纹理对应屏幕<b>底边</b>。包装成 Image 时用
 * {@link SurfaceOrigin#BOTTOM_LEFT} 让 Skia 内部翻转，上层继续按「(0,0) 在左上」用。
 * 注意这与 {@link SkijaImages#wrap} 相反——那边采的是 MC 用 {@code NativeImage} 上传的纹理，
 * 第 0 行就是顶边，所以那边用 {@code TOP_LEFT}。两处别抄错，抄错的表现是背景上下颠倒，
 * 而一块被糊住的背景恰恰最容易被当成「反正糊了，看不出反」。
 *
 * <h2>色彩编码</h2>
 * {@code -Dmuonium.glass.srgb=true} 把内部格式换成 {@code GL_SRGB8_ALPHA8}。默认关：
 * 现在这条链路（{@link SkijaHost} 合成）就是「按字节原样搬 + Skia 当 sRGB 读」，真机观感是对的；
 * 若某些版本的窗口默认帧缓冲带 sRGB 编码，blit 会做一次解码，画面就整体偏暗，
 * 那时把这个开关打开即可。留成开关是因为这事只能靠真机截图判，不值得赌。
 *
 * <h2>线程约束</h2>
 * 全部方法只能在渲染线程调用，且 GL 上下文为当前。
 */
public final class GlassBackdrop {

    private static final String TAG = "[MuoniumPlayer/GlassBackdrop] ";

    /**
     * 探针档：{@code -Dmuonium.debug.glass=true} 时每帧采集，并在界面上贴对比块
     * （见 {@code GlassBackdropProbe}）。正式档的开关已经接进 {@link #wanted()}
     * （主题强度 × 四个生效面），探针留着是为了「没选琉璃主题也能先看一眼采到的到底是什么」。
     */
    public static final boolean DEBUG_PROBE = Boolean.getBoolean("muonium.debug.glass");

    /** 探针档专用的采集倍率覆盖：正式档走 {@code HudConfig.glassBackdropScale}。 */
    private static final int PROBE_DOWNSCALE = Math.max(1, Integer.getInteger("muonium.glass.downscale", 1));

    /** 用 sRGB 内部格式采集（见类注释「色彩编码」）。 */
    private static final boolean SRGB_INTERNAL = Boolean.getBoolean("muonium.glass.srgb");

    /*
     * 这里曾经手写过三个 GL token，两个是错的（2026-09-30 真机查出）：
     * 把 {@code GL_READ_FRAMEBUFFER_BINDING} 写成 0x8CA6、把 {@code GL_DRAW_FRAMEBUFFER_BINDING}
     * 写成 0x8CA8 —— 正确值是 0x8CAA 与 0x8CA6。0x8CA8 其实是 {@code GL_READ_FRAMEBUFFER}
     * （一个 target，不是 pname），拿去问 glGetIntegerv 就是每次采集一句
     * {@code GL_INVALID_ENUM: Unknown parameter enum}，而它返回的是垃圾值，
     * 于是「把读/写帧缓冲绑回原样」这两句一直在还原错的东西。
     * 当时没被发现的原因很具体：查询之后紧跟着一句 {@code while (glGetError() != 0)} 清错误，
     * 把这条错误自己吃掉了，而 blit 之后的那次检查当然是干净的。
     * 结论：GL 常量一律用 LWJGL 的具名字段，编译期就能查出来，不要凭记忆写十六进制。
     */

    /** 采集目标。尺寸变了就整组重建。 */
    /** One capture target for the clean game/Screen underlay and one for the topmost Screen pass. */
    private static final class CaptureTarget {
        int textureId;
        int framebufferId;
        int width;
        int height;
        Image image;
        long captures;
        final BlurCache blur = new BlurCache();
        final int[] colorMask = new int[4];
        final float[] clearColor = new float[4];
    }

    // Render-thread demand, including requests before a first image is available.
    private static long sampleRequests;

    public static long sampleRequests() {
        return sampleRequests;
    }

    public static void skipBaseCapture() {
        topmostAvailable = false;
    }

    private static final CaptureTarget baseTarget = new CaptureTarget();
    private static final CaptureTarget topmostTarget = new CaptureTarget();

    /** True only while an island is being painted against the completed topmost Screen image. */
    private static boolean topmostRequested;
    /** Set only after a topmost capture was completed for the current render pass. */
    private static boolean topmostAvailable;

    /** 每个采集目标持有自己的预糊与 bloom，切换绘制层不释放另一层的 GPU 资源。 */
    static final class BlurCache {
        Image source;
        final BlurSlot[] slots = new BlurSlot[GlassBlurLevels.SLOTS];
        final GlassBlurLevels levels = new GlassBlurLevels();
        final BlurSlot bloomSlot = new BlurSlot();
        long bloomBuiltAtCapture = -1L;
        Shader bloomChild;
        Image bloomChildImage;

        BlurCache() {
            for (int i = 0; i < slots.length; i++) slots[i] = new BlurSlot();
        }
    }

    private static BlurCache blurCache(Image raw) {
        BlurCache cache = activeTarget().blur;
        if (cache.source != raw) {
            if (cache != topmostTarget.blur || !SkijaImages.externalSurfaces()) releaseBlurCache(cache);
            cache.source = raw;
        }
        return cache;
    }

    /** 一个预糊槽位的裸资源。字段留成包内可见，好让策略与探针直接读，不做封装。 */
    static final class BlurSlot {
        int textureId;
        int framebufferId;
        BackendRenderTarget backend;
        Surface surface;
        Image image;
        int width;
        int height;
    }

    /** 预糊这一层建不起来（只影响开销，不影响有没有玻璃）。 */
    private static boolean blurBroken;

    /** 上一次采集失败过（不完整的目标或 GL 报错），置位后不再重试，玻璃退回无背景模式。 */
    private static boolean broken;
    /** 是否已经打过「首次采集成功」那行日志。 */
    private static boolean firstCaptureUnlogged;
    /** 映射不可用只说一次：这事每帧都成立，刷屏会把日志冲走。 */
    private static boolean mappingWarned;
    /** 采集过的帧数与上一次耗时，探针用来读数。 */
    private static long captures;
    private static long lastCaptureNanos;
    /** 上一次发起采集的时刻，见 {@link #captureNow()} 里的时间闸。 */
    private static long lastCaptureStart;
    /** Last capture mode; a world/Screen transition must not wait for the normal capture interval. */
    private static boolean lastCaptureIncludedScreen;
    /** Topmost Screen capture has an independent rate limiter; base and topmost may occur in one frame. */
    private static long lastTopmostCaptureStart;
    /**
     * 每帧一档的时间闸：8ms（≈125fps 一帧），比这更快的那部分帧直接复用上一次采集。
     *
     * <p>两个消费者用它，而且它们<b>都不该看到面板自己</b>：探针档要判的就是「这一帧的画面
     * 进没进来」，压频率会把结论一起压掉；而设置里的「实时背景采集」（
     * {@code HudConfig.glassRealtimeCapture}）给的是「玻璃后面那一层跟着游戏一起动」——
     * 30Hz 的底在走位与转视角时会隔一两帧跳一下，那正是玩家说的「不稳」里能被眼睛抓住的
     * 一部分。这两笔开销都不在 blit 上（实测一次 0.4~1.1ms），而在它逼着预糊那一层每帧
     * 重做一遍全屏高斯（见 {@link #blurred(float)}，它按采集代数重做）。</p>
     */
    private static final long PER_FRAME_CAPTURE_INTERVAL_NANOS = 8_000_000L;
    /**
     * 正式档的时间闸：33ms，也就是背景最多 30Hz 更新。
     *
     * <p>真机第一次量下来一次采集是 0.41~1.07ms（1920x1009 → 960x504 的 blit），
     * 每帧都采等于白送掉百分之一到百分之六的帧预算，而静止画面换来的东西看不出来——这块画面
     * 出门就要被按 sigma 糊一遍。要看得出来的只有<em>动</em>的那部分，所以它现在是设置里
     * 一个手动档位，而不是默认（见 {@link #realtime()}）。</p>
     */
    private static final long CAPTURE_INTERVAL_NANOS = 33_000_000L;

    private GlassBackdrop() {
    }

    /**
     * 用户有没有要「实时背景采集」。
     *
     * <p>探针档也算实时：{@code GlassBackdropProbe} 判的「这一帧采到没采到」在 30Hz 下
     * 本来就测不出东西。</p>
     */
    public static boolean realtime() {
        return debugging() || com.muoniumplayer.core.settings.HudConfig.glassRealtimeCapture;
    }

    /**
     * 采集倍率。探针档读 JVM 属性（要能单独试 1/2/4 看画质与耗时的取舍），正式档读设置；
     * 设置里存的是 1~4 的整数，钳一下防着手改坏配置的人除出 0。
     */
    private static int downscale() {
        if (DEBUG_PROBE) {
            return PROBE_DOWNSCALE;
        }
        return Math.max(1, Math.min(4,
                com.muoniumplayer.core.settings.HudConfig.glassBackdropScale));
    }

    /**
     * 本帧该不该采。判据从严到宽三层：
     *
     * <ol>
     *   <li>开发探针：JVM 属性 {@code -Dmuonium.debug.glass=true}，或存在
     *       {@code config/muonium/dev_glass_probe} 文件（IDE 的 runClient 塞 JVM 参数不方便）。
     *       探针档永远采，这样主题没选琉璃也能先看一眼采到的到底是什么。</li>
     *   <li>主题的<b>真玻璃强度</b>为 0（{@code NCMTheme.getTrueGlassAmount()}）就整条链路不启动——
     *       默认那十四套主题一个像素都不多拷。读的是「动画中的强度」而不是「当前是不是琉璃」：
     *       从琉璃切走时玻璃要淡出 0.95 秒，那一刻强度还没到 0，得继续采，
     *       否则淡出过程中铺着一帧过期画面，看着像卡了一层脏玻璃。</li>
     *   <li>主题开着但四个生效面全关，同样不采。</li>
     *   <li>手机档（{@code GlassMobileTier.active()}）整档禁用：真玻璃一个像素都不会画，
     *       采集侧就必须同步归零——否则又是「不画玻璃照付采集钱」。放在主题判断之前，
     *       让「手机上误开了玻璃主题」也彻底静默。</li>
     *   <li>液态透镜的着色器编不出来（{@code unavailable} 已置位），真玻璃就一个像素都画不出
     *       ——绘制侧 {@code GlassLook.amount()} 已经把它判成 0，采集侧必须跟着停：每帧的
     *       全屏 blit 加预糊重建此时是纯白付钱，这正是手机 GL 翻译层编译失败时把帧预算
     *       打爆的主要浪费源。这里问的是 {@link GlassLiquidSurface#compiles()}（只看着色器
     *       本体能不能编），<b>不能</b>换成 {@link GlassLiquidSurface#available()}——那个还
     *       要求「已经有采集图」，塞进来就是「不采 → available 恒 false → 永远不采」的死锁。
     *       至于绘制时才炸（SkSL 编得过、GL 层跑不动）的情况：{@code draw()} 失败也会置
     *       {@code unavailable}，下一帧起这里自然停采，自愈。</li>
     * </ol>
     *
     * <p>文件那次问得慢（一秒一次）而不是每帧 stat：这个调用点每帧都跑。</p>
     */
    public static boolean wanted() {
        if (debugging()) {
            return true;
        }
        if (com.muoniumplayer.core.rendering.GlassMobileTier.active()) {
            return false;
        }
        // 聊天音乐卡只借用预糊背景，不依赖琉璃主题或液态折射着色器是否可编译。
        if (com.muoniumplayer.core.rendering.DownloadDynamicIsland.needsMusicCardBackdrop()) {
            return true;
        }
        if (com.muoniumplayer.core.screens.ncm.NCMTheme.getTrueGlassAmount() <= 0.001f) {
            return false;
        }
        if (!GlassLiquidSurface.compiles()) {
            return false;
        }
        return com.muoniumplayer.core.settings.HudConfig.glassSurfacePlayer
                || com.muoniumplayer.core.settings.HudConfig.glassSurfaceIsland
                || com.muoniumplayer.core.settings.HudConfig.glassSurfaceDesktopLyric
                || com.muoniumplayer.core.settings.HudConfig.glassSurfaceEditors;
    }

    /**
     * 探针档到底开没开——<b>只</b>问那两个开关，不含主题判据。
     *
     * <p>这个方法是 {@code GlassBackdropProbe} 的入口闸，和 {@link #wanted()} 必须分开：
     * 后者现在也包含「主题选了琉璃」，探针若继续读它，玩家一开真玻璃就会在屏幕左下角
     * 长出两块对比块。2026-09-29 真机第一次跑 P1 就踩了这个：删掉 {@code dev_glass_probe}
     * 文件后探针块还在，因为让采集成立的原因（琉璃主题）同时也让探针成立了。</p>
     */
    public static boolean debugging() {
        return DEBUG_PROBE || probeFilePresent();
    }

    private static boolean probeFilePresent() {
        long now = System.nanoTime();
        if (now - probeFlagCheckedAt >= PROBE_FLAG_INTERVAL_NANOS) {
            probeFlagCheckedAt = now;
            try {
                probeFlagOn = com.muoniumplayer.core.settings.ConfigPaths.DEV_GLASS_PROBE.isFile();
            } catch (Throwable ignored) {
                probeFlagOn = false;
            }
        }
        return probeFlagOn;
    }

    private static long probeFlagCheckedAt;
    private static boolean probeFlagOn;
    private static final long PROBE_FLAG_INTERVAL_NANOS = 1_000_000_000L;

    /**
     * 采一次当前的干净背景。调用点按树分：
     *
     * <ul>
     *   <li><b>1.21.11 / 26.2 / 26.3</b>：{@link SkijaHost#compositeFrame()} 开头。那三棵的 GUI
     *       是延迟批处理，我们的 HUD 统一攒到帧末才盖，所以那一刻默认帧缓冲正好是
     *       「本帧游戏最终画面 + 还不含我们的 HUD」。</li>
     *   <li><b>1.20.1 / 1.21.1</b>：{@link SkijaHost#beginFrame()} 建好 canvas 之后。
     *       那两棵每次 {@code endFrame} 就即时合成，帧末已经没有「不含我们 HUD」的时刻了；
     *       而 {@code beginFrame} 落在原版 HUD 之后（HUD 回调）或界面背景之后（GuiScreen），
     *       主帧缓冲里正好只剩游戏画面。一帧里可能出现多对 begin/end，靠下面那道时间闸
     *       保证一帧最多采一次——第二次采到就会把我们自己的界面抄进背景。</li>
     * </ul>
     *
     * <p>任何一步不对都只置 {@link #broken} 并退回不采集：玻璃材质拿不到背景时应当退化成
     * 现在这套渐变高光，而不是把整个 HUD 层带走。
     *
     * @param sourceFramebuffer 干净背景所在帧缓冲的 GL 名。它<b>按树不同</b>，所以由调用点给：
     *        延迟批处理的三棵传 {@code 0}（帧末时最终画面已经 blit 到窗口默认帧缓冲），
     *        即时合成的两棵传 Minecraft 当前绑定的主渲染目标（那两棵要到帧末才 blit，
     *        HUD 回调时窗口默认帧缓冲里还是上一帧的东西）。
     * @param sourceWidth 该帧缓冲的像素宽。由调用点给而不是自己去问窗口——
     *        {@code RenderLayerStaticTest} 钉着「渲染层只允许 SkijaHost 认识 Minecraft」，
     *        而 {@code SkijaHost} 本来就已经把这两个数算好了。
     * @param sourceHeight 该帧缓冲的像素高。
     */
    public static void captureNow(int sourceFramebuffer, int sourceWidth, int sourceHeight) {
        captureInto(sourceFramebuffer, sourceWidth, sourceHeight, false, false);
    }

    /** Capture the completed Screen into a separate texture used only by the Dynamic Island. */
    public static void captureTopmostNow(int sourceFramebuffer, int sourceWidth, int sourceHeight) {
        captureInto(sourceFramebuffer, sourceWidth, sourceHeight, true, true);
    }

    /** Screen visibility is used only to break the interval when switching world ↔ Screen. */
    public static void captureNow(int sourceFramebuffer, int sourceWidth, int sourceHeight,
                                  boolean screenVisible) {
        captureInto(sourceFramebuffer, sourceWidth, sourceHeight, screenVisible, false);
    }

    private static void captureInto(int sourceFramebuffer, int sourceWidth, int sourceHeight,
                                    boolean screenVisible, boolean topmost) {
        // A new base pass invalidates the previous Screen snapshot. If this frame has
        // no completed topmost pass, the island must fall back to the clean base image,
        // never to a stale Screen from an earlier frame.
        if (!topmost) {
            topmostAvailable = false;
        }
        // 这一层已经停用，或 Skia 上下文还没装出来（beginFrame 一次都没跑过），那就是没有消费者。
        if (broken || !wanted() || SkijaHost.isDisabled() || SkijaHost.context() == null) {
            return;
        }
        long startedAt = System.nanoTime();
        // 时间闸有两个作用：给 1.20.1/1.21.1 那种「一帧里多次 beginFrame」的树兜底，以及把
        // 正式档压在 30Hz（实测一次 blit 0.4~1.1ms，而这块画面出门还要整个糊一遍）。
        // 用户手动开了「实时背景采集」就每帧采——他要的正是玻璃背后那一层跟着画面走。
        long interval = realtime() ? PER_FRAME_CAPTURE_INTERVAL_NANOS : CAPTURE_INTERVAL_NANOS;
        // The topmost call is made only after a Screen has actually rendered. It must not
        // be throttled: two different Screens can be rendered inside one 33 ms window,
        // and reusing the previous Screen is exactly the stale-refraction bug this pass fixes.
        boolean sceneChanged = !topmost && captures > 0 && screenVisible != lastCaptureIncludedScreen;
        if (!topmost && startedAt - lastCaptureStart < interval && !sceneChanged) {
            return;
        }
        if (topmost) {
            lastTopmostCaptureStart = startedAt;
        } else {
            lastCaptureStart = startedAt;
        }
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            return;
        }
        int targetWidth = Math.max(1, sourceWidth / downscale());
        int targetHeight = Math.max(1, sourceHeight / downscale());
        CaptureTarget destination = topmost ? topmostTarget : baseTarget;
        if (!ensureTarget(destination, targetWidth, targetHeight)) {
            return;
        }

        int previousRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int previousDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        // ensureTarget restores its own texture binding. This pass only changes FBO state.
        int[] previousColorMask = destination.colorMask;
        GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 0, previousColorMask);
        float[] previousClearColor = destination.clearColor;
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, previousClearColor);
        boolean previousScissor = GL11.glGetBoolean(GL11.GL_SCISSOR_TEST);
        // 先把自己欠下的错误清干净：glGetError 是「取走并清零」，别处的残留会被下面的检查
        // 当成 blit 失败，症状是日志里来一句「停用背景采集」而画面其实好着。
        while (GL11.glGetError() != 0) {
            // 丢弃
        }
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFramebuffer);
        int sourceReadBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        try {
            // Minecraft changes the default framebuffer's read buffer during the live world
            // pipeline. If we inherit GL_NONE / a stale attachment, the blit succeeds but copies
            // black. Pause/menu rendering happens to leave GL_BACK selected, which is why this bug
            // only appears while the world is running. Select the correct buffer explicitly.
            GL11.glReadBuffer(sourceFramebuffer == 0 ? GL11.GL_BACK : GL30.GL_COLOR_ATTACHMENT0);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, destination.framebufferId);
            // Scissor affects the blit as well as the alpha-only clear below.
            if (previousScissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GL30.glBlitFramebuffer(0, 0, sourceWidth, sourceHeight,
                    0, 0, targetWidth, targetHeight,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
            forceOpaqueAlpha();
        } finally {
            // 绑定必须原样还回去：合成随后要把写侧绑到窗口默认帧缓冲，
            // 残留成我们的目标就会把 HUD 贴进背景纹理里，症状是「玻璃越来越亮地糊住自己」。
            // Read-buffer selection belongs to the source FBO. The caller's draw
            // selection never changed; glDrawBuffer here would erase its MRT layout.
            GL11.glReadBuffer(sourceReadBuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
            GL30.glColorMaski(0, previousColorMask[0] != 0, previousColorMask[1] != 0,
                    previousColorMask[2] != 0, previousColorMask[3] != 0);
            GL11.glClearColor(previousClearColor[0], previousClearColor[1],
                    previousClearColor[2], previousClearColor[3]);
            if (previousScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }

        int error = GL11.glGetError();
        if (error != 0) {
            broken = true;
            System.out.println(TAG + "blit 报 GL 错误 0x" + Integer.toHexString(error)
                    + "，已停用背景采集");
            return;
        }

        captures++;
        destination.captures++;
        if (sceneChanged) {
            destination.blur.levels.reset();
            destination.blur.bloomBuiltAtCapture = -1L;
        }
        if (topmost) {
            topmostAvailable = true;
        } else {
            lastCaptureIncludedScreen = screenVisible;
        }
        lastCaptureNanos = System.nanoTime() - startedAt;
        if (!firstCaptureUnlogged) {
            firstCaptureUnlogged = true;
            System.out.println(TAG + "首次背景采集完成 " + sourceWidth + "x" + sourceHeight
                    + " → " + targetWidth + "x" + targetHeight
                    + "（1/" + downscale() + "，" + (SRGB_INTERNAL ? "sRGB" : "RGBA8") + "）");
        }
    }

    /**
     * 把刚 blit 进来的这一帧的 alpha 通道强制刷成 1（RGB 原样保留）。
     *
     * <h2>为什么必须这么做</h2>
     * 1.21.11 的世界渲染往帧缓冲里写的 alpha 不是 1：天空这类纯背景像素 alpha=0，
     * 只有几何才是 1（2026-10-02 实测：岛后面那块天 = 160,194,255,<b>a0</b>）。这张纹理按
     * UNPREMUL 借给 Skia 之后，采样会先做预乘——a=0 的像素无论 RGB 多亮，到透镜
     * 着色器手里都是 (0,0,0,0)，折射出来的就是一块黑。暂停/编辑器预览之所以一直正常，
     * 是原版菜单那层压暗把整屏 alpha 抬回了 1；26.2/26.3 的世界管线写 alpha 1，
     * 所以那两棵从来见不到这个症状。把 alpha 刷成 1 对本来就不透明的树是无操作。
     *
     * <p>用 colorMask 只开 alpha 位清屏：RGB 已经在图里，再走一遍全屏 blit 就白花了。
     * 调用点处于 DRAW 绑定还是本类目标的时刻；colorMask/clearColor/scissor 由
     * {@link #captureNow(int, int, int)} 的 finally 统一还回去。</p>
     */
    private static void forceOpaqueAlpha() {
        GL30.glColorMaski(0, false, false, false, true);
        GL11.glClearColor(0f, 0f, 0f, 1f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    /**
     * 本帧可用的背景图；还没采到或已停用时返回 null。
     *
     * <p>返回的对象由本类持有，<b>调用方不要 close</b>。
     */
    public static Image image() {
        sampleRequests++;
        if (SkijaImages.externalSurfaces()) return activeTarget().image;
        return broken ? null : wrapIntoSkia(activeTarget());
    }

    /** The next UI pass samples this capture. The host owns the texture, this class owns the view. */
    public static int externalCaptureScale(int width, int height, boolean screenVisible) {
        if (!wanted() || SkijaHost.isDisabled()) return 0;
        int scale = downscale();
        long interval = realtime() ? PER_FRAME_CAPTURE_INTERVAL_NANOS : CAPTURE_INTERVAL_NANOS;
        if (baseTarget.image != null && baseTarget.width == Math.max(1, width / scale)
                && baseTarget.height == Math.max(1, height / scale) && screenVisible == lastCaptureIncludedScreen
                && System.nanoTime() - lastCaptureStart < interval) return 0;
        return scale;
    }

    public static void publishExternalCapture(Image image, int width, int height, boolean screenVisible) {
        if (image != baseTarget.image) {
            if (!SkijaImages.usesRasterTextures() && baseTarget.image != null && baseTarget.textureId == 0
                    && baseTarget.width == width && baseTarget.height == height) {
                // A fresh snapshot of the same input should not allocate a fresh filter pool.
                BlurCache cache = baseTarget.blur;
                if (cache.bloomChild != null) cache.bloomChild.close();
                cache.bloomChild = null;
                cache.bloomChildImage = null;
                cache.source = image;
                cache.bloomBuiltAtCapture = -1;
                GlassLiquidSurface.discardSnapshot(baseTarget.image);
                baseTarget.image.close();
            } else releaseTarget(baseTarget);
            baseTarget.image = image;
            baseTarget.width = width;
            baseTarget.height = height;
        }
        if (lastCaptureIncludedScreen != screenVisible) {
            baseTarget.blur.levels.reset();
            baseTarget.blur.bloomBuiltAtCapture = -1L;
        }
        lastCaptureIncludedScreen = screenVisible;
        lastCaptureStart = System.nanoTime();
        baseTarget.captures++;
        captures++;
    }

    private static Surface externalTop;
    private static boolean externalTopFailed;

    // Compose the previous clean game capture with this frame's completed HUD and player.
    // Never sample the surface currently receiving the island or the movie transition.
    static void prepareExternalTopmost(Surface hud, Surface screen) {
        topmostAvailable = false;
        if (externalTopFailed || baseTarget.image == null || !wanted() || (hud == null && screen == null)) return;
        int w = baseTarget.width, h = baseTarget.height;
        try {
            if (externalTop == null || externalTop.getWidth() != w || externalTop.getHeight() != h) {
                releaseExternalTop();
                externalTop = Surface.makeRenderTarget(SkijaHost.context(), false,
                        io.github.humbleui.skija.ImageInfo.makeN32Premul(w, h));
            }
            Canvas target = externalTop.getCanvas();
            target.drawImage(baseTarget.image, 0, 0);
            if (hud != null) drawDownscaled(target, hud, w, h);
            if (screen != null) drawDownscaled(target, screen, w, h);
            topmostTarget.image = externalTop.makeImageSnapshot();
            topmostTarget.width = w;
            topmostTarget.height = h;
            topmostTarget.captures++;
            topmostAvailable = true;
        } catch (RuntimeException | LinkageError error) {
            externalTopFailed = true;
            releaseExternalTop();
            System.err.println(TAG + "顶层玻璃回退游戏底图: " + error);
        }
    }

    private static void drawDownscaled(Canvas target, Surface source, int w, int h) {
        try (Image snapshot = source.makeImageSnapshot()) {
            target.drawImageRect(snapshot, io.github.humbleui.types.Rect.makeWH(source.getWidth(), source.getHeight()),
                    io.github.humbleui.types.Rect.makeWH(w, h), io.github.humbleui.skija.SamplingMode.LINEAR, null, true);
        }
    }

    static void endExternalTopmost() {
        topmostAvailable = false;
        GlassLiquidSurface.discardSnapshot(topmostTarget.image);
        if (topmostTarget.image != null) topmostTarget.image.close();
        topmostTarget.image = null;
        // Keep allocated filter surfaces, never retain a shader bound to an expired snapshot.
        BlurCache cache = topmostTarget.blur;
        if (cache.bloomChild != null) cache.bloomChild.close();
        cache.bloomChild = null;
        cache.bloomChildImage = null;
        cache.source = null;
        cache.levels.reset();
        cache.bloomBuiltAtCapture = -1L;
    }

    private static void releaseExternalTop() {
        if (externalTop != null) externalTop.close();
        externalTop = null;
        releaseTarget(topmostTarget);
        topmostAvailable = false;
    }

    public static void releaseExternalCapture() {
        releaseExternalTop();
        releaseTarget(baseTarget);
    }

    /** Select the isolated completed-Screen capture while painting the Dynamic Island. */
    public static boolean pushTopmost() {
        boolean previous = topmostRequested;
        topmostRequested = topmostAvailable && (topmostTarget.textureId != 0 || topmostTarget.image != null);
        return previous;
    }

    public static void popTopmost(boolean previous) {
        topmostRequested = previous;
    }

    private static CaptureTarget activeTarget() {
        return topmostRequested && (topmostTarget.textureId != 0 || topmostTarget.image != null)
                ? topmostTarget : baseTarget;
    }

    private static int backdropWidth() {
        return activeTarget().width;
    }

    private static int backdropHeight() {
        return activeTarget().height;
    }

    /**
     * <b>预糊</b>过的那张背景：与 {@link #image()} 同尺寸，只是整张已经按 {@code sigma} 高斯过一遍。
     *
     * <h2>为什么要多这一张</h2>
     * 一块玻璃要糊，靠的是绘制时给 paint 挂 {@code ImageFilter.makeBlur}，而 Skia 会为此
     * 单独开一层（saveLayer + 两趟可分离高斯）。整块面板一层时无所谓，<b>逐元素</b>就完全不同：
     * 一屏十行曲目、二十颗按钮、再加二级菜单里那几片，每帧就是三十多次开层。所以糊这件事
     * 挪到「每次采集之后做一次」，元素只负责贴。默认采集压在 30Hz
     * （{@link #CAPTURE_INTERVAL_NANOS}），于是这块糊的成本与帧率脱钩，只与刷新率有关。
     *
     * <h2>实时采集时这里就是那笔大头</h2>
     * 设置里开了「实时背景采集」以后 {@link #captures()} 每帧都在走，这一层也就<b>每帧</b>
     * 重糊一遍全屏。面板 blit 只要 0.4~1.1ms，而这里是 960x504 的两趟可分离高斯——真正
     * 让实时档需要一台好电脑的正是这一句，不是采集本身。
     *
     * <h2>失败就退回原路</h2>
     * 返回 {@code null} 时调用方（{@code SkijaEffects.frostedBackdrop}）继续走它原来那套
     * 「自己挂 blur 滤镜」的画法。<b>预糊是优化，不是依赖</b>：建不起来的那台机器上玻璃照样在，
     * 只是回到逐面板糊的开销。
     *
     * @param sigma 高斯半径（GUI 单位，来自设置里的「背景模糊强度」）
     */
    public static Image blurred(float sigma) {
        Image raw = image();
        BlurCache cache = blurCache(raw);
        GlassBlurLevels blurLevels = cache.levels;
        BlurSlot[] blurSlots = cache.slots;
        long captures = activeTarget().captures;
        if (raw == null || blurBroken || sigma <= 0.004f) {
            return null;
        }
        // 半高斯半径一档就够：滑块是连续的，按整数分档会让「拖滑块的过程中」每帧重建一次。
        float key = Math.round(sigma * 2f);
        blurLevels.beginCapture(captures);
        int hit = blurLevels.find(key, captures);
        if (hit >= 0) {
            blurLevels.touch(hit);
            return borrowBlur(SkijaHost.context(), blurSlots[hit]);
        }
        // 预算花完就不糊新一档了，借本代数里已经糊好的那一档：差半档半径看不出来，
        // 多一遍全屏高斯看得出来（实时档下每一档都是每付一次的钱）。
        if (blurLevels.overBudget()) {
            int borrowed = blurLevels.nearest(key, captures);
            if (borrowed >= 0) {
                blurLevels.touch(borrowed);
                return borrowBlur(SkijaHost.context(), blurSlots[borrowed]);
            }
            // 一档都没建过（第一次请求就撞上预算为 0 的边界）→ 往下照常建，绝不能返回 null，
            // 那等于让玻璃整层消失。
        }
        return rebuildBlur(cache, raw, sigma, key, blurLevels.allocate(key, captures));
    }

    /**
     * 转场路径的预糊档：能借就借（免掉一遍全屏高斯），但<b>只借窗口内的</b>。
     *
     * <h2>借档的年龄上限是怎么来的</h2>
     * 播放器开场/收起动画期间液态透镜整面关闭（见 {@code GlassLook.paintFrost} 的转场分流），
     * 而透镜正是那个每个采集代数都会把预糊档重糊一遍的消费者。也就是说转场期间没有任何人
     * 刷新播放器那一档——本方法若无年龄上限地「借上一代」，借到的其实是<b>上一次开界面</b>
     * 时糊的那张：整段开场动画透的都是旧截图，直到转场结束透镜接管才变成当前画面
     * （2026-10-08 玩家报的「打开 GUI 背景是上次的缓存」就是它）。所以借档必须带年龄闸
     * {@link #STALE_BORROW_CAPTURES}（转场窗口宽限，见常量注释）；再旧就是另一个时代的画面，
     * 按本代数现糊一遍。
     *
     * <h2>现糊那一遍的价钱</h2>
     * 与界面全开时透镜每个采集代数都付的那一遍完全相同（默认 30Hz 采集下约每 9 代付一次），
     * 槽位复用、不新建 FBO，且仍受
     * {@link GlassBlurLevels#REBUILDS_PER_CAPTURE} 预算约束。预糊这一层建不起来时
     * {@link #rebuildBlur} 返回 {@code null}，调用方退回贴<b>当前</b>原图——也还是当前画面。
     */
    public static Image blurredCached(float sigma) {
        Image raw = image();
        BlurCache cache = blurCache(raw);
        GlassBlurLevels blurLevels = cache.levels;
        BlurSlot[] blurSlots = cache.slots;
        long captures = activeTarget().captures;
        if (raw == null || blurBroken) {
            return null;
        }
        if (sigma <= 0.004f) {
            return raw;
        }
        float key = Math.round(sigma * 2f);
        blurLevels.beginCapture(captures);
        int hit = blurLevels.find(key, captures);
        if (hit >= 0) {
            blurLevels.touch(hit);
            return borrowBlur(SkijaHost.context(), blurSlots[hit]);
        }
        int borrowed = blurLevels.nearest(key, captures);
        if (borrowed >= 0) {
            blurLevels.touch(borrowed);
            return borrowBlur(SkijaHost.context(), blurSlots[borrowed]);
        }
        int stale = blurLevels.nearestStale(key, captures, STALE_BORROW_CAPTURES);
        if (stale >= 0) {
            blurLevels.touch(stale);
            return borrowBlur(SkijaHost.context(), blurSlots[stale]);
        }
        // 旧档太旧（典型：开场动画遇上上一场界面留下的档）→ 按本代数现糊，
        // 这正是全开状态每个代数都在付的那一遍高斯。
        if (blurLevels.overBudget()) {
            // 预算被同帧别的面花完了：退回无年龄借用，旧画面好过玻璃消失，
            // 与 blurred() 的预算兜底同一套哲学；下一个代数就有预算了。
            int anyStale = blurLevels.nearestStale(key, captures, Long.MAX_VALUE);
            if (anyStale >= 0) {
                blurLevels.touch(anyStale);
                return borrowBlur(SkijaHost.context(), blurSlots[anyStale]);
            }
            // 连一档旧档都没有（本代第一次请求就撞上预算为 0 的边界）→ 往下照常建，
            // 绝不能返回 null，那等于让玻璃整层消失。
        }
        return rebuildBlur(cache, raw, sigma, key, blurLevels.allocate(key, captures));
    }

    /**
     * 转场借档的年龄上限（采集代数）。1 = 「落后一帧」：默认 30Hz 采集下即 ≤33ms，
     * 快速关了再开的交接第一帧照样免糊；超过它就是上一场界面的残影，必须重建。
     *
     * <p>8 = 转场窗口内的免糊宽限（默认 30Hz 采集下 ≈264ms）。转场期间液态透镜整面关闭，
     * <b>没有任何消费者</b>按代数刷新预糊槽，于是「落后一帧」的口径在整段动画里退化成
     * 「糊一代 → 借一代 → 档过期 → 再糊一代」的交替：每两代付一遍全屏两趟高斯，
     * 一条 880ms 的展开要做十几次，正是「打开时一卡一卡」的主力。放宽到 8 代后借档不刷新
     * 建档代，所以大约每 9 代（≈264ms）仍要现糊一次——880ms 展开从 ~13 次降到 ~3-4 次，
     * 尖峰密度降一个数量级；观感无损 ——
     * 玻璃后面本来就是一张糊底，落后约 1/4 秒的画面在动画进行中分辨不出来，
     * 且转场结束透镜接管后立刻恢复逐代刷新。30Hz 之外的采集频率按比例自然伸缩。</p>
     */
    private static final long STALE_BORROW_CAPTURES = 8L;
    /** 建（或重建）第 {@code slot} 档预糊。失败仍保留逐面板模糊兜底。 */
    private static Image rebuildBlur(BlurCache cache, Image raw, float sigma, float key, int slot) {
        GlassBlurLevels blurLevels = cache.levels;
        BlurSlot[] blurSlots = cache.slots;
        long captures = activeTarget().captures;
        DirectContext context = SkijaHost.context();
        if (context == null || backdropWidth() <= 0 || backdropHeight() <= 0 || slot < 0) {
            return null;
        }
        try {
            if (!ensureBlurTarget(blurSlots[slot])) {
                return null;
            }
            try (ImageFilter blur = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP);
                 Paint paint = new Paint().setImageFilter(blur)) {
                Canvas canvas = blurSlots[slot].surface.getCanvas();
                // CLAMP 的糊是在图内做的，整张图铺满画一次就是完整结果，不需要先 clear。
                canvas.drawImage(raw, 0f, 0f, paint);
            }
            finishFilter(context, blurSlots[slot]);
            blurLevels.markBuilt(slot, key, captures);
            return borrowBlur(context, blurSlots[slot]);
        } catch (Throwable failure) {
            blurBroken = true;
            releaseAllBlurTargets();
            System.out.println(TAG + "预糊背景建不出来，玻璃退回逐面板自己糊（功能不受影响）: " + failure);
            return null;
        }
    }

    /**
     * 第 {@code slot} 档预糊目标：一张同尺寸纹理 + 自己的 FBO，包成一块 Skia 画布。
     *
     * <p>尺寸跟着采集目标走，所以倍率与窗口一改就要整组重建。纹理所有权仍在 GL 这边
     * （{@code borrow} 而不是 {@code adopt}），Skia 只借看，不会替我们删。</p>
     */
    private static boolean ensureBlurTarget(BlurSlot target) {
        if (target.surface != null && target.width == backdropWidth() && target.height == backdropHeight()) {
            return true;
        }
        releaseBlurTarget(target);
        if (SkijaImages.externalSurfaces()) {
            target.width = backdropWidth();
            target.height = backdropHeight();
            target.surface = Surface.makeRenderTarget(SkijaHost.context(), false,
                    io.github.humbleui.skija.ImageInfo.makeN32Premul(target.width, target.height));
            return target.surface != null;
        }
        target.textureId = GL11.glGenTextures();
        target.framebufferId = GL30.glGenFramebuffers();
        if (target.textureId == 0 || target.framebufferId == 0) {
            blurBroken = true;
            releaseBlurTarget(target);
            System.out.println(TAG + "预糊目标的 GL 对象建不出来，玻璃退回逐面板自己糊");
            return false;
        }
        int previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int previousFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.textureId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            com.muoniumplayer.compat.gl.GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat(),
                    backdropWidth(), backdropHeight(), 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                    (java.nio.ByteBuffer) null);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.framebufferId);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, target.textureId, 0);
            if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER)
                    != GL30.GL_FRAMEBUFFER_COMPLETE) {
                blurBroken = true;
                releaseBlurTarget(target);
                System.out.println(TAG + "预糊目标不完整，玻璃退回逐面板自己糊");
                return false;
            }
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousFramebuffer);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
        }
        DirectContext context = SkijaHost.context();
        target.backend = BackendRenderTarget.makeGL(backdropWidth(), backdropHeight(), 0, 0,
                target.framebufferId, FramebufferFormat.GR_GL_RGBA8);
        target.surface = Surface.wrapBackendRenderTarget(context, target.backend,
                // 与采集目标同一个原点约定：这块 FBO 是 Skia 画出来的，而它写的那张纹理
                // 之后要按 BOTTOM_LEFT 借给 Skia 读（见 wrapIntoSkia），两头必须同一套朝向。
                SurfaceOrigin.BOTTOM_LEFT, ColorType.RGBA_8888, ColorSpace.getSRGB());
        if (target.surface == null) {
            blurBroken = true;
            releaseBlurTarget(target);
            System.out.println(TAG + "预糊目标包不成 Skia 画布，玻璃退回逐面板自己糊");
            return false;
        }
        target.width = backdropWidth();
        target.height = backdropHeight();
        return true;
    }

    /** 预糊纹理借给 Skia 的视图：只在尺寸变化后重建，理由同 {@link #wrapIntoSkia()}。 */
    private static Image borrowBlur(DirectContext context, BlurSlot target) {
        if (SkijaImages.externalSurfaces() && target.image == null && target.surface != null) {
            target.image = target.surface.makeImageSnapshot();
        }
        if (target.image != null || target.textureId == 0 || context == null) {
            return target.image;
        }
        BackendTexture backend = BackendTexture.makeGL(target.width, target.height, false,
                new GLTextureInfo(GL11.GL_TEXTURE_2D, target.textureId, internalFormat()));
        target.image = Image.borrowTextureFrom(context, backend, SurfaceOrigin.BOTTOM_LEFT,
                ColorType.RGBA_8888, ColorAlphaType.UNPREMUL, ColorSpace.getSRGB(), null);
        if (target.image == null) {
            blurBroken = true;
        }
        return target.image;
    }

    private static void releaseBlurTarget(BlurSlot target) {
        if (target.image != null) {
            GlassLiquidSurface.discardSnapshot(target.image);
            target.image.close();
            target.image = null;
        }
        if (target.surface != null) {
            target.surface.close();
            target.surface = null;
        }
        if (target.backend != null) {
            target.backend.close();
            target.backend = null;
        }
        if (target.framebufferId != 0) {
            GL30.glDeleteFramebuffers(target.framebufferId);
            target.framebufferId = 0;
        }
        if (target.textureId != 0) {
            GL11.glDeleteTextures(target.textureId);
            target.textureId = 0;
        }
        target.width = 0;
        target.height = 0;
    }

    /** 上下文丢失后的引用清理，不再调用 GL。 */
    private static void clearBlurTarget(BlurSlot slot) {
        slot.image = null;
        slot.surface = null;
        slot.backend = null;
        slot.textureId = 0;
        slot.framebufferId = 0;
        slot.width = 0;
        slot.height = 0;
    }

    private static void releaseBlurCache(BlurCache cache) {
        if (cache.bloomChild != null) cache.bloomChild.close();
        cache.bloomChild = null;
        cache.bloomChildImage = null;
        for (BlurSlot slot : cache.slots) releaseBlurTarget(slot);
        releaseBlurTarget(cache.bloomSlot);
        cache.bloomBuiltAtCapture = -1L;
        cache.source = null;
        cache.levels.reset();
    }

    /** 上下文失效或整层失败时才回收两组缓存，正常换层只选取各自的资源。 */
    private static void releaseAllBlurTargets() {
        releaseBlurCache(baseTarget.blur);
        releaseBlurCache(topmostTarget.blur);
    }

    // ------------------------------------------------------------------
    // bloom：亮部溢出
    // ------------------------------------------------------------------

    /** bloom 这一层建不起来：只少一股亮晕，玻璃本身一点不变。 */
    private static boolean bloomBroken;
    private static RuntimeEffect bloomEffect;
    private static boolean bloomEffectUnavailable;

    /** 亮度阈值（sRGB 相对亮度 0..1）：低于这条的一律不参与 bloom。 */
    static final float BLOOM_THRESHOLD = 0.55f;
    /** 阈值到全亮之间的窗口宽度；窗口内做平方衰减，所以没有硬边。 */
    static final float BLOOM_WINDOW = 0.45f;
    /**
     * bloom 的高斯半径 = 这一面的模糊档 × 系数，并且<em>有下限</em>。
     *
     * <p>下限是给「背景模糊推到 0」那台机器留的：那一档为 0 时预糊整层不存在，
     * 但 bloom 要的只是一团散开的亮斑，跟磨砂没关系。</p>
     */
    private static final float BLOOM_SIGMA_FACTOR = 1.6f;
    private static final float BLOOM_SIGMA_FLOOR = 6f;

    /**
     * 亮部提取：按相对亮度开一道窗口，窗口内平方衰减。
     *
     * <p>为什么在 SkSL 里做而不用 {@code ColorFilter.makeMatrix}：Skia 那份颜色矩阵的偏移列
     * 到底是 0..1 还是 0..255，五棵树与两次 Skia 版本的说法不一样，写错了的症状是
     * 「整张 bloom 全黑」或「整张都是灰」——两种都在糊着的底上看不出来。自己写就不可能有这种歧义。</p>
     */
    private static final String BLOOM_SKSL = """
            uniform shader uRaw;
            uniform float4 uParams;   // x = 阈值, y = 窗口宽度, zw 备用

            half4 main(float2 xy) {
                float4 c = uRaw.eval(xy);
                float l = dot(c.rgb, float3(0.2126, 0.7152, 0.0722));
                float k = clamp((l - uParams.x) / max(uParams.y, 1e-4), 0.0, 1.0);
                k *= k;
                return half4(half3(clamp(c.rgb, float3(0.0), float3(1.0)) * k), 1.0);
            }
            """;

    /**
     * 设置里那一档「玻璃亮部溢出」，钳过之后的值。
     *
     * <p>0 = 整条链路一格都不许多画：不建纹理、不做亮部提取、不做高斯，
     * {@link #bloom()} 直接返回 null，{@code SkijaEffects} 那边连一次 drawImage 都不发。
     * 这一条是被 {@code GlassBloomStaticTest} 钉着的——「新加的开销默认必须是零」。</p>
     */
    public static float bloomStrength() {
        float strength = com.muoniumplayer.core.settings.HudConfig.glassBloom;
        return strength > 0f && strength <= 1f ? strength : 0f;
    }

    /**
     * 本帧可用的 bloom 图；没有背景、强度为 0、或这一层建不起来时为 null。
     *
     * <p>与预糊同一个刷新节奏：每次采集之后重做一次，而不是每帧（{@link #captures()} 就是判据）。
     * 强度滑块拖动时<b>不</b>重建——滑块只改最后叠加那一层的 alpha，图本身与强度无关，
     * 这一点和预糊相反（预糊的半径就是它的身份）。</p>
     */
    public static Image bloom() {
        if (bloomBroken || bloomStrength() <= 0f) {
            return null;
        }
        Image raw = image();
        if (raw == null || SkijaHost.isDisabled()) {
            return null;
        }
        BlurCache cache = blurCache(raw);
        if (cache.bloomSlot.image != null && cache.bloomBuiltAtCapture == activeTarget().captures) {
            return cache.bloomSlot.image;
        }
        return rebuildBloom(cache, raw);
    }

    /** 只借用当前采集代数已经建好的亮部溢出纹理，不在灵动岛转场中现场重建。 */
    public static Image bloomCached() {
        if (bloomBroken || bloomStrength() <= 0f) {
            return null;
        }
        Image raw = image();
        if (raw == null || SkijaHost.isDisabled()) {
            return null;
        }
        BlurCache cache = blurCache(raw);
        if (cache.bloomSlot.image != null && cache.bloomBuiltAtCapture == activeTarget().captures) {
            return cache.bloomSlot.image;
        }
        return null;
    }
    private static Image rebuildBloom(BlurCache cache, Image raw) {
        BlurSlot bloomSlot = cache.bloomSlot;
        DirectContext context = SkijaHost.context();
        if (context == null || backdropWidth() <= 0 || backdropHeight() <= 0) {
            return null;
        }
        RuntimeEffect effect = bloomEffect();
        Shader child = bloomChild(cache, raw);
        if (effect == null || child == null) {
            return null;
        }
        float sigma = Math.max(BLOOM_SIGMA_FLOOR, blurSigma() * BLOOM_SIGMA_FACTOR);
        try {
            if (!ensureBlurTarget(bloomSlot)) {
                return null;
            }
            try (Data uniforms = bloomUniforms(effect);
                 Shader bright = effect.makeShader(uniforms, new Shader[]{child});
                 ImageFilter spread = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP);
                 Paint paint = new Paint().setImageFilter(spread)) {
                if (bright == null) {
                    bloomBroken = true;
                    return null;
                }
                paint.setShader(bright);
                Canvas canvas = bloomSlot.surface.getCanvas();
                canvas.drawRect(io.github.humbleui.types.Rect.makeXYWH(0f, 0f,
                        (float) backdropWidth(), (float) backdropHeight()), paint);
            }
            finishFilter(context, bloomSlot);
            cache.bloomBuiltAtCapture = activeTarget().captures;
            return borrowBlur(context, bloomSlot);
        } catch (Throwable failure) {
            bloomBroken = true;
            releaseBlurTarget(bloomSlot);
            System.out.println(TAG + "亮部溢出那层建不出来，玻璃少一圈亮晕（功能不受影响）: " + failure);
            return null;
        }
    }

    private static void finishFilter(DirectContext context, BlurSlot slot) {
        if (!SkijaImages.externalSurfaces()) {
            context.flush(slot.surface);
        } else if (slot.image != null) {
            slot.image.close();
            slot.image = null;
        }
    }

    private static RuntimeEffect bloomEffect() {
        if (bloomEffect == null && !bloomEffectUnavailable) {
            try {
                bloomEffect = RuntimeEffect.makeForShader(BLOOM_SKSL);
            } catch (Throwable failure) {
                bloomEffectUnavailable = true;
                System.out.println(TAG + "亮部提取着色器编译失败，这一层停用: " + failure);
            }
        }
        return bloomEffect;
    }

    /** uniform 就一个 float4：阈值、窗口，后两格是留的位（Skia 要 16 字节对齐）。 */
    private static Data bloomUniforms(RuntimeEffect effect) {
        java.nio.ByteBuffer buf = java.nio.ByteBuffer
                .allocate(Math.max(16, effect.getUniformSize()))
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        buf.putFloat(BLOOM_THRESHOLD).putFloat(BLOOM_WINDOW).putFloat(0f).putFloat(0f);
        return Data.makeFromBytes(buf.array());
    }

    private static Shader bloomChild(BlurCache cache, Image raw) {
        if (cache.bloomChild != null && cache.bloomChildImage == raw) {
            return cache.bloomChild;
        }
        if (cache.bloomChild != null) {
            cache.bloomChild.close();
            cache.bloomChild = null;
            cache.bloomChildImage = null;
        }
        try {
            cache.bloomChild = raw.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP);
            cache.bloomChildImage = raw;
            return cache.bloomChild;
        } catch (Throwable failure) {
            bloomBroken = true;
            System.out.println(TAG + "背景图包不成 shader，亮部溢出停用: " + failure);
            return null;
        }
    }

    /** 给探针与静态测试：亮部提取的 SkSL 源码。 */
    public static String bloomSource() {
        return BLOOM_SKSL;
    }

    /** bloom 那层此刻活着吗（建不起来时 false，玻璃照样画）。 */
    public static boolean bloomBroken() {
        return bloomBroken;
    }

    /** 背景纹理尺寸（设备像素）。 */
    public static int width() {
        return backdropWidth();
    }

    public static int height() {
        return backdropHeight();
    }

    /**
     * 此刻「画布局部单位 → 背景<b>图像素</b>」的映射；采不到、映射不出，一律返回 {@code null}。
     *
     * <h2>为什么不接调用方报上来的倍率</h2>
     * 玻璃要采的是屏幕上那块位置，而调用点的坐标活在它自己的局部空间里：灵动岛外面套着
     * 用户的尺寸缩放与入场缩放（{@code scaleAtPos} 带轴心），HUD 编辑器套着设计空间与面板
     * 出场动画，播放器那一层套着窗口自适应。以前这些倍率由每个调用点各自算给玻璃，代价是
     * <b>错了也看不出来</b>——底图整块糊着，画面偏移在截图上和「本来就该长这样」没有区别
     * （2026-09-29 复查时发现灵动岛在尺寸档位 ≠ 1 时透的是屏幕别处的画面，而轴心平移更是
     * 纯倍率表达不出来的）。改成直接问 Skia：{@code local → device} 的矩阵就是画这块矩形
     * <em>将要</em>用的那个矩阵，它天然包含轴心、平移与每一层缩放，调用点再无倍率可报错。
     *
     * <h2>只认「正的轴向缩放 + 平移」</h2>
     * 背景图是轴对齐的一张，源矩形只能轴对齐地取。矩阵里一旦有旋转或错切，画布局部的那个
     * 矩形映到屏幕上就变成一个斜四边形，轴对齐的外接框会采到邻接的画面——那比没有玻璃更
     * 像 bug。所以这里直接返回 {@code null}，让调用点退回它自己那套假玻璃画法。
     */
    public static Mapping mapping(Canvas canvas) {
        if (canvas == null || image() == null) {
            return null;
        }
        float[] m;
        try {
            m = canvas.getLocalToDeviceAsMatrix33().getMat();
        } catch (Throwable failure) {
            logOnce("读画布矩阵失败，玻璃这一帧不铺背景: " + failure);
            return null;
        }
        Mapping mapped = mappingFromMatrix(m, Math.max(1, downscale()));
        if (mapped == null && m != null && m.length >= 9) {
            logOnce("画布矩阵给不出轴对齐的背景取样（旋转/错切/镜像），玻璃退回假玻璃画法");
        }
        return mapped;
    }

    /**
     * 同一件事，只问的对象换成<em>一份矩阵</em>而不是活画布。
     *
     * <p>给融合批次用：那一组的条目坐标活在开组那一刻那套坐标系里，而收尾可能发生在
     * 别的矩阵下（组里最后那块控件的 push 还没 pop 干净、或容器又平移了一段）。取样档必须
     * 跟着<em>坐标那套</em>矩阵算，否则「这一圈折的是画面别处」——而它只有几像素、背后又糊着，
     * 截图上判不出来。</p>
     */
    static Mapping mapping(float[] deviceMatrix) {
        if (image() == null || deviceMatrix == null) {
            return null;
        }
        return mappingFromMatrix(deviceMatrix, Math.max(1, downscale()));
    }

    /**
     * {@link #mapping(Canvas)} 里那层纯数学，单独拎出来是因为真机上矩阵只能从活画布读，
     * 而它错了要付的代价是「整块玻璃透的是屏幕别处的画面」——这种账必须在 JVM 里用喂进去的
     * 矩阵算得清，{@code GlassCoordinateStaticTest} 钉的就是这里。
     *
     * @param down 采集倍率：背景图每一个像素对应 {@code down} 个设备像素
     */
    static Mapping mappingFromMatrix(float[] m, float down) {
        if (m == null || m.length < 9 || down <= 0f) {
            return null;
        }
        // Skia 的 3x3 按行存：[sx, kx, tx, ky, sy, ty, p0, p1, p2]
        float scaleX = m[0] / down;
        float scaleY = m[4] / down;
        if (Math.abs(m[1]) > 1e-3f || Math.abs(m[3]) > 1e-3f
                || Math.abs(m[6]) > 1e-3f || Math.abs(m[7]) > 1e-3f
                || Math.abs(m[8] - 1f) > 1e-3f) {
            // 旋转/错切/透视下画布局部那个矩形映到屏幕是一个斜四边形，
            // 轴对齐的外接框会采进邻接的画面——那比没有玻璃更像 bug，直接不采。
            return null;
        }
        if (scaleX <= 1e-4f || scaleY <= 1e-4f) {
            // 负=镜像，零=退化。这两种都不该去采背景。
            return null;
        }
        return new Mapping(scaleX, scaleY, m[2] / down, m[5] / down);
    }

    /**
     * 「画布局部单位 → 背景图像素」的仿射：{@code tex = scale * local + offset}。
     *
     * <p>由 {@link #mapping(Canvas)} 每帧现算，因为矩阵每帧都不同（缩放动画、窗口变化）。
     * 两个轴分开存，是因为播放器那一层允许 x/y 系数不相等（{@code WindowAdaptiveScale}）。</p>
     */
    public static final class Mapping {
        /** 局部单位 → 图像素，x 轴倍率。 */
        public final float scaleX;
        public final float scaleY;
        /** 局部 x=0 落在图像素的哪一列（轴心缩放的平移就体现在这里）。 */
        public final float offsetX;
        public final float offsetY;

        Mapping(float scaleX, float scaleY, float offsetX, float offsetY) {
            this.scaleX = scaleX;
            this.scaleY = scaleY;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
        }

        /** 局部 x → 图像素列。没有错切，所以与 y 无关。 */
        public float textureX(float localX) {
            return scaleX * localX + offsetX;
        }

        public float textureY(float localY) {
            return scaleY * localY + offsetY;
        }
    }

    /** 内部格式：默认按字节原样搬（RGBA8），逃生开关打开才让驱动做一次 sRGB 解码。 */
    private static int internalFormat() {
        return SRGB_INTERNAL ? GL21.GL_SRGB8_ALPHA8 : GL11.GL_RGBA8;
    }

    /**
     * 设置里那一档「背景模糊强度」，钳过之后的值（0 = 不糊，只压暗）。
     *
     * <p>放在这里而不是留在 {@code GlassLook}，是因为预糊这一层归本类管，而糊它的两处
     * （贴背景、折边缘）必须用<em>同一个</em>半径——两头各读一次配置，滑块一动就会出现
     * 「面板糊成一片、元素边缘却折着清晰画面」这种一半生效的怪相。
     * {@code GlassLook.blurSigma()} 现在只是转发过来。</p>
     */
    public static float blurSigma() {
        float sigma = com.muoniumplayer.core.settings.HudConfig.glassBlurSigma;
        return sigma > 0f && sigma <= 64f ? sigma : 0f;
    }

    public static long captures() {
        return captures;
    }

    public static long lastCaptureNanos() {
        return lastCaptureNanos;
    }

    public static boolean isBroken() {
        return broken;
    }

    /**
     * 上下文重建 / 渲染层关闭时丢掉目标；下一次采集会重新分配。
     *
     * <p>{@link SkijaHost#shutdown()} 里叫一次。GL 调用包在 try 里是因为这个入口<strong>可能</strong>
     * 在上下文已经不 current 的时候被调到（shutdown 现在还没有调用方，等谁把它接上时线程未必对），
     * 那时删纹理不是「失败」而是崩在原生层——丢掉引用即可，反正上下文都没了。</p>
     */
    public static void invalidate() {
        externalTopFailed = false;
        if (externalTop != null) releaseExternalTop();
        GlassLiquidSurface.release();
        try {
            releaseAllBlurTargets();
            releaseTarget(baseTarget);
            releaseTarget(topmostTarget);
        } catch (Throwable ignored) {
            clearTarget(baseTarget);
            clearTarget(topmostTarget);
            for (CaptureTarget target : new CaptureTarget[]{baseTarget, topmostTarget}) {
                BlurCache cache = target.blur;
                for (BlurSlot slot : cache.slots) clearBlurTarget(slot);
                clearBlurTarget(cache.bloomSlot);
                cache.levels.reset();
                cache.bloomBuiltAtCapture = -1L;
                cache.bloomChild = null;
                cache.bloomChildImage = null;
                cache.source = null;
            }
        }
        topmostRequested = false;
        topmostAvailable = false;
        lastCaptureIncludedScreen = false;
        lastCaptureStart = 0L;
        lastTopmostCaptureStart = 0L;
        broken = false;
        blurBroken = false;
        bloomBroken = false;
        firstCaptureUnlogged = false;
        mappingWarned = false;
    }

    // ------------------------------------------------------------------ 内部

    /** 同一类提醒只打一次，直到 {@link #invalidate()} 把它重新打开。 */
    private static void logOnce(String message) {
        if (mappingWarned) {
            return;
        }
        mappingWarned = true;
        System.out.println(TAG + message);
    }

    private static boolean ensureTarget(CaptureTarget target, int width, int height) {
        if (target.textureId != 0 && target.width == width && target.height == height) {
            return true;
        }
        GlassLiquidSurface.release();
        releaseTarget(target);
        target.textureId = GL11.glGenTextures();
        if (target.textureId == 0) {
            broken = true;
            System.out.println(TAG + "glGenTextures 返回 0，已停用背景采集");
            return false;
        }
        int previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int previousDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.textureId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            com.muoniumplayer.compat.gl.GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat(), width, height, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);

            target.framebufferId = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.framebufferId);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, target.textureId, 0);
            if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER)
                    != GL30.GL_FRAMEBUFFER_COMPLETE) {
                broken = true;
                System.out.println(TAG + "背景采集目标不完整，已停用");
                return false;
            }
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
        }
        target.width = width;
        target.height = height;
        return true;
    }

    private static void releaseTarget(CaptureTarget target) {
        releaseBlurCache(target.blur);
        if (target.image != null) {
            GlassLiquidSurface.discardSnapshot(target.image);
            target.image.close();
            target.image = null;
        }
        if (target.framebufferId != 0) {
            GL30.glDeleteFramebuffers(target.framebufferId);
            target.framebufferId = 0;
        }
        if (target.textureId != 0) {
            GL11.glDeleteTextures(target.textureId);
            target.textureId = 0;
        }
        target.width = 0;
        target.height = 0;
    }

    private static void clearTarget(CaptureTarget target) {
        target.image = null;
        target.textureId = 0;
        target.framebufferId = 0;
        target.width = 0;
        target.height = 0;
    }

    /**
     * 把采集纹理借给 Skia。只在尺寸变化后重建一次。
     *
     * <p>{@code borrow} 而不是 {@code adopt}：所有权仍在 GL 纹理手上，Skia 不会去删它
     * （删了下一帧就采不到东西了）。
     */
    static Image wrapIntoSkia(CaptureTarget target) {
        DirectContext context = SkijaHost.context();
        if (context == null || target == null || target.textureId == 0 || target.width <= 0) {
            return null;
        }
        if (target.image != null) {
            return target.image;
        }
        try {
            BackendTexture backend = BackendTexture.makeGL(target.width, target.height, false,
                    new GLTextureInfo(GL11.GL_TEXTURE_2D, target.textureId, internalFormat()));
            target.image = Image.borrowTextureFrom(context, backend, SurfaceOrigin.BOTTOM_LEFT,
                    ColorType.RGBA_8888, ColorAlphaType.UNPREMUL, ColorSpace.getSRGB(), null);
            if (target.image == null) {
                broken = true;
                System.out.println(TAG + "borrowTextureFrom 返回 null，已停用背景采集");
            }
            return target.image;
        } catch (Throwable failure) {
            broken = true;
            System.out.println(TAG + "包装背景纹理失败: " + failure);
            return null;
        }
    }

}

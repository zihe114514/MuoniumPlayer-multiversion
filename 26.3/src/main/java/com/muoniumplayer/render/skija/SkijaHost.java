package com.muoniumplayer.render.skija;

import com.mojang.renderpearl.backend.opengl.GlStateManager;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorSpace;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.FramebufferFormat;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * Skia 宿主层。Vulkan 窗口提供借用的 DirectContext，OpenGL 由本类初始化。
 *
 * <p>它对上层只暴露「给我一块 Canvas，
 * 坐标系是 GUI 缩放坐标、原点左上、y 向下」这一件事。
 *
 * <h2>为什么要离屏一层</h2>
 * 探针已经证明可以直接把 Minecraft 当前绑定的 FBO 包成 Skia {@code Surface} 来画
 * （像素回读确认过）。但正式实现仍然先画到 Skia 自己的离屏 render target，理由有三条：
 * <ol>
 *   <li><b>裁剪需要 stencil</b>：Minecraft 的主渲染目标默认没有 stencil 附件
 *       （1.20.1 时确认，26.2 依然如此）。让 Skia 自己拥有 render target，
 *       stencil 由 Ganesh 按需分配，复杂路径裁剪不会静默退化成低质量的 mask 裁剪。</li>
 *   <li><b>状态隔离</b>：Skia 与 Minecraft 只在「合成」那一刻交接一次 GL 状态，
 *       而不是在几百次绘制调用之间反复交错。</li>
 *   <li><b>跨版本稳定</b>：1.21.11 起 GUI 变成延迟批处理，绘制与提交分离；
 *       离屏设计正好把「什么时候画」和「什么时候贴上屏」解耦，
 *       所以从 1.20.1 到 1.21.11 再到 26.2，上层业务代码一行都没改过——
 *       每次只需要换帧末那个合成钩子。</li>
 * </ol>
 *
 * <h2>OpenGL 合成</h2>
 * 把离屏纹理贴回主 framebuffer，在 core profile 下需要 VAO + 着色器——那正是本次重写
 * 要删掉的东西。所以合成用第二个 Skia {@code Surface} 包住 Minecraft 的 FBO，
 * 再 {@code drawImage} 过去。全程零手写 GL 绘制代码。
 *
 * <h2>线程约束</h2>
 * 所有方法都必须在渲染线程上调用，OpenGL 路径要求 GL 上下文为当前。{@link #beginFrame()} 会自己检查。
 */
public final class SkijaHost {

    private static final String TAG = "[MuoniumPlayer/SkijaHost] ";

    /** 设成 true 则跳过离屏，直接画到 Minecraft 的 FBO 上。仅用于 A/B 对比排查。 */
    private static final boolean DEBUG_DRAW_DIRECT =
            Boolean.getBoolean("muonium.skija.drawDirect");

    /**
     * {@code DeviceInfo#backendName()} 在 OpenGL 后端下的取值。
     * 字节码实测来自 {@code GlHeuristics#createDeviceInfo} 里的字面量。
     */
    private static final String BACKEND_OPENGL = "OpenGL";

    private static DirectContext context;
    // Vulkan context belongs to the window. The Vulkan surface installs it on the first blit.
    private static boolean vulkan;
    private static boolean vulkanFailed;

    /** Native installation is recoverable. A broken GPU submission, in contrast, needs a new window. */
    public static boolean prepareVulkan() {
        if (disabled) maybeResume();
        if (disabled) return false;
        if (SkijaNatives.ensureLoaded()) return true;
        fail("Skija 原生库不可用: " + SkijaNatives.failure(), null);
        return false;
    }

    public static void attachVulkan(DirectContext borrowed) {
        if (context != null && context != borrowed) throw new IllegalStateException("Skia device already active");
        context = java.util.Objects.requireNonNull(borrowed);
        vulkan = true;
        vulkanFailed = false;
        disabled = false;
        suspendReason = null;
        SkijaImages.useRasterTextures(true);
        com.muoniumplayer.render.d3d12.RenderMode.window("Vulkan", "Minecraft");
        log("Vulkan 设备已接入，界面与 HUD 使用 Skia Vulkan");
    }

    public static boolean hasVulkanFrame() {
        return vulkan && !disabled && (pendingComposite || pendingHudComposite && hudHasPixels
                || postCompositeOverlay != null || cineOverlay != null);
    }

    public static void offerIndependentVulkan(int width, int height) {
        if (!vulkan || disabled || inFrame || !DxSession.needsFrame()) return;
        if (DxSession.appendOverlay(postCompositeOverlay, width, height, 0)) postCompositeOverlay = null;
        if (DxSession.offerVulkan(width, height, pendingHudComposite && hudHasPixels && hudOffscreen != null,
                pendingComposite && offscreen != null, postCompositeOverlay != null, cineOverlay != null,
                hudOffscreen, offscreen)) discardVulkanFrame();
    }

    // Window-local consumer. A redraw changes the generation even when another HUD request
    // in the same present is throttled. The low bit distinguishes HUD with/without the island.
    private static long hudGeneration;
    private static final HudFrameClock hudClock = new HudFrameClock();
    private static final HudFrameClock.Cadence islandContent = new HudFrameClock.Cadence();
    private static com.muoniumplayer.compat.d3d12.IslandReplay islandReplay;
    private static boolean islandReplayFailed;
    private static boolean islandDue;
    private static boolean timedHud;
    private static final HudRegions hudRegions = new HudRegions();
    private static final HudRegions islandRegions = new HudRegions();
    private static final HudRegions composedRegions = new HudRegions();

    public static HudRegions vulkanRegions() {
        return composedRegions;
    }

    private static void track(HudRegions regions, Surface surface, int initial) {
        regions.begin(surface.getWidth(), surface.getHeight(), initial,
                surface::getGenerationId, () -> canvas.getLocalToDeviceAsMatrix33().getMat());
    }

    public static long vulkanHudKey() {
        if (!pendingHudComposite || pendingComposite || hudOffscreen == null || cineOverlay != null) return 0;
        if (postCompositeOverlay != null && !postCompositeFromHud) return 0;
        return (hudGeneration << 1) | (postCompositeOverlay != null ? 1L : 0L);
    }

    public static void drawVulkanFrame(Canvas destination) {
        if (!vulkan || inFrame) throw new IllegalStateException("Invalid Vulkan UI frame");
        try {
            boolean regional = vulkanHudKey() != 0;
            composedRegions.reset(hudOffscreenWidth, hudOffscreenHeight);
            if (!regional) composedRegions.abort();
            if (pendingHudComposite && hudHasPixels && hudOffscreen != null) {
                if (regional) composedRegions.union(hudRegions);
                drawSnapshot(destination, hudOffscreen, regional ? hudRegions : null);
            }
            if (pendingComposite && offscreen != null) drawSnapshot(destination, offscreen, null);
            if (postCompositeOverlay != null || cineOverlay != null) {
                Window window = Minecraft.getInstance().getWindow();
                int width = window.getWidth(), height = window.getHeight();
                frameGuiWidth = window.getGuiScaledWidth();
                frameGuiHeight = window.getGuiScaledHeight();
                if (width <= 0 || height <= 0 || frameGuiWidth <= 0 || frameGuiHeight <= 0) return;
                frameGuiScale = (double) width / frameGuiWidth;
                boolean cacheHud = postCompositeFromHud && !pendingComposite && cineOverlay == null;
                if (!cacheHud || !topHudCacheValid || islandDue
                        || vulkanTop == null || vulkanTop.getWidth() != width || vulkanTop.getHeight() != height) {
                    topHudCacheValid = false;
                    overlayFailed = false;
                    if (postCompositeOverlay != null) {
                        GlassBackdrop.prepareExternalTopmost(pendingHudComposite && hudHasPixels ? hudOffscreen : null,
                                pendingComposite ? offscreen : null);
                    }
                    try {
                        if (vulkanTop == null || vulkanTop.getWidth() != width || vulkanTop.getHeight() != height) {
                            closeVulkanTop();
                            vulkanTop = Surface.makeRenderTarget(context, false, ImageInfo.makeN32Premul(width, height));
                        }
                        Canvas top = vulkanTop.getCanvas();
                        top.clear(0);
                        if (regional) track(islandRegions, vulkanTop, vulkanTop.getGenerationId());
                        try {
                            drawExternalOverlay(top, postCompositeOverlay, true);
                        } finally {
                            if (regional) islandRegions.finish();
                        }
                        drawExternalOverlay(top, cineOverlay, false);
                        topHudCacheValid = cacheHud && !overlayFailed;
                    } finally {
                        GlassBackdrop.endExternalTopmost();
                    }
                }
                if (regional) composedRegions.union(islandRegions);
                drawSnapshot(destination, vulkanTop, regional ? islandRegions : null);
            } else {
                topHudCacheValid = false;
            }
        } finally {
            discardVulkanFrame();
        }
    }

    private static Runnable cineOverlay;
    private static Surface vulkanTop;

    public static boolean deferPostCompositeCineOverlay(Runnable overlay) {
        if (overlay == null || disabled || context == null) return false;
        cineOverlay = overlay;
        return true;
    }

    private static void closeVulkanTop() {
        if (vulkanTop != null) vulkanTop.close();
        vulkanTop = null;
        topHudCacheValid = false;
    }

    // Keep the GUI matrix upright for glass sampling. Only the final destination is flipped.
    private static void drawExternalOverlay(Canvas top, Runnable draw, boolean island) {
        if (draw == null) return;
        int save = top.save();
        boolean previous = island && GlassBackdrop.pushTopmost();
        try {
            canvas = top;
            inFrame = true;
            top.scale((float) frameGuiScale, (float) frameGuiScale);
            SkijaGfx.beginFrame();
            SkijaClip.resetFrame();
            draw.run();
        } catch (RuntimeException | LinkageError failure) {
            overlayFailed = true;
            if (!postCompositeOverlayFailureLogged) {
                postCompositeOverlayFailureLogged = true;
                log("顶层绘制失败，跳过本次覆盖层: " + failure);
            }
        } finally {
            inFrame = false;
            try {
                GlassEdgeBatch.abandonIfOpen();
                SkijaGfx.restoreDepthTo(0);
                SkijaGfx.endFrame();
                SkijaClip.resetFrame();
            } finally {
                canvas = null;
                if (island) GlassBackdrop.popTopmost(previous);
                top.restoreToCount(save);
            }
        }
    }

    private static void drawSnapshot(Canvas destination, Surface source, HudRegions regions) {
        try (Image image = source.makeImageSnapshot()) {
            if (image == null) return;
            // The enclosing Vulkan canvas already has its Y transform. Keep the
            // original 1:1 draw and sampling; only restrict the destination clip.
            int n = regions == null ? 0 : regions.size(source.getWidth(), source.getHeight());
            if (n == 0) {
                destination.drawImage(image, 0f, 0f);
                return;
            }
            for (int i = 0; i < n; i++) {
                int depth = destination.save();
                try {
                    destination.clipRect(io.github.humbleui.types.Rect.makeXYWH(regions.x(i), regions.y(i),
                            regions.width(i), regions.height(i)), false);
                    destination.drawImage(image, 0f, 0f);
                } finally {
                    destination.restoreToCount(depth);
                }
            }
        }
    }

    public static void discardVulkanFrame() {
        frameCleared = pendingComposite = pendingHudComposite = false;
        postCompositeOverlay = cineOverlay = null;
        postCompositeFromHud = false;
    }

    public static void suspendVulkan(Throwable error) {
        vulkanFailed = true;
        discardVulkanFrame();
        fail("Vulkan 界面合成失败: " + error, error);
    }
    /**
     * 初始化失败后置位，避免每帧重试刷日志。
     *
     * <p>不是「永远不再试」：{@link #maybeResume()} 按 {@link #RESUME_INTERVAL_NANOS} 的退避
     * 重新评估一次。理由很具体——非 Windows 用户的原生库来自伴生包，「装好文件但没重启」
     * 和「压根没装」如果都表现为永久停用，用户看到的是一模一样的白屏，
     * 而前者其实只需要等一个重评周期就能活。
     */
    private static boolean disabled;

    /** 停用后的重评间隔。20 秒：够短，用户在文件管理器里放好文件回来就能看到；够长，不刷日志。 */
    private static final long RESUME_INTERVAL_NANOS = 20L * 1_000_000_000L;

    /** 下一次允许重评的时刻（{@link System#nanoTime()} 轴）。 */
    private static long resumeAtNanos;

    /** 已经重评过多少次，只用来限制日志条数。 */
    private static int resumeAttempts;

    /** 最后一次停用的原因，给原版 GUI 的提示层直接读。 */
    private static String suspendReason;
    /** 后端探测只做一次；见 {@link #requireOpenGlBackend()}。 */
    private static boolean backendChecked;

    // ---- 离屏目标（Skia 自己拥有，含按需分配的 stencil）----
    private static Surface offscreen;
    private static int offscreenWidth;
    private static int offscreenHeight;

    // ---- HUD 缓存离屏目标（仅承载游戏内 HUD，按 SkijaHudCache 节流重绘）----
    private static Surface hudOffscreen;
    private static int hudOffscreenWidth;
    private static int hudOffscreenHeight;
    private static int hudOwnedFbo;
    private static int hudOwnedTexture;
    private static int hudOwnedDepthStencil;
    private static boolean hudOffscreenOwned;
    private static boolean pendingHudComposite;
    private static boolean hudHasPixels;
    private static boolean hudSamplesBackdrop;

    public static boolean hudUsesGlass() {
        return hudSamplesBackdrop && GlassBackdrop.wanted();
    }
    private static int hudGuiWidth, hudGuiHeight;

    /** Screen and interactive passes can need the next capture before their first glass draw. */
    public static boolean needsBaseCapture() {
        return !disabled && (pendingComposite || pendingHudComposite && hudSamplesBackdrop
                || postCompositeOverlay != null || GlassBackdrop.debugging());
    }

    // ---- 复用的帧缓冲包装目标（避免每帧新建 BackendRenderTarget / Surface）----
    private static BackendRenderTarget compositeTarget;
    private static Surface compositeSurface;
    private static int compositeTargetFbo = -1;
    private static int compositeTargetWidth;
    private static int compositeTargetHeight;

    // ---- 自持离屏目标（Android GL 翻译层上 canvas.clear() 会整帧丢失，见 beginOffscreen）----
    private static int ownedFbo;
    private static int ownedTexture;
    private static int ownedDepthStencil;
    /** true = {@link #offscreen} 包装的是上面自持的 FBO；false = Skia 自管目标（退化路径）。 */
    private static boolean offscreenOwned;

    /** AB 开关：-Dmuonium.skija.legacyOffscreen=true 回到 Skia 自管离屏的旧行为。 */
    private static final boolean LEGACY_OFFSCREEN =
            Boolean.getBoolean("muonium.skija.legacyOffscreen");

    /**
     * 是否用「自持 FBO + 裸 GL 清屏」承载离屏层。
     *
     * <p>Android 的 GL 翻译层（FCL 的 Zink/gl4es 一类）上，{@code canvas.clear()} 被优化成
     * 的 clear op 可能整帧丢失——离屏层于是带着上一帧的残影合成上屏，表现为歌词滚动拖尾、
     * HUD 编辑器残影、换句瞬间闪一下（2026-10-07 真机截图实证，Windows 无此症状）。
     * 桌面 Windows 驱动没有这个问题，保持 Skia 自管目标的历史路径不动；其余平台走自持
     * FBO，清屏不再依赖 Skia 的 clear 优化与驱动 clear 实现的咬合。
     */
    private static boolean ownedOffscreenDecided;
    private static boolean ownedOffscreenDecision;

    private static boolean useOwnedOffscreen() {
        if (vulkan || LEGACY_OFFSCREEN) {
            return false;
        }
        // 判定结果钉住：mappedPlatform 内部有文件 stat，beginFrame 每帧都来这里，
        // 按本库惯例不做每帧 stat。
        if (!ownedOffscreenDecided) {
            ownedOffscreenDecision = !SkijaNatives.mappedPlatform().startsWith("windows");
            ownedOffscreenDecided = true;
        }
        return ownedOffscreenDecision;
    }

    // ---- 帧内状态 ----
    private static boolean inFrame;
    private static Canvas canvas;
    private static int frameGuiWidth;
    private static int frameGuiHeight;
    /** 帧缓冲像素 / GUI 单位。等价于 Minecraft 的 guiScale，但不需要业务层碰 MC 类。 */
    private static double frameGuiScale = 1.0;
    /** 本帧是否已经清过离屏图。见 {@link #beginOffscreen}。 */
    private static boolean frameCleared;
    /** 本帧是否有内容等着在帧末合成。见 {@link #compositeFrame()}。 */
    private static boolean pendingComposite;
    /** Screen/island pixels are drawn after the base pass so the lens can sample the true backdrop. */
    private static Runnable postCompositeOverlay;
    private static boolean postCompositeFromHud;
    private static boolean hudRedrewThisFrame;
    private static boolean topHudCacheValid;
    private static boolean overlayFailed;
    private static boolean postCompositeOverlayFailureLogged;

    /**
     * 窗口默认帧缓冲的 FBO 名。原版路径使用此目标，GGTU 在插帧前显式传入主颜色附件。见 {@link #compositeFrame()}。
     *
     * <p>写成常量而不是「读当前绑定」是刻意的：每个 render pass 结束时
     * {@code GlCommandEncoder#closePass()} 都会把绑定重置成 0，
     * 「当前绑定」这个概念在帧末已经不携带任何有用信息了。
     */
    private static final int WINDOW_FRAMEBUFFER = 0;

    /**
     * 是否还没打过「首次合成成功」那条日志。
     *
     * <p>留这条日志是有理由的：合成失败时的表现是「没有任何报错、界面就是不出现」，
     * 光看日志无法区分「根本没走到合成」和「合成了但被覆盖」。有这一行就能一眼分辨。
     */
    private static boolean firstCompositeUnlogged = true;

    private SkijaHost() {
    }

    /** 渲染层是否可用。false 时上层应当整帧跳过绘制，而不是画一半。 */
    public static boolean isAvailable() {
        return !disabled;
    }

    /**
     * 仅未挂接 Vulkan 窗口的路径需要检查 GL。26.3 RenderPearl 在 DeviceInfo 暴露后端名称。
     * 渲染器尚未就绪时跳过一帧。只缓存已确认的 GL 设备，避免重试时误建 GL 上下文。
     */
    private static boolean requireOpenGlBackend() {
        if (backendChecked) {
            return !disabled;
        }
        com.mojang.renderpearl.api.device.GpuDevice device =
                com.mojang.blaze3d.systems.RenderSystem.tryGetDevice();
        if (device == null) {
            // 渲染器还没初始化完，不是错误。下一帧再问。
            return false;
        }
        String backend = device.getDeviceInfo().backendName();
        if (BACKEND_OPENGL.equalsIgnoreCase(backend)) {
            backendChecked = true;
            log("GPU 后端 = " + backend + "，Skia 的 GL 互操作可用");
            return true;
        }
        // The Vulkan surface installs its context at the first window blit. Skip earlier extraction.
        if ("Vulkan".equalsIgnoreCase(backend)) return false;
        fail("未识别的 GPU 后端 " + backend, null);
        return false;
    }

    /**
     * 开一帧。成功返回一块已经设置好 GUI 坐标系的 {@link Canvas}，失败返回 null。
     *
     * <p>返回的 canvas 已经：清空为全透明、按 GUI 缩放因子做过 scale、
     * 压了一层 {@code save()}（{@link #endFrame()} 会配对 restore，
     * 因此上层即使 push/pop 不配对也不会污染下一帧）。
     */
    public static Canvas beginFrame() {
        com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.releaseIdleResources();
        com.muoniumplayer.compat.mc.LyricDevice.INSTANCE.heartbeat();
        if (inFrame) {
            return null;
        }
        topHudCacheValid = false;
        if (disabled) {
            maybeResume();
            if (disabled) {
                return null;
            }
        }
        try {
            Minecraft client = Minecraft.getInstance();
            if (client == null) {
                return null;
            }
            Window window = client.getWindow();
            if (window == null) {
                return null;
            }

            // 26.2 的官方名：getGuiScaledWidth/Height 是 GUI 逻辑尺寸，
            // getWidth/getHeight 是 framebuffer 像素尺寸（Yarn 里后者叫 getFramebufferWidth/Height）。
            int guiWidth = window.getGuiScaledWidth();
            int guiHeight = window.getGuiScaledHeight();
            int pixelWidth = window.getWidth();
            int pixelHeight = window.getHeight();
            if (guiWidth <= 0 || guiHeight <= 0 || pixelWidth <= 0 || pixelHeight <= 0) {
                return null;
            }

            if (!vulkan) {
                if (!requireOpenGlBackend()) return null;
            } else if (context == null) {
                suspendVulkan(new IllegalStateException("Missing Vulkan context"));
                return null;
            }
            if (!SkijaNatives.ensureLoaded()) {
                fail("Skija 原生库不可用: " + SkijaNatives.failure(), null);
                return null;
            }
            if (context == null) {
                try {
                    context = DirectContext.makeGL();
                    DxSession.opened();
                } catch (Throwable makeGlThrew) {
                    // Skija 在这里不是返回 null，而是拿 nullptr 造对象时抛「Can't wrap nullptr」
                    // ——真机第一条就是这个形状。单独兜一句，日志里就有明确的「上下文装不出来」字样，
                    // 不用从 beginFrame 那一串堆栈里反推。
                    fail("DirectContext.makeGL() 抛异常（Skia 装配不出当前 GL 上下文）: "
                            + makeGlThrew, makeGlThrew);
                    return null;
                }
                if (context == null) {
                    fail("DirectContext.makeGL() 返回 null", null);
                    return null;
                }
                log("DirectContext 创建成功");
                // GL 身份对账（一次性）：这串经 LWJGL 门取回，与重定向后的 Skia 同门。
                // 「画不出来」时第一眼就能看出 Minecraft 实际站在哪个驱动栈上
                // （MobileGlues / MobileGL / Mesa·zink / 系统 GLES / 桌面驱动）。
                try {
                    log("GL 身份: " + org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VERSION)
                            + " | " + org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VENDOR)
                            + " | " + org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER));
                } catch (Throwable ignored) {
                    // 纯诊断，拿不到字符串就跳过，绝不影响渲染链路。
                }
            }

            // Minecraft 刚刚做过大量 GL 调用，Skia 对 GL 状态的缓存已经失真。
            // 不 reset 的话它会基于错误假设省略状态切换，画出来的东西随机出错。
            // 顺序很重要：先拍快照（此刻的真实 GL 状态就是 Minecraft 期望的状态），
            // 再让 Skia 忘掉它自己的状态缓存，最后才为 Skia 的字形图集上传清像素解包布局。
            if (!vulkan) {
                SNAPSHOT.capture();
                context.resetAll();
                resetPixelUnpackLayout();
            }

            frameGuiWidth = guiWidth;
            frameGuiHeight = guiHeight;
            frameGuiScale = (double) pixelWidth / (double) guiWidth;

            if (!vulkan && DEBUG_DRAW_DIRECT) {
                canvas = beginDirect(pixelWidth, pixelHeight);
            } else {
                canvas = beginOffscreen(pixelWidth, pixelHeight);
            }
            if (canvas == null) {
                restoreMinecraftState();
                return null;
            }

            // 离屏目标按帧缓冲像素尺寸分配，而业务代码用 GUI 缩放坐标。
            // 这里一次抹平，之后上层只见 GUI 坐标。
            canvas.save();
            float scale = (float) pixelWidth / (float) guiWidth;
            canvas.scale(scale, scale);

            inFrame = true;
            // 绘制状态（当前颜色 / 混合模式 / 两个状态栈）与裁剪栈每帧从零开始。
            // 上一帧如果因为异常留下了没配对的 push，不清掉会一路传染下去。
            SkijaGfx.beginFrame();
            SkijaClip.resetFrame();
            return canvas;
        } catch (Throwable t) {
            inFrame = false;
            canvas = null;
            try {
                closeDirect();
            } finally {
                restoreMinecraftState();
            }
            fail("beginFrame 失败", t);
            return null;
        }
    }

    /**
     * 清掉「像素解包」的行跨距与跳过量。
     *
     * <p>这是 Skia 在 Minecraft 里画文字的必要前提，原因很具体：
     * Minecraft 的 {@code NativeImage#upload} 会设置 {@code GL_UNPACK_ROW_LENGTH}
     * 以及 {@code GL_UNPACK_SKIP_PIXELS/SKIP_ROWS}，而且<b>用完不还原</b>。
     * 这是全局状态。Skia 的 GPU 文字渲染依赖一张字形图集纹理，
     * 每有新字形就用 {@code glTexSubImage2D} 增量上传；跨距不对时图集内容错位，
     * 表现为「形状、渐变、裁剪全都正常，只有文字画出少数几个错误字形、多数字符缺失」。
     *
     * <p>实测过程：本工程的文字链路静态测试（{@code SkijaTextStaticTest}）四层全绿——
     * 字形覆盖、度量、CPU 光栅、HarfBuzz 整形都正确——唯独 GPU 路径出错，
     * 由此定位到「与 GPU 纹理上传相关的全局状态」，而本代码库早先就记录过
     * 同一个坑（旧渲染层的 {@code FixedFunction.resetPixelUnpackLayout}）。
     *
     * <p>只清跨距与跳过量，并把 {@code GL_UNPACK_ALIGNMENT} 恢复成 GL 默认值 4。
     */
    private static void resetPixelUnpackLayout() {
        GlPixelTransfer.prepareClientMemory();
        GlStateManager._pixelStore(org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT, 4);
    }

    private static Canvas beginOffscreen(int pixelWidth, int pixelHeight) {
        boolean wantOwned = useOwnedOffscreen();
        if (offscreen == null || offscreenWidth != pixelWidth || offscreenHeight != pixelHeight
                || wantOwned != offscreenOwned) {
            closeOffscreen();
            if (wantOwned) {
                offscreen = wrapOwnedOffscreen(pixelWidth, pixelHeight);
            }
            if (offscreen == null) {
                // budgeted=false：这块目标生命周期由我们自己控制，不希望 Skia 的资源缓存
                // 在内存压力下把它回收掉。
                offscreen = Surface.makeRenderTarget(context, false,
                        ImageInfo.makeN32Premul(pixelWidth, pixelHeight));
                if (offscreen == null) {
                    fail("Surface.makeRenderTarget 返回 null（" + pixelWidth + "x" + pixelHeight + "）", null);
                    return null;
                }
                offscreenOwned = false;
                log("离屏目标（Skia 自管）已建立 " + pixelWidth + "x" + pixelHeight);
            }
            offscreenWidth = pixelWidth;
            offscreenHeight = pixelHeight;
        }
        Canvas c = offscreen.getCanvas();
        Canvas target = DxSession.begin(c, pixelWidth, pixelHeight, false, !frameCleared);
        // Keep the GL target untouched until a pinned layer or a missed DX frame needs it.
        if (target != c) {
            frameCleared = true;
            return target;
        }
        // 必须清成全透明。清成不透明黑会把整个屏幕糊掉。
        //
        // 一帧里 beginFrame/endFrame 会成对出现<b>多次</b>（HUD 覆盖层、GuiScreen 渲染、
        // 任意 Screen 的 afterRender 各一次），而合成被推迟到了帧末（见 compositeFrame）。
        // 如果每次 beginFrame 都清屏，最后一对 begin/end 就会把前面几次画好的内容全部擦掉，
        // 帧末合成的是一张只剩最后一块内容的图。所以每帧只清第一次。
        if (!frameCleared) {
            if (offscreenOwned) {
                clearOwnedOffscreenRaw();
            }
            c.clear(0x00000000);
            frameCleared = true;
        }
        return c;
    }

    /**
     * 建一块<b>我们自己持有</b>的离屏 FBO（纹理 + 深度模板渲染缓冲）并包成 Skia Surface。
     *
     * <p>与 {@link Surface#makeRenderTarget} 的差别只有一个，却是这次修复的全部：
     * FBO 名在我们手里，beginFrame 可以在 Skia 排队之前用<b>裸 GL</b> 把它清成全透明，
     * 不再依赖 Skia 的 clear 路径在手机 GL 栈上是否生效。任何一步失败都返回
     * {@code null}，调用方退回 Skia 自管目标，功能不丢。
     *
     * <p>Origin 声明 BOTTOM_LEFT 与 {@link #composite} 里包装 MC FBO 的口径一致：
     * GL 纹理 FBO 的原点本来就是左下，两个同源目标之间 drawImage 逐纹素 1:1，没有额外翻转；
     * 画布坐标系仍然是上层依赖的「GUI 单位、左上原点、y 向下」，对业务层零变化。
     */
    private static Surface wrapOwnedOffscreen(int pixelWidth, int pixelHeight) {
        try {
            ownedTexture = org.lwjgl.opengl.GL11.glGenTextures();
            // Only borrow a texture unit covered by the host snapshot.
            org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
            org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, ownedTexture);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            org.lwjgl.opengl.GL11.glTexImage2D(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0,
                    org.lwjgl.opengl.GL11.GL_RGBA8, pixelWidth, pixelHeight, 0,
                    org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE,
                    (java.nio.ByteBuffer) null);

            ownedDepthStencil = org.lwjgl.opengl.GL30.glGenRenderbuffers();
            org.lwjgl.opengl.GL30.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER,
                    ownedDepthStencil);
            org.lwjgl.opengl.GL30.glRenderbufferStorage(org.lwjgl.opengl.GL30.GL_RENDERBUFFER,
                    org.lwjgl.opengl.GL30.GL_DEPTH24_STENCIL8, pixelWidth, pixelHeight);

            ownedFbo = org.lwjgl.opengl.GL30.glGenFramebuffers();
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, ownedFbo);
            org.lwjgl.opengl.GL30.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER,
                    org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0, org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    ownedTexture, 0);
            org.lwjgl.opengl.GL30.glFramebufferRenderbuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER,
                    org.lwjgl.opengl.GL30.GL_DEPTH_STENCIL_ATTACHMENT,
                    org.lwjgl.opengl.GL30.GL_RENDERBUFFER, ownedDepthStencil);
            int fboStatus = org.lwjgl.opengl.GL30.glCheckFramebufferStatus(
                    org.lwjgl.opengl.GL30.GL_FRAMEBUFFER);
            boolean complete = fboStatus == org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE;
            org.lwjgl.opengl.GL30.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, 0);
            if (!complete) {
                // 这条原来是完全静默的——真机上「FBO 起不来」在日志里无迹可寻，补一行再退回。
                log("自持 FBO 不完整（glCheckFramebufferStatus=0x"
                        + Integer.toHexString(fboStatus) + "），回退 Skia 自管目标");
                destroyOwnedOffscreenGl();
                return null;
            }
            BackendRenderTarget target = BackendRenderTarget.makeGL(pixelWidth, pixelHeight,
                    0, 8, ownedFbo, FramebufferFormat.GR_GL_RGBA8);
            Surface s = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT,
                    ColorType.RGBA_8888, ColorSpace.getSRGB());
            if (s == null) {
                log("离屏目标包装失败（Surface.wrapBackendRenderTarget 返回 null），回退 Skia 自管目标");
                target.close();
                destroyOwnedOffscreenGl();
                return null;
            }
            offscreenOwned = true;
            log("离屏目标（自持 FBO + 裸 GL 清屏）已建立 " + pixelWidth + "x" + pixelHeight);
            return s;
        } catch (Throwable t) {
            log("自持离屏目标建立异常，回退 Skia 自管目标: " + t);
            destroyOwnedOffscreenGl();
            return null;
        }
    }

    /**
     * 裸 GL 清屏：绑定自己的 FBO，显式关 scissor、开满 colorMask，把颜色位清成全透明。
     *
     * <p>不再经 {@code canvas.clear()} 那条链：它会被 Skia 优化成 clear op，而 clear op
     * 依赖 Skia 对 GL scissor/colorMask 的缓存与驱动的 clear 实现咬合——真机上这一咬合
     * 会整帧失效，离屏层于是带着上一帧的残影合成上屏。这里每一项状态都显式设置；
     * clearColor 不在 {@code GlSnapshot} 的快照范围内，清完必须还回去，
     * 否则 0,0,0,0 会泄漏给 Minecraft 自己的下一次清屏。
     */
    private static void clearOwnedOffscreenRaw() {
        float[] previousClearColor = new float[4];
        org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE,
                previousClearColor);
        org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, ownedFbo);
        org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
        org.lwjgl.opengl.GL11.glColorMask(true, true, true, true);
        org.lwjgl.opengl.GL11.glClearColor(0f, 0f, 0f, 0f);
        org.lwjgl.opengl.GL11.glClear(org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT);
        org.lwjgl.opengl.GL11.glClearColor(previousClearColor[0], previousClearColor[1],
                previousClearColor[2], previousClearColor[3]);
    }

    /** 删掉自持离屏的 GL 对象。必须在渲染线程、GL 上下文仍 current 的时候调。 */
    private static void destroyOwnedOffscreenGl() {
        if (ownedFbo != 0) {
            org.lwjgl.opengl.GL30.glDeleteFramebuffers(ownedFbo);
            ownedFbo = 0;
        }
        if (ownedDepthStencil != 0) {
            org.lwjgl.opengl.GL30.glDeleteRenderbuffers(ownedDepthStencil);
            ownedDepthStencil = 0;
        }
        if (ownedTexture != 0) {
            org.lwjgl.opengl.GL11.glDeleteTextures(ownedTexture);
            ownedTexture = 0;
        }
        offscreenOwned = false;
    }

    private static Canvas beginDirect(int pixelWidth, int pixelHeight) {
        // 直连模式不建离屏，也就没有 stencil；只用于对比排查，不是正式路径。
        BackendRenderTarget target = BackendRenderTarget.makeGL(
                pixelWidth, pixelHeight, 0, 0, SNAPSHOT.drawFramebuffer, FramebufferFormat.GR_GL_RGBA8);
        Surface s = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT,
                ColorType.RGBA_8888, ColorSpace.getSRGB());
        if (s == null) {
            target.close();
            fail("直连模式 wrapBackendRenderTarget 返回 null", null);
            return null;
        }
        directTarget = target;
        directSurface = s;
        return s.getCanvas();
    }

    private static BackendRenderTarget directTarget;
    private static Surface directSurface;

    /**
     * 结束一段绘制：把 GL 状态交还给 Minecraft。
     *
     * <p><b>这里刻意不做合成。</b>26.2 的 GUI 是延迟批处理：{@code GuiGraphicsExtractor} 的每个方法
     * 只是往 {@code GuiRenderState} 里追加一条 render state，真正的 GPU 提交由
     * {@code GuiRenderer#render} 在帧末统一完成。而本渲染层的调用点
     * （HUD 元素回调、{@code Screen#extractRenderState}、{@code ScreenEvents.afterExtract}）全都落在
     * 「收集」阶段——此刻原版 GUI <b>一个像素都还没画</b>。
     * 在这里合成，画面会被随后提交的原版 GUI（界面背景的模糊/暗化等）整片盖住。
     *
     * <p>所以合成推迟到 {@link #compositeFrame()}，由挂在 {@code GlSurface#present()}
     * 入口的 mixin 触发：那时这一帧的最终画面已经在窗口默认帧缓冲里，我们盖在最上面。
     */
    public static void endFrame() {
        finishFrame(true);
    }

    // Only a contiguous top-layer draw and composite may borrow the same GL snapshot.
    private static void finishFrame(boolean restore) {
        if (!inFrame) {
            return;
        }
        inFrame = false;
        try {
            // 业务代码可能压了变换却没弹（异常路径、或者 push/pop 数量写错）。
            // 只 restore 一层的话，本帧的坐标系会残留到下一帧。这里先把上层压的层数收干净。
            // 融合组必须在调用点自己那套矩阵下收尾（见 GlassEdgeBatch 的类注释）。
            // 到这一行还开着的组已经没有正确的坐标系可用，只能丢掉并说一声。
            GlassEdgeBatch.abandonIfOpen();
            SkijaGfx.restoreDepthTo(0);
            SkijaGfx.endFrame();
            SkijaClip.resetFrame();
            canvas.restore();
            boolean recorded = DxSession.finish();
            if (vulkan || recorded) {
                pendingComposite = true;
            } else if (DEBUG_DRAW_DIRECT) {
                // 直连模式没有离屏图，本来就是即时画到 MC 的 FBO 上，只需要提交。
                context.flushAndSubmit(directSurface);
            } else {
                // 只 flush，不合成：把 Skia 排的活真正交给 GPU，但先别贴回去。
                context.flush(offscreen);
                pendingComposite = true;
            }
        } catch (Throwable t) {
            fail("endFrame 失败", t);
        } finally {
            canvas = null;
            try {
                closeDirect();
            } finally {
                if (restore) restoreMinecraftState();
            }
        }
    }

    /**
     * 帧末合成：把本帧攒好的离屏图贴到<b>窗口默认帧缓冲（FBO 0）</b>上。
     *
     * <p>由 {@code GlSurfaceMixin} 在 {@code GlSurface#present()} 的入口调用。
     *
     * <h2>为什么不能在自己的调用点里合成</h2>
     * 26.2 的 GUI 是延迟批处理：{@code GuiGraphicsExtractor} 只往 {@code GuiRenderState} 追加
     * render state，真正的提交在帧末的 {@code GuiRenderer#render} 里。本渲染层的三个调用点
     * （HUD 元素回调、{@code Screen#extractRenderState}、{@code ScreenEvents.afterExtract}）都在
     * 「收集」阶段，那时原版 GUI 一个像素都还没画，在那里贴图会被随后提交的原版 GUI 整片盖住。
     *
     * <h2>为什么挂 GuiRenderer#render 的出口不行（1.21.11 时实测翻过车）</h2>
     * 每个 render pass 结束时 {@code GlCommandEncoder#closePass()} 都会执行
     * {@code glBindFramebuffer(GL_FRAMEBUFFER, 0)}，所以那个出口处绑定的是窗口默认帧缓冲；
     * 但画面此时还没送到默认帧缓冲上，随后 Minecraft 还要把主帧缓冲整屏 blit 过来，
     * 正好把我们刚贴的内容<b>全部覆盖</b>。
     * 症状是「Skija 初始化成功、没有任何报错、也没有 GL 错误，界面就是不出现」。
     *
     * <h2>为什么挂 GlSurface#present() 的入口是对的</h2>
     * 26.2 把「把画面送上屏」抽成了 {@code GpuSurfaceBackend}：先
     * {@code blitFromTexture(...)}（OpenGL 实现里是
     * {@code GlCommandEncoder#presentTexture}，字节码实测是
     * {@code blitFrameBuffers(drawFbo, 0, ...)}，即把主目标 blit 到默认帧缓冲 0），
     * 再 {@code present()}（26.3 的 OpenGL 实现里只有一句 {@code SDL_GL_SwapWindow}，
     * 26.2 及更早是 {@code glfwSwapBuffers}）。
     * 所以 {@code present()} 的入口就是「最终画面已经在默认帧缓冲里、还没交换缓冲」那一刻，
     * 与 1.21.11 时挂 {@code Framebuffer#blitToScreen()} 出口等价——而那个方法在 26.2 已被删除。
     *
     * <p>注意这条链路只存在于 OpenGL 后端。26.2 新增了 Vulkan 后端（{@code PreferredGraphicsApi}），
     * 那种情况下本 mixin 的目标方法根本不会被调用，Skija 的 GL 互操作也无从谈起；
     * Vulkan 由窗口的 blitFromTexture 入口单独合成。
     * 也不需要把离屏纹理包成 {@code GpuTextureView} 塞进 GUI 批次
     * （吃 {@code GpuTextureView} 的 {@code drawTexturedQuad} 重载是 private，
     * 既要额外放开 access widener，还得处理预乘 alpha 的差异）。
     *
     * <p>无论本帧有没有内容都要调用：它同时负责复位「本帧已清屏」的标志，
     * 否则下一帧会在旧内容上继续画。
     */
    public static void compositeFrame() {
        compositeFrame(WINDOW_FRAMEBUFFER);
    }

    /** Explicit destination for the whole composite, including both glass captures. */
    public static void compositeFrame(int targetFbo) {
        if (!DxSession.needsFrame() || DEBUG_DRAW_DIRECT || vulkan) {
            composeLayers(targetFbo);
            return;
        }
        Window w = Minecraft.getInstance().getWindow();
        postCompositeOverlay = DxSession.beginComposite(w.getWidth(), w.getHeight(), targetFbo,
                postCompositeOverlay, cineOverlay != null);
        try {
            if (cineOverlay != null && DxSession.deferCine(postCompositeOverlay != null)) cineOverlay = null;
            composeLayers(targetFbo);
        } finally {
            DxSession.end(targetFbo);
        }
    }

    private static void composeLayers(int targetFbo) {
        Runnable topOverlay = postCompositeOverlay;
        boolean hasIsland = topOverlay != null;
        Runnable cine = cineOverlay;
        cineOverlay = null;
        boolean topFromHud = postCompositeFromHud && cine == null;
        if (cine != null) {
            Runnable island = topOverlay;
            topOverlay = island == null ? cine : () -> {
                try { island.run(); } finally { cine.run(); }
            };
        }
        postCompositeOverlay = null;
        postCompositeFromHud = false;
        boolean hadHudContent = pendingHudComposite && hudHasPixels;
        boolean needsBase = pendingComposite || pendingHudComposite && hudSamplesBackdrop
                || hasIsland && !topFromHud || GlassBackdrop.debugging();
        pendingHudComposite = false;
        boolean hadContent = pendingComposite;
        pendingComposite = false;
        frameCleared = false;
        // 渲染层停用时没有 Skija 界面也没有玻璃采集，歌词直画照旧独立执行
        //（保持停用前的行为）；渲染层活着时它插在玻璃采集之后、合成之前。
        if (disabled || DEBUG_DRAW_DIRECT || (!DxSession.liveUi() && ((offscreen == null && hudOffscreen == null) || context == null))) {
            com.muoniumplayer.compat.mc.WorldLyricsHudDraw.presentComposite();
            return;
        }
        if (inFrame) {
            fail("compositeFrame 时仍在帧内，跳过合成", null);
            return;
        }

        // The deferred ports have a real window framebuffer at this point. Capture the
        // clean source before compositing our own Skia layer, so player glass never samples
        // its previous frame or the panels it is about to render.
        Minecraft client = Minecraft.getInstance();
        Window window = client == null ? null : client.getWindow();
        if (window == null) {
            return;
        }
        if (DxSession.liveUi()) {
            topHudCacheValid = false;
            frameGuiWidth = window.getGuiScaledWidth();
            frameGuiHeight = window.getGuiScaledHeight();
            frameGuiScale = (double) window.getWidth() / Math.max(1, frameGuiWidth);
            boolean screen = client.gui != null && client.gui.screen() != null;
            DxSession.presentWindow(targetFbo, screen, needsBase || hasIsland || hudRedrewThisFrame,
                    hadHudContent, hadContent, hudRedrewThisFrame, topOverlay,
                    com.muoniumplayer.compat.mc.WorldLyricsHudDraw::presentComposite,
                    com.muoniumplayer.compat.mc.WorldLyricsHudDraw::presentDx);
            return;
        }
        if (needsBase) {
            GlassBackdrop.captureNow(targetFbo, window.getWidth(), window.getHeight(),
                    client.gui != null && client.gui.screen() != null);
        } else {
            GlassBackdrop.skipBaseCapture();
        }

        // 3D 歌词插槽：玻璃底图采集完之后、Skija（播放器等界面）合成之前 ——
        // 歌词落在模组界面之下；再晚 Skija 就盖不上它了。插槽自身带 Screen
        // 守卫（原版 GUI 已在 FBO 0 上，present 时点直画必然盖它）。
        com.muoniumplayer.compat.mc.WorldLyricsHudDraw.presentComposite();

        boolean drawHud = hadHudContent && hudOffscreen != null;
        boolean drawMain = hadContent && offscreen != null;
        if (DxSession.composite(window.getWidth(), window.getHeight(), drawHud, drawMain,
                hudOffscreen, offscreen, context)) {
            if (drawMain) topHudCacheValid = false;
        } else if (drawHud && !drawMain && hudOffscreenOwned && hudOwnedTexture != 0
                && SkijaGlBlit.blitPremul(hudOwnedTexture, targetFbo,
                        hudOffscreenWidth, hudOffscreenHeight, hudRegions)) {
            if (firstCompositeUnlogged) {
                firstCompositeUnlogged = false;
                log("首次帧末原生 GL 合成完成 " + hudOffscreenWidth + "x" + hudOffscreenHeight
                        + " → FBO " + targetFbo);
            }
        } else if (drawHud || drawMain) {
            int vpW = drawMain ? offscreenWidth : hudOffscreenWidth;
            int vpH = drawMain ? offscreenHeight : hudOffscreenHeight;
            boolean hudBlitted = false;
            if (drawHud && hudOffscreenOwned && hudOwnedTexture != 0) {
                hudBlitted = SkijaGlBlit.blitPremul(hudOwnedTexture, targetFbo,
                        hudOffscreenWidth, hudOffscreenHeight, hudRegions);
            }
            if ((drawHud && !hudBlitted) || drawMain) {
                try {
                    SNAPSHOT.capture();
                    context.resetAll();
                    resetPixelUnpackLayout();
                    org.lwjgl.opengl.GL30.glBindFramebuffer(
                            org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, targetFbo);
                    GlStateManager._viewport(0, 0, vpW, vpH);
                    org.lwjgl.opengl.GL11.glViewport(0, 0, vpW, vpH);
                    if (drawHud && !hudBlitted) {
                        compositeSurface(hudOffscreen, hudOffscreenWidth, hudOffscreenHeight, targetFbo);
                    }
                    if (drawMain) {
                        topHudCacheValid = false;
                        composite(targetFbo);
                    }
                    if (firstCompositeUnlogged) {
                        firstCompositeUnlogged = false;
                        log("首次帧末合成完成 " + vpW + "x" + vpH
                                + " → FBO " + targetFbo);
                    }
                } catch (Throwable t) {
                    fail("compositeFrame 失败", t);
                } finally {
                    restoreMinecraftState();
                }
            }
        }
        if (disabled) return;

        // The visible base GUI is now on the window framebuffer. Keep a second capture
        // exclusively for the island, so its liquid surface can refract the topmost layer
        // without replacing the clean source used by player panels.
        if (topOverlay != null) {
            boolean cacheable = topFromHud && !drawMain && timedHud && !DxSession.active();
            if (cacheable && !islandDue && topHudCacheValid && offscreen != null
                    && offscreenWidth == window.getWidth() && offscreenHeight == window.getHeight()) {
                compositeCachedIsland(targetFbo);
                return;
            }
            if (hasIsland) GlassBackdrop.captureTopmostNow(targetFbo, window.getWidth(), window.getHeight());
            if (topFromHud && !drawMain) {
                renderPostCompositeOverlay(topOverlay, targetFbo, true);
            } else {
                renderPostCompositeOverlay(topOverlay, targetFbo);
            }
            topHudCacheValid = cacheable && !overlayFailed && !disabled && offscreen != null
                    && offscreenWidth == window.getWidth() && offscreenHeight == window.getHeight();
        } else {
            topHudCacheValid = false;
        }
    }

    /** Reuse the original top surface even when Skia, rather than the host, owns the GL texture. */
    private static void compositeCachedIsland(int targetFbo) {
        if (offscreenOwned && ownedTexture != 0 && SkijaGlBlit.blitPremul(
                ownedTexture, targetFbo, offscreenWidth, offscreenHeight, islandRegions)) return;
        try {
            SNAPSHOT.capture();
            context.resetAll();
            resetPixelUnpackLayout();
            compositeSurface(offscreen, offscreenWidth, offscreenHeight, targetFbo, islandRegions);
        } catch (Throwable failure) {
            topHudCacheValid = false;
            fail("顶层缓存合成失败", failure);
        } finally {
            restoreMinecraftState();
        }
    }

    /**
     * 渲染游戏内 HUD：按 {@link SkijaHudCache} 节流重绘到专用离屏表面，
     * 跳帧时直接复用缓存纹理在帧末合成，零 Skia 绘制与 GL 快照开销。
     */
    public static boolean renderCachedHud(boolean bypassThrottle, Runnable draw,
                                          double fallbackDelta,
                                          java.util.function.DoubleConsumer applyDelta) {
        return renderCachedHud(bypassThrottle, false, draw, fallbackDelta, applyDelta);
    }

    /**
     * 渲染游戏内 HUD：按 {@link SkijaHudCache} 节流重绘到专用离屏表面，
     * 跳帧时直接复用缓存纹理在帧末通过 {@link SkijaGlBlit} 合成，零 Skia 绘制与 GL 快照开销。
     */
    public static boolean renderCachedHud(boolean bypassThrottle, boolean idle, Runnable draw,
                                          double fallbackDelta,
                                          java.util.function.DoubleConsumer applyDelta) {
        if (inFrame) {
            return false;
        }
        if (disabled) {
            maybeResume();
            if (disabled) {
                return false;
            }
        }
        Minecraft client = Minecraft.getInstance();
        Window window = client == null ? null : client.getWindow();
        if (window == null) {
            return false;
        }
        int guiWidth = window.getGuiScaledWidth();
        int guiHeight = window.getGuiScaledHeight();
        int pixelWidth = window.getWidth();
        int pixelHeight = window.getHeight();
        if (guiWidth <= 0 || guiHeight <= 0 || pixelWidth <= 0 || pixelHeight <= 0) {
            return false;
        }
        if ((!vulkan && !requireOpenGlBackend()) || !SkijaNatives.ensureLoaded()) {
            return false;
        }
        if (context == null) {
            if (beginFrame() == null) {
                return false;
            }
            endFrame();
        }
        timedHud = !DEBUG_DRAW_DIRECT && SkijaHudCache.isEnabled();
        if (!timedHud) {
            if (beginFrame() == null) {
                return false;
            }
            try {
                draw.run();
            } finally {
                endFrame();
            }
            return true;
        }
        if (guiWidth != hudGuiWidth || guiHeight != hudGuiHeight) SkijaHudCache.markDirty();
        if (!SkijaHudCache.shouldRedrawAt(bypassThrottle, idle, pixelWidth, pixelHeight, hudOffscreen != null,
                System.nanoTime(), hudClock)) {
            if (!vulkan || !pendingHudComposite) hudRedrewThisFrame = false;
            pendingHudComposite = true;
            return true;
        }
        hudRedrewThisFrame = true;

        boolean deltaOverridden = false;
        Throwable hudFailure = null;
        int clearedGeneration = 0;
        Surface liveHud = null;
        long reads = GlassBackdrop.sampleRequests();
        try {
            if (!vulkan) {
                SNAPSHOT.capture();
                context.resetAll();
                resetPixelUnpackLayout();
            }

            frameGuiWidth = guiWidth;
            frameGuiHeight = guiHeight;
            frameGuiScale = (double) pixelWidth / (double) guiWidth;

            if (hudOffscreen == null || hudOffscreenWidth != pixelWidth || hudOffscreenHeight != pixelHeight) {
                closeHudOffscreen();
                if (!vulkan) hudOffscreen = wrapHudOwnedOffscreen(pixelWidth, pixelHeight);
                if (hudOffscreen == null) {
                    hudOffscreen = Surface.makeRenderTarget(context, false,
                            ImageInfo.makeN32Premul(pixelWidth, pixelHeight));
                    hudOffscreenOwned = false;
                }
                if (hudOffscreen == null) {
                    restoreMinecraftState();
                    return false;
                }
                hudOffscreenWidth = pixelWidth;
                hudOffscreenHeight = pixelHeight;
            }
            Canvas c = hudOffscreen.getCanvas();
            canvas = DxSession.begin(c, pixelWidth, pixelHeight, true, true);
            if (canvas == c) {
                if (hudOffscreenOwned) clearHudOwnedRaw();
                else c.clear(0x00000000);
                // SkSurface changes generation on writes. Inspect after restore, including saveLayer.
                clearedGeneration = hudOffscreen.getGenerationId();
                if (!bypassThrottle) track(hudRegions, hudOffscreen, clearedGeneration);
                else hudRegions.abort();
            } else if (DxSession.liveUi()) {
                // A maintenance-only callback on the live DX surface must not publish a blank layer.
                liveHud = DxSession.borrowedSurface(canvas, null);
                if (liveHud != null) clearedGeneration = liveHud.getGenerationId();
            }
            canvas.save();
            float scale = (float) pixelWidth / (float) guiWidth;
            canvas.scale(scale, scale);

            inFrame = true;
            SkijaGfx.beginFrame();
            SkijaClip.resetFrame();

            double hudDelta = SkijaHudCache.beginDrawAt(pixelWidth, pixelHeight, fallbackDelta, hudClock.time());
            if (applyDelta != null) {
                applyDelta.accept(hudDelta);
                deltaOverridden = true;
            }
            hudClock.enter();
            try {
                draw.run();
            } finally {
                hudClock.leave();
            }
            return true;
        } catch (Throwable t) {
            hudRegions.abort();
            SkijaHudCache.invalidate();
            // Release the active canvas stack before fail() tears down its DX12 context.
            hudFailure = t;
            return false;
        } finally {
            if (deltaOverridden) {
                applyDelta.accept(fallbackDelta);
            }
            if (inFrame) {
                inFrame = false;
                try {
                    GlassEdgeBatch.abandonIfOpen();
                    SkijaGfx.restoreDepthTo(0);
                    SkijaGfx.endFrame();
                    SkijaClip.resetFrame();
                    boolean recorded = false;
                    if (canvas != null) {
                        canvas.restore();
                        recorded = DxSession.finish();
                    }
                    if (hudFailure == null && hudOffscreen != null) {
                        hudRegions.finish();
                        hudHasPixels = clearedGeneration == 0 || (liveHud == null
                                ? recorded || clearedGeneration != hudOffscreen.getGenerationId()
                                : clearedGeneration != liveHud.getGenerationId());
                        hudSamplesBackdrop = reads != GlassBackdrop.sampleRequests();
                        if (!vulkan && !recorded && hudHasPixels) context.flushAndSubmit(hudOffscreen);
                        hudGuiWidth = guiWidth;
                        hudGuiHeight = guiHeight;
                        SkijaHudCache.markValid();
                        if (vulkan) hudGeneration++;
                        pendingHudComposite = true;
                    }
                } catch (Throwable t) {
                    hudRegions.abort();
                    fail("renderCachedHud 收尾失败", t);
                } finally {
                    canvas = null;
                    restoreMinecraftState();
                }
            }
            if (hudFailure != null) fail("renderCachedHud 失败", hudFailure);
        }
    }

    private static Surface wrapHudOwnedOffscreen(int pixelWidth, int pixelHeight) {
        try {
            hudOwnedTexture = org.lwjgl.opengl.GL11.glGenTextures();
            // Only borrow a texture unit covered by the host snapshot.
            org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
            org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, hudOwnedTexture);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            org.lwjgl.opengl.GL11.glTexImage2D(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0,
                    org.lwjgl.opengl.GL11.GL_RGBA8, pixelWidth, pixelHeight, 0,
                    org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE,
                    (java.nio.ByteBuffer) null);

            hudOwnedDepthStencil = org.lwjgl.opengl.GL30.glGenRenderbuffers();
            org.lwjgl.opengl.GL30.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER,
                    hudOwnedDepthStencil);
            org.lwjgl.opengl.GL30.glRenderbufferStorage(org.lwjgl.opengl.GL30.GL_RENDERBUFFER,
                    org.lwjgl.opengl.GL30.GL_DEPTH24_STENCIL8, pixelWidth, pixelHeight);

            hudOwnedFbo = org.lwjgl.opengl.GL30.glGenFramebuffers();
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, hudOwnedFbo);
            org.lwjgl.opengl.GL30.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER,
                    org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0, org.lwjgl.opengl.GL11.GL_TEXTURE_2D,
                    hudOwnedTexture, 0);
            org.lwjgl.opengl.GL30.glFramebufferRenderbuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER,
                    org.lwjgl.opengl.GL30.GL_DEPTH_STENCIL_ATTACHMENT,
                    org.lwjgl.opengl.GL30.GL_RENDERBUFFER, hudOwnedDepthStencil);
            int status = org.lwjgl.opengl.GL30.glCheckFramebufferStatus(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER);
            org.lwjgl.opengl.GL30.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, 0);
            if (status != org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE) {
                destroyHudOwnedGl();
                return null;
            }
            BackendRenderTarget target = BackendRenderTarget.makeGL(pixelWidth, pixelHeight,
                    0, 8, hudOwnedFbo, FramebufferFormat.GR_GL_RGBA8);
            Surface s = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT,
                    ColorType.RGBA_8888, ColorSpace.getSRGB());
            if (s == null) {
                target.close();
                destroyHudOwnedGl();
                return null;
            }
            hudOffscreenOwned = true;
            return s;
        } catch (Throwable t) {
            destroyHudOwnedGl();
            return null;
        }
    }

    private static void clearHudOwnedRaw() {
        float[] previousClearColor = new float[4];
        org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, previousClearColor);
        org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, hudOwnedFbo);
        org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
        org.lwjgl.opengl.GL11.glColorMask(true, true, true, true);
        org.lwjgl.opengl.GL11.glClearColor(0f, 0f, 0f, 0f);
        org.lwjgl.opengl.GL11.glClear(org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT);
        org.lwjgl.opengl.GL11.glClearColor(previousClearColor[0], previousClearColor[1],
                previousClearColor[2], previousClearColor[3]);
    }

    private static void destroyHudOwnedGl() {
        hudOffscreenOwned = false;
        if (hudOwnedFbo != 0) {
            org.lwjgl.opengl.GL30.glDeleteFramebuffers(hudOwnedFbo);
            hudOwnedFbo = 0;
        }
        if (hudOwnedDepthStencil != 0) {
            org.lwjgl.opengl.GL30.glDeleteRenderbuffers(hudOwnedDepthStencil);
            hudOwnedDepthStencil = 0;
        }
        if (hudOwnedTexture != 0) {
            org.lwjgl.opengl.GL11.glDeleteTextures(hudOwnedTexture);
            hudOwnedTexture = 0;
        }
    }

    /** Defer an overlay until the base GUI has reached the window framebuffer. */
    public static boolean deferPostCompositeOverlay(Runnable overlay) {
        if (overlay == null || disabled || context == null) return false;
        if (!vulkan && (DEBUG_DRAW_DIRECT || (offscreen == null && hudOffscreen == null))) return false;
        postCompositeOverlay = overlay;
        postCompositeFromHud = false;
        return true;
    }

    /** A realtime GL lens samples the current window. Vulkan consumes the previous capture
     * and keeps the normal HUD cadence even while the base layer is idle. */
    public static boolean deferHudPostCompositeOverlay(Runnable overlay) {
        if (overlay == null || disabled || context == null) return false;
        if (!vulkan && (DEBUG_DRAW_DIRECT || (offscreen == null && hudOffscreen == null))) return false;
        postCompositeOverlay = overlay;
        postCompositeFromHud = true;
        islandDue = !timedHud || hudClock.islandDue(!topHudCacheValid || (!vulkan && GlassBackdrop.realtime()));
        // A paused base can remain cached while the island animates.
        if (vulkan && islandDue && !hudRedrewThisFrame) hudGeneration++;
        return true;
    }

    public static void drawHudIsland(Runnable draw) {
        if (!timedHud) {
            com.muoniumplayer.core.rendering.animation.Interpolations.calcFrameDelta();
            draw.run();
            return;
        }
        double previous = RenderSystem.getFrameDeltaTime();
        hudClock.enter();
        try {
            if (!islandReplayFailed && !vulkan && !DEBUG_DRAW_DIRECT && GlassBackdrop.realtime()
                    && com.muoniumplayer.core.rendering.DownloadDynamicIsland.canRecordAmbientIsland()
                    && GlassLiquidSurface.available()) {
                // The lens is evaluated against the current topmost image even on a content hit.
                Canvas out = SkijaGfx.canvas();
                int w = hudOffscreenWidth, h = hudOffscreenHeight;
                int style = com.muoniumplayer.core.settings.HudConfig.dynamicIslandStyle;
                int cap = SkijaHudCache.fpsCap();
                if (out != null && w > 0 && h > 0 && cap > 0) {
                    try {
                        if (islandReplay == null) islandReplay = new com.muoniumplayer.compat.d3d12.IslandReplay();
                        boolean refresh = hudRedrewThisFrame || !islandReplay.matches(w, h, frameGuiScale, style);
                        if (islandContent.due(hudClock.time(), 1_000_000_000L / cap, refresh)) {
                            RenderSystem.setFrameDeltaTime(hudClock.islandDelta(previous));
                            islandReplay.update(out, w, h, frameGuiScale, style, draw);
                        } else {
                            islandReplay.replay(out);
                        }
                    } catch (RuntimeException | LinkageError failure) {
                        // A partial draw cannot be blended twice. Resume ordinary drawing on the next frame.
                        islandReplayFailed = true;
                        clearIslandContent();
                        throw failure;
                    }
                    return;
                }
            }
            clearIslandContent();
            RenderSystem.setFrameDeltaTime(hudClock.islandDelta(previous));
            draw.run();
        } finally {
            RenderSystem.setFrameDeltaTime(previous);
            hudClock.leave();
        }
    }

    public static void clearIslandContent() {
        if (islandReplay != null) islandReplay.clear();
    }

    private static void renderPostCompositeOverlay(Runnable overlay, int targetFbo) {
        renderPostCompositeOverlay(overlay, targetFbo, false);
    }

    private static void renderPostCompositeOverlay(Runnable overlay, int targetFbo, boolean regional) {
        overlayFailed = true;
        if (overlay == null || disabled || (offscreen == null && hudOffscreen == null) || context == null) return;
        if (beginFrame() == null) return;
        boolean sharedState = !offscreenOwned && !DEBUG_DRAW_DIRECT && !DxSession.active();
        boolean trackIsland = regional && offscreen != null && !DEBUG_DRAW_DIRECT && !DxSession.active();
        try {
            boolean prevTopmost = GlassBackdrop.pushTopmost();
            try {
                if (trackIsland) track(islandRegions, offscreen, offscreen.getGenerationId());
                overlay.run();
                overlayFailed = false;
            } catch (Throwable failure) {
                islandRegions.abort();
                if (!postCompositeOverlayFailureLogged) {
                    postCompositeOverlayFailureLogged = true;
                    log("顶层灵动岛绘制失败，本帧已跳过: " + failure);
                }
            } finally {
                GlassBackdrop.popTopmost(prevTopmost);
                finishFrame(!sharedState);
            }
            if (trackIsland) islandRegions.finish();
            if (!pendingComposite || disabled) return;
            HudRegions regions = trackIsland ? islandRegions : null;
            if (offscreenOwned && ownedTexture != 0
                    && SkijaGlBlit.blitPremul(ownedTexture, targetFbo, offscreenWidth, offscreenHeight, regions)) return;
            if (!sharedState) {
                SNAPSHOT.capture();
                context.resetAll();
                resetPixelUnpackLayout();
            }
            try {
                // finishFrame has already flushed the offscreen surface. The wrapper
                // points at this frame's real destination (including the GGTU case).
                compositeSurface(offscreen, offscreenWidth, offscreenHeight, targetFbo, regions);
            } finally {
                if (!sharedState) restoreMinecraftState();
            }
        } catch (Throwable failure) {
            islandRegions.abort();
            fail("顶层灵动岛合成失败", failure);
        } finally {
            if (sharedState) restoreMinecraftState();
            frameCleared = false;
            pendingComposite = false;
        }
    }

    private static void composite(int targetFbo) {
        context.flush(offscreen);
        compositeSurface(offscreen, offscreenWidth, offscreenHeight, targetFbo);
    }

    private static void compositeSurface(Surface source, int width, int height, int targetFbo) {
        compositeSurface(source, width, height, targetFbo, null);
    }

    private static void compositeSurface(Surface source, int width, int height, int targetFbo, HudRegions regions) {
        Surface targetSurface = ensureCompositeSurface(targetFbo, width, height);
        if (source == null || targetSurface == null) {
            return;
        }
        drawSnapshot(targetSurface.getCanvas(), source, regions);
        context.flushAndSubmit(targetSurface);
    }

    private static Surface ensureCompositeSurface(int targetFbo, int width, int height) {
        if (compositeSurface != null
                && compositeTargetFbo == targetFbo
                && compositeTargetWidth == width
                && compositeTargetHeight == height) {
            return compositeSurface;
        }
        closeCompositeSurface();
        compositeTarget = BackendRenderTarget.makeGL(
                width, height, 0, 0, targetFbo, FramebufferFormat.GR_GL_RGBA8);
        if (compositeTarget == null) {
            return null;
        }
        // BOTTOM_LEFT 告诉 Skia 这个 FBO 是 GL 的左下原点，
        // 于是它内部翻转，canvas 的 (0,0) 在视觉上仍是左上角。
        compositeSurface = Surface.wrapBackendRenderTarget(
                context, compositeTarget, SurfaceOrigin.BOTTOM_LEFT,
                ColorType.RGBA_8888, ColorSpace.getSRGB());
        if (compositeSurface == null) {
            compositeTarget.close();
            compositeTarget = null;
            return null;
        }
        compositeTargetFbo = targetFbo;
        compositeTargetWidth = width;
        compositeTargetHeight = height;
        return compositeSurface;
    }

    /**
     * Skia 运行前的 GL 状态快照。{@link #restoreMinecraftState()} 把它<b>原样</b>写回去。
     *
     * <h2>为什么必须是「快照 + 原样还原」，而不是「设成一套已知的好值」</h2>
     * Minecraft 的 {@code GlStateManager} 对几乎所有状态都做了缓存：想设的值和缓存相同就
     * <b>直接跳过 GL 调用</b>。Skia 用裸 GL 在背后改了真实状态，缓存却以为没变，于是
     * Minecraft 后续绘制会省略必要的状态切换。
     *
     * <p>早先的做法是「把状态强设成 GUI 阶段应该的样子」，还要靠「先设反值再设回」逼
     * {@code GlStateManager} 真的发调用。这个做法有两个洞：
     * <ol>
     *   <li>我们的钩子不止在 GUI 阶段触发（HUD 覆盖层、任意 Screen 的 afterRender），
     *       「GUI 阶段应该的样子」并不总是调用点原本的样子；</li>
     *   <li>{@code GlStateManager} 压根不管的状态（混合方程、{@code GL_STENCIL_TEST} 开关、
     *       采样器对象、{@code GL_FRAMEBUFFER_SRGB}…）永远不会被 Minecraft 复位，
     *       Skia 改了就一直留着。实测表现就是天空与云被画成错误色块、主菜单全景图糊掉、
     *       手持与掉落物贴图错乱。</li>
     * </ol>
     *
     * <p>换成快照之后这两个洞一起消失：还原之后真实状态 == Skia 运行之前的状态，
     * 而那正是 {@code GlStateManager} 缓存所描述的状态，缓存自动重新变得诚实，
     * 一次「设反值」的技巧都不需要。
     *
     * <h2>纹理单元为什么要「缓存与裸 GL 一起写」</h2>
     * 纹理上传链路（{@code compat/gl/GL11}、{@code TextureUtil}）会在 Skia 帧内部通过
     * {@code GlStateManager._bindTexture} 换绑纹理，这会更新缓存。如果还原时只改真实 GL、
     * 不动缓存，就会制造出「缓存说绑着 A、真实绑着 B」的分歧。
     *
     * <p>但反过来「只调 GlStateManager」是<b>错的</b>，这一条踩过实机故障：
     * {@code _activeTexture} 与 {@code _bindTexture} 都是「值和缓存相同就跳过 GL 调用」的
     * 实现，而 Skia 是用裸 GL 改绑定的，缓存压根没变。于是「把缓存值再设一遍」这个动作
     * 每一项都会被跳过，真实绑定留在 Skia 那边。后果不是立刻花屏，而是延迟到
     * <b>下一次纹理上传</b>：{@code GlCommandEncoder#writeToTexture} 里那句
     * {@code _bindTexture} 同样会被跳过，字形数据被写进了 Skia 的纹理，
     * 原版字体图集对应的格子永远是垃圾像素——表现为原版界面里个别汉字变成彩色噪点
     * （实测是暂停菜单「回到游戏」的「游戏」两字）。
     *
     * <p>所以这一项必须两头都写：缓存走 {@code GlStateManager}，真实状态用裸 GL 兜底。
     */
    private static final class GlSnapshot {

        private static final int UNITS = 12;

        /** {@code glBindSampler} / {@code GL_SAMPLER_BINDING} 不可用时置位，避免每帧抛异常。 */
        private boolean samplersUnavailable;
        private Object glCapabilities;
        private boolean valid;

        private int program;
        private int vertexArray;
        private int arrayBuffer;
        private int readFramebuffer;
        private int drawFramebuffer;
        private final int[] viewport = new int[4];

        private int activeTexture;
        private final int[] boundTextures = new int[UNITS];
        private final int[] boundSamplers = new int[UNITS];

        private boolean[] blendEnabled = new boolean[0];
        private int[] colorMasks = new int[0];
        private final int[] colorMask = new int[4];
        private int blendSrcRgb;
        private int blendDstRgb;
        private int blendSrcAlpha;
        private int blendDstAlpha;
        private int blendEquationRgb;
        private int blendEquationAlpha;

        private boolean depthTest;
        private boolean depthMask;
        private int depthFunc;
        private final float[] depthRange = new float[2];

        private boolean cull;
        private int cullFaceMode;
        private int frontFace;

        private boolean scissor;
        private final int[] scissorBox = new int[4];

        private boolean stencilTest;
        private int stencilWriteMask;
        private int stencilFunc;
        private int stencilRef;
        private int stencilValueMask;
        private int stencilFail;
        private int stencilPassDepthFail;
        private int stencilPassDepthPass;

        private boolean polygonOffsetFill;
        private final float[] polygonOffset = new float[2];

        private boolean colorLogicOp;
        private int logicOpMode;

        private boolean framebufferSrgb;
        private boolean primitiveRestart;

        private int unpackRowLength;
        private int unpackSkipPixels;
        private int unpackSkipRows;
        private int unpackAlignment;
        private final GlPixelTransfer pixels = new GlPixelTransfer();

        void capture() {
            valid = false;
            readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            drawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            program = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
            vertexArray = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL30.GL_VERTEX_ARRAY_BINDING);
            arrayBuffer = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING);

            activeTexture = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE);
            for (int unit = 0; unit < UNITS; unit++) {
                org.lwjgl.opengl.GL13.glActiveTexture(
                        org.lwjgl.opengl.GL13.GL_TEXTURE0 + unit);
                boundTextures[unit] = org.lwjgl.opengl.GL11.glGetInteger(
                        org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
                boundSamplers[unit] = readSampler();
            }
            org.lwjgl.opengl.GL13.glActiveTexture(activeTexture);

            // RenderPearl caches these states per draw-buffer index. Skia can change all
            // indices at once, so restoring only index 0 would leave that cache stale.
            // Limits are context properties. Bindings and per-target masks still need a fresh snapshot.
            Object caps = org.lwjgl.opengl.GL.getCapabilities();
            if (caps != glCapabilities) {
                int targets = GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS);
                blendEnabled = new boolean[targets];
                colorMasks = new int[targets];
                glCapabilities = caps;
            }
            for (int i = 0; i < blendEnabled.length; i++) {
                blendEnabled[i] = GL30.glIsEnabledi(GL11.GL_BLEND, i);
                GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, i, colorMask);
                colorMasks[i] = colorMask[0] | colorMask[1] << 1 | colorMask[2] << 2 | colorMask[3] << 3;
            }
            blendSrcRgb = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL14.GL_BLEND_SRC_RGB);
            blendDstRgb = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL14.GL_BLEND_DST_RGB);
            blendSrcAlpha = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL14.GL_BLEND_SRC_ALPHA);
            blendDstAlpha = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL14.GL_BLEND_DST_ALPHA);
            blendEquationRgb = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL20.GL_BLEND_EQUATION_RGB);
            blendEquationAlpha = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL20.GL_BLEND_EQUATION_ALPHA);

            depthTest = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
            depthMask = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_DEPTH_WRITEMASK) != 0;
            depthFunc = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_DEPTH_FUNC);
            org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_DEPTH_RANGE, depthRange);

            cull = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_CULL_FACE);
            cullFaceMode = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_CULL_FACE_MODE);
            frontFace = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_FRONT_FACE);

            scissor = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
            org.lwjgl.opengl.GL11.glGetIntegerv(
                    org.lwjgl.opengl.GL11.GL_SCISSOR_BOX, scissorBox);

            stencilTest = org.lwjgl.opengl.GL11.glIsEnabled(
                    org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
            stencilWriteMask = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_STENCIL_WRITEMASK);
            stencilFunc = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_STENCIL_FUNC);
            stencilRef = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_STENCIL_REF);
            stencilValueMask = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_STENCIL_VALUE_MASK);
            stencilFail = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_STENCIL_FAIL);
            stencilPassDepthFail = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_STENCIL_PASS_DEPTH_FAIL);
            stencilPassDepthPass = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_STENCIL_PASS_DEPTH_PASS);

            polygonOffsetFill = org.lwjgl.opengl.GL11.glIsEnabled(
                    org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_FILL);
            polygonOffset[0] = org.lwjgl.opengl.GL11.glGetFloat(
                    org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_FACTOR);
            polygonOffset[1] = org.lwjgl.opengl.GL11.glGetFloat(
                    org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_UNITS);

            colorLogicOp = org.lwjgl.opengl.GL11.glIsEnabled(
                    org.lwjgl.opengl.GL11.GL_COLOR_LOGIC_OP);
            logicOpMode = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_LOGIC_OP_MODE);

            framebufferSrgb = org.lwjgl.opengl.GL11.glIsEnabled(
                    org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_SRGB);
            primitiveRestart = org.lwjgl.opengl.GL11.glIsEnabled(
                    org.lwjgl.opengl.GL31.GL_PRIMITIVE_RESTART);

            unpackRowLength = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH);
            unpackSkipPixels = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS);
            unpackSkipRows = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS);
            unpackAlignment = org.lwjgl.opengl.GL11.glGetInteger(
                    org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT);

            pixels.capture();
            valid = true;
        }

        void restore() {
            if (!valid) {
                return;
            }
            pixels.restore();
            valid = false;
            // Offscreen GL work uses raw bindings; leave RenderPearl's FBO cache intact.
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GlStateManager._viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);

            org.lwjgl.opengl.GL20.glUseProgram(program);
            // Binding the VAO restores its EBO, even when the buffer name was deleted.
            GL30.glBindVertexArray(vertexArray);
            org.lwjgl.opengl.GL15.glBindBuffer(
                    org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, arrayBuffer);

            // 纹理单元：缓存与真实状态都要落到快照值。
            // 只调 GlStateManager 会因为「值相同就跳过」而整段变成空操作，见类注释。
            for (int unit = 0; unit < UNITS; unit++) {
                selectUnit(org.lwjgl.opengl.GL13.GL_TEXTURE0 + unit);
                writeSampler(unit, boundSamplers[unit]);
                bindTextureExactly(boundTextures[unit]);
            }
            selectUnit(activeTexture);

            for (int i = 0; i < blendEnabled.length; i++) {
                if (blendEnabled[i]) GL30.glEnablei(GL11.GL_BLEND, i);
                else GL30.glDisablei(GL11.GL_BLEND, i);
                int mask = colorMasks[i];
                GL30.glColorMaski(i, (mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0, (mask & 8) != 0);
            }
            org.lwjgl.opengl.GL14.glBlendFuncSeparate(
                    blendSrcRgb, blendDstRgb, blendSrcAlpha, blendDstAlpha);
            org.lwjgl.opengl.GL20.glBlendEquationSeparate(blendEquationRgb, blendEquationAlpha);

            setEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST, depthTest);
            org.lwjgl.opengl.GL11.glDepthMask(depthMask);
            org.lwjgl.opengl.GL11.glDepthFunc(depthFunc);
            org.lwjgl.opengl.GL11.glDepthRange(depthRange[0], depthRange[1]);

            setEnabled(org.lwjgl.opengl.GL11.GL_CULL_FACE, cull);
            org.lwjgl.opengl.GL11.glCullFace(cullFaceMode);
            org.lwjgl.opengl.GL11.glFrontFace(frontFace);

            setEnabled(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST, scissor);
            org.lwjgl.opengl.GL11.glScissor(
                    scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3]);

            setEnabled(org.lwjgl.opengl.GL11.GL_STENCIL_TEST, stencilTest);
            org.lwjgl.opengl.GL11.glStencilMask(stencilWriteMask);
            org.lwjgl.opengl.GL11.glStencilFunc(stencilFunc, stencilRef, stencilValueMask);
            org.lwjgl.opengl.GL11.glStencilOp(
                    stencilFail, stencilPassDepthFail, stencilPassDepthPass);

            setEnabled(org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_FILL, polygonOffsetFill);
            org.lwjgl.opengl.GL11.glPolygonOffset(polygonOffset[0], polygonOffset[1]);

            setEnabled(org.lwjgl.opengl.GL11.GL_COLOR_LOGIC_OP, colorLogicOp);
            org.lwjgl.opengl.GL11.glLogicOp(logicOpMode);

            setEnabled(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_SRGB, framebufferSrgb);
            setEnabled(org.lwjgl.opengl.GL31.GL_PRIMITIVE_RESTART, primitiveRestart);

            // 像素解包同样走 GlStateManager：纹理上传链路读写的是它的缓存。
            GlStateManager._pixelStore(
                    org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH, unpackRowLength);
            GlStateManager._pixelStore(
                    org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS, unpackSkipPixels);
            GlStateManager._pixelStore(
                    org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS, unpackSkipRows);
            GlStateManager._pixelStore(
                    org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT, unpackAlignment);
        }

        /**
         * 切换活动纹理单元，并保证 {@code GlStateManager} 的缓存与真实 GL 都指向它。
         *
         * <p>{@code _activeTexture} 会在「缓存已经是这个单元」时跳过 GL 调用。
         * 而 {@code capture()} 是用裸 {@code glActiveTexture} 走完 12 个单元的，
         * Skia 也用裸 GL 切单元，所以缓存值完全不能代表真实状态。
         * 先调 {@code GlStateManager}（缓存对了，跳过与否都无妨），再裸调一次（真实一定对）。
         *
         * @param textureEnum {@code GL_TEXTURE0 + unit} 形式的枚举值，不是单元序号
         */
        private static void selectUnit(int textureEnum) {
            GlStateManager._activeTexture(textureEnum);
            org.lwjgl.opengl.GL13.glActiveTexture(textureEnum);
        }

        /**
         * 把当前单元的 {@code GL_TEXTURE_2D} 绑定精确恢复成 {@code texture}，
         * 缓存与真实 GL 都对。
         *
         * <p>{@code _bindTexture} 比较的是缓存值。快照值非 0 时先经缓存绑 0：
         * 此时缓存必然不等于 0（它还停在快照值上），这一步一定会发出真正的
         * {@code glBindTexture}，紧接着绑回快照值也一定会发出，两头都对。
         * 快照值为 0 时缓存可能已经是 0 而被跳过，所以补一次裸调兜底。
         */
        private static void bindTextureExactly(int texture) {
            if (texture != 0) {
                GlStateManager._bindTexture(0);
                GlStateManager._bindTexture(texture);
            } else {
                GlStateManager._bindTexture(0);
                org.lwjgl.opengl.GL11.glBindTexture(
                        org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0);
            }
        }

        private static void setEnabled(int cap, boolean enabled) {
            if (enabled) {
                org.lwjgl.opengl.GL11.glEnable(cap);
            } else {
                org.lwjgl.opengl.GL11.glDisable(cap);
            }
        }

        /**
         * 读取当前纹理单元上绑定的采样器对象。
         *
         * <p>Minecraft 申请的是 GL 3.2 上下文，而采样器对象属于 3.3 / ARB_sampler_objects。
         * 驱动一般都导出（Skia 正是靠它给纹理单元挂采样器，而采样器一旦绑上就<b>完全覆盖</b>
         * 纹理自身的过滤与包裹参数——这正是方块图集会变糊/错误重复的原因）。
         * 但不能假定一定有：第一次失败就记下来，之后不再尝试。
         */
        private int readSampler() {
            if (samplersUnavailable) {
                return 0;
            }
            try {
                return org.lwjgl.opengl.GL11.glGetInteger(
                        org.lwjgl.opengl.GL33.GL_SAMPLER_BINDING);
            } catch (Throwable t) {
                samplersUnavailable = true;
                log("采样器对象不可用，跳过其快照/还原: " + t);
                return 0;
            }
        }

        private void writeSampler(int unit, int sampler) {
            if (samplersUnavailable) {
                return;
            }
            try {
                org.lwjgl.opengl.GL33.glBindSampler(unit, sampler);
            } catch (Throwable t) {
                samplersUnavailable = true;
                log("采样器对象不可用，跳过其快照/还原: " + t);
            }
        }
    }

    private static final GlSnapshot SNAPSHOT = new GlSnapshot();

    /**
     * 把 GL 状态交还给 Minecraft：原样写回 {@link GlSnapshot} 在本帧开始前拍下的快照。
     *
     * <p>还原之后真实 GL 状态与 {@code GlStateManager} 的缓存重新一致，
     * 因此不需要再对任何一项做「设反值再设回」的强制刷新。
     */
    private static void restoreMinecraftState() {
        if (vulkan) return;
        try {
            SNAPSHOT.restore();
        } catch (Throwable t) {
            fail("restoreMinecraftState 失败", t);
        }
    }

    /** GUI 缩放坐标下的画布宽度（帧内有效）。 */
    public static int guiWidth() {
        return frameGuiWidth;
    }

    /** GUI 缩放坐标下的画布高度（帧内有效）。 */
    public static int guiHeight() {
        return frameGuiHeight;
    }

    /**
     * 一个 GUI 单位对应多少物理像素。
     *
     * <p>旧的泛光/模糊着色器有一部分半径是按<b>物理像素</b>给的（texel_size 用了
     * Display 尺寸），而 Skia 画布工作在 GUI 单位上。需要这个比例才能把那些半径
     * 换算成等效的 sigma，否则不同 guiScale 下模糊强度会漂移。
     */
    public static double guiScale() {
        return frameGuiScale <= 0 ? 1.0 : frameGuiScale;
    }

    /**
     * Skia 的 GPU 上下文。{@link SkijaImages} 需要它来包装 Minecraft 的 GL 纹理。
     * 只在渲染层内部使用，业务代码不应该看见它。
     */
    /** Isolated GPU work outside a UI frame; it neither clears nor composites the UI target. */
    static boolean renderOffscreen(Runnable draw) {
        if (vulkan) return false;
        if (draw == null || inFrame || disabled || context == null) return false;
        if (inOffscreenBatch) {
            if (!offscreenBatchCaptured) {
                batchRenderbuffer = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_RENDERBUFFER_BINDING);
                org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, batchClearColor);
                batchDither = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_DITHER);
                SNAPSHOT.capture();
                offscreenBatchCaptured = true;
                SkijaTrailRenderer.beginBatch();
                offscreenDirty = true;
            }
            if (offscreenDirty) {
                context.resetAll();
                resetPixelUnpackLayout();
                offscreenDirty = false;
            }
            try {
                draw.run();
            } catch (RuntimeException | Error failure) {
                offscreenDirty = true;
                throw failure;
            }
            return true;
        }
        int renderbuffer = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_RENDERBUFFER_BINDING);
        float[] clearColor = new float[4];
        org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, clearColor);
        boolean dither = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_DITHER);
        SNAPSHOT.capture();
        try {
            context.resetAll();
            resetPixelUnpackLayout();
            draw.run();
            return true;
        } finally {
            if (dither) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_DITHER);
            else org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DITHER);
            org.lwjgl.opengl.GL11.glClearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
            restoreMinecraftState();
            org.lwjgl.opengl.GL30.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, renderbuffer);
        }
    }

    static DirectContext context() {
        return DxSession.context(context);
    }

    private static boolean inOffscreenBatch;
    private static boolean offscreenBatchCaptured;

    /** 同一离屏批次中，Skia 可以直接换绑纹理。让下一次游戏子图上传确实绑定目标页。 */
    public static void prepareGlyphUpload() {
        if (!inOffscreenBatch || !offscreenBatchCaptured) return;
        GlSnapshot.selectUnit(org.lwjgl.opengl.GL13.GL_TEXTURE0);
        GlSnapshot.bindTextureExactly(0);
        resetPixelUnpackLayout();
    }
    private static boolean offscreenDirty;

    /** MC texture creation, upload or retirement may interrupt consecutive Ganesh draws. */
    public static void markOffscreenStateDirty() {
        if (inOffscreenBatch) offscreenDirty = true;
    }

    private static int batchRenderbuffer;
    private static final float[] batchClearColor = new float[4];
    private static boolean batchDither;

    /** Starts a lazy offscreen GL-state batch so multiple trail/Sonnet updates share one snapshot. */
    public static void beginOffscreenBatch() {
        inOffscreenBatch = true;
        offscreenBatchCaptured = false;
    }

    /** Restores Minecraft GL state once if any offscreen GPU work ran inside the batch. */
    public static void endOffscreenBatch() {
        inOffscreenBatch = false;
        if (!offscreenBatchCaptured) {
            return;
        }
        offscreenBatchCaptured = false;
        try {
            resetPixelUnpackLayout();
            SkijaTrailRenderer.endBatch();
        } finally {
            if (batchDither) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_DITHER);
            else org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DITHER);
            org.lwjgl.opengl.GL11.glClearColor(batchClearColor[0], batchClearColor[1],
                    batchClearColor[2], batchClearColor[3]);
            restoreMinecraftState();
            org.lwjgl.opengl.GL30.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, batchRenderbuffer);
        }
    }

    /**
     * 渲染层是否已停用（原生库缺失、初始化失败、后端不对等）。
     *
     * <p>给 {@link GlassBackdrop} 用：停用那一刻就没有任何消费者会去读背景图，
     * 每帧再拷一次纹理纯属白干。
     */
    static boolean isDisabled() {
        return disabled;
    }

    /** 帧内当前 canvas；不在帧内时为 null。 */
    public static Canvas canvas() {
        return canvas;
    }

    /**
     * 截取当前离屏目标已合成内容的 ROI；bounds 使用离屏像素坐标（非 GUI 单位）。
     *
     * <p>只在有效离屏帧内接受非空、未越界的区域，否则返回 null；这不是独立 page 层。
     * 返回的 Image 归调用者所有，必须在渲染线程持有、使用并释放，且先于 DirectContext 关闭。
     * 本接缝不做 GPU 回读、不替换 canvas，也不承诺 zero-copy。
     */
    public static Image snapshotContent(io.github.humbleui.types.IRect bounds) {
        if (SkijaImages.recordingPortable()) return null;
        if (!inFrame || DEBUG_DRAW_DIRECT || disabled || context == null
                || offscreen == null || canvas == null || bounds == null) {
            return null;
        }
        if (bounds.getLeft() < 0 || bounds.getTop() < 0
                || bounds.getRight() > offscreenWidth || bounds.getBottom() > offscreenHeight
                || bounds.getRight() <= bounds.getLeft() || bounds.getBottom() <= bounds.getTop()) {
            return null;
        }
        return offscreen.makeImageSnapshot(bounds);
    }

    public static boolean inFrame() {
        return inFrame;
    }

    /** True only when a real player frame is waiting for the window. */
    public static boolean hasPlayerFrame() { return !disabled && pendingComposite; }

    /** End a playback session while keeping the host context and borrowed font references valid. */
    public static void suspendSession() {
        hudClock.reset();
        frameCleared = pendingComposite = pendingHudComposite = false;
        timedHud = islandDue = postCompositeFromHud = topHudCacheValid = false;
        postCompositeOverlay = cineOverlay = null;
        DxSession.close();
        com.muoniumplayer.core.screens.ncm.PlayerTransitionContentCache.clearAll();
        if (vulkan) { discardVulkanFrame(); closeVulkanTop(); }
        closeOffscreen();
        GgtuFrame.release();
    }

    /** 游戏关闭 / 渲染层重载时释放 GPU 资源。 */
    public static void shutdown() {
        hudClock.reset();
        timedHud = islandDue = false;
        postCompositeOverlay = cineOverlay = null;
        postCompositeFromHud = topHudCacheValid = false;
        DxSession.close();
        com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.releaseResources();
        // 过渡内容快照必须在离屏目标与 DirectContext 释放前关闭；调用方仍须接线退出/重载。
        com.muoniumplayer.core.screens.ncm.PlayerTransitionContentCache.clearAll();
        // 背景采集与折射各自持有一个绑在<b>当前</b> GL 上下文 / DirectContext 上的对象：
        // 上下文没了之后那些 id 就是别人的了，必须在这里一起丢掉（GL 还是 current 的，
        // 所以现在删才删得掉）。丢掉之后 broken 也复位，重载完成的那一帧会重新建。
        com.muoniumplayer.core.rendering.font.GpuTextGlow.release();
        SNAPSHOT.glCapabilities = null;
        SNAPSHOT.samplersUnavailable = false;
        GlLyricBatch.release();
        com.muoniumplayer.compat.mc.LyricDevice.INSTANCE.shutdown();
        SkijaTrailRenderer.release();
        SkijaGlBlit.release();
        GlassLiquidSurface.release();
        GlassRefraction.release();
        GlassBackdrop.invalidate();
        SkijaGfx.dispose();
        SkijaText.dispose();
        SkijaImages.clear();
        closeDirect();
        closeOffscreen();
        GgtuFrame.release();
        if (vulkan) {
            discardVulkanFrame();
            closeVulkanTop();
            SkijaImages.useRasterTextures(false);
            context = null;
            vulkan = vulkanFailed = backendChecked = false;
        } else if (context != null) {
            context.close();
            context = null;
        }
    }

    private static void closeOffscreen() {
        if (offscreen != null) {
            offscreen.close();
            offscreen = null;
        }
        offscreenWidth = 0;
        offscreenHeight = 0;
        destroyOwnedOffscreenGl();
        closeHudOffscreen();
        closeCompositeSurface();
    }

    private static void closeHudOffscreen() {
        if (islandReplay != null) {
            islandReplay.close();
            islandReplay = null;
        }
        hudRegions.abort();
        islandRegions.abort();
        composedRegions.abort();
        hudHasPixels = hudSamplesBackdrop = false;
        hudGuiWidth = hudGuiHeight = 0;
        DxSession.clearHud();
        SkijaHudCache.invalidate();
        pendingHudComposite = false;
        if (hudOffscreen != null) {
            hudOffscreen.close();
            hudOffscreen = null;
        }
        hudOffscreenWidth = 0;
        hudOffscreenHeight = 0;
        destroyHudOwnedGl();
    }

    private static void closeCompositeSurface() {
        if (compositeSurface != null) {
            compositeSurface.close();
            compositeSurface = null;
        }
        if (compositeTarget != null) {
            compositeTarget.close();
            compositeTarget = null;
        }
        compositeTargetFbo = -1;
        compositeTargetWidth = 0;
        compositeTargetHeight = 0;
    }

    private static void closeDirect() {
        if (directSurface != null) {
            directSurface.close();
            directSurface = null;
        }
        if (directTarget != null) {
            directTarget.close();
            directTarget = null;
        }
    }

    /**
     * 到点就把停用结论撤掉，让下一帧重新走一遍初始化。
     *
     * <p>必须同时叫 {@link SkijaNatives#reset()}：那边的 {@code loaded} 缓存成 false 之后
     * 再也不会回头，只解这边这一层的闸，重试到的永远是「原生库不可用」这个旧结论。
     * 撤闸本身不做任何加载工作——真正的重活在下一次 {@link #beginFrame()} 里，
     * 那时 GL 上下文是当前的，失败也照样会被 {@link #fail} 重新按上退避。
     */
    private static void maybeResume() {
        // A failed Vulkan submission invalidates the window's layer until it is recreated.
        if (vulkanFailed) return;
        long now = System.nanoTime();
        if (now < resumeAtNanos) {
            return;
        }
        // 重启看门狗让路：本会话里自动下载已装好伴生包时，必须重启游戏
        // 才能生效，热加载不再重试——重评每次都要重扫候选、重试 dlopen，手机上白烧 CPU，
        // 还会把提示层挂着的「必须重启」冲成「正在重试」。
        if (SkijaCompanionDownload.isRestartRequired()) {
            return;
        }
        resumeAttempts++;
        resumeAtNanos = now + RESUME_INTERVAL_NANOS;
        SkijaNatives.reset();
        disabled = false;
        // 前几次要说，之后每 10 次说一句：长期缺伴生包的机器上一秒 60 帧，全打会把日志淹掉
        if (resumeAttempts <= 3 || resumeAttempts % 10 == 0) {
            log("第 " + resumeAttempts + " 次重新评估渲染层（上次原因：" + suspendReason + "）");
        }
    }

    /** 渲染层当前是否处于停用状态（供原版 GUI 的提示层判断要不要说话）。 */
    public static boolean isSuspended() {
        return disabled;
    }

    /** 最后一次停用的原因；从未停用时为 null。 */
    public static String suspendReason() {
        return suspendReason;
    }

    /** 已经重评过多少次。 */
    public static int resumeAttempts() {
        return resumeAttempts;
    }

    /** 原生库的加载交代；提示层用它区分「缺伴生包」与「库有了但 GPU 上下文建不起来」。 */
    public static SkijaNatives.Status nativeStatus() {
        return SkijaNatives.status();
    }

    private static void fail(String message, Throwable t) {
        DxSession.fail(t);
        disabled = true;
        SkijaHudCache.invalidate();
        resumeAtNanos = System.nanoTime() + RESUME_INTERVAL_NANOS;
        suspendReason = message;
        log("已停用 Skia 渲染层: " + message);
        if (t != null) {
            t.printStackTrace();
        }
    }

    private static void log(String message) {
        System.out.println(TAG + message);
    }
}

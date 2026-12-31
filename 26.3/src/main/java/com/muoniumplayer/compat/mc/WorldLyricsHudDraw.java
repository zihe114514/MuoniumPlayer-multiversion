package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.d3d12.DxGpu;
import com.muoniumplayer.render.skija.DxSession;

import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.lyrics3d.WorldLyricsState;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
import com.muoniumplayer.render.skija.SkijaImages;
import com.muoniumplayer.core.utils.logging.LogManager;
import com.muoniumplayer.core.utils.logging.Logger;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;

import org.joml.Matrix4f;
import com.mojang.renderpearl.api.textures.GpuTextureView;

/**
 * 「更激进的适配」的 26.x 兜底直画调度 —— <b>世界阶段不画、帧末落屏</b>。
 *
 * <h2>26.x 为什么不能照抄 1.21.1 的 HUD 直画</h2>
 * 26.x 的 HUD 回调（fabric HudElementRegistry / neoforge RenderGuiEvent）全部改到
 * <b>extract 阶段</b>（GameRenderer.extract → Hud.extractRenderState），此时本帧
 * 渲染根本没开始：GameRenderer.render 一进来就把主渲染目标整屏清色 —— 在回调里
 * 画的任何东西都会在下一行被抹掉。而且 MultiBufferSource 已删除，即时 endBatch
 * 的通路也不存在了。Iris finalPass 又注入在 LevelRenderer.render 的 popMatrix
 * （帧图执行后、GUI 前）—— 所以唯一「光影永远碰不到」的落点是帧末
 * {@code GlSurface#present()} 的入口：那一刻最终画面已 blit 进窗口 FBO 0、
 * 交换还没发生（SkijaHost 每帧在此合成 HUD，仓内已验证的槽位）。
 *
 * <h2>通路：采集（collect）→ 落屏（present）</h2>
 * <ol>
 *   <li><b>采集</b>：{@link WorldBillboard} 开 capture 模式 —— 平滑字形路径不再
 *       submit，改把每个 quad 的四顶点（相机相对世界轴坐标 + 颜色 + UV + 页纹理）
 *       记进 {@link LyricPresentRenderer} 的复用缓冲；同时按本帧
 *       {@link CameraRenderState} 的公开矩阵字段算好 MVP。</li>
 *   <li><b>落屏</b>：{@code GlSurfaceMixin} 在 present 入口先调
 *       {@link #presentComposite()}（画在 Skija HUD 之下，与其他树「歌词在 HUD 下」
 *       语义一致）—— 极简 GL 3.3 着色器把缓冲里的 quad 直接画上 FBO 0。
 *       Iris 的合成链早已收工，不可能再加工这些像素。</li>
 * </ol>
 *
 * <p>像素字路径不进采集（原版名牌同路径，光影下本就正常）。开关关或光影未激活
 * 时零分支开销（一个布尔判断）。12 帧兜底：present 直画缺席（异常/后端不符）时
 * 自动回退世界路由 —— 光影加工总比整句消失强。</p>
 */
public final class WorldLyricsHudDraw {

    private static final Logger logger = LogManager.getLogger("MuoniumPlayer/WorldLyrics");

    /** 世界采集连续缺席帧数（present 兜底触发器；present 成功画完即清零）。 */
    private static int presentMisses;
    private static boolean awaitingPresent;
    private static final int MAX_PRESENT_MISSES = 12;
    static final boolean TRACE = Boolean.getBoolean("muonium.debug.worldLyrics");
    private static boolean tracedCapture;
    private static int diagFrame;

    /** Drop the previous camera, the pending present and references borrowed from the host. */
    static void endSession() {
        awaitingPresent = snapValid = snapBobConjValid = liveProjFresh = batchTarget = false;
        levelBufferInstance = null;
        levelBufferSearched = false;
        presentMisses = 0;
        bobConjStampNanos = 0;
        projSrc = "-";
        LyricPresentRenderer.reset();
    }

    private WorldLyricsHudDraw() {
    }

    /**
     * 本帧是否走「采集 + present 兜底」通路（collectWorldLyrics 帧头调用）。
     * 光影沿用原策略。DX12 仅在世界画面可见时接手置顶通路，开屏沿用原版遮挡。
     */
    public static boolean captureModeThisFrame() {
        return (ShaderPackProbe.isActive() || dxCaptureAllowed()) && HudConfig.worldLyricsHudDraw
                && (!SkijaImages.usesRasterTextures() || SkijaVulkanLayer.canPresentLyrics())
                && !LyricPresentRenderer.VIEW.isFailed() && presentMisses < MAX_PRESENT_MISSES;
    }

    private static boolean dxCaptureAllowed() {
        if (!DxSession.ready()) return false;
        Minecraft mc = Minecraft.getInstance();
        return mc != null && (mc.gui == null || mc.gui.screen() == null);
    }

    /**
     * 关闭上一帧的提交窗口：有顶点但未消费才算缺席。正常空帧不算失败。
     */
    static void beginWorldFrame() {
        com.muoniumplayer.render.skija.GlLyricBatch.discard();
        LyricDevice.INSTANCE.discard();
        if (!HudConfig.worldLyricsEnabled || (!ShaderPackProbe.isActive() && !DxSession.ready())
                || !HudConfig.worldLyricsHudDraw) {
            presentMisses = 0;
        } else if (awaitingPresent && presentMisses < MAX_PRESENT_MISSES
                && ++presentMisses == MAX_PRESENT_MISSES) {
            logger.warn("3D 歌词连续未完成最终合成，回退世界阶段绘制");
        }
        awaitingPresent = false;
        snapValid = false;
        LyricPresentRenderer.reset();
    }

    public static void onCaptureEnd(boolean captured) {
        awaitingPresent = captured;
        if (captured && TRACE && !tracedCapture) {
            tracedCapture = true;
            System.out.println("[WorldLyrics/trace] 更激进的适配（26.x）：首帧采集完成，等待最终合成");
        }
    }

    /**
     * 「更激进的适配」矩阵快照入口 —— 挂在 GameRenderer.renderLevel 的
     * LevelRenderer.render INVOKE AFTER：世界帧图与 Iris 合成已完成，
     * CameraRenderState 的世界矩阵仍然有效。这里只把本帧的投影/视图旋转
     * 抓进静态快照供 present 阶段使用，不画任何东西。
     */
    private static int wrDiagFrame;
    private static int wrActiveFrames;
        /** 本帧矩阵快照（worldRenderDraw 写、presentComposite 消费）。 */
    private static final Matrix4f snapProj = new Matrix4f();
    private static final Matrix4f snapView = new Matrix4f();
    /** 本帧 bob 共轭阵快照（worldRenderDraw 从 bobConj 拷入、presentComposite 消费）。 */
    private static final Matrix4f snapBobConj = new Matrix4f();
    private static boolean snapBobConjValid;
    private static boolean snapValid;
    private static boolean batchTarget;
    static final com.muoniumplayer.render.skija.GlLyricBatch.Matrices MATRICES =
            new com.muoniumplayer.render.skija.GlLyricBatch.Matrices();

    // 只有上一帧到达过世界末尾、读到有效颜色附件才能切换。挂点缺席时保留原版节点。
    static boolean takeBatchTarget() {
        boolean ready = batchTarget;
        batchTarget = false;
        return ready && !ShaderPackProbe.isActive() && !captureModeThisFrame();
    }

    /** 关卡投影捕获（ProjectionMatrixBufferMixin 写、worldRenderDraw 读后清）。 */
    private static final Matrix4f liveProj = new Matrix4f();
    private static boolean liveProjFresh;
    private static final Matrix4f canvasClip = new Matrix4f();
    private static final float[] clipElements = new float[16];

    /** 收集阶段只借当前关卡投影。没有捕获到、窗口过期或眼前交叉时一律照常绘制。 */
    static boolean outsideCanvas(Matrix4f pose, boolean capture, float x, float y, float w, float h) {
        if (!liveProjFresh || !bobConjValid()) return false;
        Matrix4f view = extractViewRot();
        if (view == null) return false;
        canvasClip.set(liveProj).mul(view).mul(pose);
        if (!canvasClip.isFinite() || !com.muoniumplayer.core.lyrics3d.LyricSegmentBatch.outsidePlane(
                canvasClip.get(clipElements), x, y, w, h)) return false;
        if (!capture) return true; // 普通世界路径的 pose 已包含防抖矩阵。
        // 采集路径到 present 才决定是否应用防抖。两种投影都在画面外才可跳过。
        canvasClip.set(liveProj).mul(view).mul(bobConj).mul(pose);
        return canvasClip.isFinite() && com.muoniumplayer.core.lyrics3d.LyricSegmentBatch.outsidePlane(
                canvasClip.get(clipElements), x, y, w, h);
    }
    // The live entry captures the receiver at the validated levelProjectionMatrixBuffer
    // call site. It has the same identity as the startup GameRendererAccessor result.
    static void noteRuntimeLevelProjection(Object buffer, Object projection) {
        levelBufferInstance = buffer;
        levelBufferSearched = true;
        noteLevelProjection(buffer, (Matrix4f) projection);
    }

    /** level 实例缓存（惰性取一次；取不到 = mixin 环境异常，恒走 crs 兜底）。 */
    private static Object levelBufferInstance;
    private static boolean levelBufferSearched;
    /** 诊断：最近一帧快照的投影来源。 */
    private static volatile String projSrc = "-";

    /**
     * 这一帧<b>真正</b>用来画世界的垂直 FOV（度）；拿不到返回 0，调用方回退设置值。
     *
     * <p>为什么不能直接读设置：世界歌词的落点要按「字面中心落在画面哪儿」算，
     * 而设置里的 FOV 不等于实际投影 —— 光影包激活时歌词走 HUD 合成（HUD 投影的
     * 垂直 FOV 固定 70），疾跑/入水/死亡还会乘上修饰系数。拿设置值去算，宽 FOV
     * 玩家（设置 110）就会把角档算到画面外：中心档偏移 0 看不出问题，四个角与随机
     * 档却整句飞出视野。这里从实际投影矩阵 P 的 m11 = 1/tan(fov/2) 反解，与画世界
     * 逐字节同源。</p>
     */
    public static float effectiveVerticalFovDeg() {
        if (!liveProjFresh) return 0f;
        Matrix4f p = extractProj();
        if (p == null || !isFinite(p)) return 0f;
        float m11 = p.m11();
        if (!(m11 > 1.0E-6f) || !Float.isFinite(m11)) return 0f;
        double vFov = 2.0 * Math.toDegrees(Math.atan(1.0 / m11));
        return vFov > 5.0 && vFov < 175.0 ? (float) vFov : 0f;
    }

    /**
     * ProjectionMatrixBufferMixin 调（getBuffer(Matrix4f) HEAD）：level 实例上
     * 的调用携带 renderLevel 即将上传 UBO 的合成矩阵（extract 透视 × bob ×
     * portal 屏效），与画世界逐字节同源。非本实例的调用（hud3d/Iris 自建缓冲）
     * 全过滤。
     *
     * <p>同时在这里拆出「无 bob 投影」：合成矩阵 P×B 减去 extract 纯透视 P
     * 就是摇晃+屏效增量 B（B⁻¹ = (P×B)⁻¹ × P，P 可逆）。歌词用它构造
     * bob 共轭阵 —— 世界照旧抖，歌词钉在无摇晃视角上（防晕 3D）。</p>
     */
    public static void noteLevelProjection(Object buffer, Matrix4f matrix) {
        if (!HudConfig.worldLyricsEnabled) return;
        if (levelBufferSearched) {
            if (buffer != levelBufferInstance) return;
        } else {
            // 惰性比对：第一次到达的实例先记下，等 GameRendererAccessor 解析后核对。
            // accessor 解析失败（环境异常）时清空实例，后续调用全过滤、恒走 crs 兜底。
            Object resolved = resolveLevelBuffer();
            levelBufferSearched = true;
            levelBufferInstance = resolved;
            if (resolved == null || buffer != resolved) return;
        }
        if (matrix == null || !isFinite(matrix) || !WorldLyricsState.hasLyrics()) {
            liveProjFresh = false;
            bobConjStampNanos = 0;
            return;
        }
        liveProj.set(matrix);
        liveProjFresh = true;
        updateBobConjugate();
    }

    /**
     * 由 liveProj（P×B）与 crs.projectionMatrix（P）拆出 B⁻¹，共轭进视图旋转：
     * M = viewᵀ · B⁻¹ · view。歌词顶点在世界路由的变换链是
     * P·B·view·(billboard)，根矩阵乘 M 后变 P·B·view·M·(billboard) =
     * P·view·(billboard) —— 与「无摇晃视角」逐字节同源。B=I（不移动/关摇晃）
     * 时 M=I，矩阵保留原值零影响。
     *
     * <p>crs 缺席（extract 时序边缘）则 B⁻¹ 取单位阵 —— 本帧歌词与世界同抖，
     * 与旧行为一致，下帧自动恢复。</p>
     */
    private static void updateBobConjugate() {
        bobConjStampNanos = 0;
        Matrix4f p = extractProj();
        if (p == null) return;
        try {
            // B⁻¹ = (P×B)⁻¹ × P；M = viewᵀ · B⁻¹ · view（view 也是正交旋转，viewᵀ=view⁻¹）
            Matrix4f bInv = inverseScratch.set(liveProj).invert();
            if (!isFinite(bInv)) return;
            bInv.mul(p);
            Matrix4f view = extractViewRot();
            if (view == null) return;
            Matrix4f m = conjugateScratch.set(view).transpose().mul(bInv).mul(view);
            if (!isFinite(m)) return;
            bobConj.set(m);
            bobConjStampNanos = System.nanoTime();
        } catch (Throwable ignored) {
            bobConjStampNanos = 0;
        }
    }

    private static Matrix4f extractProj() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.gameRenderer == null) return null;
            net.minecraft.client.renderer.state.level.CameraRenderState crs =
                    mc.gameRenderer.gameRenderState() != null
                            ? mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState : null;
            if (crs == null || crs.projectionMatrix == null || !isFinite(crs.projectionMatrix)) return null;
            return crs.projectionMatrix;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Matrix4f extractViewRot() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.gameRenderer == null) return null;
            net.minecraft.client.renderer.state.level.CameraRenderState crs =
                    mc.gameRenderer.gameRenderState() != null
                            ? mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState : null;
            if (crs == null || crs.viewRotationMatrix == null || !isFinite(crs.viewRotationMatrix)) return null;
            return crs.viewRotationMatrix;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 本帧 bob 共轭阵（updateBobConjugate 写、present 直画与世界根矩阵读）。 */
    private static final Matrix4f bobConj = new Matrix4f();
    private static final Matrix4f inverseScratch = new Matrix4f();
    private static final Matrix4f conjugateScratch = new Matrix4f();
    /**
     * 共轭阵生成时间戳（纳秒）。捕获（renderLevel 前段的 getBuffer）与消费
     * （collect / worldRenderDraw）在同帧内相邻发生 —— 时间窗只为兜住
     * 「mixin 本帧缺席」时的陈旧值，过期即退回旧行为（歌词与世界同抖）。
     * 不能用「collect 帧头失效」做新鲜度守卫：getBuffer 在 collect 之前，
     * 帧头失效会把本帧刚算好的共轭阵作废，防线等于永远不生效。
     */
    private static volatile long bobConjStampNanos;
    private static final long BOB_CONJ_FRESH_NANOS = 100_000_000L;

    /** 本帧是否拿到了有效的 bob 共轭阵；false = 歌词与世界同抖（旧行为）。 */
    static boolean bobConjValid() {
        long t = bobConjStampNanos;
        return t != 0 && System.nanoTime() - t < BOB_CONJ_FRESH_NANOS;
    }

    /** bob 共轭阵快照（只读；先查 {@link #bobConjValid()}）。 */
    static Matrix4f bobConjSnapshot(Matrix4f dst) {
        dst.set(bobConj);
        return dst;
    }

    /** 经 accessor 解析 level 缓冲实例；反射/mixin 环境异常返回 null（不重试）。 */
    private static Object resolveLevelBuffer() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.gameRenderer == null) return null;
            return ((com.muoniumplayer.mixin.GameRendererAccessor) mc.gameRenderer)
                    .muonium$levelProjectionMatrixBuffer();
        } catch (Throwable t) {
            return null;
        }
    }

    public static void worldRenderDraw() {
        batchTarget = false;
        wrActiveFrames++;
        // 诊断日志默认关：3D 歌词链路已稳定，留在 TRACE 后面按需开
        //（-Dmuonium.debug.worldLyrics=true），避免正常游玩时刷屏
        if (TRACE && wrDiagFrame++ % 60 == 0) {
            System.out.println("[WorldLyrics/diag][worldDraw] broken2=" + broken2
                    + " captureMode=" + captureModeThisFrame()
                    + " probe=" + ShaderPackProbe.isActive()
                    + " activeFrames=" + wrActiveFrames
                    + " quads=" + LyricPresentRenderer.quadCount()
                    + " drawn=" + LyricPresentRenderer.lastDrawnQuads()
                    + " z=[" + LyricPresentRenderer.lastVertexZRange() + "]"
                    + " projSrc=" + projSrc);
        }
        if (broken2 || !HudConfig.worldLyricsEnabled) {
            liveProjFresh = snapValid = false;
            bobConjStampNanos = 0;
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.player == null || mc.level == null) return;
            CameraRenderState crs = mc.gameRenderer.gameRenderState() != null
                    ? mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState : null;
            if (crs == null) return;
            // 投影优先取本帧 getBuffer(Matrix4f) 捕获（含 bob 合成，与画世界同源）；
            // 捕获缺席（mixin 未生效/异常）退回 crs 原值 = 旧行为。读后清标志防跨帧陈旧。
            Matrix4f proj = liveProjFresh ? liveProj : crs.projectionMatrix;
            projSrc = liveProjFresh ? "live" : "crs";
            liveProjFresh = false;
            Matrix4f view = crs.viewRotationMatrix;
            if (proj == null || view == null || !isFinite(proj) || !isFinite(view)) {
                snapValid = false;
                return;
            }
            // The direct batch consumes live matrices below. Only the later present pass needs a copy.
            snapValid = awaitingPresent || LyricPresentRenderer.quadCount() != 0;
            if (snapValid) {
                snapProj.set(proj);
                snapView.set(view);
                snapBobConjValid = bobConjValid();
                if (snapBobConjValid) snapBobConj.set(bobConj);
            }
            var target = mc.gameRenderer.mainRenderTarget();
            if (target != null && target.width > 0 && target.height > 0 && SkijaImages.usesRasterTextures()
                    && SkijaVulkanLayer.lyricsReady()) {
                var output = target.getColorTextureView();
                batchTarget = output != null && !output.isClosed();
                if (batchTarget && LyricDevice.INSTANCE.pending())
                    LyricDevice.INSTANCE.draw(proj.get(MATRICES.projection), view.get(MATRICES.view),
                            output, target.width, target.height);
            } else if (target != null && target.getColorTexture() instanceof com.mojang.renderpearl.backend.opengl.GlTexture color
                    && !color.isClosed() && target.width > 0 && target.height > 0) {
                batchTarget = true;
                // 收集时已将 bob 共轭乘进根矩阵，不能再应用一次。
                if (com.muoniumplayer.render.skija.GlLyricBatch.pending())
                    com.muoniumplayer.render.skija.GlLyricBatch.draw(proj.get(MATRICES.projection),
                            view.get(MATRICES.view), color.glId(), target.width, target.height);
            }
        } catch (Throwable t) {
            snapValid = false;
            LyricPresentRenderer.reset();
            LyricPresentRenderer.logFailure(t);
        } finally {
            com.muoniumplayer.render.skija.GlLyricBatch.discard();
            LyricDevice.INSTANCE.discard();
        }
    }

    /** worldRenderDraw 自身异常熔断（present 旧通路仍可用作后备）。 */
    private static volatile boolean broken2;

    /**
     * present 钩子（GlSurfaceMixin 调，GlSurface.present() HEAD）：最终画面已
     * blit 进 FBO 0、交换未发生 —— 把采集的 quad 直接画上 FBO 0。此刻在一切
     * 渲染/后处理/合成之后，画上的像素物理上不可能再被任何 pass 加工。
     */
    public static void presentComposite() {
        if (!awaitingPresent && LyricPresentRenderer.quadCount() == 0) return;
        present(null, null);
    }

    public static void presentDx(DxGpu gpu) {
        if (!awaitingPresent && LyricPresentRenderer.quadCount() == 0) return;
        present(null, gpu);
    }

    /** The final color view is still owned by MC, before the swapchain blit and the Skija HUD. */
    public static void presentVulkan(GpuTextureView color) {
        if (!awaitingPresent && LyricPresentRenderer.quadCount() == 0) return;
        present(color, null);
    }

    private static void present(GpuTextureView color, DxGpu gpu) {
        if (!HudConfig.worldLyricsEnabled) {
            awaitingPresent = false;
            snapValid = false;
            LyricPresentRenderer.reset();
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.player == null || mc.level == null) {
                awaitingPresent = false;
                LyricPresentRenderer.reset();
                return;
            }
            // present 不再门控在「光影 + 更激进的适配」：辉光 bloom 的唯一安全
            // 落点在这里（世界 submit 会被帧图延迟展开，采集期之后没有安全时点
            // 插 bloom pass）。采集缓冲为空 = 本帧走世界 submit 直出，这里只跑
            // bloom-only 合成（mask 在非 capture 模式下同样双写）—— 层序守卫与
            // 矩阵有效性照旧把门。
            // 层序守卫：本帧开着界面（背包/设置/聊天/播放器 Screen）就不画 ——
            // present 直画落在一切之后，画了必然盖在原版 GUI 之上；不画，
            // 歌词与被界面盖住的世界保持同层（GUI 打开时它们一起被盖住）。
            if (mc.gui != null && mc.gui.screen() != null) {
                awaitingPresent = false;
                LyricPresentRenderer.reset();
                return;
            }
            if (!snapValid) return;
            com.mojang.blaze3d.pipeline.RenderTarget target = mc.gameRenderer.mainRenderTarget();
            if (target == null) {
                LyricPresentRenderer.reset();
                return;
            }
            if (color != null) {
                LyricPresentRenderer.drawVulkan(color, snapProj, snapView, snapBobConjValid ? snapBobConj : null);
            } else if (gpu == null || !drawDx(gpu)) {
                com.mojang.blaze3d.platform.Window win = mc.getWindow();
                LyricPresentRenderer.drawToFramebuffer(snapProj, snapView,
                        snapBobConjValid ? snapBobConj : null,
                        win != null ? win.getWidth() : target.width,
                        win != null ? win.getHeight() : target.height);
            }
            if (awaitingPresent && LyricPresentRenderer.quadCount() == 0
                    && LyricPresentRenderer.lastDrawnQuads() > 0 && !LyricPresentRenderer.VIEW.isFailed()) {
                awaitingPresent = false;
                presentMisses = 0;
            }
        } catch (Throwable t) {
            LyricPresentRenderer.reset();
            LyricPresentRenderer.logFailure(t);
        } finally {
            snapValid = false;
        }
    }

    private static boolean reportedDxFailure;

    private static boolean drawDx(DxGpu gpu) {
        try {
            return LyricPresentRenderer.drawDx(gpu, snapProj, snapView, snapBobConjValid ? snapBobConj : null);
        } catch (RuntimeException | LinkageError failure) {
            if (!reportedDxFailure) {
                reportedDxFailure = true;
                logger.warn("DX12 世界歌词合成失败，保留本帧的 GL 绘制", failure);
            }
            return false;
        }
    }

    private static boolean isFinite(Matrix4f m) {
        // joml 的元素遍历口是 getTransposition/get(FloatBuffer)；逐元素用字段访问
        return Float.isFinite(m.m00()) && Float.isFinite(m.m11())
                && Float.isFinite(m.m22()) && Float.isFinite(m.m33())
                && Float.isFinite(m.m23()) && Float.isFinite(m.m30())
                && Float.isFinite(m.m31()) && Float.isFinite(m.m32());
    }

        /** present 侧诊断/日志封装（放 LyricPresentRenderer 里以便共用熔断）。 */
    static void logPresentFailure(Throwable t) {
        LyricPresentRenderer.logFailure(t);
    }

    static {
        // 触碰类时打一次装机日志（TRACE 或首次失败由 LyricPresentRenderer 自理）
        if (TRACE) {
            logger.info("[WorldLyrics/trace] 更激进的适配（26.x present 兜底）调度器就绪");
        }
    }
}

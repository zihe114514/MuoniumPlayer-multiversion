package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer;
import com.muoniumplayer.core.lyrics3d.WorldLyricsSettings;
import com.muoniumplayer.core.lyrics3d.WorldLyricsState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/**
 * 3D 世界歌词的宿主绘制实现 —— <b>公告牌矩阵、像素字与逐字平滑字形三条通路</b>。
 *
 * <h2>两条绘制通道</h2>
 * <ul>
 *   <li>原版风格 {@link #drawPixelText}：原版 vanillaText 口径 —— 阴影按原版
 *       规则拆开单独画在字前，本体 {@code drawInBatch(SEE_THROUGH, FULL_BRIGHT)}，
 *       画完立刻 endBatch。</li>
 *   <li>现代化风格 {@link #drawSmoothGlyph}：查 {@link LyricGlyphAtlas}
 *       （Skija 5× 超采样字形 + TextGlow 三层高斯发光烘在同一张格里），以原版
 *       {@code RenderType.textSeeThrough(页纹理)} 发一个 POSITION_COLOR_TEX_LIGHTMAP
 *       四顶点 quad —— 逐字 textured quad，wiggle 的旋转/缩放
 *       绕字中心落进顶点矩阵；页纹理强制 LINEAR（见 PageTexture），超采样不被
 *       NEAREST 采样毁掉。</li>
 * </ul>
 *
 * <p>世界渲染期间的 GL 状态（关深度测试、关剔除、透明混合）由
 * {@code WorldLyricsBridge} 在调渲染器前设好，等价 {@code ModernWorld.begin → worldState}。
 * 两条通道共用同一份 billboard 矩阵与坐标口径，切换风格只换绘制通道，几何行为一致。</p>
 */
public final class WorldBillboard implements WorldLyricsRenderer.Host {

    /** 一次性诊断开关。 */
    static final boolean TRACE = Boolean.getBoolean("muonium.debug.worldLyrics");

    /** 字形阴影：右下偏移 + 半透明黑（立体感垫层，游戏实测 (2,3)/字色压暗会读作重影）。 */
    static final float SHADOW_OFFSET_PX = 0.5f;
    /** 阴影的 Y 偏移（设计像素）：略沉于 X，光照习惯上来自上方。 */
    static final float SHADOW_OFFSET_Y_PX = 1f;
    /**
     * 阴影强度（顶点 alpha 系数）。字色×0.25 的「原版口径」在加色晕垫底下仍是
     * 一团实色（重影感的另一半）—— 改成黑 ×0.22：浅底上是轻描的暗边、深底上
     * 融进背景，任何背景下都只是「一点点」。
     */
    static final float SHADOW_STRENGTH = 0.22f;

    /** 每帧共享实例。 */
    public static final WorldBillboard INSTANCE = new WorldBillboard();

    private PoseStack poseStack;
    private MultiBufferSource.BufferSource buffers;
    private double camX, camY, camZ;
    // 同页字形合批：当前挂起的页句柄与字形数（endBatch 延迟到页切换/帧尾）
    private Object pendingGlyphPage;
    private RenderType pendingGlyphType;
    private boolean tracedOnce;
    private boolean tracedSmooth;
    private WorldBillboard() {
    }

    // ==================== 光影包适配：渲染类型单点分发 ====================

    /**
     * HUD 阶段直画（「更激进的适配」）时强制原版 textSeeThrough：此时 Iris 已收工，
     * 原版着色器就是「无光影的样子」；beaconBeam 信标类型只在光影管线的世界阶段有意义。
     */
    static boolean forceVanillaType;

    /**
     * 光影包激活时的渲染类型：原版信标光柱工厂（beaconBeam）自带全亮管线
     * （BEACON_BEAM_TRANSLUCENT —— 不采样光照图、无 alpha 裁剪、半透明混合），
     * 纹理直接换成我们的动态图集。每纹理懒建并缓存 —— RenderType 是无状态
     * 对象，同纹理复用同一实例才能吃到 BufferSource 的同批合批。
     * 布尔参数 true = translucent 变体（false 是 opaque 信标柱）。
     */
    private static final java.util.concurrent.ConcurrentHashMap<ResourceLocation, net.minecraft.client.renderer.RenderType> SHADER_TYPES =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static net.minecraft.client.renderer.RenderType shaderTextType(ResourceLocation rl) {
        return SHADER_TYPES.computeIfAbsent(rl, r ->
                net.minecraft.client.renderer.RenderType.beaconBeam(r, true));
    }

    /**
     * 歌词世界绘制的渲染类型入口 —— 全部字形 quad 的唯一取发点。
     * 光影包激活（ShaderPackProbe 本帧值）走信标全亮程序，否则原版 textSeeThrough。
     * refresh() 在帧头调用，帧中读的是本帧缓存值，同一帧内模式恒定 ——
     * 挂起合批不会跨模式串批（模式若在帧间翻转，挂起键在 begin 里重置）。
     */
    private net.minecraft.client.renderer.RenderType currentGlyphType(ResourceLocation pageRl) {
        return forceVanillaType || !ShaderPackProbe.isActive()
                ? RenderType.textSeeThrough(pageRl)
                : shaderTextType(pageRl);
    }

    /** 同 {@link #currentGlyphType}，特效通道（拖尾/光晕/星芒/爆闪/拖尾画布）。 */
    private net.minecraft.client.renderer.RenderType currentEffectType(ResourceLocation rl) {
        return forceVanillaType || !ShaderPackProbe.isActive()
                ? RenderType.textSeeThrough(rl)
                : shaderTextType(rl);
    }

    /**
     * 晕格通道的<b>加色</b>渲染类型（与 26.3 标杆 glowType 同语义）：beacon_beam
     * 着色器 × BlendFunction.LIGHTNING（srcAlpha,one）—— 加色只增不减，亮背景上
     * 光晕融入、暗背景上浮出。beaconBeam(rl,true) 工厂自带的是 TRANSLUCENT alpha
     * 混合（信标光柱本体），不是加色 —— 晕格用它会在亮背景上消失（游戏实测）。
     * 四参 create 包私有 → RenderTypeCreateAccessor Invoker 暴露。
     *
     * <h2>必须从 BEACON_BEAM_SNIPPET 起手（发光整层不可见的根因修复）</h2>
     * <p>早先这里用<b>空 builder</b> 手搓整条管线，把原版 snippet 里的
     * {@code MATRICES_FOG_SNIPPET}（DynamicTransforms / Projection / Fog 三个
     * uniform block）与 {@code withSampler("Sampler0")} 全部丢了。后果不是「发光变淡」
     * 而是<b>整层不画</b>，机制在 gl 后端（javap 核对 1.21.10 jar）：</p>
     * <ul>
     *   <li>{@code GlProgram.setupUniforms} 只给<b>管线声明过的</b> uniform / sampler 建槽；
     *       没声明的一律跳过（哪怕 shader 里在用）；</li>
     *   <li>{@code RenderType.draw} 里 {@code setUniform("DynamicTransforms", …)} 是无条件的，
     *       但它只把值放进 HashMap 标 dirty，<b>不校验管线是否需要</b>；真正消费它在
     *       {@code GlCommandEncoder.trySetup}，而那里遍历的是<b>建出来的槽</b>；</li>
     *   <li>于是 {@code ModelViewMat} / {@code ProjMat} 永不绑定（矩阵全零 → 顶点塌到原点），
     *       {@code Sampler0} 永不绑定（texture() 采到 0 号空白纹理）。</li>
     * </ul>
     * <p>原版 {@code BEACON_BEAM_TRANSLUCENT} 的正规做法就是「以 snippet 为底，只覆盖
     * blend / depthWrite」。这里照做 —— snippet 已含顶点格式 BLOCK + QUADS，不必重复声明。</p>
     *
     * <p>纹理绑定仍走 1.21.x 的 CompositeState（{@code TextureStateShard} +
     * {@code NO_LIGHTMAP}）：1.21.10 的 RenderPipeline 没有 RenderSetup 那一层，
     * snippet 只补 uniform / sampler 声明，纹理还是在 RenderType 的 state 里挂。</p>
     */
    /**
     * PipelineCache 按 RenderPipeline 对象身份缓存编译结果；管线本身不含页纹理，
     * 必须在所有图集页之间共享，避免每个新页都在渲染线程触发一次阻塞编译。
     */
    private static final com.mojang.blaze3d.pipeline.RenderPipeline LYRIC_GLOW_PIPELINE =
            com.mojang.blaze3d.pipeline.RenderPipeline.builder(
                            net.minecraft.client.renderer.RenderPipelines.BEACON_BEAM_SNIPPET)
                    .withLocation(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("muonium", "lyric_glow"))
                    .withBlend(com.mojang.blaze3d.pipeline.BlendFunction.LIGHTNING)
                    .withDepthTestFunction(com.mojang.blaze3d.platform.DepthTestFunction.NO_DEPTH_TEST)
                    .withDepthWrite(false)
                    .withColorWrite(true, false)
                    .withCull(false)
                    .build();

    private static final java.util.concurrent.ConcurrentHashMap<ResourceLocation, net.minecraft.client.renderer.RenderType>
            GLOW_TYPES = new java.util.concurrent.ConcurrentHashMap<>();

    private static net.minecraft.client.renderer.RenderType glowType(ResourceLocation rl) {
        return GLOW_TYPES.computeIfAbsent(rl, r -> com.muoniumplayer.mixin.RenderTypeCreateAccessor.muonium$create(
                "muonium_lyrics_glow", 1536, LYRIC_GLOW_PIPELINE,
                RenderType.CompositeState.builder()
                        .setTextureState(new RenderStateShard.TextureStateShard(r, false))
                        .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                        .createCompositeState(false)));
    }

    /** 事件入口（worldRenderEnd 的矩阵在 Bridge 里已设好）。 */
    public void begin(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                      double camX, double camY, double camZ) {
        this.poseStack = poseStack;
        this.buffers = buffers;
        this.camX = camX;
        this.camY = camY;
        this.camZ = camZ;
        // 帧间模式翻转（用户中途开关光影包）时，挂起的合批记录若残留，
        // end() 会用新模式收旧模式的批 —— 直接清掉，下一帧重新合批（无观感差异）
        if (pendingEffectRl != null || pendingGlyphPage != null) {
            pendingEffectRl = null;
            pendingGlyphPage = null;
            pendingGlyphType = null;
            pendingEffectType = null;
        }
    }

    public void end() {
        // 帧尾把挂起的字形与特效批次收掉（列顺序无关紧要：深度测试已关、文字后画）。
        // 挂起记录先复位再收批（finally 保证）：若 endBatch 抛异常，记录也不能残留到
        // 下一帧 —— 否则下一帧 begin 丢弃记录后，这批孤儿顶点会被原版在任意时点
        // 以错误状态冲刷（幽灵字形）。
        try {
            flushPendingGlyph();
            flushPendingEffect();
        } finally {
            pendingGlyphPage = null;
            pendingGlyphType = null;
            pendingEffectRl = null;
            pendingEffectType = null;
            this.poseStack = null;
            this.buffers = null;
        }
    }

    @Override
    public void pushBillboard(double rx, double ry, double rz,
                              double yawDeg, double pitchDeg, float scale) {
        if (poseStack == null) return;
        // 公告牌矩阵 push（上游 ModernWorld.push 口径）：
        //   translate(rx,ry,rz) → rotateY(-yaw) → rotateX(pitch) → scale(-s,-s,s)
        poseStack.pushPose();
        Matrix4f mat = poseStack.last().pose();
        mat.translate((float) rx, (float) ry, (float) rz);
        mat.rotateY((float) -Math.toRadians(yawDeg));
        mat.rotateX((float) Math.toRadians(pitchDeg));
        mat.scale(-scale, -scale, scale);
    }

    @Override
    public void popBillboard() {
        if (poseStack == null) return;
        poseStack.popPose();
    }

    @Override
    public void drawPixelText(String text, float x, float y, int argb, boolean shadow) {
        if (poseStack == null || buffers == null || text == null || text.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) return;
        // 原版文字阴影拆分策略：阴影拆开单独画，本体 false shadow
        if (shadow) {
            int shadowColor = ((argb & 0xFCFCFC) >> 2) | (argb & 0xFF000000);
            drawVanilla(mc, text, x + 1f, y + 1f, shadowColor);
        }
        drawVanilla(mc, text, x, y, argb);
        if (TRACE && !tracedOnce) {
            tracedOnce = true;
            System.out.println("[WorldLyrics/trace] 原版像素字已发顶点: \"" + text + "\"");
        }
    }

    /** 像素字：SEE_THROUGH + FULL_BRIGHT + 画完 endBatch。 */
    private void drawVanilla(Minecraft mc, String text, float x, float y, int argb) {
        PoseStack.Pose pose = poseStack.last();
        Matrix4f mat = pose.pose();
        mc.font.drawInBatch(text, x, y, argb, false, mat, buffers,
                Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT);
        buffers.endBatch();
        pendingGlyphPage = null;
        pendingGlyphType = null;
        pendingEffectRl = null;
        pendingEffectType = null;
    }

    /**
     * 现代化风格单字：字形图集取格（Skija 5× 超采样 + TextGlow 发光烘焙），
     * 原版 textSeeThrough 管线（页纹理强制 LINEAR）发一个四顶点 quad。
     *
     * <p>坐标口径：传进来的 (x, y) 是字形<b>顶点</b>（字位框左上角，设计像素），
     * 对应格内 (inkX, inkY)。quad 覆盖整格（含发光留白），尺寸 = 格框 ÷ BAKE_SCALE。
     * wiggle 四量绕<b>字中心</b>（半个 advance × 半个字位框）旋转/缩放 —— 与上游
     * withWiggle 的 translate(cx,cy)→rotate→scale→translate(-cx,-cy) 同构；dx/dy 已由
     * 渲染器加进 x/y。</p>
     *
     * <p>格子不可用（图集未装配/Skija 缺位/字符不可见）时回退像素字 —— 绝不吞字。</p>
     */
    @Override
    public void drawSmoothGlyph(char c, float x, float y, float sizePx,
                                int rgb, float alpha, float rot, float dx, float dy, float sc,
                                float glowMul, boolean glowOn, int glowColorRgb, int inkRgb) {
        if (poseStack == null || buffers == null) return;
        // 发光参数取本帧快照（Bridge 在帧头装配好；没装配时按无发光查格）
        WorldLyricsSettings settings = WorldLyricsBridge.currentSettings;
        float glowStrength = settings != null ? settings.glowStrength : 0f;
        float glowSpread = settings != null ? settings.glowSpread : 1f;
        // 心象的发光脉冲：正在唱的块满档、其余块压档 —— 查格前乘上去（缓存键已量化）。
        glowStrength *= glowMul;
        boolean glowActive = glowOn && glowStrength > 0.004f;

        // 墨格：无发光留白（晕在独立晕格，墨格回归防裁切最小 pad）
        LyricGlyphAtlas.GlyphCell cell = LyricGlyphAtlas.getInkCell(c, rgb & 0xFFFFFF);
        if (cell == null) {
            // 现代化风格下「预算内暂时没烘出来」不回退像素字 —— 否则新字会瞬闪像素风，
            // 下一帧图集补齐后又切回烘焙字形，非常扎眼。
            // 图集可用时静默跳过该字（下一帧补齐）；图集整体不可用
            //（host 缺失/字体缺位）仍回退像素字，绝不吞字。
            if (LyricGlyphAtlas.isFunctional()) {
                return;
            }
            // 图集不可用/超尺寸：像素字兜底（带阴影 —— 与平滑档的立体感语义一致）
            int argb = ((int) (alpha * 255f) << 24) | (rgb & 0xFFFFFF);
            drawPixelText(String.valueOf(c), x, y, argb, true);
            return;
        }
        if (!(cell.page instanceof LyricGlyphAtlasBridge.PageHandle)) {
            return;
        }
        ResourceLocation inkRl = ((LyricGlyphAtlasBridge.PageHandle) cell.page).resourceLocation();

        // 晕格：独立烘焙（只含高斯光形，TextGlow.drawGlowOn）。晕格未就绪（预算/页满）
        // 只丢晕不丢字。
        LyricGlyphAtlas.GlyphCell glowCell = glowActive
                ? LyricGlyphAtlas.getGlowCell(c, glowStrength, glowSpread,
                        glowColorRgb & 0xFFFFFF, rgb & 0xFFFFFF,
                        settings != null ? settings.glowTier : TextGlow.GLOW_TIER_DEFAULT)
                : null;
        ResourceLocation glowRl = null;
        if (glowCell != null && glowCell.page instanceof LyricGlyphAtlasBridge.PageHandle) {
            glowRl = ((LyricGlyphAtlasBridge.PageHandle) glowCell.page).resourceLocation();
        }

        // 同页合批：页切换（或首次）时把上一页的字形批次收掉 —— 一句 40 字
        // 从每字一次 endBatch 降到每页一次。页内 endBatch 省略不影响正确性：
        // textSeeThrough 是 shared batch，getBuffer 同 RenderType 连续 addVertex
        // 天然累积；页切换时 lastSharedType 自动换批的前提是参数不同 —— 同页
        // 参数相同、跨页显式 flush 保证不串页。
        // 烘焙像素 → 设计像素。字形顶点 (x, y) 是「字位框左上角」在<b>行内坐标</b>里的位置
        // （buildGlyphs 逐字推进的坐标），格内墨迹原点 (inkX, inkY) 对到它 —— quad 四角
        // 必须加上 (x, y) 再进公告牌矩阵。初版漏加，整行所有字都叠在公告牌原点。
        // 晕/墨两格烘焙域不同（晕格 HDR bloom 在 3× 低频域、墨格 5× 超采样），
        // 各按自己的 cell.scale 折算，绝不能共用一个除数。
        float inv = 1f / cell.scale;
        float qLeft = x - cell.inkX * inv;
        float qTop = y - cell.inkY * inv;
        float qRight = qLeft + cell.w * inv;
        float qBottom = qTop + cell.h * inv;

        float pageF = LyricGlyphAtlas.PAGE_SIZE;
        // UV 半像素内缩：LINEAR 采样时 quad 边缘正落 texel 边界会混入邻格
        // （页内格间零间隔）——内缩半个 texel 让采样核完全落在格内，去边缘灰缝
        float halfTexel = 0.5f / pageF;

        // 绕字中心（行内坐标：半个 advance × 半个字位框）的旋转/缩放（上游 withWiggle 同构）
        float cx = x + (cell.advance * inv) * 0.5f;
        float cy = y + (cell.inkHeight * inv) * 0.5f;
        boolean transformed = rot != 0f || sc != 1f;
        float cos = transformed ? (float) Math.cos(Math.toRadians(rot)) : 1f;
        float sin = transformed ? (float) Math.sin(Math.toRadians(rot)) : 0f;
        float s = transformed ? sc : 1f;

        int argb = (((int) (alpha * 255f) & 0xFF) << 24) | (rgb & 0xFFFFFF);

        RenderType inkType = currentGlyphType(inkRl);
        if (pendingGlyphPage != cell.page || pendingGlyphType != inkType) {
            flushPendingGlyph();
            pendingGlyphPage = cell.page;
            pendingGlyphType = inkType;
        }
        int shadowArgb = (int) (((argb >>> 24) & 0xFF) * SHADOW_STRENGTH) << 24;
        float shLeft = qLeft + SHADOW_OFFSET_PX, shTop = qTop + SHADOW_OFFSET_Y_PX;
        float shRight = qRight + SHADOW_OFFSET_PX, shBottom = qBottom + SHADOW_OFFSET_Y_PX;
        VertexConsumer svc = buffers.getBuffer(inkType);
        Matrix4f smat = poseStack.last().pose();
        putGlyphVertex(svc, smat, shLeft, shTop, cx, cy, cos, sin, s, shadowArgb,
                cell.x / pageF + halfTexel, cell.y / pageF + halfTexel);
        putGlyphVertex(svc, smat, shLeft, shBottom, cx, cy, cos, sin, s, shadowArgb,
                cell.x / pageF + halfTexel, (cell.y + cell.h) / pageF - halfTexel);
        putGlyphVertex(svc, smat, shRight, shBottom, cx, cy, cos, sin, s, shadowArgb,
                (cell.x + cell.w) / pageF - halfTexel, (cell.y + cell.h) / pageF - halfTexel);
        putGlyphVertex(svc, smat, shRight, shTop, cx, cy, cos, sin, s, shadowArgb,
                (cell.x + cell.w) / pageF - halfTexel, cell.y / pageF + halfTexel);
        boolean hasGlow = glowRl != null;
        if (hasGlow) {
            // 晕格是另一种 RenderType，必须在换批前把阴影收掉；无晕时阴影与
            // 墨格同批，保持一句按页合批而不牺牲层序。
            buffers.endBatch(inkType);
            pendingGlyphPage = null;
            pendingGlyphType = null;
        }

        // 晕格其次：加色光垫在阴影上，再把墨格盖在最上面。若先画晕再画阴影，
        // 半透明黑色阴影像会压暗光晕，亮背景下会读成一层会闪的灰边。
        if (hasGlow) {
            float gInv = 1f / glowCell.scale;
            float gLeft = x - glowCell.inkX * gInv;
            float gTop = y - glowCell.inkY * gInv;
            float gRight = gLeft + glowCell.w * gInv;
            float gBottom = gTop + glowCell.h * gInv;
            // 晕的顶点 alpha 用墨格同一进出场 alpha —— 晕格能量已按 strength 烘进像素
            int glowArgb = argb & 0x00FFFFFF | (((int) (alpha * 255f) & 0xFF) << 24);
            Matrix4f gmat = poseStack.last().pose();
            RenderType glowType = glowType(glowRl);
            VertexConsumer gvc = buffers.getBuffer(glowType);
            putGlyphVertex(gvc, gmat, gLeft, gTop, cx, cy, cos, sin, s, glowArgb,
                    glowCell.x / pageF + halfTexel, glowCell.y / pageF + halfTexel);
            putGlyphVertex(gvc, gmat, gLeft, gBottom, cx, cy, cos, sin, s, glowArgb,
                    glowCell.x / pageF + halfTexel, (glowCell.y + glowCell.h) / pageF - halfTexel);
            putGlyphVertex(gvc, gmat, gRight, gBottom, cx, cy, cos, sin, s, glowArgb,
                    (glowCell.x + glowCell.w) / pageF - halfTexel, (glowCell.y + glowCell.h) / pageF - halfTexel);
            putGlyphVertex(gvc, gmat, gRight, gTop, cx, cy, cos, sin, s, glowArgb,
                    (glowCell.x + glowCell.w) / pageF - halfTexel, glowCell.y / pageF + halfTexel);
            // 加色批立即收：晕格恒走加色（shaderTextType = beaconBeam translucent，
            // 与 26.3 glowType 同判、不随光影探测切换），显式 endBatch 保证晕层
            // 不与后续特效（halo/burst 同类型）串页
            buffers.endBatch(glowType);
        }

        // 墨格最后进入挂起批：同页多字继续合批，页切换/帧尾统一收。
        if (hasGlow) {
            pendingGlyphPage = cell.page;
            pendingGlyphType = inkType;
        }
        VertexConsumer vc = buffers.getBuffer(inkType);
        Matrix4f mat = poseStack.last().pose();
        // 四顶点：左上 → 左下 → 右下 → 右上（QUADS 环绕序）
        putGlyphVertex(vc, mat, qLeft, qTop, cx, cy, cos, sin, s, argb,
                cell.x / pageF + halfTexel, cell.y / pageF + halfTexel);
        putGlyphVertex(vc, mat, qLeft, qBottom, cx, cy, cos, sin, s, argb,
                cell.x / pageF + halfTexel, (cell.y + cell.h) / pageF - halfTexel);
        putGlyphVertex(vc, mat, qRight, qBottom, cx, cy, cos, sin, s, argb,
                (cell.x + cell.w) / pageF - halfTexel, (cell.y + cell.h) / pageF - halfTexel);
        putGlyphVertex(vc, mat, qRight, qTop, cx, cy, cos, sin, s, argb,
                (cell.x + cell.w) / pageF - halfTexel, cell.y / pageF + halfTexel);

        // 同页合批：这里不再逐字 endBatch —— 页切换/帧尾统一收（见上）。

        if (TRACE && !tracedSmooth) {
            tracedSmooth = true;
            System.out.println("[WorldLyrics/trace] 现代档字形 quad 已发: '" + c
                    + "' cell=" + cell.w + "x" + cell.h + (glowRl != null ? " +glow" : ""));
        }
    }

    /** 一个字形 quad 顶点：绕字中心旋转/缩放（设计像素口径），再进 billboard 矩阵。 */
    @Override
    public void drawOutlinedGlyph(char c, float x, float y, float sizePx,
                                  int rgb, float alpha, float rot, float dx, float dy, float sc,
                                  float strokeWidthPx) {
        drawDecorativeGlyph(c, x, y, rgb, alpha, rot, dx, dy, sc, strokeWidthPx, true);
    }

    @Override
    public void drawTintedGlyph(char c, float x, float y, float sizePx,
                                int rgb, float alpha, float rot, float dx, float dy, float sc) {
        drawDecorativeGlyph(c, x, y, rgb, alpha, rot, dx, dy, sc, 0f, false);
    }

    private void drawDecorativeGlyph(char c, float x, float y, int rgb, float alpha,
                                    float rot, float dx, float dy, float sc,
                                    float strokeWidthPx, boolean outline) {
        if (poseStack == null || buffers == null) return;
        LyricGlyphAtlas.GlyphCell cell = outline
                ? LyricGlyphAtlas.getOutlineCell(c, strokeWidthPx)
                : LyricGlyphAtlas.getTintCell(c);
        if (cell == null || !(cell.page instanceof LyricGlyphAtlasBridge.PageHandle)) return;
        ResourceLocation rl = ((LyricGlyphAtlasBridge.PageHandle) cell.page).resourceLocation();
        if (pendingGlyphPage != cell.page || pendingGlyphType != currentGlyphType(rl)) {
            flushPendingGlyph();
            pendingGlyphPage = cell.page;
            pendingGlyphType = currentGlyphType(rl);
        }

        float inv = 1f / cell.scale;
        float left = x - cell.inkX * inv;
        float top = y - cell.inkY * inv;
        float right = left + cell.w * inv;
        float bottom = top + cell.h * inv;
        float cx = x + cell.advance * inv * 0.5f;
        float cy = y + cell.inkHeight * inv * 0.5f;
        boolean transformed = rot != 0f || sc != 1f;
        float cos = transformed ? (float) Math.cos(Math.toRadians(rot)) : 1f;
        float sin = transformed ? (float) Math.sin(Math.toRadians(rot)) : 0f;
        float scale = transformed ? sc : 1f;
        float halfTexel = 0.5f / LyricGlyphAtlas.PAGE_SIZE;
        float u0 = cell.x / (float) LyricGlyphAtlas.PAGE_SIZE + halfTexel;
        float v0 = cell.y / (float) LyricGlyphAtlas.PAGE_SIZE + halfTexel;
        float u1 = (cell.x + cell.w) / (float) LyricGlyphAtlas.PAGE_SIZE - halfTexel;
        float v1 = (cell.y + cell.h) / (float) LyricGlyphAtlas.PAGE_SIZE - halfTexel;
        int argb = (((int) (Math.max(0f, Math.min(1f, alpha)) * 255f) & 0xFF) << 24)
                | (rgb & 0xFFFFFF);
        VertexConsumer vc = buffers.getBuffer(pendingGlyphType);
        Matrix4f mat = poseStack.last().pose();
        putGlyphVertex(vc, mat, left + dx, top + dy, cx + dx, cy + dy, cos, sin, scale, argb, u0, v0);
        putGlyphVertex(vc, mat, left + dx, bottom + dy, cx + dx, cy + dy, cos, sin, scale, argb, u0, v1);
        putGlyphVertex(vc, mat, right + dx, bottom + dy, cx + dx, cy + dy, cos, sin, scale, argb, u1, v1);
        putGlyphVertex(vc, mat, right + dx, top + dy, cx + dx, cy + dy, cos, sin, scale, argb, u1, v0);
    }

    private static void putGlyphVertex(VertexConsumer vc, Matrix4f mat,
                                       float px, float py, float cx, float cy,
                                       float cos, float sin, float s, int argb,
                                       float u, float v) {
        float vx = px, vy = py;
        if (cos != 1f || sin != 0f || s != 1f) {
            float ox = px - cx;
            float oy = py - cy;
            vx = cx + (ox * cos - oy * sin) * s;
            vy = cy + (ox * sin + oy * cos) * s;
        }
        vc.addVertex(mat, vx, vy, 0f)
                .setColor(argb)
                .setUv(u, v)
                // packed light 拆两个坐标（BakedGlyph 同款）：u = 低半（方块光）、v = 高半（天空光）。
                // 传 (0, 240) 会把方块光压成 0 —— 夜里光查出来几乎全黑，字形被乘成黑方块。
                .setUv2(LightTexture.FULL_BRIGHT & 0xFFFF,
                        (LightTexture.FULL_BRIGHT >> 16) & 0xFFFF)
                // 光影模式走信标管线（BLOCK 格式带 Normal）：公告牌面向相机，
                // 法线恒为局部 +Z。beacon 与 Iris BEACON(FULLBRIGHT) 着色器都不读它，
                // 但 BufferBuilder 逐顶点校验格式完整性 —— 缺 Normal 直接抛异常。
                // Iris 激活时还会把 BLOCK 动态扩成 TERRAIN（追加 UV1 等，
                // MixinBufferBuilder iris$extendFormat）—— UV1 也必须发，缺一个就是
                // Missing elements（2026-10-28 真机两轮实测）；无光影时 BLOCK 的
                // UV1 位不存在，beginElement 短路无害。
                .setNormal(0f, 0f, 1f)
                .setUv1(0, 0);
    }

    @Override
    public void drawTrail(float[] xs, float[] ys, int count,
                          int argb, float widthPx) {
        if (poseStack == null || buffers == null || count < 2) return;
        ResourceLocation rl = trailTexture();
        if (rl == null) return;

        // 逐段 quad 带（folia trackLayer 的 stroke 等价物）：均匀宽度、沿迹均匀
        // 顶点色 —— folia 是整条一个 alpha 的描边（round cap/join），没有头尾渐变。
        // UV 钉在白纹理的不透明行（v≈0.03）。两层模拟 bloom：窄亮芯 + 宽淡晕
        // （folia 的辉光来自 graphics 组 bloom 过滤器，本仓库无后处理，双 pass 等效）。
        float half = Math.max(0.15f, widthPx * 0.5f);
        int baseAlpha = (argb >>> 24) & 0xFF;
        int rgb = argb & 0xFFFFFF;

        // 特效批次和字形一样必须按取批时的 RenderType 对象收批，不能事后重算。
        RenderType type = currentEffectType(rl);
        prepareEffectBatch(rl, type);
        VertexConsumer vc = buffers.getBuffer(type);
        Matrix4f mat = poseStack.last().pose();
        emitTrail(vc, mat, xs, ys, count, half, baseAlpha, rgb, 1f, 1f);
        emitTrail(vc, mat, xs, ys, count, half * 3f, baseAlpha, rgb, 1f, 0.35f);
    }

    /** 发一段径迹折线的 quad 带（widthScale/alphaScale 用于泛光外层）。 */
    private static void emitTrail(VertexConsumer vc, Matrix4f mat,
                                  float[] xs, float[] ys, int count,
                                  float half, int baseAlpha, int rgb,
                                  float widthScale, float alphaScale) {
        float hw = half * widthScale;
        int a = Math.min(255, (int) (baseAlpha * alphaScale));
        // 每点法线 = 相邻两段法线的归一化平均（folia round join 的廉价近似：
        // 拐点处带子平滑过渡，不再有外缘细缝/内缘叠色；端点退化为单段法线）
        for (int i = 0; i < count - 1; i++) {
            float x0 = xs[i], y0 = ys[i];
            float x1 = xs[i + 1], y1 = ys[i + 1];
            // 标量法线（相邻两段平均，端点退化单段）—— 原数组版是飞行窗口最大分配源
            int p0 = Math.max(0, i - 1), q0 = Math.min(count - 1, i + 1);
            float dx0 = xs[q0] - xs[p0], dy0 = ys[q0] - ys[p0];
            float l0 = (float) Math.sqrt(dx0 * dx0 + dy0 * dy0);
            float n0x = l0 < 1e-4f ? 0f : -dy0 / l0, n0y = l0 < 1e-4f ? 1f : dx0 / l0;
            int p1 = i, q1 = Math.min(count - 1, i + 2);
            float dx1 = xs[q1] - xs[p1], dy1 = ys[q1] - ys[p1];
            float l1 = (float) Math.sqrt(dx1 * dx1 + dy1 * dy1);
            float n1x = l1 < 1e-4f ? 0f : -dy1 / l1, n1y = l1 < 1e-4f ? 1f : dx1 / l1;
            putTrailVertex(vc, mat, x0 + n0x * hw, y0 + n0y * hw, a, rgb);
            putTrailVertex(vc, mat, x0 - n0x * hw, y0 - n0y * hw, a, rgb);
            putTrailVertex(vc, mat, x1 + n1x * hw, y1 + n1y * hw, a, rgb);
            putTrailVertex(vc, mat, x1 - n1x * hw, y1 - n1y * hw, a, rgb);
        }
    }

    /** 径迹 quad 顶点（文字像素坐标直接进公告牌矩阵；FULL_BRIGHT 同字形通路；
     *  UV 钉在白纹理的不透明行 —— 顶点 alpha 即整条径迹的均匀透明度）。 */
    private static void putTrailVertex(VertexConsumer vc, Matrix4f mat,
                                       float x, float y, int alpha, int rgb) {
        int argb = (alpha << 24) | rgb;
        vc.addVertex(mat, x, y, 0f)
                .setColor(argb)
                .setUv(0.5f, 0.03f)
                .setUv2(LightTexture.FULL_BRIGHT & 0xFFFF,
                        (LightTexture.FULL_BRIGHT >> 16) & 0xFFFF)
                // 光影模式走信标管线（BLOCK 格式带 Normal）：公告牌面向相机，
                // 法线恒为局部 +Z。beacon 与 Iris BEACON(FULLBRIGHT) 着色器都不读它，
                // 但 BufferBuilder 逐顶点校验格式完整性 —— 缺 Normal 直接抛异常。
                // Iris 激活时还会把 BLOCK 动态扩成 TERRAIN（追加 UV1 等，
                // MixinBufferBuilder iris$extendFormat）—— UV1 也必须发，缺一个就是
                // Missing elements（2026-10-28 真机两轮实测）；无光影时 BLOCK 的
                // UV1 位不存在，beginElement 短路无害。
                .setNormal(0f, 0f, 1f)
                .setUv1(0, 0);
    }

    /**
     * 径迹贴图：128×8 白色横条（v 从上不透明白到下全透明，历史渐变保留）——
     * 绘光还原度批次后径迹顶点 alpha 均匀、UV 钉在不透明行（v≈0.03），纹理
     * 只当白底用。首绘惰性生成并注册。
     */
    private static ResourceLocation trailTexture() {
        if (trailError) return null;
        if (trailRl == null) {
            try {
                NativeImage img = new NativeImage(NativeImage.Format.RGBA, 128, 8, false);
                for (int y = 0; y < 8; y++) {
                    // 头（y=0）不透明 → 尾（y=7）透明；sRGB 感知的平方衰减更接近 folia 的渐隐
                    int a = Math.max(0, 255 - (255 * y * y) / (7 * 7));
                    for (int x = 0; x < 128; x++) {
                        // NativeImage 内存序 ABGR：setPixelABGR 吃 (a<<24)|(b<<16)|(g<<8)|r
                        // （直写无换位，白色低 24 位原样过；与 LyricGlyphAtlasBridge 同口径）。
                        img.setPixelABGR(x, y, (a << 24) | 0xFFFFFF);
                    }
                }
                // 1.21.11 没有 DynamicTexture(NativeImage) 单参构造器（javap 核对）：
                // (Supplier, NativeImage) 重载 = 存像素 + createTexture + 立即整图 upload。
                DynamicTexture tex = new TrailTexture(img);
                // 1.21.11 的 ResourceLocation 已更名 ResourceLocation，工厂方法是
                // ResourceLocation.fromNamespaceAndPath（同 LyricGlyphAtlasBridge 的口径）。
                trailRl = ResourceLocation.fromNamespaceAndPath("muoniumplayer",
                        "dynamic/worldlyrics_trail_" + (rlCounter++));
                Minecraft.getInstance().getTextureManager().register(trailRl, tex);
            } catch (Throwable t) {
                trailError = true;
                if (TRACE) System.out.println("[WorldLyrics/trace] 径迹纹理生成失败，拖尾停用: " + t);
                return null;
            }
        }
        return trailRl;
    }

    /**
     * 特效贴图（径迹渐变带/光晕/星芒/条纹/拖尾画布共用）：构造时按多级
     * 分配重建 GPU 纹理并生成一次 mip 链，绑定过滤强制三线性 —— 光晕/星芒
     * 按 1.7~2.4 字号（17~24 设计像素）上屏而贴图 128²/256²，正常视距下
     * 缩小 5~7 倍，双线性会随移动闪烁（高频边缘欠采样）。配方与
     * {@link LyricGlyphAtlasBridge.PageTexture} 同款（1.21.11 的纹理是
     * glTexImage2D 型可变存储，mip 链可事后扩级）；熔断档退回缓存单级
     * LINEAR 采样器。
     */
    private static final class TrailTexture extends DynamicTexture {
        TrailTexture(NativeImage img) {
            super(() -> "worldlyrics_trail", img);
            // 1.21.10 没有 SamplerCache（26.x 才有，1.21.11 的 sampler 字段写法在这里
            // 编不过）；过滤还挂在 AbstractTexture 上，与 LyricGlyphAtlasBridge.PageTexture
            // 同口径：LINEAR + CLAMP_TO_EDGE，绑定时的 setFilter 一律改写。
            setClamp(true);
            setFilter(true, false);
        }

        @Override
        public void setFilter(boolean blur, boolean mipmap) {
            super.setFilter(true, false);
        }
    }

    private static ResourceLocation trailRl;
    private static boolean trailError;
    private static int rlCounter;

    /** 向上取 2 的幂（≥1）。动态纹理按容量分配：内容增长落在已有纹理内不重建。 */
    private static int nextPow2(int v) {
        int p = 1;
        while (p < v) p <<= 1;
        return p;
    }



    // ==================== 行级光晕垫底 ====================

    /**
     * 行光晕纹理（单槽）：本树是即时发射顶点的通路，quad 在调用当帧就写进
     * 顶点缓冲并收批 —— 后一行换掉纹理内容也不会影响已提交的顶点，
     * 因此不需要 26.x 那种按行分槽的纹理池。
     */
    private static net.minecraft.resources.ResourceLocation glowRl;
    private static TrailTexture glowTex;
    private static int glowW, glowH;
    private static String glowKey = "";
    private static boolean glowError;

    @Override
    public void drawGlowBackdrop(String text, float widthPx,
                                 int glowColor, float alpha) {
        if (poseStack == null || buffers == null || glowError
                || text == null || text.isEmpty()) return;
        com.muoniumplayer.core.lyrics3d.WorldLyricsSettings settings =
                WorldLyricsBridge.currentSettings;
        float strength = settings != null ? settings.glowStrength : 0f;
        float spread = settings != null ? settings.glowSpread : 1f;
        String key = text + "|" + Integer.toHexString(glowColor & 0xFFFFFF)
                + "|" + Math.round(strength * 64f) + "|" + Math.round(spread * 16f)
                + "|" + LyricGlyphAtlas.fontGeneration();

        // 烘/复用：key 变才重烘像素并重灌纹理（尺寸不变时只重传，不重建）。
        int[] px = com.muoniumplayer.core.lyrics3d.RowGlowSprite.bake(
                text, glowColor, strength, spread);
        if (px == null) return;
        float pad = com.muoniumplayer.core.lyrics3d.RowGlowSprite.padPx(strength, spread);
        int w = com.muoniumplayer.core.lyrics3d.RowGlowSprite.width();
        int h = com.muoniumplayer.core.lyrics3d.RowGlowSprite.height();
        if (w <= 0 || h <= 0 || px.length < w * h) return;
        // 两步式生命周期（与 26.3 标杆同构）：容量不足才 release+重建 ——
        // 卡拉OK逐字点亮中 key 每帧变，若走重建路径，同帧已挂起 quad 会握着
        // 释放掉的纹理（黑紫方块闪帧）；重建前先收掉本纹理的挂起批。
        // 同一张纹理在更新像素/重建前必须收掉引用它的挂起 quad；否则后一行更新
        // 像素后，前行已提交的顶点会采到新内容，表现为行间闪一下旧光晕。
        flushPendingEffect(glowRl);
        if (glowTex == null || glowW < w || glowH < h) {
            try {
                int capW = nextPow2(w), capH = nextPow2(h);
                NativeImage img = new NativeImage(NativeImage.Format.RGBA, capW, capH, false);
                if (glowTex != null) {
                    Minecraft.getInstance().getTextureManager().release(glowRl);
                    glowTex = null;
                }
                TrailTexture tex = new TrailTexture(img);
                net.minecraft.resources.ResourceLocation rl =
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("muoniumplayer",
                        "dynamic/worldlyrics_rowglow_" + (rlCounter++));
                Minecraft.getInstance().getTextureManager().register(rl, tex);
                glowRl = rl;
                glowTex = tex;
                glowW = capW;
                glowH = capH;
                glowKey = null;
            } catch (Throwable t) {
                glowError = true;
                return;
            }
        }
        if (!key.equals(glowKey)) {
            try {
                NativeImage img = glowTex.getPixels();
                if (img == null) return;
                for (int y = 0, i = 0; y < h; y++) {
                    for (int x = 0; x < w; x++, i++) {
                        img.setPixelABGR(x, y, px[i]);
                    }
                }
                // DynamicTexture.upload() sends the whole power-of-two capacity. The glow
                // quad samples only [0,w]x[0,h]; upload just that live rectangle.
                RenderSystem.getDevice().createCommandEncoder().writeToTexture(
                        glowTex.getTexture(), img, 0, 0, 0, 0, w, h, 0, 0);
                glowKey = key;
            } catch (Throwable t) {
                glowError = true;
                return;
            }
        }

        // 对位：sprite 位图含 pad 外扩（设计像素），quad 覆盖「pad 外扩后的行 bbox」，
        // 中心原点坐标系（公告牌平面）。文字宽用 sprite 自量 —— 与晕逐像素对上。
        float textW = com.muoniumplayer.core.lyrics3d.RowGlowSprite.textWidth();
        float planeW = textW + pad * 2f;
        float planeH = com.muoniumplayer.core.lyrics3d.WorldLyricsState.LINE_H + pad * 2f;
        float x0 = -(textW * 0.5f) - pad;
        float y0 = -(planeH * 0.5f);
        int argb = ((int) (Math.min(1f, alpha) * 255f) << 24) | (glowColor & 0xFFFFFF);

        RenderType type = currentEffectType(glowRl);
        prepareEffectBatch(glowRl, type);
        VertexConsumer vc = buffers.getBuffer(type);
        Matrix4f mat = poseStack.last().pose();
        float uMax = (float) w / glowW;
        float vMax = (float) h / glowH;
        putHaloVertex(vc, mat, x0, y0, 0f, 0f, argb);
        putHaloVertex(vc, mat, x0, y0 + planeH, 0f, vMax, argb);
        putHaloVertex(vc, mat, x0 + planeW, y0 + planeH, uMax, vMax, argb);
        putHaloVertex(vc, mat, x0 + planeW, y0, uMax, 0f, argb);
    }

    /**
     * 绘光逐字光晕（folia halos）：径向渐变柔光点 quad 垫在字下。
     * folia haloAlpha = glyphAlpha × lit × (0.03+0.14illum+0.08flash)、
     * size = fontPx × (2.2+0.8illum)；渲染层已按 lit 算好 size/alpha。
     */
    @Override
    public void drawHalo(float cx, float cy, float sizePx, int argb) {
        if (poseStack == null || buffers == null || (argb >>> 24) == 0) return;
        ResourceLocation rl = haloTexture();
        if (rl == null) return;
        float half = Math.max(1f, sizePx * 0.5f);

        RenderType type = currentEffectType(rl);
        prepareEffectBatch(rl, type);
        VertexConsumer vc = buffers.getBuffer(type);
        Matrix4f mat = poseStack.last().pose();
        putHaloVertex(vc, mat, cx - half, cy - half, 0f, 0f, argb);
        putHaloVertex(vc, mat, cx - half, cy + half, 0f, 1f, argb);
        putHaloVertex(vc, mat, cx + half, cy + half, 1f, 1f, argb);
        putHaloVertex(vc, mat, cx + half, cy - half, 1f, 0f, argb);
    }

    /**
     * 特效通道挂起合批（镜像字形合批模式）：halo/star/streak/trail 四通道各自
     * 贴图恒定，textSeeThrough 是 shared batch —— 同 RenderType 连续 addVertex
     * 天然累积；记录挂起贴图，切换到另一张时先收批。发射顺序即绘制顺序
     * （深度测试已关），BufferSource 跨类型自动换批保证不串纹理，零视觉变化。
     */
    private ResourceLocation pendingEffectRl;
    private RenderType pendingEffectType;

    /**
     * 取批之前先按“取批时那个 RenderType 对象”收掉上一批。BufferSource 按对象
     * 身份移除 builder，事后重算一个看似相同的类型可能留下孤儿顶点，延迟到错误
     * 矩阵或错误 pass 才被原版冲刷。
     */
    private void prepareEffectBatch(ResourceLocation rl, RenderType type) {
        if (pendingEffectRl != null
                && (!pendingEffectRl.equals(rl) || pendingEffectType != type)) {
            buffers.endBatch(pendingEffectType != null
                    ? pendingEffectType : currentEffectType(pendingEffectRl));
            pendingEffectRl = null;
            pendingEffectType = null;
        }
        if (rl != null) {
            pendingEffectRl = rl;
            pendingEffectType = type;
        }
    }

    private void flushPendingEffect() {
        if (buffers == null || pendingEffectRl == null) return;
        buffers.endBatch(pendingEffectType != null
                ? pendingEffectType : currentEffectType(pendingEffectRl));
        pendingEffectRl = null;
        pendingEffectType = null;
    }

    private void flushPendingEffect(ResourceLocation onlyIfMatching) {
        if (onlyIfMatching != null && pendingEffectRl != null
                && onlyIfMatching.equals(pendingEffectRl)) {
            flushPendingEffect();
        }
    }

    private void flushPendingGlyph() {
        if (buffers == null || pendingGlyphPage == null) return;
        RenderType type = pendingGlyphType != null
                ? pendingGlyphType
                : currentGlyphType(((LyricGlyphAtlasBridge.PageHandle) pendingGlyphPage).resourceLocation());
        buffers.endBatch(type);
        pendingGlyphPage = null;
        pendingGlyphType = null;
    }

    /** 光晕 quad 顶点（1.21.11 顶点链，同 {@link #putTrailVertex} 口径）。 */
    private static void putHaloVertex(VertexConsumer vc, Matrix4f mat,
                                      float x, float y, float u, float v, int argb) {
        vc.addVertex(mat, x, y, 0f)
                .setColor(argb)
                .setUv(u, v)
                .setUv2(LightTexture.FULL_BRIGHT & 0xFFFF,
                        (LightTexture.FULL_BRIGHT >> 16) & 0xFFFF)
                // 光影模式走信标管线（BLOCK 格式带 Normal）：公告牌面向相机，
                // 法线恒为局部 +Z。beacon 与 Iris BEACON(FULLBRIGHT) 着色器都不读它，
                // 但 BufferBuilder 逐顶点校验格式完整性 —— 缺 Normal 直接抛异常。
                // Iris 激活时还会把 BLOCK 动态扩成 TERRAIN（追加 UV1 等，
                // MixinBufferBuilder iris$extendFormat）—— UV1 也必须发，缺一个就是
                // Missing elements（2026-10-28 真机两轮实测）；无光影时 BLOCK 的
                // UV1 位不存在，beginElement 短路无害。
                .setNormal(0f, 0f, 1f)
                .setUv1(0, 0);
    }

    // ==================== 绘光拖尾画布（Skija 光栅化通路的宿主侧） ====================

    // 按槽位各持一张画布纹理：同一帧 active 行 + 淡出行都进拖尾窗口时
    //（短句/seek），若共用一张纹理，后上传的行会覆盖先提交 quad 的像素
    private static final com.mojang.blaze3d.pipeline.RenderPipeline SONNET_CANVAS_PIPELINE =
            com.mojang.blaze3d.pipeline.RenderPipeline.builder(
                            net.minecraft.client.renderer.RenderPipelines.MATRICES_PROJECTION_SNIPPET)
                    .withLocation(ResourceLocation.fromNamespaceAndPath("muonium", "sonnet_canvas"))
                    .withVertexShader("core/position_tex_color")
                    .withFragmentShader(ResourceLocation.fromNamespaceAndPath("muonium", "core/sonnet_canvas_ubo"))
                    .withSampler("Sampler0")
                    .withVertexFormat(com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                            com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS)
                    .withBlend(com.mojang.blaze3d.pipeline.BlendFunction.TRANSLUCENT)
                    .withDepthTestFunction(com.mojang.blaze3d.platform.DepthTestFunction.NO_DEPTH_TEST)
                    .withDepthWrite(false)
                    .withCull(false)
                    .build();
    private static final java.util.Map<ResourceLocation, RenderType> SONNET_TYPES = new java.util.HashMap<>();

    private static RenderType sonnetCanvasType(ResourceLocation rl) {
        return SONNET_TYPES.computeIfAbsent(rl, r -> com.muoniumplayer.mixin.RenderTypeCreateAccessor.muonium$create(
                "muonium_sonnet_canvas", 1536, SONNET_CANVAS_PIPELINE,
                RenderType.CompositeState.builder()
                        .setTextureState(new RenderStateShard.TextureStateShard(r, false))
                        .createCompositeState(false)));
    }

    private static final ResourceLocation[] trailCanvasRl = new ResourceLocation[5];
    private static final TrailTexture[] trailCanvasTex = new TrailTexture[trailCanvasRl.length];
    private static final int[] trailCanvasW = new int[trailCanvasRl.length];
    private static final int[] trailCanvasH = new int[trailCanvasRl.length];
    private static boolean trailCanvasError;

    @Override
    public boolean supportsSonnetCanvas() { return supportsGpuTrailCanvas(); }

    @Override
    public void beginTrailBatch() {
        com.muoniumplayer.render.skija.SkijaHost.beginOffscreenBatch();
    }

    @Override
    public void endTrailBatch() {
        com.muoniumplayer.render.skija.SkijaHost.endOffscreenBatch();
    }

    @Override
    public boolean reuseTrailCanvas(int w, int h, float planeX, float planeY,
                                    float planeW, float planeH, float alpha, int slot) {
        if (poseStack == null || buffers == null || trailCanvasError
                || w <= 0 || h <= 0 || alpha <= 0.01f
                || slot < 0 || slot >= trailCanvasRl.length) return false;
        ResourceLocation rl = trailCanvasRl[slot];
        TrailTexture tex = trailCanvasTex[slot];
        if (rl == null || tex == null || trailCanvasW[slot] < w || trailCanvasH[slot] < h) return false;
        int argb = Math.min(255, (int) (alpha * 255f)) << 24 | 0xFFFFFF;
        RenderType type = currentEffectType(rl);
        prepareEffectBatch(rl, type);
        VertexConsumer vc = buffers.getBuffer(type);
        Matrix4f mat = poseStack.last().pose();
        float uMax = (float) w / trailCanvasW[slot];
        float vMax = (float) h / trailCanvasH[slot];
        putHaloVertex(vc, mat, planeX, planeY, 0f, 0f, argb);
        putHaloVertex(vc, mat, planeX, planeY + planeH, 0f, vMax, argb);
        putHaloVertex(vc, mat, planeX + planeW, planeY + planeH, uMax, vMax, argb);
        putHaloVertex(vc, mat, planeX + planeW, planeY, uMax, 0f, argb);
        return true;
    }

    @Override
    public boolean drawSonnetCanvas(io.github.humbleui.skija.Picture picture, int w, int h,
                                    float x, float y, float width, float height, float alpha) {
        return drawTrailCanvas(null, picture, w, h, x, y, width, height, alpha,
                com.muoniumplayer.render.skija.SkijaTrailRenderer.SONNET_SLOT);
    }

    /**
     * 绘光拖尾画布上屏：渲染层用 Skija 在 CPU 端光栅化整句径迹（多层辉光 +
     * 沿程渐变 + 圆头圆接 + 超采样 AA），这里把像素灌进一张动态纹理、以一个
     * quad 覆盖句字面区域 —— 整帧径迹一条纹理一次收批，圆滑无锯齿。
     * 尺寸不变时复用纹理只重传像素（尺寸有 8px 网格量化，换行才重建）；
     * slot 是行槽位（active 0、淡出行 1 起），各槽独立纹理互不覆盖。
     */
    @Override
    public boolean supportsGpuTrailCanvas() {
        return com.muoniumplayer.render.skija.SkijaTrailRenderer.available();
    }

    @Override
    public boolean drawGpuTrailCanvas(io.github.humbleui.skija.Picture picture, int w, int h,
                                      float planeX, float planeY, float planeW, float planeH,
                                      float alpha, int slot) {
        return drawTrailCanvas(null, picture, w, h, planeX, planeY, planeW, planeH, alpha, slot);
    }

    @Override
    public boolean drawTrailCanvas(int[] px, int w, int h,
                                   float planeX, float planeY,
                                   float planeW, float planeH, float alpha,
                                   int slot) {
        return drawTrailCanvas(px, null, w, h, planeX, planeY, planeW, planeH, alpha, slot);
    }

    private boolean drawTrailCanvas(int[] px, io.github.humbleui.skija.Picture picture, int w, int h,
                                    float planeX, float planeY, float planeW, float planeH,
                                    float alpha, int slot) {
        boolean sonnet = slot == com.muoniumplayer.render.skija.SkijaTrailRenderer.SONNET_SLOT;
        if (poseStack == null || buffers == null || (!sonnet && trailCanvasError)
                || (px == null && picture == null) || w <= 0 || h <= 0 || alpha <= 0.01f
                || slot < 0 || slot >= trailCanvasRl.length) return false;
        ResourceLocation rl = trailCanvasRl[slot];
        TrailTexture tex = trailCanvasTex[slot];
        // 挂起批次自检：本槽纹理的 quad 还在缓冲里没收批时，必须先收掉再
        // 改写/释放纹理 —— 否则同帧双拖尾行时后行像素覆盖前行 quad（同尺寸）、
        // 或 release 后挂起 quad 引用已删纹理画出缺失纹理（变尺寸）
        if (rl != null && pendingEffectRl == rl) {
            flushPendingEffect(rl);
        } else if (rl != null && pendingEffectRl != null && pendingEffectRl.equals(rl)) {
            flushPendingEffect(rl);
        }
        try {
            if (tex == null || trailCanvasW[slot] < w || trailCanvasH[slot] < h) {
                if (rl != null) {
                    Minecraft.getInstance().getTextureManager().release(rl);
                    SONNET_TYPES.remove(rl);
                    trailCanvasTex[slot] = null;
                }
                int capW = nextPow2(w), capH = nextPow2(h);
                NativeImage img = new NativeImage(NativeImage.Format.RGBA, capW, capH, false);
                tex = new TrailTexture(img);
                // 1.21.11 的 ResourceLocation 已更名 ResourceLocation，工厂方法是
                // ResourceLocation.fromNamespaceAndPath（同径迹贴图的口径）。
                rl = ResourceLocation.fromNamespaceAndPath("muoniumplayer",
                        "dynamic/worldlyrics_trailcanvas_" + (rlCounter++));
                Minecraft.getInstance().getTextureManager().register(rl, tex);
                trailCanvasRl[slot] = rl;
                trailCanvasTex[slot] = tex;
                trailCanvasW[slot] = capW;
                trailCanvasH[slot] = capH;
            }
            if (picture != null) {
                int glId = ((com.mojang.blaze3d.opengl.GlTexture) tex.getTexture()).glId();
                boolean rendered = sonnet
                        ? com.muoniumplayer.render.skija.SkijaTrailRenderer.renderSonnet(picture, w, h,
                                tex.getTexture(), glId, trailCanvasW[slot], trailCanvasH[slot])
                        : com.muoniumplayer.render.skija.SkijaTrailRenderer.render(picture, w, h,
                                glId, trailCanvasW[slot], trailCanvasH[slot], slot);
                if (!rendered) return false;
            } else {
                NativeImage img = tex.getPixels();
                if (img == null || px.length < w * h) return false;
                // 共享层已按 NativeImage 内存序（ABGR、直通 alpha）输出 —— 这里是
                // 纯数组拷贝，不再做每像素换位（拖尾活跃帧像素量几十万~上百万级，
                // 每帧省一整遍位运算扫描）。整图逐帧全量覆写：尺寸复用时旧径迹必须
                // 被清掉，透明像素也写 0 —— 留白跳写会残留上一帧拖尾。
                // 边界钉死 w×h：曾有共享层缓冲大于画布时按 px.length 越界写、
                // 写坏相邻 native 内存的教训。
                for (int row = 0, i = 0; row < h; row++) {
                    for (int col = 0; col < w; col++, i++) {
                        img.setPixelABGR(col, row, px[i]);
                    }
                }
                // 26.3 前系（1.21.11）的 writeToTexture 10 参：子矩形发进 0 级，
                // 且 encoder 自行绑定目标纹理（javap 核对）——无需先 bind。
                RenderSystem.getDevice().createCommandEncoder().writeToTexture(
                        trailCanvasTex[slot].getTexture(), img, 0, 0, 0, 0, w, h, 0, 0);
            }
        } catch (Throwable t) {
            if (sonnet) throw t;
            if (picture != null) return false;
            trailCanvasError = true;
            if (TRACE) System.out.println("[WorldLyrics/trace] 拖尾画布纹理失败，径迹退回 quad 带: " + t);
            return false;
        }
        int argb = Math.min(255, (int) (alpha * 255f)) << 24 | 0xFFFFFF;
        RenderType type = sonnet && (forceVanillaType || !ShaderPackProbe.isActive())
                ? sonnetCanvasType(rl) : currentEffectType(rl);
        prepareEffectBatch(rl, type);
        VertexConsumer vc = buffers.getBuffer(type);
        Matrix4f mat = poseStack.last().pose();
        float uMax = (float) w / trailCanvasW[slot];
        float vMax = (float) h / trailCanvasH[slot];
        putHaloVertex(vc, mat, planeX, planeY, 0f, 0f, argb);
        putHaloVertex(vc, mat, planeX, planeY + planeH, 0f, vMax, argb);
        putHaloVertex(vc, mat, planeX + planeW, planeY + planeH, uMax, vMax, argb);
        putHaloVertex(vc, mat, planeX + planeW, planeY, uMax, 0f, argb);
        if (sonnet) {
            buffers.endBatch(type);
            pendingEffectRl = null;
            pendingEffectType = null;
        }
        return true;
    }


    /**
     * 光晕贴图：128×128 双高斯白点（紧核 + 宽晕）：a = exp(−r²×9)×0.85 +
     * exp(−r²×2.8)×0.15 —— 核心能量紧贴字形，外围留一层 15% 峰值的宽缓晕
     * 托住扫光过渡（单高斯 r=0.5 后几乎归零，扫过时晕边缘生硬；双高斯晕尾
     * 自然衰减到边缘）。首绘惰性生成并注册，TrailTexture 同款强制 LINEAR
     * （sampler 字段）；失败熔断只丢光晕。
     */
    private static ResourceLocation haloTexture() {
        if (haloError) return null;
        if (haloRl == null) {
            try {
                NativeImage img = new NativeImage(NativeImage.Format.RGBA, 128, 128, false);
                for (int y = 0; y < 128; y++) {
                    for (int x = 0; x < 128; x++) {
                        float dx = (x + 0.5f) / 64f - 1f;
                        float dy = (y + 0.5f) / 64f - 1f;
                        float r2 = dx * dx + dy * dy;
                        int a = (int) (255 * ((float) Math.exp(-r2 * 9f) * 0.85f
                                + (float) Math.exp(-r2 * 2.8f) * 0.15f));
                        // NativeImage 内存序 ABGR：setPixelABGR 吃 (a<<24)|(b<<16)|(g<<8)|r
                        // （直写无换位，白色低 24 位原样过；与径迹贴图同口径）。
                        img.setPixelABGR(x, y, (a << 24) | 0xFFFFFF);
                    }
                }
                DynamicTexture tex = new TrailTexture(img);
                // 1.21.11 的 ResourceLocation 已更名 ResourceLocation，工厂方法是
                // ResourceLocation.fromNamespaceAndPath（同径迹贴图的口径）。
                haloRl = ResourceLocation.fromNamespaceAndPath("muoniumplayer",
                        "dynamic/worldlyrics_halo_" + (rlCounter++));
                Minecraft.getInstance().getTextureManager().register(haloRl, tex);
            } catch (Throwable t) {
                haloError = true;
                if (TRACE) System.out.println("[WorldLyrics/trace] 光晕纹理生成失败，逐字光晕停用: " + t);
                return null;
            }
        }
        return haloRl;
    }

    /**
     * 绘光四芒闪点（folia stars）：点亮瞬间的星芒爆闪。四长芒 + 四短芒 +
     * 圆核的贴图 quad，画在字的上面一层；随包络尺寸微鼓、alpha 快起慢落。
     */
    @Override
    public void drawStar(float cx, float cy, float sizePx, float rotDeg, int argb) {
        if (poseStack == null || buffers == null || (argb >>> 24) == 0) return;
        ResourceLocation rl = starTexture();
        if (rl == null) return;
        float half = Math.max(1f, sizePx * 0.5f);

        // 贴图旋转（folia star.rotation）：绕星心转四角
        float cos = (float) Math.cos(Math.toRadians(rotDeg));
        float sin = (float) Math.sin(Math.toRadians(rotDeg));
        RenderType type = currentEffectType(rl);
        prepareEffectBatch(rl, type);
        VertexConsumer vc = buffers.getBuffer(type);
        Matrix4f mat = poseStack.last().pose();
        putHaloVertex(vc, mat, cx + rot2(-half, -half, cos, sin)[0], cy + rot2(-half, -half, cos, sin)[1], 0f, 0f, argb);
        putHaloVertex(vc, mat, cx + rot2(-half, half, cos, sin)[0], cy + rot2(-half, half, cos, sin)[1], 0f, 1f, argb);
        putHaloVertex(vc, mat, cx + rot2(half, half, cos, sin)[0], cy + rot2(half, half, cos, sin)[1], 1f, 1f, argb);
        putHaloVertex(vc, mat, cx + rot2(half, -half, cos, sin)[0], cy + rot2(half, -half, cos, sin)[1], 1f, 0f, argb);
    }

    /** 局部偏移 (ox, oy) 旋转 rot 后的分量。 */
    private static float[] rot2(float ox, float oy, float cos, float sin) {
        return new float[] {ox * cos - oy * sin, ox * sin + oy * cos};
    }

    /**
     * 星芒贴图：256×256 解析式四芒星（folia sprites 的精修版）——
     * 热核（锐高斯）+ 4 条长锥形射线（沿轴指数衰减 × 垂直高斯收腰、向尖端
     * 渐细）+ 4 条短对角芒；全部指数/高斯无多项式色带，LINEAR 下芒尖平滑
     * 收细。首绘惰性生成并注册，TrailTexture 同款强制 LINEAR（sampler 字段）；
     * 失败熔断只丢星芒。
     */
    private static ResourceLocation starTexture() {
        if (starError) return null;
        if (starRl == null) {
            try {
                int size = 256;
                NativeImage img = new NativeImage(NativeImage.Format.RGBA, size, size, false);
                float half = size * 0.5f;
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        float nx = (x + 0.5f - half) / half;
                        float ny = (y + 0.5f - half) / half;
                        float r2 = nx * nx + ny * ny;
                        // 热核：中心锐高斯亮点 + 柔和星体底光
                        float v = (float) Math.exp(-r2 * 22f)
                                + (float) Math.exp(-r2 * 4.5f) * 0.22f;
                        // 4 条长轴射线：沿轴指数衰减，垂直高斯收腰且向尖端渐细
                        float ax = Math.abs(nx);
                        float ay = Math.abs(ny);
                        float rayX = (float) Math.exp(-ax * 4.2f)
                                * (float) Math.exp(-(ny * ny) * (90f + 260f * ax));
                        float rayY = (float) Math.exp(-ay * 4.2f)
                                * (float) Math.exp(-(nx * nx) * (90f + 260f * ay));
                        v += (rayX + rayY) * 0.85f;
                        // 4 条短对角芒（45°，更短更细更淡）
                        float d45x = (nx + ny) * 0.7071f;
                        float d45y = (ny - nx) * 0.7071f;
                        float adx = Math.abs(d45x);
                        float ady = Math.abs(d45y);
                        float rayD = (float) Math.exp(-adx * 9f)
                                * (float) Math.exp(-(d45y * d45y) * (160f + 380f * adx))
                                + (float) Math.exp(-ady * 9f)
                                * (float) Math.exp(-(d45x * d45x) * (160f + 380f * ady));
                        v += rayD * 0.4f;
                        int a = Math.min(255, (int) (255 * Math.min(1f, v)));
                        // NativeImage 内存序 ABGR：setPixelABGR 吃 (a<<24)|(b<<16)|(g<<8)|r
                        // （直写无换位，白色低 24 位原样过；与光晕贴图同口径）。
                        img.setPixelABGR(x, y, (a << 24) | 0xFFFFFF);
                    }
                }
                DynamicTexture tex = new TrailTexture(img);
                // 1.21.11 的 ResourceLocation 已更名 ResourceLocation，工厂方法是
                // ResourceLocation.fromNamespaceAndPath（同光晕贴图的口径）。
                starRl = ResourceLocation.fromNamespaceAndPath("muoniumplayer",
                        "dynamic/worldlyrics_star_" + (rlCounter++));
                Minecraft.getInstance().getTextureManager().register(starRl, tex);
            } catch (Throwable t) {
                starError = true;
                if (TRACE) System.out.println("[WorldLyrics/trace] 星芒纹理生成失败，闪点停用: " + t);
                return null;
            }
        }
        return starRl;
    }

    private static ResourceLocation starRl;
    private static boolean starError;

    private static ResourceLocation haloRl;
    private static boolean haloError;

    /**
     * 绘光十字爆闪的一层（folia crossBurst 的竖/横光柱 glow+core）：条纹贴图
     * 沿条纹方向拉伸到 width、横向撑满 height，rotDeg 旋转（0=水平条纹、
     * 90=竖直条纹）。streak 贴图：128×32 横向白条，长轴高斯锐中段 + 纵向
     * 高斯柔边（glow/core 共用一张，靠高度拉伸与 alpha 区分）。
     */
    @Override
    public void drawBurstLayer(float cx, float cy, float width, float height,
                               float rotDeg, int argb) {
        if (poseStack == null || buffers == null || (argb >>> 24) == 0) return;
        ResourceLocation rl = streakTexture();
        if (rl == null) return;
        float cos = (float) Math.cos(Math.toRadians(rotDeg));
        float sin = (float) Math.sin(Math.toRadians(rotDeg));
        float hw = Math.max(0.5f, width * 0.5f);
        float hh = Math.max(0.5f, height * 0.5f);
        RenderType type = currentEffectType(rl);
        prepareEffectBatch(rl, type);
        VertexConsumer vc = buffers.getBuffer(type);
        Matrix4f mat = poseStack.last().pose();
        // 四角 = 中心 ± 长轴半宽·轴向 ± 短轴半宽·法向（旋转由 cos/sin 合成）
        float axX = cos, axY = sin;
        float nX = -sin, nY = cos;
        putBurstVertex(vc, mat, cx - axX * hw - nX * hh, cy - axY * hw - nY * hh, 0f, 0f, argb);
        putBurstVertex(vc, mat, cx - axX * hw + nX * hh, cy - axY * hw + nY * hh, 0f, 1f, argb);
        putBurstVertex(vc, mat, cx + axX * hw + nX * hh, cy + axY * hw + nY * hh, 1f, 1f, argb);
        putBurstVertex(vc, mat, cx + axX * hw - nX * hh, cy + axY * hw - nY * hh, 1f, 0f, argb);
    }

    /** 爆闪条纹 quad 顶点（1.21.11 顶点链，同 {@link #putHaloVertex} 口径）。 */
    private static void putBurstVertex(VertexConsumer vc, Matrix4f mat,
                                       float x, float y, float u, float v, int argb) {
        vc.addVertex(mat, x, y, 0f)
                .setColor(argb)
                .setUv(u, v)
                .setUv2(LightTexture.FULL_BRIGHT & 0xFFFF,
                        (LightTexture.FULL_BRIGHT >> 16) & 0xFFFF)
                // 光影模式走信标管线（BLOCK 格式带 Normal）：公告牌面向相机，
                // 法线恒为局部 +Z。beacon 与 Iris BEACON(FULLBRIGHT) 着色器都不读它，
                // 但 BufferBuilder 逐顶点校验格式完整性 —— 缺 Normal 直接抛异常。
                // Iris 激活时还会把 BLOCK 动态扩成 TERRAIN（追加 UV1 等，
                // MixinBufferBuilder iris$extendFormat）—— UV1 也必须发，缺一个就是
                // Missing elements（2026-10-28 真机两轮实测）；无光影时 BLOCK 的
                // UV1 位不存在，beginElement 短路无害。
                .setNormal(0f, 0f, 1f)
                .setUv1(0, 0);
    }

    /**
     * 光柱条纹贴图：128×32，长轴（u）高斯聚中 + 短轴（v）高斯柔边，白色。
     * 首绘惰性生成并注册，TrailTexture 同款强制 LINEAR；失败熔断只丢爆闪。
     */
    private static ResourceLocation streakTexture() {
        if (streakError) return null;
        if (streakRl == null) {
            try {
                NativeImage img = new NativeImage(NativeImage.Format.RGBA, 128, 32, false);
                for (int y = 0; y < 32; y++) {
                    for (int x = 0; x < 128; x++) {
                        float u = (x + 0.5f) / 128f * 2f - 1f;
                        float v = (y + 0.5f) / 32f * 2f - 1f;
                        float a = (float) Math.exp(-u * u * 3.2f)
                                * (float) Math.exp(-v * v * 3.5f);
                        // NativeImage 内存序 ABGR：setPixelABGR 吃 (a<<24)|(b<<16)|(g<<8)|r
                        // （直写无换位，白色低 24 位原样过；与光晕贴图同口径）。
                        img.setPixelABGR(x, y, ((int) (255 * a) << 24) | 0xFFFFFF);
                    }
                }
                DynamicTexture tex = new TrailTexture(img);
                // 1.21.11 的 ResourceLocation 已更名 ResourceLocation，工厂方法是
                // ResourceLocation.fromNamespaceAndPath（同光晕贴图的口径）。
                streakRl = ResourceLocation.fromNamespaceAndPath("muoniumplayer",
                        "dynamic/worldlyrics_streak_" + (rlCounter++));
                Minecraft.getInstance().getTextureManager().register(streakRl, tex);
            } catch (Throwable t) {
                streakError = true;
                if (TRACE) System.out.println("[WorldLyrics/trace] 光柱纹理生成失败，爆闪停用: " + t);
                return null;
            }
        }
        return streakRl;
    }

    private static ResourceLocation streakRl;
    private static boolean streakError;

    /**
     * 歌词所在环境的感知亮度 0..1：白天 1、深夜 0（天空暗度），洞窟/夜晚持火把
     * 等场景取公告牌处方块光兜底。绘光的未唱字用它调制「冷暗档 ↔ 自发光冰蓝」。
     *
     * <p>1.21.11 的 API 与 1.21.1 同名同参（javap loom-cache 核对）：
     * {@code BlockAndTintGetter.getRawBrightness(BlockPos, int)}（ClientLevel 经
     * Level/LevelReader 继承到）、{@code BlockPos.containing(double, double, double)}、
     * {@code Minecraft.level} 字段 —— 实现与 1.21.1 逐字相同。</p>
     */
    @Override
    public float worldLightLevel() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return 1f;
        // 感知亮度 0..15（方块光 ∪ 减去天色暗度后的天空光，正午地表 15、
        // 满月地表 4、无光源洞窟 0）—— 一个指标同时覆盖昼夜与洞窟/火把
        int raw = mc.level.getRawBrightness(
                net.minecraft.core.BlockPos.containing(camX, camY, camZ), 0);
        return Math.max(0f, Math.min(1f, raw / 15f));
    }

    @Override
    public float pixelWidth(String text) {
        Minecraft mc = Minecraft.getInstance();
        return (mc == null || mc.font == null || text == null) ? 0f : mc.font.width(text);
    }

    @Override
    public float pixelCharWidth(char c) {
        Minecraft mc = Minecraft.getInstance();
        return (mc == null || mc.font == null) ? 0f : mc.font.width(String.valueOf(c));
    }

    /**
     * 现代档的单字宽：字形图集的烘焙 advance（与烘焙字体同源、随字体切换走）。
     * 图集不可用时退像素度量 —— 量宽与画字永远同一条代码路径，行内不漂移。
     */
    @Override
    public float smoothCharWidth(char c, float sizePx) {
        float adv = LyricGlyphAtlas.designAdvance(c);
        if (adv > 0f) return adv;
        return pixelCharWidth(c);
    }
}

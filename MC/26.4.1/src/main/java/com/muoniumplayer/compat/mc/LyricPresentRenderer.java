package com.muoniumplayer.compat.mc;

import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.BlendFactor;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.resources.Identifier;
import java.util.Optional;
import com.muoniumplayer.compat.d3d12.DxGpu;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureManager;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 3D 歌词「更激进的适配」的采集缓冲（26.x）。
 *
 * <p>采集端（{@link WorldBillboard} capture 模式）逐字形调 {@link #addQuad}：
 * 每顶点 9 float = pos3 + rgba4 + uv2，坐标为<b>完整 3D 相机相对世界轴值</b>
 * （billboard 矩阵三行全取 —— z 是深度行，丢 z 顶点全贴相机平面，透视近平面
 * 整帧裁剪）；quad 按纹理页分连续段。缓冲是双份大数组 + 帧计数复用（零逐帧分配）。
 *
 * <p>落屏端在 {@link #drawToFramebuffer}（GlSurface.present() 入口裸 GL 直画 FBO 0，
 * 画面已定、交换未发生 —— 物理上不可能再被任何渲染/后处理加工）。</p>
 */
final class LyricPresentRenderer {

    /** 单帧 quad 容量上限（一行 ~60 字 × 8 层特效 ≈ 500，翻倍冗余）。 */
    static final int MAX_QUADS = 4096;
    static final int FLOATS_PER_VERTEX = 9; // x,y,z,r,g,b,a,u,v
    static final int FLOATS_PER_QUAD = FLOATS_PER_VERTEX * 4;

    /** 顶点数据：浮点直接摊平（颜色拆 rgba），quad 按纹理页分组。 */
    static final class Batch {
        final float[] floats = new float[MAX_QUADS * FLOATS_PER_QUAD];
        int quadCount;
    }

    /** 帧交替双缓冲：采集端写 front，落屏端画完交换。 */
    private static final Batch[] batches = { new Batch(), new Batch() };
    private static int front;
    /** 本帧有至少一个采集页（落屏后清零）。 */
    private static boolean captured;

    /** 采集的纹理段序列（quad 顺序，页切换即记录 —— 同页连续 quad 合一段）。
     *  段存页纹理资源路径：落屏端按它解析 GpuTextureView（官方通路不经裸 GL）。 */
    private static final Object[] segTextures = new Object[MAX_QUADS];
    private static final int[] segQuadStart = new int[MAX_QUADS];
    private static final int[] segQuadCount = new int[MAX_QUADS];
    /** 段的混合模式：true = 加色（晕格，srcAlpha,one）/ false = 标准 alpha（墨格）。 */
    private static final boolean[] segAdditive = new boolean[MAX_QUADS];
    private static int segCount;
    private static final com.muoniumplayer.core.lyrics3d.LyricSegmentBatch segmentBatch =
            new com.muoniumplayer.core.lyrics3d.LyricSegmentBatch();
    private static final float[] clipMatrix = new float[16];

    private static void compactSegments(Batch batch, org.joml.Matrix4f mvp, int width, int height) {
        if (segCount < 3) return;
        segCount = segmentBatch.compact(batch.floats, segTextures, segAdditive, segQuadStart,
                segQuadCount, segCount, mvp.get(clipMatrix), width, height);
    }

    /** 诊断：最近一次 draw 实际提交的 quad 数 / 采集端累计拒绝数（缓冲满/段满）。 */
    private static volatile int lastDrawnQuads;
    private static int rejectedQuads;
    /** 诊断：最近一次 draw 的顶点 z 范围（近平面裁剪判定依据；全 0 = 采集丢深度）。 */
    private static volatile String lastVertexZRange = "-";

    private static java.nio.FloatBuffer uploadBuffer;

    /** Reuse staging memory, but upload only the initialized quad prefix. */
    static java.nio.FloatBuffer uploadData(Batch batch) {
        if (batch.quadCount < 0 || batch.quadCount > MAX_QUADS) {
            throw new IllegalArgumentException("Invalid lyric quad count: " + batch.quadCount);
        }
        int length = batch.quadCount * FLOATS_PER_QUAD;
        if (uploadBuffer == null) {
            uploadBuffer = java.nio.ByteBuffer.allocateDirect(batch.floats.length * Float.BYTES)
                    .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
        }
        uploadBuffer.clear();
        uploadBuffer.put(batch.floats, 0, length);
        uploadBuffer.flip();
        return uploadBuffer;
    }

    private LyricPresentRenderer() {
    }

    // ==================== 采集端（collect 阶段） ====================

    /** 帧头清空采集缓冲（collectWorldLyrics 进 capture 模式时先调）。 */
    static void beginFrame() {
        batches[front].quadCount = 0;
        segCount = 0;
        captured = false;
    }

    /**
     * 记一个字形/特效 quad。四顶点顺序与其他通路一致：
     * 左上 → 左下 → 右下 → 右上；坐标为完整 3D 相机相对世界轴值（z 不可丢：
     * 投影的近平面裁剪按它判定，z=0 会被整帧静默裁掉）；颜色为 ARGB int；
     * pageRl = 页纹理资源路径（落屏端解析成 GpuTextureView）。
     *
     * @param additive true = 加色混合段（晕格，srcAlpha,one）——段切换键是
     *                 「纹理 + 混合模式」二元组，晕/墨即使同页也分两段
     */
    static void addQuad(net.minecraft.resources.Identifier pageRl,
                        float x0, float y0, float z0, float u0, float v0,
                        float x1, float y1, float z1, float u1, float v1,
                        float x2, float y2, float z2, float u2, float v2,
                        float x3, float y3, float z3, float u3, float v3,
                        int argb, boolean additive) {
        if (FAILED.get()) return;
        Batch b = batches[front];
        if (b.quadCount >= MAX_QUADS) { rejectedQuads++; return; }
        Object tex = pageRl;
        // 跨「页+混合模式」开新段（同页同模式连续 quad 归同段；段序即绘制序）
        if (segCount == 0 || !java.util.Objects.equals(segTextures[segCount - 1], tex)
                || segAdditive[segCount - 1] != additive) {
            if (segCount >= segTextures.length) { rejectedQuads++; return; }
            segTextures[segCount] = tex;
            segQuadStart[segCount] = b.quadCount;
            segQuadCount[segCount] = 0;
            segAdditive[segCount] = additive;
            segCount++;
        }
        segQuadCount[segCount - 1]++;

        float a = ((argb >>> 24) & 0xFF) / 255f;
        float r = ((argb >>> 16) & 0xFF) / 255f;
        float g = ((argb >>> 8) & 0xFF) / 255f;
        float bl = (argb & 0xFF) / 255f;
        int o = b.quadCount * FLOATS_PER_QUAD;
        float[] f = b.floats;
        // 左上
        f[o] = x0; f[o+1] = y0; f[o+2] = z0; f[o+3] = r; f[o+4] = g; f[o+5] = bl; f[o+6] = a; f[o+7] = u0; f[o+8] = v0;
        // 左下
        f[o+9] = x1; f[o+10] = y1; f[o+11] = z1; f[o+12] = r; f[o+13] = g; f[o+14] = bl; f[o+15] = a; f[o+16] = u1; f[o+17] = v1;
        // 右下
        f[o+18] = x2; f[o+19] = y2; f[o+20] = z2; f[o+21] = r; f[o+22] = g; f[o+23] = bl; f[o+24] = a; f[o+25] = u2; f[o+26] = v2;
        // 右上
        f[o+27] = x3; f[o+28] = y3; f[o+29] = z3; f[o+30] = r; f[o+31] = g; f[o+32] = bl; f[o+33] = a; f[o+34] = u3; f[o+35] = v3;
        b.quadCount++;
        captured = true;
    }

    /** 采集结束（capture 模式下 WorldLyricsRenderer.render 返回后调）。 */
    static boolean endFrame() {
        return captured;
    }

    static int quadCount() {
        return batches[front].quadCount;
    }

    /** 诊断：最近一次 draw 实际提交的 quad 数。 */
    static int lastDrawnQuads() {
        return lastDrawnQuads;
    }

    /** 诊断：采集端累计拒绝的 quad 数（缓冲/段表满）。 */
    static int rejectedQuads() {
        return rejectedQuads;
    }

    /** 诊断：最近一次 draw 的顶点 z 范围（全 0 = 采集丢深度）。 */
    static String lastVertexZRange() {
        return lastVertexZRange;
    }

    static String lastCenterPixel() {
        // 官方通路没有裸 GL 读回口；GPU 是否落像素由画面本身验证
        return "-";
    }

    /** 丢弃当前帧采集（异常/矩阵不可用路径）。 */
    static void reset() {
        batches[front].quadCount = 0;
        segCount = 0;
        captured = false;
    }

    private static final AtomicBoolean FAILED = new AtomicBoolean(false);
    private static boolean failureLogged;

    /** 一次失败永久熔断（回退世界路由）；首例无条件打印。 */
    static void logFailure(Throwable t) {
        if (FAILED.compareAndSet(false, true)) {
            System.out.println("[MuoniumPlayer/WorldLyrics] present 直画失败，已停用"
                    + "（回退世界路由）: " + t);
        } else if (!failureLogged) {
            failureLogged = true;
            System.out.println("[MuoniumPlayer/WorldLyrics] present 直画后续失败（只报一次）: " + t);
        }
    }

    /** 落屏端报告本帧实际提交 quad 数并消费缓冲（交换双缓冲）。 */
    static void noteConsumed(int drawn) {
        lastDrawnQuads = drawn;
        front = 1 - front;
        batches[front].quadCount = 0;
        segCount = 0;
        captured = false;
    }

    /** 扫描本帧顶点缓冲的 z 分量范围（stride 9，z 在槽 2）。 */
    private static void scanVertexZ(Batch b) {
        float zMin = Float.POSITIVE_INFINITY, zMax = Float.NEGATIVE_INFINITY;
        int n = b.quadCount * 4;
        for (int i = 0; i < n; i++) {
            float z = b.floats[i * FLOATS_PER_VERTEX + 2];
            if (z < zMin) zMin = z;
            if (z > zMax) zMax = z;
        }
        lastVertexZRange = b.quadCount == 0 ? "-"
                : String.format("%.2f..%.2f", zMin, zMax);
    }

    // ==================== 落屏端只读视图 ====================

    /** 落屏端对采集缓冲的只读访问口（本帧待画数据）。 */
    static final class BatchView {
        float[] floats() { return batches[front].floats; }
        int quadCount() { return batches[front].quadCount; }
        int segmentCount() { return segCount; }
        int segmentQuadStart(int s) { return segQuadStart[s]; }
        int segmentQuadCount(int s) { return segQuadCount[s]; }
        /** 段 s 的页纹理资源路径（采集端记录，落屏端解析成 GpuTextureView）。 */
        Object segmentTexture(int s) { return segTextures[s]; }
        boolean isFailed() { return FAILED.get(); }
        void scanZ() { scanVertexZ(batches[front]); }
    }

    static final BatchView VIEW = new BatchView();

    private static final class VulkanPipelines {
        static final RenderPipeline INK = pipeline(false);
        static final RenderPipeline GLOW = pipeline(true);

        private static RenderPipeline pipeline(boolean additive) {
            var shader = Identifier.fromNamespaceAndPath("muonium", "core/lyric_present");
            var blend = additive ? new BlendFunction(BlendFactor.SRC_ALPHA, BlendFactor.ONE,
                    BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA) : BlendFunction.TRANSLUCENT;
            return RenderPipeline.builder()
                    .withLocation(Identifier.fromNamespaceAndPath("muonium", additive ? "lyric_present_glow" : "lyric_present"))
                    .withVertexShader(shader).withFragmentShader(shader)
                    .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                    .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                    .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .withColorTargetState(new ColorTargetState(blend)).withCull(false).build();
        }
    }

    // XYZ + UV + RGBA8, one write into the encoder's mapped transient allocation.
    static final int VERTEX_BYTES = 24;
    static void packVertices(Batch batch, java.nio.ByteBuffer out) {
        float[] f = batch.floats;
        for (int i = 0; i < batch.quadCount * FLOATS_PER_QUAD; i += FLOATS_PER_VERTEX) {
            out.putFloat(f[i]).putFloat(f[i + 1]).putFloat(f[i + 2]);
            out.putFloat(f[i + 7]).putFloat(f[i + 8]);
            for (int j = 3; j < 7; ++j) out.put((byte) (f[i + j] * 255f + 0.5f));
        }
    }

    static void drawVulkan(GpuTextureView color, org.joml.Matrix4f projection,
                           org.joml.Matrix4f view, org.joml.Matrix4f bob) {
        Batch batch = batches[front];
        if (FAILED.get() || batch.quadCount == 0 || segCount == 0) return;
        var mvp = TMP_MVP.set(projection).mul(view);
        if (bob != null) mvp.mul(bob);
        compactSegments(batch, mvp, color.getWidth(0), color.getHeight(0));
        var transforms = RenderSystem.getDynamicUniforms().writeTransform(mvp);
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        var indexBuffer = indices.getBuffer(batch.quadCount * 6);
        var commands = RenderSystem.getDevice().createCommandEncoder();
        GpuBufferSlice vertices;
        try (var mapped = commands.transientMemory().allocateGpuMapped(
                (long) batch.quadCount * 4 * VERTEX_BYTES, 4, GpuBuffer.USAGE_VERTEX)) {
            packVertices(batch, mapped.data().order(java.nio.ByteOrder.nativeOrder()));
            vertices = mapped.slice();
        }
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        var textures = Minecraft.getInstance().getTextureManager();
        int drawn = 0;
        try (var pass = commands.createRenderPass(() -> "Muonium world lyrics",
                LyricTexture.layout(color), color, Optional.empty())) {
            RenderPipeline active = null;
            for (int s = 0; s < segCount; s++) {
                var texture = textures.getTexture((Identifier) segTextures[s]);
                var pipeline = segAdditive[s] ? VulkanPipelines.GLOW : VulkanPipelines.INK;
                if (active != pipeline) {
                    pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
                    pass.setUniform("DynamicTransforms", transforms);
                    pass.setVertexBuffer(0, vertices);
                    pass.setIndexBuffer(indexBuffer, indices.type());
                    active = pipeline;
                }
                pass.setUniform("Sampler0", texture.textureView(), sampler);
                pass.drawIndexed(segQuadCount[s] * 6, 1, segQuadStart[s] * 6, 0, 0);
                drawn += segQuadCount[s];
            }
        }
        noteConsumed(drawn);
    }

    // ==================== 落屏端（present 阶段，裸 GL 直画 FBO 0） ====================
    // 此前这条路的真凶：glGetBufferSubData 在 MobileGL 上不存在，失败后把零缓冲
    // 写进投影矩阵（MVP=0 → 整帧被近平面裁剪）。矩阵现在由调用方传入
    // CameraRenderState 快照（官方通路已验证能出画面），不再读任何显存。

    private static final org.joml.Matrix4f TMP_MVP = new org.joml.Matrix4f();

    static boolean drawDx(DxGpu gpu, org.joml.Matrix4f projection, org.joml.Matrix4f view,
                          org.joml.Matrix4f bob) {
        Batch batch = batches[front];
        if (FAILED.get() || batch.quadCount == 0 || segCount == 0) return true;
        var mvp = TMP_MVP.set(projection).mul(view);
        if (bob != null) mvp.mul(bob);
        compactSegments(batch, mvp, gpu.width, gpu.height);
        mvp.get(clipMatrix);
        TextureManager textures = Minecraft.getInstance().getTextureManager();
        if (!gpu.drawLyrics(batch.floats, clipMatrix, segCount, segQuadStart, segQuadCount, segAdditive, i -> {
            var texture = textures.getTexture((net.minecraft.resources.Identifier) segTextures[i]);
            if (texture == null || !com.muoniumplayer.compat.gl.GL11.isTexture(texture.textureView().texture())) return null;
            return gpu.texture(com.muoniumplayer.compat.gl.GL11.textureId(texture.textureView().texture()), texture.textureView().getWidth(0), texture.textureView().getHeight(0));
        })) return false;
        noteConsumed(batch.quadCount);
        return true;
    }

    static void drawToFramebuffer(org.joml.Matrix4f projection, org.joml.Matrix4f viewRotation,
                           org.joml.Matrix4f bobConjugate,
                           int windowW, int windowH) {
        if (FAILED.get()) return;
        Batch b = batches[front];
        if (b.quadCount == 0 || segCount == 0) return;
        if (WorldLyricsHudDraw.TRACE) scanVertexZ(b);
        try {
            // MVP = P·B·view·bobConj（bobConjugate=null 时与旧行为同源）。
            // 投影带 bob 合成（P·B）时共轭阵 M = viewᵀ·B⁻¹·view 把 B 精确对消：
            // P·B·view·M = P·view —— 歌词钉在无摇晃视角上（世界照旧抖，防晕 3D）。
            org.joml.Matrix4f mvp = TMP_MVP.set(projection).mul(viewRotation);
            if (bobConjugate != null) {
                mvp.mul(bobConjugate);
            }
            compactSegments(b, mvp, windowW, windowH);

            int prevProgram = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
            int prevVao = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_VERTEX_ARRAY_BINDING);
            int prevVbo = org.lwjgl.opengl.GL15.glGetInteger(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING);
            int prevActiveTex = org.lwjgl.opengl.GL13.glGetInteger(org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE);
            org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
            int prevTex0 = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
            int prevSampler0 = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL33.GL_SAMPLER_BINDING);
            boolean prevBlend = org.lwjgl.opengl.GL30.glIsEnabledi(org.lwjgl.opengl.GL11.GL_BLEND, 0);
            int pSrcRgb = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_SRC_RGB);
            int pDstRgb = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_DST_RGB);
            int pSrcA = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_SRC_ALPHA);
            int pDstA = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL14.GL_BLEND_DST_ALPHA);
            boolean prevDepthTest = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
            boolean prevDepthMask = org.lwjgl.opengl.GL11.glGetBoolean(org.lwjgl.opengl.GL11.GL_DEPTH_WRITEMASK);
            boolean prevCull = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_CULL_FACE);
            int[] prevViewport = new int[4];
            org.lwjgl.opengl.GL11.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, prevViewport);
            int prevDrawFbo = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);

            try {
                if (!ensureGlResources()) return;
                // 与播放器共用同一目标，GGTU 插帧前借用游戏主颜色附件。
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER,
                        com.muoniumplayer.render.skija.GgtuFrame.destination());
                org.lwjgl.opengl.GL11.glViewport(0, 0, windowW, windowH);
                // Only Sampler0 is used by this shader.
                org.lwjgl.opengl.GL33.glBindSampler(0, 0);

                org.lwjgl.opengl.GL20.glUseProgram(glProgram);
                try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
                    java.nio.FloatBuffer m = stack.mallocFloat(16);
                    mvp.get(m);
                    org.lwjgl.opengl.GL20.glUniformMatrix4fv(glUMvp, false, m);
                }
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
                org.lwjgl.opengl.GL20.glUniform1i(glUTex, 0);

                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                org.lwjgl.opengl.GL11.glDepthMask(false);
                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_CULL_FACE);
                org.lwjgl.opengl.GL30.glEnablei(org.lwjgl.opengl.GL11.GL_BLEND, 0);
                org.lwjgl.opengl.GL14.glBlendFuncSeparate(
                        org.lwjgl.opengl.GL11.GL_SRC_ALPHA, org.lwjgl.opengl.GL11.GL_ONE_MINUS_SRC_ALPHA,
                        org.lwjgl.opengl.GL11.GL_ONE, org.lwjgl.opengl.GL11.GL_ONE_MINUS_SRC_ALPHA);

                org.lwjgl.opengl.GL30.glBindVertexArray(glVao);
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, glVbo);
                org.lwjgl.opengl.GL15.glBufferSubData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER,
                        0L, uploadData(b));

                int drawn = 0;
                boolean currentAdditive = false;
                TextureManager tm = Minecraft.getInstance().getTextureManager();
                int boundTexture = -1;
                for (int s = 0; s < segCount; s++) {
                    int segQuads = segQuadCount[s];
                    if (segQuads <= 0) continue;
                    Object segTex = segTextures[s];
                    if (!(segTex instanceof net.minecraft.resources.Identifier segRl)) continue;
                    TextureHandle tex = tm.getTexture(segRl);
                    if (tex == null || tex.textureView().texture() == null) continue;
                    // 晕格段 = 加色（srcAlpha,one）：只增不减，光晕真正「照亮」背景；
                    // 墨格段 = 标准 alpha。仅在段间混合模式变化时切换，避免冗余状态调用
                    if (segAdditive[s] != currentAdditive) {
                        currentAdditive = segAdditive[s];
                        if (currentAdditive) {
                            org.lwjgl.opengl.GL14.glBlendFuncSeparate(
                                    org.lwjgl.opengl.GL11.GL_SRC_ALPHA, org.lwjgl.opengl.GL11.GL_ONE,
                                    org.lwjgl.opengl.GL11.GL_ONE, org.lwjgl.opengl.GL11.GL_ONE_MINUS_SRC_ALPHA);
                        } else {
                            org.lwjgl.opengl.GL14.glBlendFuncSeparate(
                                    org.lwjgl.opengl.GL11.GL_SRC_ALPHA, org.lwjgl.opengl.GL11.GL_ONE_MINUS_SRC_ALPHA,
                                    org.lwjgl.opengl.GL11.GL_ONE, org.lwjgl.opengl.GL11.GL_ONE_MINUS_SRC_ALPHA);
                        }
                    }
                    int glId;
                    try {
                        // 26.3 公开方法（javap 核对）；仅由 OpenGL 窗口调用
                        glId = com.muoniumplayer.compat.gl.GL11.textureId(tex.textureView().texture());
                    } catch (ClassCastException e) {
                        logFailure(e);
                        return;
                    }
                    if (glId != boundTexture) {
                        org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, glId);
                        boundTexture = glId;
                    }
                    org.lwjgl.opengl.GL11.glDrawElements(org.lwjgl.opengl.GL11.GL_TRIANGLES,
                            segQuads * 6, org.lwjgl.opengl.GL11.GL_UNSIGNED_INT,
                            (long) segQuadStart[s] * 6L * 4L);
                    drawn += segQuads;
                }
                lastDrawnQuads = drawn;

            } finally {
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, prevTex0);
                org.lwjgl.opengl.GL33.glBindSampler(0, prevSampler0);
                org.lwjgl.opengl.GL13.glActiveTexture(prevActiveTex);
                restoreEnabled(org.lwjgl.opengl.GL11.GL_BLEND, 0, prevBlend);
                org.lwjgl.opengl.GL14.glBlendFuncSeparate(pSrcRgb, pDstRgb, pSrcA, pDstA);
                org.lwjgl.opengl.GL11.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
                org.lwjgl.opengl.GL20.glUseProgram(prevProgram);
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, prevVbo);
                org.lwjgl.opengl.GL30.glBindVertexArray(prevVao);
                // The draw used raw GL, so the original RenderPearl cache is still intact.
                if (prevDepthTest) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                else org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                org.lwjgl.opengl.GL11.glDepthMask(prevDepthMask);
                if (prevCull) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_CULL_FACE);
                else org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_CULL_FACE);
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            }
            // 采集缓冲已消费：交换双缓冲
            front = 1 - front;
            batches[front].quadCount = 0;
            segCount = 0;
            captured = false;
        } catch (Throwable t) {
            logFailure(t);
        }
    }

    private static void restoreEnabled(int cap, int index, boolean enabled) {
        if (enabled) org.lwjgl.opengl.GL30.glEnablei(cap, index);
        else org.lwjgl.opengl.GL30.glDisablei(cap, index);
    }

    /** GLSL 150 对：GLSL 150 无 layout(location)，链前 glBindAttribLocation 钉死属性槽。 */
    private static final String GL_VS = """
            #version 150
            uniform mat4 uMvp;
            in vec3 aPos;
            in vec4 aColor;
            in vec2 aUv;
            out vec4 vColor;
            out vec2 vUv;
            void main() {
                gl_Position = uMvp * vec4(aPos, 1.0);
                vColor = aColor;
                vUv = aUv;
            }
            """;
    private static final String GL_FS = """
            #version 150
            uniform sampler2D uTex;
            in vec4 vColor;
            in vec2 vUv;
            out vec4 fragColor;
            void main() {
                fragColor = texture(uTex, vUv) * vColor;
            }
            """;

    private static int glProgram, glVbo, glVao, glEbo, glUMvp, glUTex;
    private static boolean ensureGlResources() {
        if (glProgram != 0) return true;
        int vs = 0, fs = 0;
        try {
            vs = compileShader(org.lwjgl.opengl.GL20.GL_VERTEX_SHADER, GL_VS);
            fs = compileShader(org.lwjgl.opengl.GL20.GL_FRAGMENT_SHADER, GL_FS);
            glProgram = org.lwjgl.opengl.GL20.glCreateProgram();
            org.lwjgl.opengl.GL20.glAttachShader(glProgram, vs);
            org.lwjgl.opengl.GL20.glAttachShader(glProgram, fs);
            org.lwjgl.opengl.GL20.glBindAttribLocation(glProgram, 0, "aPos");
            org.lwjgl.opengl.GL20.glBindAttribLocation(glProgram, 1, "aColor");
            org.lwjgl.opengl.GL20.glBindAttribLocation(glProgram, 2, "aUv");
            org.lwjgl.opengl.GL20.glLinkProgram(glProgram);
            if (org.lwjgl.opengl.GL20.glGetProgrami(glProgram, org.lwjgl.opengl.GL20.GL_LINK_STATUS)
                    == org.lwjgl.opengl.GL11.GL_FALSE) {
                throw new IllegalStateException("link failed: "
                        + org.lwjgl.opengl.GL20.glGetProgramInfoLog(glProgram));
            }
            glUMvp = org.lwjgl.opengl.GL20.glGetUniformLocation(glProgram, "uMvp");
            glUTex = org.lwjgl.opengl.GL20.glGetUniformLocation(glProgram, "uTex");

            glVao = org.lwjgl.opengl.GL30.glGenVertexArrays();
            org.lwjgl.opengl.GL30.glBindVertexArray(glVao);
            glVbo = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, glVbo);
            org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER,
                    (long) MAX_QUADS * FLOATS_PER_QUAD * Float.BYTES,
                    org.lwjgl.opengl.GL15.GL_DYNAMIC_DRAW);
            // stride 36B：pos3 + color4 + uv2（与采集缓冲逐字节一致）
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(0);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 3, org.lwjgl.opengl.GL11.GL_FLOAT, false, FLOATS_PER_VERTEX * 4, 0);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(1);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(1, 4, org.lwjgl.opengl.GL11.GL_FLOAT, false, FLOATS_PER_VERTEX * 4, 3 * 4);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(2);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(2, 2, org.lwjgl.opengl.GL11.GL_FLOAT, false, FLOATS_PER_VERTEX * 4, 7 * 4);
            glEbo = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, glEbo);
            int[] idx = new int[MAX_QUADS * 6];
            for (int q = 0; q < MAX_QUADS; q++) {
                int v = q * 4, o = q * 6;
                idx[o] = v; idx[o+1] = v+1; idx[o+2] = v+2;
                idx[o+3] = v; idx[o+4] = v+2; idx[o+5] = v+3;
            }
            java.nio.IntBuffer ib = java.nio.ByteBuffer
                    .allocateDirect(idx.length * 4).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
            ib.put(idx).flip();
            org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, ib, org.lwjgl.opengl.GL15.GL_STATIC_DRAW);
            org.lwjgl.opengl.GL20.glDeleteShader(vs);
            org.lwjgl.opengl.GL20.glDeleteShader(fs);
            return true;
        } catch (Throwable t) {
            if (vs != 0) org.lwjgl.opengl.GL20.glDeleteShader(vs);
            if (fs != 0) org.lwjgl.opengl.GL20.glDeleteShader(fs);
            logFailure(t);
            return false;
        }
    }

    private static int compileShader(int type, String source) {
        int sh = org.lwjgl.opengl.GL20.glCreateShader(type);
        org.lwjgl.opengl.GL20.glShaderSource(sh, source);
        org.lwjgl.opengl.GL20.glCompileShader(sh);
        if (org.lwjgl.opengl.GL20.glGetShaderi(sh, org.lwjgl.opengl.GL20.GL_COMPILE_STATUS)
                == org.lwjgl.opengl.GL11.GL_FALSE) {
            throw new IllegalStateException("shader compile failed: "
                    + org.lwjgl.opengl.GL20.glGetShaderInfoLog(sh));
        }
        return sh;
    }
}

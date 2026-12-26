package com.muoniumplayer.compat.vulkan;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanConst;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import com.muoniumplayer.core.lyrics3d.HuiguangTrailCanvas;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.BlossomDraw;
import com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer.CanvasDraw;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import com.muoniumplayer.render.skija.SkijaTrailRenderer;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;

import java.nio.ByteOrder;
import java.util.Optional;

import static org.lwjgl.vulkan.VK10.*;

/** One slot per visible line. Tiled strokes produce straight alpha directly.
 * General Skia draws use a private premultiplied source and an ordered resolve. */
public final class VulkanLyricCanvas extends AbstractTexture {
    private static final Optional<org.joml.Vector4fc> CLEAR = Optional.of(new org.joml.Vector4f(0, 0, 0, 0));
    private static final RenderPipeline STRAIGHT = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("muonium", "lyric_straight"))
            .withVertexShader("core/screenquad")
            .withFragmentShader(Identifier.fromNamespaceAndPath("muonium", "core/lyric_straight"))
            .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withCull(false).build();

    private final SkijaVulkanLayer owner;
    private GpuTexture source;
    private GpuTextureView input;
    private BackendRenderTarget target;
    private Surface surface;
    private Surface blossomScratch;
    private Picture lastPicture, pendingPicture;
    private int lastWidth, lastHeight;
    private long lastFrame = -1;
    private boolean sourcePrepared;

    /** 随资源加载预编译。只登记管线描述，编译结果归当前客户端的管线缓存管理。 */
    public static RenderPipeline trailPipeline() {
        return TrailTiles.PIPELINE;
    }

    /** 一块一个 64 位笔画集合，按笔画序号从低到高混合。两块 std140 缓冲分别小于等于 16 KiB。 */
    static final class TrailTiles {
        private static final boolean ENABLED = !"false".equalsIgnoreCase(
                System.getProperty("muonium.lyrics3d.vulkanTiles"));
        private static final RenderPipeline PIPELINE = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("muonium", "lyric_trails"))
                .withVertexShader("core/screenquad")
                .withFragmentShader(Identifier.fromNamespaceAndPath("muonium", "core/lyric_trails"))
                .withBindGroupLayout(BindGroupLayout.builder()
                        .withUniform("Trails", UniformType.UNIFORM_BUFFER)
                        .withUniform("Tiles", UniformType.UNIFORM_BUFFER).build())
                .withColorTargetState(ColorTargetState.DEFAULT)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withCull(false).build();

        private final HuiguangTrailCanvas.TileGrid grid = new HuiguangTrailCanvas.TileGrid();

        boolean render(HuiguangTrailCanvas.Strokes strokes, GpuTextureView output) {
            var pipeline = RenderSystem.getCompiledPipelineNullable(PIPELINE);
            if (pipeline == null) return false;
            if (strokes == null) grid.emptyTile();
            else if (!grid.pack(strokes, true)) return false;
            var device = RenderSystem.getDevice();
            var commands = device.createCommandEncoder();
            var memory = commands.transientMemory();
            int alignment = device.getDeviceInfo().limits().minUniformOffsetAlignment();
            GpuBufferSlice data, tiles;
            try (var mapped = memory.allocateGpuMapped(HuiguangTrailCanvas.TileGrid.PATH_FLOATS * 4L, alignment, GpuBuffer.USAGE_UNIFORM)) {
                grid.writePaths(mapped.data().order(ByteOrder.nativeOrder()).asFloatBuffer());
                data = mapped.slice();
            }
            try (var mapped = memory.allocateGpuMapped(HuiguangTrailCanvas.TileGrid.MAX_TILES * 8L, alignment, GpuBuffer.USAGE_UNIFORM)) {
                grid.writeMasks(mapped.data().order(ByteOrder.nativeOrder()).asIntBuffer());
                tiles = mapped.slice();
            }
            try (var pass = commands.createRenderPass(() -> "Muonium layered trails", output, CLEAR)) {
                pass.setPipeline(pipeline);
                pass.setUniform("Trails", data);
                pass.setUniform("Tiles", tiles);
                pass.enableScissor(grid.left(), grid.top(), grid.width(), grid.height());
                pass.draw(3, 1, 0, 0);
            }
            return true;
        }
    }

    public VulkanLyricCanvas(int width, int height) {
        owner = SkijaVulkanLayer.current();
        if (owner == null) throw new IllegalStateException("No Vulkan window");
        var gpu = RenderSystem.getDevice();
        int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT
                | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST;
        try {
            texture = gpu.createTexture("Muonium lyric output", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            textureView = gpu.createTextureView(texture);
            sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        } catch (RuntimeException | LinkageError error) {
            close();
            throw error;
        }
    }

    /** 分块绘光只需要最终纹理。只有使用通用画笔或辉光时才创建第二张图和 Ganesh 表面。 */
    private void ensureSource() {
        if (surface != null) return;
        int width = texture.getWidth(0), height = texture.getHeight(0);
        var gpu = RenderSystem.getDevice();
        int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT
                | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST;
        try {
            source = gpu.createTexture("Muonium lyric strokes", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            input = gpu.createTextureView(source);
            target = BackendRenderTarget.makeVulkan(width, height, ((VulkanGpuTexture) source).vkImage(),
                    VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VulkanConst.toVk(source.getFormat()), VulkanConst.textureUsageToVk(usage, source.getFormat()), 1, 1);
            surface = Surface.wrapBackendRenderTarget(owner.context(), target, SurfaceOrigin.TOP_LEFT, ColorType.RGBA_8888, null);
            if (surface == null) throw new IllegalStateException("Cannot wrap Vulkan lyric texture");
        } catch (RuntimeException | LinkageError error) {
            closeSource();
            throw error;
        }
    }

    public boolean currentWindow() {
        return owner == SkijaVulkanLayer.current() && texture != null && !texture.isClosed();
    }

    /** 仅初始化新建源图。首次绘制和预热共用这条路径，不发布内容或占用当帧批次。 */
    public void prepareSource() {
        if (sourcePrepared || !currentWindow()) return;
        ensureSource();
        var encoder = owner.encoder();
        SkijaVulkanLayer.initializeCanvas(encoder, source);
        encoder.submit();
        sourcePrepared = true;
    }

    // One batch per window. Replay pictures immediately (their owners can close them
    // before endTrailBatch). Delay only submission, conversion and the optional atlas copy.
    static final class Batch {
        private final VulkanLyricCanvas[] pending = new VulkanLyricCanvas[8];
        private final GpuTexture[] sources = new GpuTexture[pending.length];
        private int count;
        private boolean active;
        private Throwable failure;
        private int warmupStep;
        private long warmupAfter;
        private TrailTiles tiles;
        private boolean tilesFailed;

        boolean renderTiles(HuiguangTrailCanvas.Strokes strokes, GpuTextureView output) {
            if (!TrailTiles.ENABLED || tilesFailed) return false;
            try {
                if (tiles == null) tiles = new TrailTiles();
                if (tiles.render(strokes, output)) return true;
                tilesFailed = true;
                System.err.println("[MuoniumPlayer/WorldLyrics] Vulkan 分块管线不可用，当前窗口使用 Skia");
            } catch (RuntimeException | LinkageError error) {
                tilesFailed = true;
                System.err.println("[MuoniumPlayer/WorldLyrics] Vulkan 分块绘制失败，当前窗口使用 Skia " + error);
            }
            return false;
        }

        void drain() {
            if (count == 0) return;
            int size = count;
            count = 0;
            try {
                var context = pending[0].owner.context();
                context.flush();
                if (!context.submit(false)) throw new IllegalStateException("Vulkan lyric submit failed");
                // render() drains before queuing the same canvas twice. All sources are
                // distinct, so their two layout transitions can bracket the whole group.
                var encoder = pending[0].owner.encoder();
                for (int i = 0; i < size; i++) sources[i] = pending[i].source;
                SkijaVulkanLayer.transitionCanvases(encoder, sources, size, false);
                try {
                    var commands = RenderSystem.getDevice().createCommandEncoder();
                    var pipeline = RenderSystem.getCompiledPipeline(STRAIGHT);
                    var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
                    for (int i = 0; i < size; i++) pending[i].resolve(commands, pipeline, nearest);
                } finally {
                    SkijaVulkanLayer.transitionCanvases(encoder, sources, size, true);
                }
            } catch (RuntimeException | LinkageError error) {
                if (active) failure = error;
                throw error;
            } finally {
                for (int i = 0; i < size; i++) {
                    pending[i].queued = false;
                    pending[i].pendingPicture = null;
                    pending[i].pendingInk = null;
                    pending[i].destination = null;
                    sources[i] = null;
                    pending[i] = null;
                }
            }
        }
    }

    private boolean queued;
    private int pendingWidth, pendingHeight, dstX, dstY;
    private GpuTexture destination;
    private HuiguangTrailCanvas.InkBounds pendingInk;

    public static void beginBatch() {
        var window = SkijaVulkanLayer.current();
        if (window != null) {
            window.lyricBatch.failure = null;
            window.lyricBatch.active = true;
        }
    }

    public static void endBatch() {
        var window = SkijaVulkanLayer.current();
        if (window == null) return;
        window.lyricBatch.active = false;
        window.lyricBatch.drain();
        if (window.lyricBatch.failure != null)
            throw new IllegalStateException("Earlier Vulkan conversion failed", window.lyricBatch.failure);
    }

    public boolean render(Picture picture, int width, int height) {
        return render(picture, null, null, width, height, null, 0, 0);
    }

    public boolean renderCanvas(CanvasDraw draw, int width, int height) {
        return render(null, null, draw, width, height, null, 0, 0);
    }

    /** 菜单期间只触发一次真实管线绑定。分块不可用时再逐步预热通用画笔。 */
    public static void prepareTrails(long now) {
        if (!SkijaVulkanLayer.lyricsReady()) return;
        var window = SkijaVulkanLayer.current();
        Batch batch = window.lyricBatch;
        if (batch.active || batch.count != 0 || batch.warmupStep >= 4
                || (batch.warmupStep != 0 && now < batch.warmupAfter)) return;
        batch.warmupAfter = now + 80_000_000L;
        try {
            switch (batch.warmupStep++) {
                case 0 -> {
                    if (TrailTiles.ENABLED && !batch.tilesFailed) {
                        VulkanLyricCanvas scratch = window.glowTarget(64, 64);
                        scratch.lastPicture = null;
                        if (batch.renderTiles(null, scratch.textureView)) {
                            batch.warmupStep = 4;
                            return;
                        }
                    }
                    RenderSystem.getCompiledPipeline(STRAIGHT);
                }
                case 1 -> window.glowTarget(64, 64).prepareSource();
                case 2 -> {
                    // 先只让 Ganesh 编译渐变和描边程序。
                    VulkanLyricCanvas scratch = window.glowTarget(64, 64);
                    scratch.prepareSource();
                    try (Picture sample = HuiguangTrailCanvas.prepareStroke()) {
                        SkijaTrailRenderer.replay(scratch.surface, sample, 64, 64);
                        window.context().flushAndSubmit(scratch.surface);
                    }
                }
                case 3 -> {
                    VulkanLyricCanvas scratch = window.glowTarget(64, 64);
                    try (Picture sample = HuiguangTrailCanvas.prepareStroke()) {
                        scratch.render(sample, 64, 64);
                    } finally {
                        scratch.lastPicture = null;
                    }
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            batch.warmupStep = 4;
            System.err.println("[MuoniumPlayer/WorldLyrics] Vulkan 拖尾预热失败，保留按需绘制 " + failure);
        }
    }

    public static boolean renderGlow(GpuTextGlow glow, GpuTexture destination, int x, int y) {
        if (!SkijaVulkanLayer.lyricsReady() || !GpuTextGlow.enabled()) return false;
        VulkanLyricCanvas scratch = SkijaVulkanLayer.current().glowTarget(glow.width(), glow.height());
        return scratch.render(null, glow, null, glow.width(), glow.height(), destination, x, y);
    }

    private boolean render(Picture picture, GpuTextGlow glow, CanvasDraw draw, int width, int height,
                           GpuTexture output, int x, int y) {
        if (!currentWindow() || !SkijaVulkanLayer.lyricsReady()) return false;
        if (picture != null && lastPicture == picture && width == lastWidth && height == lastHeight && !queued) return true;
        Batch batch = owner.lyricBatch;
        if (queued || batch.count == batch.pending.length) batch.drain();
        lastPicture = null;
        // MC 直接写入输出纹理。源图的布局、lastFrame 与 Ganesh 的待提交队列均不参与。
        if (draw instanceof HuiguangTrailCanvas.Strokes strokes && strokes.count() > 0
                && batch.renderTiles(strokes, textureView)) {
            lastWidth = width;
            lastHeight = height;
            batch.warmupStep = 4;
            return true;
        }
        // Same-frame reuse needs the preceding MC read and copy submitted before overwriting.
        if (!sourcePrepared) prepareSource();
        else if (lastFrame == owner.frame()) owner.encoder().submit();
        lastFrame = owner.frame();
        pendingInk = null;
        if (draw != null) {
            if (draw instanceof BlossomDraw) blossomScratch = BlossomDraw.primeMasks(surface, blossomScratch);
            if (draw instanceof HuiguangTrailCanvas.Strokes) batch.warmupStep = 4;
            pendingInk = SkijaTrailRenderer.drawCanvas(surface, draw, width, height);
        } else if (glow == null) {
            SkijaTrailRenderer.replay(surface, picture, width, height);
            pendingInk = HuiguangTrailCanvas.inkBounds(picture, width, height);
        } else glow.draw(owner.context(), surface);
        pendingWidth = width;
        pendingHeight = height;
        destination = output;
        dstX = x;
        dstY = y;
        queued = true;
        batch.pending[batch.count++] = this;
        pendingPicture = picture;
        if (!batch.active) batch.drain();
        return true;
    }

    private void resolve(CommandEncoder commands, CompiledRenderPipeline pipeline, GpuSampler nearest) {
        int width = pendingWidth, height = pendingHeight;
        // Linear filtering can read a texel beyond the active rectangle.
        // A moving crop must also erase last frame's pixels outside the new scissor.
        boolean clearEdges = pendingInk != null || lastWidth == 0 || width < lastWidth || height < lastHeight;
        try (var pass = commands.createRenderPass(() -> "Muonium lyric straight alpha", textureView,
                clearEdges ? CLEAR : Optional.empty())) {
            pass.setPipeline(pipeline);
            if (pendingInk == null) pass.enableScissor(0, 0, width, height);
            else pass.enableScissor(pendingInk.x(), pendingInk.y(), pendingInk.width(), pendingInk.height());
            pass.setUniform("InSampler", input, nearest);
            pass.draw(3, 1, 0, 0);
        }
        if (destination != null) {
            commands.copyTextureToTexture(texture, destination, 0, dstX, dstY, 0, 0, width, height);
        }
        lastPicture = pendingPicture;
        lastWidth = width;
        lastHeight = height;
    }

    @Override
    public void close() {
        if (queued) owner.lyricBatch.drain();
        lastPicture = null;
        closeSource();
        super.close();
    }

    private void closeSource() {
        sourcePrepared = false;
        if (blossomScratch != null) blossomScratch.close();
        blossomScratch = null;
        if (surface != null) surface.close();
        if (target != null) target.close();
        if (input != null) input.close();
        if (source != null) source.close();
        surface = null;
        target = null;
        input = null;
        source = null;
    }
}

package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFactor;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.muoniumplayer.render.skija.DeviceLyricBatch;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Optional;

/** The active RenderPearl subpass determines the pipeline format and must be queried after opening the pass. */
public final class LyricDevice extends DeviceLyricBatch<GpuTextureView, GpuBufferSlice, RenderPipeline> {
    public static final LyricDevice INSTANCE = new LyricDevice();
    private static final Optional<Vector4fc> CLEAR = Optional.of(new Vector4f(0, 0, 0, 0));

    private LyricDevice() {}

    @Override protected GpuTextureView create(ImageKind type, int w, int h) {
        var device = RenderSystem.getDevice();
        var format = switch (type) {
            case ALPHA -> GpuFormat.R8_UNORM;
            case HDR -> GpuFormat.RGBA16_FLOAT;
            default -> GpuFormat.RGBA8_UNORM;
        };
        int usage = GpuTexture.USAGE_TEXTURE_BINDING | (type == ImageKind.COLOR || type == ImageKind.ALPHA
                ? GpuTexture.USAGE_COPY_DST : GpuTexture.USAGE_RENDER_ATTACHMENT);
        var texture = device.createTexture("Muonium lyric layer", usage, format, w, h, 1, 1);
        try {
            return device.createTextureView(texture);
        } catch (RuntimeException | Error failure) {
            texture.close();
            throw failure;
        }
    }

    @Override protected void destroy(GpuTextureView image) {
        var texture = image.texture();
        try { image.close(); }
        finally { texture.close(); }
    }

    @Override protected void write(GpuTextureView image, int x, int y, int w, int h, ByteBuffer bytes) {
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(image.texture(), bytes, 0, 0, x, y, w, h);
    }

    @Override protected GpuTextureView viewOf(Object page) { return LyricGlyphAtlasBridge.view(page); }

    @Override protected GpuBufferSlice upload(ByteBuffer vertices) {
        return RenderSystem.getDevice().createCommandEncoder().transientMemory()
                .uploadGpu(vertices, 4, GpuBuffer.USAGE_VERTEX);
    }

    // The per-format layout still belongs to the active RenderPearl subpass.
    @Override protected boolean compactInk() { return true; }

    @Override protected RenderPipeline pipeline(Pass mode) {
        var images = BindGroupLayout.builder();
        for (int i = 0; i < mode.units(); i++) images.withUniform(NAMES[i], UniformType.COMBINED_IMAGE_SAMPLER);
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("muonium", "lyrics_" + mode.name().toLowerCase(Locale.ROOT)))
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withBindGroupLayout(images.build()).withCull(false);
        if (mode.mesh()) {
            var shader = Identifier.fromNamespaceAndPath("muonium", "core/lyric_batch");
            var format = VertexFormat.builder(0)
                    .addAttribute("Position", mode.plane() ? GpuFormat.RG32_FLOAT : GpuFormat.RGB32_FLOAT)
                    .addAttribute("Color", GpuFormat.RGBA8_UNORM)
                    .addAttribute("UV0", GpuFormat.RG16_UNORM)
                    .addAttribute("Material", GpuFormat.RGBA8_UINT).build();
            builder.withVertexShader(shader).withFragmentShader(shader)
                    .withVertexBinding(0, format).withPrimitiveTopology(PrimitiveTopology.QUADS);
            if (mode.plane()) builder.withShaderDefine("PLANE");
            if (mode == Pass.INK4 || mode == Pass.PLANE4) builder.withShaderDefine("LYRIC_FOUR_PAGES");
            if (mode == Pass.LINEAR) builder.withShaderDefine("LINEAR_LIGHT");
        } else {
            builder.withVertexShader("core/screentriangle")
                    .withFragmentShader(Identifier.fromNamespaceAndPath("muonium", "core/lyric_layer"))
                    .withShaderDefine(mode.name()).withPrimitiveTopology(PrimitiveTopology.TRIANGLES);
        }
        boolean layer = mode == Pass.LINEAR || mode == Pass.GROUP;
        BlendFunction blend = new BlendFunction(BlendFactor.ONE,
                mode == Pass.UP ? BlendFactor.ONE : BlendFactor.ONE_MINUS_SRC_ALPHA,
                layer ? BlendFactor.ONE : BlendFactor.ZERO, layer ? BlendFactor.ONE_MINUS_SRC_ALPHA : BlendFactor.ONE);
        return builder.withColorTargetState(new ColorTargetState(mode == Pass.DOWN ? Optional.empty() : Optional.of(blend),
                ColorTargetState.WRITE_ALL)).build();
    }

    @Override protected void submit(Pass mode, RenderPipeline pipeline, GpuTextureView target, GpuBufferSlice vertices,
                                    int first, int count, boolean clear, float[] uniforms) {
        var commands = RenderSystem.getDevice().createCommandEncoder();
        // DynamicGpuDataStorageMapped.lastData 保留矩阵引用用于去重。复写同一对象会让下一行命中上一行的切片。
        var matrix = RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f().set(uniforms));
        var indices = mode.mesh() ? RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS) : null;
        var index = indices == null ? null : indices.getBuffer((first + count) * 6);
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        try (var pass = commands.createRenderPass(() -> "Muonium lyric batch",
                LyricTexture.layout(target), target, clear ? CLEAR : Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            pass.setUniform("DynamicTransforms", matrix);
            for (int i = 0; i < mode.units(); i++) pass.setUniform(NAMES[i], sample(i), sampler);
            if (indices != null) {
                pass.setVertexBuffer(0, vertices);
                pass.setIndexBuffer(index, indices.type());
                pass.drawIndexed(count * 6, 1, first * 6, 0, 0);
            } else pass.draw(3, 1, 0, 0);
        }
    }
}

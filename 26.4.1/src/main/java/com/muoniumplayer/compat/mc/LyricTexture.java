package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** Render-thread owner. ExternalTextureProvider borrows the same handle across resource reloads. */
public abstract class LyricTexture implements AutoCloseable {
    private static final Map<Identifier, LyricTexture> LIVE = new HashMap<>();
    private static final Map<GpuFormat, RenderPassLayout> LAYOUTS = new HashMap<>();
    protected GpuTexture texture;
    protected GpuTextureView textureView;
    protected GpuSampler sampler;
    private NativeImage pixels;

    protected LyricTexture() {
        // Vulkan canvases allocate a render attachment and a separate Skia target.
    }

    protected LyricTexture(Supplier<String> label, NativeImage image) {
        try {
            sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            var resources = TextureResources.from2dImage(label, image, sampler);
            texture = resources.texture();
            textureView = resources.textureView();
            pixels = image;
        } catch (RuntimeException | Error failure) {
            image.close();
            throw failure;
        }
    }

    public static RenderPassLayout layout(GpuTextureView color) {
        return LAYOUTS.computeIfAbsent(color.texture().getFormat(),
                format -> RenderPassLayout.simple("Muonium color", format, 1));
    }

    static void register(Identifier id, LyricTexture image) {
        RenderSystem.assertOnRenderThread();
        try {
            var provider = new ExternalTextureProvider(new TextureResources(
                    image.texture, image.textureView, image.sampler));
            Minecraft.getInstance().getTextureManager().registerProvider(id, provider);
        } catch (RuntimeException | Error failure) {
            image.close();
            throw failure;
        }
        LyricTexture previous = LIVE.put(id, image);
        if (previous != null && previous != image) previous.close();
    }

    static void release(Identifier id) {
        RenderSystem.assertOnRenderThread();
        LyricTexture image = LIVE.remove(id);
        if (image == null) return;
        try {
            Minecraft.getInstance().getTextureManager().release(id);
        } finally {
            image.close();
        }
    }

    public static void closeAll() {
        for (Identifier id : LIVE.keySet().toArray(Identifier[]::new)) release(id);
        LAYOUTS.clear();
    }

    public final GpuTexture getTexture() { return texture; }
    protected final NativeImage getPixels() { return pixels; }

    @Override
    public void close() {
        if (textureView != null) textureView.close();
        if (texture != null) texture.close();
        if (pixels != null) pixels.close();
        textureView = null;
        texture = null;
        pixels = null;
    }
}

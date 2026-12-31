package com.muoniumplayer.compat.vulkan;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanConst;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaVulkanFrames;
import com.muoniumplayer.render.skija.GgtuFrame;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.GlassBackdrop;
import io.github.humbleui.skija.BackendTexture;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.VkImageInfo;
import io.github.humbleui.skija.VulkanAlloc;
import net.minecraft.client.Minecraft;
import org.lwjgl.vulkan.VkImageBlit;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorSpace;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VkImageMemoryBarrier;

import java.util.Optional;
import java.util.function.Consumer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * One MC-owned, single-sample RGBA8 image shared with Ganesh on the graphics queue.
 * Only for the final window blit, outside a render pass. Calling draw submits the
 * game's pending commands. Do not retain the canvas or use it as a transfer source.
 */
public final class SkijaVulkanLayer implements AutoCloseable {
    private static final String TAG = "[Muonium/Vulkan] ";
    private static final RenderPipeline BLEND = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("muonium", "vulkan_overlay"))
            .withVertexShader("core/screenquad")
            .withFragmentShader("core/blit_screen")
            .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();

    private final VulkanDevice device;
    private DirectContext context;
    private static final boolean ROTATE_HUD =
            Boolean.parseBoolean(System.getProperty("muonium.performance.rotateVulkanHud", "true"));
    private static final long MAX_EXTRA_PIXELS = 8L * 1024 * 1024;
    private Overlay front, spare;
    private boolean readyForSkia, rotationFailed;
    private int rotations;
    private GpuTexture backdrop;
    private Image backdropView;
    private boolean backdropFailed;

    private boolean attached, failed, logged;
    private static SkijaVulkanLayer current;
    private boolean lyricsFailed;
    final VulkanLyricCanvas.Batch lyricBatch = new VulkanLyricCanvas.Batch();
    private long presented;
    private long composedHud;
    private boolean reuseLogged;

    static SkijaVulkanLayer current() { return current; }
    DirectContext context() { return context; }
    VulkanCommandEncoder encoder() { return device.createCommandEncoder(); }
    long frame() { return presented; }
    public void afterPresent() {
        if (!GgtuFrame.handled()) windowPresented();
        presented++;
        com.muoniumplayer.render.skija.DxSession.afterSwap();
    }

    // This is called only after the game has submitted the previous swapchain blit, including
    // the barrier on the inactive image. Both submissions use the same graphics queue.
    void windowPresented() { readyForSkia = spare != null; }
    int rotations() { return rotations; }

    /** The first swapchain blit still owns attachment. Count one slot per real frame. */
    public static void beforeGeneration(GpuTextureView color) {
        SkijaVulkanLayer ui = current;
        if (ui == null || ui.failed) return;
        GgtuFrame.beforeGeneration(() -> {
            ui.renderUi(ui.encoder(), color);
            ui.afterPresent();
        });
    }

    // Alternate scratch slots for the two allowed glow bakes per frame. Keep thin rows
    // separate so a long line never inflates a square glyph target.
    private final VulkanLyricCanvas[] glow = new VulkanLyricCanvas[3];
    private long glowFrame = -1;
    private int glyphIndex;

    VulkanLyricCanvas glowTarget(int width, int height) {
        if (glowFrame != presented) {
            glowFrame = presented;
            glyphIndex = 0;
        }
        int slot = width > 2 * height ? 2 : (glyphIndex++ & 1);
        VulkanLyricCanvas old = glow[slot];
        int w = old == null ? 0 : old.getTexture().getWidth(0);
        int h = old == null ? 0 : old.getTexture().getHeight(0);
        if (width > w || height > h) {
            glow[slot] = new VulkanLyricCanvas(Math.max(w, (width + 63) & ~63),
                    Math.max(h, (height + 63) & ~63));
            if (old != null) old.close();
        }
        return glow[slot];
    }

    private void releaseGlow() {
        for (int i = 0; i < glow.length; i++) {
            if (glow[i] != null) glow[i].close();
            glow[i] = null;
        }
        glowFrame = -1;
    }

    public static boolean canPresentLyrics() {
        return current != null && !current.failed;
    }

    public static boolean lyricsReady() {
        return canPresentLyrics() && !current.lyricsFailed
                && com.muoniumplayer.render.skija.SkijaTrailRenderer.canReplayPicture();
    }

    public static void disableLyricCanvas(Throwable failure) {
        if (current == null || current.lyricsFailed) return;
        current.lyricsFailed = true;
        System.err.println(TAG + "World lyric GPU canvas disabled for this window: " + failure);
    }

    public SkijaVulkanLayer(VulkanDevice device) {
        this.device = device;
    }

    /** Runs before the game's swapchain blit. The first call attaches the context for UI extraction. */
    public void renderUi(VulkanCommandEncoder encoder, GpuTextureView color) {
        if (failed) return;
        try {
            if (!attached) {
                if (!SkijaHost.prepareVulkan()) return;
                init();
                SkijaHost.attachVulkan(context);
                attached = true;
                current = this;
            }
            if (glowFrame >= 0 && presented - glowFrame > 600) releaseGlow();
            com.muoniumplayer.compat.mc.WorldBillboard.releaseIdleVulkanCanvases();
            SkijaHost.offerIndependentVulkan(color.getWidth(0), color.getHeight(0));
            if (!SkijaHost.hasVulkanFrame()) {
                composedHud = 0;
                // A glass-only HUD can request its first backdrop without producing any pixels yet.
                if (SkijaHost.needsBaseCapture()) captureIfAvailable(encoder, color, false);
                com.muoniumplayer.compat.mc.WorldLyricsHudDraw.presentVulkan(color);
                return;
            }
            // drawVulkanFrame consumes the pending tasks. Snapshot demand before that happens.
            boolean needsBase = SkijaHost.needsBaseCapture();
            long hud = SkijaHost.vulkanHudKey();
            // A hit leaves the layer in GENERAL. MC still captures the clean scene, presents
            // world lyrics and blends the overlay into this frame's new color target.
            boolean redraw = hud == 0 || composedHud != hud || !matches(color.getWidth(0), color.getHeight(0));
            if (redraw) {
                drawLayer(encoder, color, SkijaHost::drawVulkanFrame, hud != 0 && !needsBase && !GgtuFrame.handled());
                composedHud = hud;
            } else if (!reuseLogged && Boolean.getBoolean("muonium.debug.glass")) {
                reuseLogged = true;
                System.out.println(TAG + "Reusing composed HUD layer");
            }
            // A due capture can carry the layer return in the same command buffer.
            // The queue boundary before Ganesh and both dependency scopes remain intact.
            boolean queued = needsBase && captureIfAvailable(encoder, color, redraw);
            if (redraw && !queued) transition(encoder, front.texture, null, 1, false, false);
            com.muoniumplayer.compat.mc.WorldLyricsHudDraw.presentVulkan(color);
            composite(color);
            if (!logged) {
                logged = true;
                System.out.println(TAG + "UI composite complete");
            }
        } catch (RuntimeException | LinkageError failure) {
            failed = true;
            SkijaHost.suspendVulkan(failure);
        } finally {
            SkijaHost.discardVulkanFrame();
        }
    }

    private boolean captureIfAvailable(VulkanCommandEncoder encoder, GpuTextureView color, boolean returnLayer) {
        if (backdropFailed) return false;
        boolean queued = false;
        try {
            boolean screen = Minecraft.getInstance().gui.screen() != null;
            queued = captureBackdrop(encoder, color, screen, returnLayer);
            if (queued) GlassBackdrop.publishExternalCapture(backdropView, backdrop.getWidth(0), backdrop.getHeight(0), screen);
        } catch (RuntimeException | LinkageError error) {
            backdropFailed = true;
            System.err.println(TAG + "Vulkan glass disabled: " + error);
            releaseBackdrop();
        }
        return queued;
    }

    private void init() {
        var vk = device.vkDevice();
        var physical = vk.getPhysicalDevice();
        var instance = physical.getInstance();
        var queue = device.graphicsQueue();
        long instanceProc = VK.getFunctionProvider().getFunctionAddress("vkGetInstanceProcAddr");
        long deviceProc = vk.getCapabilities().vkGetDeviceProcAddr;
        if (instanceProc == 0 || deviceProc == 0) throw new IllegalStateException("Missing Vulkan proc address");
        context = DirectContext.makeVulkan(instance.address(), physical.address(), vk.address(),
                queue.vkQueue().address(), queue.queueFamilyIndex(), instanceProc, deviceProc,
                vk.getCapabilities().apiVersion);
        System.out.println(TAG + "Skia context ready, graphics family=" + queue.queueFamilyIndex());
    }

    /** One owned texture and the views borrowing it, released in reverse creation order. */
    private static final class Overlay implements AutoCloseable {
        final GpuTexture texture;
        final GpuTextureView view;
        final BackendRenderTarget target;
        final Surface surface;

        Overlay(DirectContext context, int w, int h) {
            var gpu = RenderSystem.getDevice();
            texture = gpu.createTexture("Muonium Vulkan overlay", GpuTexture.USAGE_RENDER_ATTACHMENT
                    | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST,
                    GpuFormat.RGBA8_UNORM, w, h, 1, 1);
            try {
                view = gpu.createTextureView(texture);
                try {
                    target = BackendRenderTarget.makeVulkan(w, h, ((VulkanGpuTexture) texture).vkImage(),
                            VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                            VulkanConst.toVk(texture.getFormat()),
                            VulkanConst.textureUsageToVk(texture.usage(), texture.getFormat()), 1, 1);
                    try {
                        surface = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.TOP_LEFT,
                                ColorType.RGBA_8888, ColorSpace.getSRGB());
                        if (surface == null) throw new IllegalStateException("Vulkan overlay unavailable");
                    } catch (RuntimeException | Error failure) {
                        target.close();
                        throw failure;
                    }
                } catch (RuntimeException | Error failure) {
                    view.close();
                    throw failure;
                }
            } catch (RuntimeException | Error failure) {
                texture.close();
                throw failure;
            }
        }

        @Override public void close() {
            surface.close();
            target.close();
            view.close();
            texture.close();
        }
    }

    private boolean matches(int w, int h) {
        return front != null && front.surface.getWidth() == w && front.surface.getHeight() == h;
    }

    private void resize(int w, int h) {
        releaseLayer();
        front = new Overlay(context, w, h);
        System.out.println(TAG + "MC texture wrapped " + w + "x" + h);
    }

    void draw(VulkanCommandEncoder encoder, GpuTextureView color, Consumer<Canvas> draw) {
        drawLayer(encoder, color, draw, true);
        transition(encoder, front.texture, null, 1, false, false);
    }

    private void drawLayer(VulkanCommandEncoder encoder, GpuTextureView color, Consumer<Canvas> draw,
                           boolean standaloneHud) {
        RenderSystem.assertOnRenderThread();
        int w = color.getWidth(0), h = color.getHeight(0);
        if (color.texture().getFormat() != GpuFormat.RGBA8_UNORM)
            throw new IllegalStateException("Unexpected main color format " + color.texture().getFormat());
        // The diagnostic probe runs without attaching the production UI host.
        if (context == null) {
            if (!SkijaNatives.ensureLoaded()) throw new IllegalStateException(SkijaNatives.failure());
            init();
        }
        boolean fresh = !matches(w, h);
        if (fresh) resize(w, h);

        // A normal HUD has no dependency on this frame's world color. Paint into the image
        // prepared by the previous submit. Queue the previous image's return on this frame
        // without flushing the game in the middle of the blit. A cache hit touches neither.
        boolean rotate = standaloneHud && ROTATE_HUD && !rotationFailed && (long) w * h <= MAX_EXTRA_PIXELS;
        if (rotate && readyForSkia && spare != null) {
            Overlay old = front;
            front = spare;
            spare = old;
            readyForSkia = false;
            transition(encoder, spare.texture, null, 1, true, false);
            rotations++;
        } else {
            if (rotate && spare == null) {
                try {
                    spare = new Overlay(context, w, h);
                } catch (RuntimeException failure) {
                    rotationFailed = true;
                    System.err.println(TAG + "Keeping single overlay texture: " + failure);
                }
                if (spare != null) transition(encoder, spare.texture, null, 1, true, true);
            }
            // First use, repeated writes before present, screen, live capture and GGTU still
            // consume all preceding game commands before giving Ganesh the same image back.
            transition(encoder, front.texture, null, 1, true, fresh);
            encoder.submit();
        }
        SkijaVulkanFrames.submit(context, front.surface, draw);
    }

    void composite(GpuTextureView color) {
        GpuTextureView view = front.view;
        var gpu = RenderSystem.getDevice();
        var pipeline = RenderSystem.getCompiledPipeline(BLEND);
        try (var pass = gpu.createCommandEncoder().createRenderPass(() -> "Muonium Vulkan composite", color, Optional.empty())) {
            pass.setPipeline(pipeline);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("InSampler", view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            var regions = SkijaHost.vulkanRegions();
            int count = composedHud == 0 ? 0 : regions.size(color.getWidth(0), color.getHeight(0));
            if (count == 0) {
                pass.draw(3, 1, 0, 0);
            } else {
                // Window blit flips the game image. Convert once from top-left HUD pixels.
                for (int i = 0; i < count; i++) {
                    pass.enableScissor(regions.x(i), regions.bottomUpY(i), regions.width(i), regions.height(i));
                    pass.draw(3, 1, 0, 0);
                }
            }
        }
    }

    // Ganesh sees only COLOR_ATTACHMENT_OPTIMAL. MC keeps its images in GENERAL between passes.
    static void initializeCanvas(VulkanCommandEncoder encoder, GpuTexture source) {
        transition(encoder, source, null, 1, true, true);
    }

    static void transitionCanvases(VulkanCommandEncoder encoder, GpuTexture[] sources, int count, boolean toSkia) {
        transition(encoder, null, sources, count, toSkia, false);
    }

    private static void transition(VulkanCommandEncoder encoder, GpuTexture single, GpuTexture[] sources,
                                   int count, boolean toSkia, boolean fresh) {
        try (var stack = MemoryStack.stackPush()) {
            var commands = encoder.allocateAndBeginTransientCommandBuffer();
            recordTransition(stack, commands, single, sources, count, toSkia, fresh);
            if (vkEndCommandBuffer(commands) != VK_SUCCESS) throw new IllegalStateException("Barrier recording failed");
            encoder.execute(commands);
        }
    }

    private static void recordTransition(MemoryStack stack, org.lwjgl.vulkan.VkCommandBuffer commands,
                                         GpuTexture single, GpuTexture[] sources, int count, boolean toSkia, boolean fresh) {
        // Only our two fullscreen fragment shaders sample these private images in MC.
        // Initialization and Ganesh may use transfer or other stages. Keep their full scope.
        int mcStage = fresh ? VK_PIPELINE_STAGE_ALL_COMMANDS_BIT : VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
        int allAccess = VK_ACCESS_MEMORY_WRITE_BIT | VK_ACCESS_MEMORY_READ_BIT;
        int mcAccess = fresh ? allAccess : VK_ACCESS_SHADER_READ_BIT;
        var barriers = VkImageMemoryBarrier.calloc(count, stack);
        for (int i = 0; i < count; i++) {
            var texture = sources == null ? single : sources[i];
            var barrier = barriers.get(i).sType$Default()
                    .oldLayout(toSkia ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .newLayout(toSkia ? VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL : VK_IMAGE_LAYOUT_GENERAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .srcAccessMask(toSkia ? mcAccess : allAccess)
                    .dstAccessMask(toSkia ? allAccess : mcAccess)
                    .image(((VulkanGpuTexture) texture).vkImage());
            barrier.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
        }
        vkCmdPipelineBarrier(commands, toSkia ? mcStage : VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                toSkia ? VK_PIPELINE_STAGE_ALL_COMMANDS_BIT : mcStage,
                0, null, null, barriers);
    }

    private void releaseLayer() {
        composedHud = 0;
        readyForSkia = false;
        if (front == null) return;
        // Only drain on resize/teardown. A Skia surface must not outlive its borrowed VkImage.
        if (vkQueueWaitIdle(device.graphicsQueue().vkQueue()) != VK_SUCCESS)
            throw new IllegalStateException("Vulkan queue drain failed");
        if (spare != null) spare.close();
        front.close();
        spare = front = null;
    }

    // Copy the clean scene after Skia has consumed the previous capture, before blending the UI.
    // Use the same queue throughout. The borrowed image is always shader-readable when Skia runs.
    private boolean captureBackdrop(VulkanCommandEncoder encoder, GpuTextureView color,
                                    boolean screen, boolean returnLayer) {
        int w = color.getWidth(0), h = color.getHeight(0);
        int scale = GlassBackdrop.externalCaptureScale(w, h, screen);
        if (scale == 0) return false;
        int bw = Math.max(1, w / scale), bh = Math.max(1, h / scale);
        if (backdrop == null || backdrop.getWidth(0) != bw || backdrop.getHeight(0) != bh) {
            releaseBackdrop();
            backdrop = RenderSystem.getDevice().createTexture("Muonium background",
                    GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.RGBA8_UNORM, bw, bh, 1, 1);
        }
        long src = ((VulkanGpuTexture) color.texture()).vkImage();
        long dst = ((VulkanGpuTexture) backdrop).vkImage();
        boolean fresh = backdropView == null;
        if (fresh) {
            var info = new VkImageInfo(dst, new VulkanAlloc(), VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VulkanConst.toVk(backdrop.getFormat()),
                    VulkanConst.textureUsageToVk(backdrop.usage(), backdrop.getFormat()), 1, 1);
            try (var texture = BackendTexture.makeVulkan(bw, bh, info)) {
                backdropView = Image.borrowTextureFrom(context, texture, SurfaceOrigin.TOP_LEFT,
                        ColorType.RGBA_8888, ColorAlphaType.OPAQUE, ColorSpace.getSRGB(), null);
            }
            System.out.println(TAG + "Glass background " + bw + "x" + bh);
        }
        try (var stack = MemoryStack.stackPush()) {
            var commands = encoder.allocateAndBeginTransientCommandBuffer();
            if (returnLayer) recordTransition(stack, commands, front.texture, null, 1, false, false);
            var barriers = VkImageMemoryBarrier.calloc(2, stack);
            var source = barriers.get(0);
            var destination = barriers.get(1);
            for (var b : barriers) {
                b.sType$Default().srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
                b.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
            }
            source.image(src).oldLayout(VK_IMAGE_LAYOUT_GENERAL).newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT).dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
            destination.image(dst).oldLayout(fresh ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT).dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
            vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, null, null, barriers);
            var region = VkImageBlit.calloc(1, stack);
            region.srcSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
            region.dstSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
            region.srcOffsets(0).set(0, h, 0);
            region.srcOffsets(1).set(w, 0, 1);
            region.dstOffsets(1).set(bw, bh, 1);
            vkCmdBlitImage(commands, src, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dst,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, VK_FILTER_LINEAR);
            source.oldLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL).newLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT).dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT);
            destination.oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                    0, null, null, barriers);
            if (vkEndCommandBuffer(commands) != VK_SUCCESS) throw new IllegalStateException("Background recording failed");
            encoder.execute(commands);
        }
        return true;
    }

    private void releaseBackdrop() {
        if (backdrop == null) return;
        if (vkQueueWaitIdle(device.graphicsQueue().vkQueue()) != VK_SUCCESS)
            throw new IllegalStateException("Background queue drain failed");
        if (backdropView != null && GlassBackdrop.image() != backdropView) backdropView.close();
        GlassBackdrop.releaseExternalCapture();
        backdropView = null;
        backdrop.close();
        backdrop = null;
    }

    @Override
    public void close() {
        releaseGlow();
        if (current == this) {
            current = null;
            com.muoniumplayer.compat.mc.WorldBillboard.releaseVulkanCanvases();
        }
        releaseBackdrop();
        releaseLayer();
        if (attached) {
            SkijaHost.shutdown();
            attached = false;
        }
        if (context != null) context.close();
        context = null;
    }
}

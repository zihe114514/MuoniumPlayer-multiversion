package com.muoniumplayer.compat.vulkan;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.muoniumplayer.render.skija.SkijaVulkanFrames;
import net.minecraft.client.Minecraft;

import static com.muoniumplayer.render.skija.SkijaVulkanFrames.ROW_BYTES;

/** Opt-in, bounded test. Readbacks are diagnostic only, never the transport for the overlay. */
public final class VulkanProbe implements AutoCloseable {
    private static final int FRAMES = 120;
    private static final String TAG = "[Muonium/VulkanProbe] ";
    private static final boolean RESIZE = Boolean.getBoolean("muonium.vulkan.probe.resize");
    private final SkijaVulkanLayer layer;
    private int submitted, presented, checked, mismatches, firstWidth, firstHeight;
    private boolean resized, awaitingPresent, finished;

    public VulkanProbe(VulkanDevice device) {
        layer = new SkijaVulkanLayer(device);
    }

    public void frame(VulkanCommandEncoder encoder, GpuTextureView color) {
        if (finished) return;
        // The loading screen can present all 120 frames while resource workers still
        // compile Vulkan pipelines. Never auto-stop the device during that first reload.
        if (submitted == 0 && !Minecraft.getInstance().isGameLoadFinished()) return;
        if (submitted == FRAMES) {
            if (checked == FRAMES) {
                finished = true;
                close();
                boolean pass = mismatches == 0 && presented == FRAMES && (!RESIZE || resized);
                System.out.println(TAG + (pass ? "PASS" : "FAIL") + " checked=" + checked
                        + " mismatches=" + mismatches + " presented=" + presented + " resized=" + resized);
                if (Boolean.getBoolean("muonium.vulkan.probe.exit")) Minecraft.getInstance().stop();
            }
            return;
        }
        int w = color.getWidth(0), h = color.getHeight(0);
        if (w < 64 || h < 64 || RenderSystem.getGlobalSettingsUniform() == null) return;
        if (submitted == 0) {
            firstWidth = w;
            firstHeight = h;
        } else if (w != firstWidth || h != firstHeight) {
            resized = true;
        }

        int frame = ++submitted;
        int marker = SkijaVulkanFrames.marker(frame);
        layer.draw(encoder, color, canvas -> SkijaVulkanFrames.drawMarker(canvas, marker));

        var readback = RenderSystem.getDevice().createBuffer(() -> "Probe pixels",
                GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, ROW_BYTES * 2L);
        // Window row y comes from row h - 1 - y in MC's bottom-up main render target.
        int row = h - 1 - SkijaVulkanFrames.PROBE_Y;
        encoder.copyTextureToBuffer(color.texture(), readback, 0, 0, 8, row, 48, 1);
        layer.composite(color);
        encoder.copyTextureToBuffer(color.texture(), readback, ROW_BYTES, 0, 8, row, 48, 1);
        RenderSystem.queueFencedTask(() -> verify(readback, frame, marker));
        awaitingPresent = true;
    }

    public void afterPresent() {
        if (!awaitingPresent) return;
        awaitingPresent = false;
        if (++presented == FRAMES / 2 && RESIZE) {
            Minecraft.getInstance().getWindow().setWindowed(firstWidth == 960 ? 800 : 960, 540);
        }
    }

    private void verify(GpuBuffer buffer, int frame, int marker) {
        try (buffer; var mapped = buffer.map(true, false)) {
            mismatches += SkijaVulkanFrames.verify(mapped.data(), frame, marker);
            checked++;
        }
    }

    @Override
    public void close() {
        layer.close();
    }
}

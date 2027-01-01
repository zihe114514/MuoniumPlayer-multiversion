package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.skija.SkijaVulkanFrames;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.types.Rect;
import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.host.WindowDiagnostics;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

/** Opt-in diagnostic only. Two tiny before/after samples never transport UI pixels. */
final class DxProbe {
    private static final boolean RESIZE = Boolean.getBoolean("muonium.dx12.probe.resize");
    private static final int ROW = SkijaVulkanFrames.ROW_BYTES;
    private final ByteBuffer pixels = ByteBuffer.allocateDirect(ROW * 2);
    private int requested, checked, mismatches, swaps, initialWidth, attempts;
    private boolean submitted, awaitingSwap, resized, finished;
    private DxWorker generation;

    void draw(DxWorker worker, GlExchange exchange, int destination) {
        if (finished || worker.width < 64 || worker.height < 64) return;
        if (worker != generation) {
            generation = worker;
            submitted = false;
        }
        if (initialWidth == 0) initialWidth = worker.width;
        if (worker.width != initialWidth) resized = true;
        if (RESIZE && checked >= 60 && !resized) return;
        if (!submitted) {
            requested++;
            try (var recorder = new PictureRecorder()) {
                var canvas = recorder.beginRecording(Rect.makeWH(worker.width, worker.height));
                SkijaVulkanFrames.drawMarker(canvas, SkijaVulkanFrames.marker(requested));
                worker.send(recorder.finishRecordingAsPicture(), requested);
            }
            submitted = true;
        }
        if (GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING) != 0
                || GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS) != 0 || GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS) != 0)
            throw new IllegalStateException("Unsafe pixel pack state in DX12 probe");
        int readFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, destination);
        try {
            int y = worker.height - 1 - SkijaVulkanFrames.PROBE_Y;
            read(y, 0);
            long displayed = exchange.present(requested, destination);
            if (displayed == 0) return;
            read(y, ROW);
            if (displayed != requested || GL11.glGetError() != GL11.GL_NO_ERROR)
                throw new IllegalStateException("Bad probe revision or readback");
            mismatches += SkijaVulkanFrames.verify(pixels, requested, SkijaVulkanFrames.marker(requested));
            checked++;
            submitted = false;
            awaitingSwap = true;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
        }
    }

    private void read(int y, int offset) {
        pixels.position(offset);
        GL11.glReadPixels(8, y, 48, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
    }

    private static WindowDiagnostics window() {
        if (OpenAPI.getInstance() instanceof WindowDiagnostics commands) return commands;
        throw new IllegalStateException("The current host does not own a probe window");
    }

    void presented(boolean failed) {
        if (finished) return;
        if (awaitingSwap) {
            awaitingSwap = false;
            if (++swaps == 60 && RESIZE)
                window().resizeProbeWindow(initialWidth == 960 ? 800 : 960, 540);
        }
        if (!failed && ++attempts < 5000 && checked < 120) return;
        finished = true;
        boolean pass = !failed && checked == 120 && swaps == 120 && mismatches == 0 && (!RESIZE || resized);
        System.out.println("[Muonium/DX12Probe] " + (pass ? "PASS" : "FAIL") + " checked=" + checked
                + " mismatches=" + mismatches + " swaps=" + swaps + " resized=" + resized);
        if (Boolean.getBoolean("muonium.dx12.probe.exit")) window().closeProbeWindow();
    }
}

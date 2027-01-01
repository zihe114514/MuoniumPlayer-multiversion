package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.d3d12.D3DDevice;
import com.muoniumplayer.render.d3d12.FrameRing;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.DirectContext;

import java.nio.file.Path;

/**
 * Skia renders on a private Vulkan queue. DXGI owns presentation only. Each
 * imported image follows exactly one swap-chain slot and two GPU timelines.
 * No game device, game queue or LWJGL Vulkan module is needed.
 */
final class VulkanOutput implements AutoCloseable {
    private final long adapter;
    private final D3DDevice shared;
    private final long[] vk;
    private final long[] returned = new long[FrameRing.SIZE];
    private boolean closed;

    VulkanOutput(Path dll, int width, int height, long preferred) {
        D3DDevice.requireVulkan(dll);
        long[] selected = prepare(preferred, width, height);
        adapter = selected[1];
        D3DDevice images = null;
        try {
            images = new D3DDevice(dll, adapter, width, height);
            D3DDevice.Exports handles = images.exports();
            vk = bind(selected[0], width, height, new long[]{handles.ready(), handles.returned(),
                    handles.first(), handles.second(), handles.third()});
            shared = images;
        } catch (RuntimeException | Error failure) {
            destroy(selected[0]);
            if (images != null) images.close();
            throw failure;
        }
    }

    long adapter() { return adapter; }

    DirectContext context(D3DDevice display) {
        if (display.compositionAdapter() != adapter) throw new IllegalStateException("Vulkan/DXGI adapter LUID mismatch");
        return DirectContext.makeVulkan(vk[1], vk[2], vk[3], vk[4], (int)vk[5], vk[6], vk[7], (int)vk[8]);
    }

    BackendRenderTarget target(int index, int width, int height) {
        return BackendRenderTarget.makeVulkan(width, height, vk[13 + index],
                (int)vk[9], (int)vk[10], (int)vk[11], (int)vk[12], 1, 1);
    }

    void acquire(int index) {
        transfer(vk[0], index, true, returned[index]);
    }

    void copy(D3DDevice display, int index) {
        long written = transfer(vk[0], index, false, 0);
        returned[index] = display.copyFromVulkan(index, shared, written);
    }

    void retire() { drain(vk[0]); }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try { destroy(vk[0]); }
        finally { shared.close(); }
    }

    private static native long[] prepare(long preferred, int width, int height);
    private static native long[] bind(long pointer, int width, int height, long[] handles);
    private static native long transfer(long pointer, int index, boolean acquire, long value);
    private static native void drain(long pointer);
    private static native void destroy(long pointer);
}

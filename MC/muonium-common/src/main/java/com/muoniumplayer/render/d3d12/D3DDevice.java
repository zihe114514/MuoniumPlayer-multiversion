package com.muoniumplayer.render.d3d12;

import java.nio.file.Path;

/**
 * Win64 JNI owner for one size generation. All calls except reading the immutable
 * export descriptor belong to the producer. A COM address is never an NT handle.
 */
public final class D3DDevice implements AutoCloseable {
    private static final int VULKAN_ABI = 4;
    private static final int IMMEDIATE_ABI = 5;
    public record Exports(long ready, long returned, long first, long second, long third) {
        public long texture(int index) {
            return switch (index) {
                case 0 -> first;
                case 1 -> second;
                case 2 -> third;
                default -> throw new IndexOutOfBoundsException(index);
            };
        }
    }

    private final Thread owner = Thread.currentThread();
    private final long[] pointers;
    private final int abi;
    private final Exports exports;
    private boolean drained, closed;

    public D3DDevice(Path dll, long luid, int width, int height) {
        this(dll, luid, width, height, false, 0);
    }

    public static D3DDevice composition(Path dll, long hwnd, int width, int height) {
        return composition(dll, hwnd, width, height, 0);
    }

    public static D3DDevice composition(Path dll, long hwnd, int width, int height, long preferred) {
        return new D3DDevice(dll, hwnd, width, height, true, preferred);
    }

    private D3DDevice(Path dll, long source, int width, int height, boolean compose, long preferred) {
        if (width < 1 || height < 1 || width > 16384 || height > 16384 || source == 0)
            throw new IllegalArgumentException("Invalid D3D12 dimensions, adapter or window");
        abi = load(dll);
        if (abi < (compose ? 3 : 2) || abi > IMMEDIATE_ABI) throw new IllegalStateException("DX12 native ABI mismatch: " + abi);
        pointers = compose ? createComposition(source, width, height, preferred) : create(source, width, height);
        exports = compose ? null : new Exports(pointers[5], pointers[6], pointers[8], pointers[10], pointers[12]);
    }

    private long handle() {
        if (closed || drained || Thread.currentThread() != owner) throw new IllegalStateException("Invalid D3D12 owner");
        return pointers[0];
    }

    public long adapter() { handle(); return pointers[1]; }
    public long device() { handle(); return pointers[2]; }
    public long queue() { handle(); return pointers[3]; }
    public int format() { return (int) pointers[4]; }
    public long resource(int index) {
        handle();
        return pointers[7 + 2 * java.util.Objects.checkIndex(index, FrameRing.SIZE)];
    }
    public Exports exports() {
        if (exports == null) throw new IllegalStateException("Composition buffers cannot be shared");
        return exports;
    }
    private long compositionHandle() {
        if (exports != null) throw new IllegalStateException("No swap chain");
        return handle();
    }
    public int nextBuffer() { return nextBuffer(compositionHandle()); }
    public void present(int index) { presentBuffer(compositionHandle(), index); }
    public void present(int index, boolean unlimited) {
        if (unlimited && abi >= IMMEDIATE_ABI) presentImmediate(compositionHandle(), index);
        else present(index);
    }
    public long compositionAdapter() { compositionHandle(); return pointers[5]; }
    public String compositionGpu() {
        long pointer = compositionHandle();
        return abi >= VULKAN_ABI ? describeAdapter(pointer) : null;
    }

    private static int load(Path dll) {
        if (!dll.isAbsolute()) throw new IllegalArgumentException("Use an absolute path to the DX12 DLL");
        System.load(dll.toString());
        return abiVersion();
    }

    public static void requireVulkan(Path dll) {
        int version = load(dll);
        if (version < VULKAN_ABI || version > IMMEDIATE_ABI) throw new IllegalStateException("Vulkan native ABI mismatch");
    }

    public long copyFromVulkan(int index, D3DDevice source, long value) {
        return copyVulkan(compositionHandle(), index, source.sharedHandle(), value);
    }

    /** Single-owner token, moved from the window to the presentation thread via its mailbox. */
    public static final class Layer implements AutoCloseable {
        private final FrameRing ring;
        private final FrameRing.Slot slot;
        private long pointer, lastCopy;

        private Layer(FrameRing ring, FrameRing.Slot slot) {
            this.ring = ring;
            this.slot = slot;
        }

        @Override public void close() {
            if (pointer == 0) return;
            dropLayer(pointer);
            pointer = 0;
            ring.releaseLayer(slot, lastCopy);
        }
    }

    public long completedLayers() { return layerCompleted(sharedHandle()); }

    public Layer publishLayer(FrameRing ring) {
        FrameRing.Slot slot = ring.take();
        if (slot == null) throw new IllegalStateException("No completed UI layer");
        try {
            Layer layer = new Layer(ring, slot);
            layer.pointer = exportLayer(sharedHandle(), slot.index());
            return layer;
        } catch (RuntimeException | Error failure) {
            ring.releaseLayer(slot, 0);
            throw failure;
        }
    }

    public void copy(int index, Layer layer) {
        if (layer.pointer == 0) throw new IllegalStateException("Released UI layer");
        layer.lastCopy = copyLayer(compositionHandle(), index, layer.pointer);
    }
    public long written() { return completed(handle(), false); }
    private long sharedHandle() {
        exports();
        return handle();
    }
    public long returned() { return completed(sharedHandle(), true); }
    public void acquire(FrameRing.Slot slot) { begin(sharedHandle(), slot.index(), slot.returnValue()); }

    /** GL just wrote the opaque base into this free output. Queue ownership after that write. */
    public void acquireWindow(FrameRing.Slot slot, long copied) {
        if (copied <= slot.returnValue()) throw new IllegalArgumentException("Missing scene copy fence");
        begin(sharedHandle(), slot.index(), copied);
    }
    public long signal(FrameRing.Slot slot) { return end(sharedHandle(), slot.index()); }
    public record Input(int slot, long resource, long shared) {}
    public Input createInput(int index, int w, int h) {
        int slot = FrameRing.SIZE + java.util.Objects.checkIndex(index, 16);
        long[] pair = input(sharedHandle(), slot, w, h);
        return new Input(slot, pair[0], pair[1]);
    }
    public void acquire(Input image, long returned) { begin(sharedHandle(), image.slot, returned); }
    public long signal(Input image) { return end(sharedHandle(), image.slot); }
    public void releaseInput(Input image) { input(sharedHandle(), image.slot, 0, 0); }
    /** Drain while Skija still owns the wrapped targets. Only called by the retiring owner. */
    public void retire(long lastReturn) {
        long pointer = handle();
        drained = true;
        drain(pointer, exports == null ? 0 : lastReturn);
    }

    @Override public void close() {
        if (closed) return;
        if (Thread.currentThread() != owner) throw new IllegalStateException("Invalid D3D12 owner");
        try {
            if (!drained) retire(0);
        } finally {
            closed = true;
            destroy(pointers[0]);
        }
    }

    private static native int abiVersion();
    private static native String describeAdapter(long pointer);
    private static native long[] createComposition(long hwnd, int w, int h, long preferred);
    private static native long layerCompleted(long producer);
    private static native long exportLayer(long producer, int slot);
    private static native long copyLayer(long target, int slot, long layer);
    private static native long copyVulkan(long target, int slot, long producer, long value);
    private static native void dropLayer(long layer);
    private static native int nextBuffer(long pointer);
    private static native void presentBuffer(long pointer, int slot);
    private static native void presentImmediate(long pointer, int slot);
    private static native long[] input(long pointer, int slot, int width, int height);
    private static native long[] create(long luid, int width, int height);
    private static native long completed(long pointer, boolean gl);
    private static native void begin(long pointer, int slot, long returned);
    private static native long end(long pointer, int slot);
    private static native void drain(long pointer, long lastReturn);
    private static native void destroy(long pointer);
}

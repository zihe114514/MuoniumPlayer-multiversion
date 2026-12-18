package com.muoniumplayer.render.d3d12;

import java.nio.file.Path;

/**
 * Win64 JNI owner for one size generation. All calls except reading the immutable
 * export descriptor belong to the producer. A COM address is never an NT handle.
 */
public final class D3DDevice implements AutoCloseable {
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
    private final Exports exports;
    private boolean drained, closed;

    public D3DDevice(Path dll, long luid, int width, int height) {
        if (width < 1 || height < 1 || width > 16384 || height > 16384 || luid == 0)
            throw new IllegalArgumentException("Invalid D3D12 dimensions or adapter");
        if (!dll.isAbsolute()) throw new IllegalArgumentException("Use an absolute path to the DX12 DLL");
        System.load(dll.toString());
        if (abiVersion() != 2) throw new IllegalStateException("DX12 native ABI mismatch");
        pointers = create(luid, width, height);
        exports = new Exports(pointers[5], pointers[6], pointers[8], pointers[10], pointers[12]);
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
    public Exports exports() { return exports; }
    public long written() { return completed(handle(), false); }
    public long returned() { return completed(handle(), true); }
    public void acquire(FrameRing.Slot slot) { begin(handle(), slot.index(), slot.returnValue()); }
    public long signal(FrameRing.Slot slot) { return end(handle(), slot.index()); }
    public record Input(int slot, long resource, long shared) {}
    public Input createInput(int index, int w, int h) {
        int slot = FrameRing.SIZE + java.util.Objects.checkIndex(index, 16);
        long[] pair = input(handle(), slot, w, h);
        return new Input(slot, pair[0], pair[1]);
    }
    public void acquire(Input image, long returned) { begin(handle(), image.slot, returned); }
    public long signal(Input image) { return end(handle(), image.slot); }
    public void releaseInput(Input image) { input(handle(), image.slot, 0, 0); }
    /** Drain while Skija still owns the wrapped targets. Only called by the retiring owner. */
    public void retire(long lastReturn) {
        long pointer = handle();
        drained = true;
        drain(pointer, lastReturn);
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
    private static native long[] input(long pointer, int slot, int width, int height);
    private static native long[] create(long luid, int width, int height);
    private static native long completed(long pointer, boolean gl);
    private static native void begin(long pointer, int slot, long returned);
    private static native long end(long pointer, int slot);
    private static native void drain(long pointer, long lastReturn);
    private static native void destroy(long pointer);
}

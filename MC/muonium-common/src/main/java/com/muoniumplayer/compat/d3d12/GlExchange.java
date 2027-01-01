package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.d3d12.D3DDevice;
import com.muoniumplayer.render.d3d12.FrameRing;
import com.muoniumplayer.render.skija.SkijaGlBlit;
import org.lwjgl.opengl.EXTMemoryObject;
import org.lwjgl.opengl.EXTMemoryObjectWin32;
import org.lwjgl.opengl.EXTSemaphore;
import org.lwjgl.opengl.EXTSemaphoreWin32;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Render thread half of the D3D12/GL handoff. No calls into the worker's native device. */
final class GlExchange implements AutoCloseable {
    private static final int[] NONE = {};
    private static final int[] GENERAL = {EXTSemaphore.GL_LAYOUT_GENERAL_EXT};
    private final int[] image = new int[1];
    private final int[] textures = new int[FrameRing.SIZE + 16];
    private final int[] memory = new int[textures.length];
    private int sourceFbo, inputFbo;
    int sceneFbo;
    private final int[] mask = new int[4];
    private final float[] clear = new float[4];
    private final int width, height;
    private final FrameRing frames;
    private final D3DDevice.Exports shared;
    private int written, returned;
    private long lastReturn;
    private FrameRing.Slot current;
    private boolean closed;

    static long adapter() {
        var caps = GL.getCapabilities();
        if (!caps.GL_EXT_memory_object || !caps.GL_EXT_memory_object_win32
                || !caps.GL_EXT_semaphore || !caps.GL_EXT_semaphore_win32)
            throw new IllegalStateException("OpenGL driver lacks Win32 external memory or semaphores");
        check("before import");
        ByteBuffer bytes = ByteBuffer.allocateDirect(EXTMemoryObjectWin32.GL_LUID_SIZE_EXT)
                .order(ByteOrder.LITTLE_ENDIAN);
        EXTMemoryObject.glGetUnsignedBytevEXT(EXTMemoryObjectWin32.GL_DEVICE_LUID_EXT, bytes);
        int mask = GL11.glGetInteger(EXTMemoryObjectWin32.GL_DEVICE_NODE_MASK_EXT);
        check("adapter LUID");
        if (mask != 1 || bytes.getLong(0) == 0) throw new IllegalStateException("Unsupported GL node mask " + mask);
        return bytes.getLong(0);
    }

    GlExchange(DxWorker worker, D3DDevice.Exports shared) {
        this(worker.frames, worker.width, worker.height, shared);
    }

    GlExchange(FrameRing ring, int w, int h, D3DDevice.Exports shared) {
        this(ring, w, h, shared, false);
    }

    GlExchange(FrameRing ring, int w, int h, D3DDevice.Exports shared, boolean inputOnly) {
        frames = ring;
        this.shared = shared;
        width = w;
        height = h;
        try {
            written = importFence(shared.ready());
            returned = importFence(shared.returned());
            if (!inputOnly) {
                for (int i = 0; i < FrameRing.SIZE; i++) importTexture(i, shared.texture(i), w, h);
            }
        } catch (RuntimeException | Error error) {
            close();
            throw error;
        }
    }

    void forget(int i) {
        if (textures[i] != 0) GL11.glDeleteTextures(textures[i]);
        if (memory[i] != 0) EXTMemoryObject.glDeleteMemoryObjectsEXT(memory[i]);
        textures[i] = memory[i] = 0;
    }

    void importTexture(int i, long handle, int w, int h) {
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            memory[i] = EXTMemoryObject.glCreateMemoryObjectsEXT();
            EXTMemoryObject.glMemoryObjectParameteriEXT(memory[i],
                    EXTMemoryObject.GL_DEDICATED_MEMORY_OBJECT_EXT, GL11.GL_TRUE);
            // EXT_external_objects_win32: D3D12_RESOURCE ignores size. Some drivers require zero.
            EXTMemoryObjectWin32.glImportMemoryWin32HandleEXT(memory[i], 0L,
                    EXTMemoryObjectWin32.GL_HANDLE_TYPE_D3D12_RESOURCE_EXT, handle);
            check("import texture");
            textures[i] = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[i]);
            EXTMemoryObject.glTexStorageMem2DEXT(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8,
                    w, h, memory[i], 0L);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            check("allocate GL view");
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        }
    }

    private static int importFence(long handle) {
        int id = EXTSemaphore.glGenSemaphoresEXT();
        try {
            EXTSemaphoreWin32.glImportSemaphoreWin32HandleEXT(id,
                    EXTSemaphoreWin32.GL_HANDLE_TYPE_D3D12_FENCE_EXT, handle);
            check("import DX12 fence");
            return id;
        } catch (RuntimeException | Error error) {
            if (id != 0) EXTSemaphore.glDeleteSemaphoresEXT(id);
            throw error;
        }
    }

    private static void check(String step) {
        int error = GL11.glGetError();
        if (error != GL11.GL_NO_ERROR) throw new IllegalStateException(step + " GL error 0x" + Integer.toHexString(error));
    }

    // Do not signal after every blit. The same image can stay on screen for many swaps.
    void release() {
        if (current == null) return;
        FrameRing.Slot old = current;
        current = null;
        frames.release(old, signal(old.index()));
    }

    private long signal(int slot) {
        long value = lastReturn + 1;
        image[0] = textures[slot];
        EXTSemaphore.glSemaphoreParameterui64EXT(returned, EXTSemaphoreWin32.GL_D3D12_FENCE_VALUE_EXT, value);
        EXTSemaphore.glSignalSemaphoreEXT(returned, NONE, image, GENERAL);
        check("signal GL return");
        lastReturn = value;
        return value;
    }

    private void waitWritten(int slot, long value) {
        image[0] = textures[slot];
        EXTSemaphore.glSemaphoreParameterui64EXT(written, EXTSemaphoreWin32.GL_D3D12_FENCE_VALUE_EXT, value);
        EXTSemaphore.glWaitSemaphoreEXT(written, NONE, image, GENERAL);
        check("wait DX12 frame");
    }

    // FBO 0 has its origin at the bottom. Uploaded texture row zero is already at the top.
    long copy(int slot, long prior, int source, int w, int h) {
        return transfer(slot, prior, source, textures[slot], 0, 0, w, h, source == 0);
    }

    long store(int slot, long written, int texture, int x, int y, int w, int h) {
        if (texture == 0) throw new IllegalArgumentException("Missing destination page");
        return transfer(slot, written, textures[slot], texture, x, y, w, h, false);
    }

    /** Final slots already have the GL orientation. The D3D canvas will flip the overlays once. */
    long copyWindow(FrameRing.Slot slot) {
        int index = slot.index();
        return transfer(index, slot.readyValue(), 0, textures[index], 0, 0, width, height, false);
    }

    private long transfer(int slot, long prior, int source, int destination, int x, int y, int w, int h, boolean flip) {
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int previousRead = -1;
        boolean attached = false;
        boolean outputAttached = false;
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean srgb = GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB);
        if (inputFbo == 0) inputFbo = GL30.glGenFramebuffers();
        if (source != 0 && sourceFbo == 0) sourceFbo = GL30.glGenFramebuffers();
        if (inputFbo == 0 || (source != 0 && sourceFbo == 0))
            throw new IllegalStateException("Cannot allocate GL input framebuffer");
        try {
            if (prior != 0) waitWritten(slot, prior);
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (srgb) GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
            if (source == 0) {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sceneFbo);
                previousRead = GL11.glGetInteger(GL11.GL_READ_BUFFER);
                GL11.glReadBuffer(sceneFbo == 0 ? GL11.GL_BACK : GL30.GL_COLOR_ATTACHMENT0);
            } else {
                attached = true;
                attach(GL30.GL_READ_FRAMEBUFFER, sourceFbo, source);
            }
            outputAttached = true;
            attach(GL30.GL_DRAW_FRAMEBUFFER, inputFbo, destination);
            GL30.glBlitFramebuffer(0, flip ? height : 0, source == 0 ? width : w,
                    flip ? 0 : source == 0 ? height : h, x, y, x + w, y + h, GL11.GL_COLOR_BUFFER_BIT,
                    source == 0 ? GL11.GL_LINEAR : GL11.GL_NEAREST);
            if (source == 0) {
                GL30.glGetIntegeri_v(GL11.GL_COLOR_WRITEMASK, 0, mask);
                GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
                GL30.glColorMaski(0, false, false, false, true);
                GL11.glClearColor(0, 0, 0, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GL30.glColorMaski(0, mask[0] != 0, mask[1] != 0, mask[2] != 0, mask[3] != 0);
                GL11.glClearColor(clear[0], clear[1], clear[2], clear[3]);
            }
            check("copy GL input");
            long value = signal(slot);
            // A D3D wait can be submitted before the window swaps.
            GL11.glFlush();
            return value;
        } finally {
            if (previousRead != -1) GL11.glReadBuffer(previousRead);
            if (attached) GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER,
                    GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
            if (outputAttached)
                GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER,
                        GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            if (srgb) GL11.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
        }
    }

    private static void attach(int target, int fbo, int texture) {
        GL30.glBindFramebuffer(target, fbo);
        GL30.glFramebufferTexture2D(target, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
        if (GL30.glCheckFramebufferStatus(target) != GL30.GL_FRAMEBUFFER_COMPLETE)
            throw new IllegalStateException("Incomplete DX12 input framebuffer");
    }

    long lastReturn() { return lastReturn; }

    long present(long minimumRevision, int destination) {
        FrameRing.Slot newer = frames.take();
        if (newer != null) {
            release();
            // A foreign target can request the UI before the normal window present.
            // Do not allocate GL views of all three outputs just for that exception.
            if (textures[newer.index()] == 0) importTexture(newer.index(), shared.texture(newer.index()), width, height);
            waitWritten(newer.index(), newer.readyValue());
            current = newer;
        }
        if (current == null || current.revision() < minimumRevision) return 0;
        boolean srgb = GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB);
        if (srgb) GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
        try {
            if (!SkijaGlBlit.blitPremul(textures[current.index()], destination, width, height))
                throw new IllegalStateException("GL premultiplied blit unavailable");
        } finally {
            if (srgb) GL11.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
        }
        return current.revision();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        try {
            release();
        } finally {
            GL11.glFlush();
            if (sourceFbo != 0) GL30.glDeleteFramebuffers(sourceFbo);
            if (inputFbo != 0) GL30.glDeleteFramebuffers(inputFbo);
            for (int id : textures) if (id != 0) GL11.glDeleteTextures(id);
            for (int id : memory) if (id != 0) EXTMemoryObject.glDeleteMemoryObjectsEXT(id);
            if (written != 0) EXTSemaphore.glDeleteSemaphoresEXT(written);
            if (returned != 0) EXTSemaphore.glDeleteSemaphoresEXT(returned);
        }
    }
}

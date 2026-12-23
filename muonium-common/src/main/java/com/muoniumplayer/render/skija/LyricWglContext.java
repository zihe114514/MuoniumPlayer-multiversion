package com.muoniumplayer.render.skija;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.WGL;

import java.util.concurrent.CompletableFuture;

import static org.lwjgl.opengl.WGLARBCreateContext.*;
import static org.lwjgl.opengl.WGLARBCreateContextProfile.*;
import static org.lwjgl.opengl.WGLARBPbuffer.*;
import static org.lwjgl.opengl.WGLARBPixelFormat.*;

/** A private Windows drawable. The game thread never unbinds its own context. */
final class LyricWglContext implements AutoCloseable {
    // The Win32 ABI is stable across LWJGL 3.3 and 3.4 (which added error-buffer parameters).
    interface Wgl extends StdCallLibrary {
        Pointer wglGetCurrentContext();
        boolean wglShareLists(Pointer source, Pointer empty);
        boolean wglMakeCurrent(Pointer dc, Pointer context);
        boolean wglDeleteContext(Pointer context);
    }

    interface Gdi extends StdCallLibrary {
        int GetPixelFormat(Pointer dc);
    }

    interface User extends StdCallLibrary {
        Pointer WindowFromDC(Pointer dc);
        Pointer GetDCEx(Pointer window, Pointer region, int flags);
        int ReleaseDC(Pointer window, Pointer dc);
    }

    private final CompletableFuture<Pointer> drawable = new CompletableFuture<>();
    private final CompletableFuture<Boolean> shared = new CompletableFuture<>();
    private volatile boolean loaded;
    private volatile Pointer peer;
    private Pointer parent;
    private Wgl api;
    private Gdi gdi;
    private User user;
    private int pixelFormat;
    private int major, minor;
    private String renderer;
    private long pbuffer, dc;
    private boolean bound;

    /** Window thread only. Do not hand the worker an HDC belonging to a game window. */
    void advance() {
        if (!loaded || shared.isDone()) return;
        if (!drawable.isDone()) {
            long window = WGL.wglGetCurrentDC();
            if (window == 0) throw new IllegalStateException("No current WGL drawable");
            var caps = GL.getCapabilitiesWGL();
            if (!caps.WGL_ARB_pbuffer || !caps.WGL_ARB_pixel_format || !caps.WGL_ARB_create_context
                    || !caps.WGL_ARB_create_context_profile
                    || (GL11.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK) & GL32.GL_CONTEXT_CORE_PROFILE_BIT) == 0) {
                throw new IllegalStateException("No WGL core pbuffer");
            }
            parent = api.wglGetCurrentContext();
            pixelFormat = gdi.GetPixelFormat(new Pointer(window));
            int[] supported = {0};
            if (parent == null || pixelFormat <= 0 || !wglGetPixelFormatAttribivARB(window, pixelFormat, 0,
                    new int[]{WGL_DRAW_TO_PBUFFER_ARB}, supported) || supported[0] == 0) {
                throw new IllegalStateException("Window pixel format cannot back a pbuffer");
            }
            major = GL11.glGetInteger(GL30.GL_MAJOR_VERSION);
            minor = GL11.glGetInteger(GL30.GL_MINOR_VERSION);
            renderer = GL11.glGetString(GL11.GL_RENDERER);
            Pointer hwnd = user.WindowFromDC(new Pointer(window));
            if (hwnd == null) throw new IllegalStateException("No GL window");
            drawable.complete(hwnd);
        } else if (peer != null) {
            // Some drivers require sharing to be initiated by the current owner.
            shared.complete(parent.equals(api.wglGetCurrentContext()) && api.wglShareLists(parent, peer));
        }
    }

    /** Blocking handshakes are confined to the private worker. */
    boolean open() {
        api = Native.load("opengl32", Wgl.class);
        gdi = Native.load("gdi32", Gdi.class);
        user = Native.load("user32", User.class);
        api.wglGetCurrentContext();
        loaded = true;
        Pointer window = drawable.join();
        if (window == null) return false;
        // DCX_CACHE overrides CS_OWNDC. Borrow and release this private DC on the same thread.
        final int DCX_CACHE = 0x00000002;
        Pointer own = user.GetDCEx(window, null, DCX_CACHE);
        if (own == null) throw new IllegalStateException("No temporary window DC");
        try {
            pbuffer = wglCreatePbufferARB(Pointer.nativeValue(own), pixelFormat, 1, 1, new int[]{0});
        } finally {
            user.ReleaseDC(window, own);
        }
        if (pbuffer == 0) throw new IllegalStateException("No WGL pbuffer");
        dc = wglGetPbufferDCARB(pbuffer);
        if (dc == 0) throw new IllegalStateException("No pbuffer DC");
        long handle = wglCreateContextAttribsARB(dc, 0, new int[]{
                WGL_CONTEXT_MAJOR_VERSION_ARB, major, WGL_CONTEXT_MINOR_VERSION_ARB, minor,
                WGL_CONTEXT_PROFILE_MASK_ARB, WGL_CONTEXT_CORE_PROFILE_BIT_ARB, 0});
        if (handle == 0) throw new IllegalStateException("No private WGL context");
        peer = new Pointer(handle);
        if (!shared.join()) return false;
        bound = api.wglMakeCurrent(new Pointer(dc), peer);
        if (!bound) throw new IllegalStateException("Cannot bind private WGL context");
        GL.createCapabilities();
        if (renderer == null || !renderer.equals(GL11.glGetString(GL11.GL_RENDERER))) {
            throw new IllegalStateException("Different GL renderer");
        }
        return true;
    }

    void cancel() {
        drawable.complete(null);
        shared.complete(false);
    }

    /** Always on the worker after releasing its Skija surfaces and context. */
    @Override public void close() {
        if (bound) {
            GL.setCapabilities(null);
            api.wglMakeCurrent(null, null);
        }
        if (peer != null) api.wglDeleteContext(peer);
        if (dc != 0) wglReleasePbufferDCARB(pbuffer, dc);
        if (pbuffer != 0) wglDestroyPbufferARB(pbuffer);
    }
}

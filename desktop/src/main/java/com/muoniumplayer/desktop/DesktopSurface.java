package com.muoniumplayer.desktop;

import io.github.humbleui.skija.*;
import java.util.Objects;
import static org.lwjgl.opengl.GL11.*;

/** Recreate the wrapper when the drawable changes, keeping the context and cover alive. */
final class DesktopSurface implements AutoCloseable {
    final int width, height;
    final BackendRenderTarget target;
    final Surface surface;

    DesktopSurface(DirectContext context, DesktopWindow window) {
        width = window.pixelWidth();
        height = window.pixelHeight();
        target = BackendRenderTarget.makeGL(width, height, 0, glGetInteger(GL_STENCIL_BITS),
                0, FramebufferFormat.GR_GL_RGBA8);
        try {
            surface = Objects.requireNonNull(Surface.wrapBackendRenderTarget(context, target,
                    SurfaceOrigin.BOTTOM_LEFT, ColorType.RGBA_8888, ColorSpace.getSRGB()));
        } catch (RuntimeException | Error failure) {
            target.close();
            throw failure;
        }
    }

    boolean matches(DesktopWindow window) {
        return width == window.pixelWidth() && height == window.pixelHeight() && !window.suspended();
    }

    @Override public void close() {
        try { surface.close(); } finally { target.close(); }
    }
}

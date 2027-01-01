package com.muoniumplayer.render.skija;

import java.util.function.IntConsumer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Render thread only. GGTU may present an older synthetic frame while MC is still
 * collecting the next HUD. Only its real-frame callback may consume pending layers.
 * The texture belongs to the game. We own just the attachment point.
 */
public final class GgtuFrame {
    private static int framebuffer;
    private static int destination;
    private static boolean handled;
    private static boolean warned;

    private GgtuFrame() {}

    public static boolean handled() { return handled; }

    /** Zero outside the synchronous GL composite, including during generated swaps. */
    public static int destination() { return destination; }

    public static void useWindow() { handled = false; }

    public static void beforeGeneration(Runnable compose) {
        handled = true;
        compose.run();
    }

    public static void compositeGl(int texture, IntConsumer compose) {
        useWindow();
        if (texture == 0) return;
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        if (framebuffer == 0) framebuffer = GL30.glGenFramebuffers();
        if (framebuffer == 0) return;
        try {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            attach(texture);
            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                if (!warned) {
                    warned = true;
                    System.err.println("[Muonium/GGTU] Incomplete color target 0x"
                            + Integer.toHexString(status) + ", using window composite");
                }
                return;
            }
            destination = framebuffer;
            handled = true;
            compose.accept(framebuffer);
        } finally {
            destination = 0;
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            attach(0);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
    }

    private static void attach(int texture) {
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, texture, 0);
    }

    public static void release() {
        if (framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer);
        framebuffer = destination = 0;
        handled = warned = false;
    }
}

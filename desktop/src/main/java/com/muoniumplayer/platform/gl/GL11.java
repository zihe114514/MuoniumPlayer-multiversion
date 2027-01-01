package com.muoniumplayer.platform.gl;

import com.muoniumplayer.render.skija.SkijaImages;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/** No game GL state cache. Preserve pixel unpack state around standalone texture uploads. */
public final class GL11 extends org.lwjgl.opengl.GL11 {
    private GL11() {}

    public static void glDeleteTextures(int texture) {
        SkijaImages.invalidate(texture);
        org.lwjgl.opengl.GL11.glDeleteTextures(texture);
    }

    public static void glTexImage2D(int target, int level, int internal, int w, int h, int border, int format, int type, ByteBuffer pixels) {
        try (var state = new GlUnpack()) {
            org.lwjgl.opengl.GL11.glTexImage2D(target, level, internal, w, h, border, format, type, pixels);
        }
    }

    public static void glTexImage2D(int target, int level, int internal, int w, int h, int border, int format, int type, IntBuffer pixels) {
        try (var state = new GlUnpack()) {
            org.lwjgl.opengl.GL11.glTexImage2D(target, level, internal, w, h, border, format, type, pixels);
        }
    }

    public static void glTexSubImage2D(int target, int level, int x, int y, int w, int h, int format, int type, ByteBuffer pixels) {
        try (var state = new GlUnpack()) {
            org.lwjgl.opengl.GL11.glTexSubImage2D(target, level, x, y, w, h, format, type, pixels);
        }
    }

    public static void glTexSubImage2D(int target, int level, int x, int y, int w, int h, int format, int type, IntBuffer pixels) {
        try (var state = new GlUnpack()) {
            org.lwjgl.opengl.GL11.glTexSubImage2D(target, level, x, y, w, h, format, type, pixels);
        }
    }
}

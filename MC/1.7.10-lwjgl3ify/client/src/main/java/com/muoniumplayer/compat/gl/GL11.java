package com.muoniumplayer.compat.gl;

import com.muoniumplayer.render.skija.SkijaHost;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * 1.7.10 GTNH 下的纹理上传 GL 绑定。
 *
 * <p>在 {@code SkijaHost.inFrame()} 之外调用时，经 {@link AngelicaBridge} 路由到 Angelica 的
 * {@code GLSMTextures}，保持 Angelica GL 状态缓存与底层 GPU 完全一致；
 * 在 {@code SkijaHost.inFrame()} 之内则走 {@link RawGl} 直通调用，避免污染 Angelica 缓存，
 * 帧末由 {@code SkijaHost} 统一还原整个真实 GPU 状态。</p>
 */
public class GL11 extends org.lwjgl.opengl.GL11 {

    protected GL11() {
    }

    private static boolean routeToAngelica() {
        return !SkijaHost.inFrame() && AngelicaBridge.isAvailable();
    }

    public static void glBindTexture(int target, int texture) {
        if (routeToAngelica() && AngelicaBridge.glBindTexture(target, texture)) {
            return;
        }
        RawGl.glBindTexture(target, texture);
    }

    public static void glDeleteTextures(int texture) {
        com.muoniumplayer.render.skija.SkijaImages.invalidate(texture);
        if (AngelicaBridge.glDeleteTextures(texture)) {
            return;
        }
        RawGl.glDeleteTextures(texture);
    }

    public static int glGenTextures() {
        int id = AngelicaBridge.glGenTextures();
        if (id >= 0) {
            return id;
        }
        return RawGl.glGenTextures();
    }

    public static void glTexParameteri(int target, int pname, int param) {
        if (routeToAngelica() && AngelicaBridge.glTexParameteri(target, pname, param)) {
            return;
        }
        RawGl.glTexParameteri(target, pname, param);
    }

    public static void glTexParameterf(int target, int pname, float param) {
        if (routeToAngelica() && AngelicaBridge.glTexParameterf(target, pname, param)) {
            return;
        }
        RawGl.glTexParameterf(target, pname, param);
    }

    public static void glPixelStorei(int pname, int param) {
        if (routeToAngelica() && AngelicaBridge.glPixelStorei(pname, param)) {
            return;
        }
        RawGl.glPixelStorei(pname, param);
    }

    private static int[] saveAndResetPixelUnpack(boolean useAngelica) {
        int[] prev = new int[]{
                RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH),
                RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS),
                RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS),
                RawGl.glGetInteger(org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT),
                RawGl.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER_BINDING)
        };
        if (prev[4] != 0) {
            RawGl.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        }
        setPixelStore(useAngelica, org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH, 0);
        setPixelStore(useAngelica, org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS, 0);
        setPixelStore(useAngelica, org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS, 0);
        setPixelStore(useAngelica, org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT, 4);
        return prev;
    }

    private static void restorePixelUnpack(boolean useAngelica, int[] prev) {
        setPixelStore(useAngelica, org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH, prev[0]);
        setPixelStore(useAngelica, org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS, prev[1]);
        setPixelStore(useAngelica, org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS, prev[2]);
        setPixelStore(useAngelica, org.lwjgl.opengl.GL11.GL_UNPACK_ALIGNMENT, prev[3]);
        if (prev[4] != 0) {
            RawGl.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER, prev[4]);
        }
    }

    private static void setPixelStore(boolean useAngelica, int pname, int value) {
        if (useAngelica && AngelicaBridge.glPixelStorei(pname, value)) {
            return;
        }
        RawGl.glPixelStorei(pname, value);
    }

    public static void glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                    int border, int format, int type, ByteBuffer pixels) {
        boolean useAngelica = routeToAngelica();
        int[] prev = saveAndResetPixelUnpack(useAngelica);
        try {
            if (!useAngelica || !AngelicaBridge.glTexImage2D(target, level, internalFormat, width, height, border,
                    format, type, pixels)) {
                RawGl.glTexImage2D(target, level, internalFormat, width, height, border,
                        format, type, pixels);
            }
        } finally {
            restorePixelUnpack(useAngelica, prev);
        }
    }

    public static void glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                    int border, int format, int type, IntBuffer pixels) {
        boolean useAngelica = routeToAngelica();
        int[] prev = saveAndResetPixelUnpack(useAngelica);
        try {
            if (!useAngelica || !AngelicaBridge.glTexImage2D(target, level, internalFormat, width, height, border,
                    format, type, pixels)) {
                RawGl.glTexImage2D(target, level, internalFormat, width, height, border,
                        format, type, pixels);
            }
        } finally {
            restorePixelUnpack(useAngelica, prev);
        }
    }

    public static void glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                       int width, int height, int format, int type, ByteBuffer pixels) {
        boolean useAngelica = routeToAngelica();
        int[] prev = saveAndResetPixelUnpack(useAngelica);
        try {
            if (!useAngelica || !AngelicaBridge.glTexSubImage2D(target, level, xOffset, yOffset, width, height,
                    format, type, pixels)) {
                RawGl.glTexSubImage2D(target, level, xOffset, yOffset, width, height,
                        format, type, pixels);
            }
        } finally {
            restorePixelUnpack(useAngelica, prev);
        }
    }

    public static void glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                       int width, int height, int format, int type, IntBuffer pixels) {
        boolean useAngelica = routeToAngelica();
        int[] prev = saveAndResetPixelUnpack(useAngelica);
        try {
            if (!useAngelica || !AngelicaBridge.glTexSubImage2D(target, level, xOffset, yOffset, width, height,
                    format, type, pixels)) {
                RawGl.glTexSubImage2D(target, level, xOffset, yOffset, width, height,
                        format, type, pixels);
            }
        } finally {
            restorePixelUnpack(useAngelica, prev);
        }
    }
}

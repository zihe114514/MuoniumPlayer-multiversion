package com.muoniumplayer.compat.gl;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * 与 GTNH 2.9.0 内置 Angelica 2.x {@code GLStateManager}/{@code GLSMTextures} 的可选桥接。
 *
 * <p>核心作用：
 * <ol>
 *   <li>当处于 {@code SkijaHost.inFrame()} 之外（如后台线程切回主线程上传封面 {@code DynamicTexture}）时，
 *       将纹理绑定/参数/像素上传/删除路由到 Angelica 的 {@code GLSMTextures}，避免绕过 Angelica 的
 *       GL 状态缓存导致世界渲染贴图或光照图错乱/黑屏。</li>
 *   <li>在 {@code SkijaHost} 还原底层 OpenGL 状态之后，通知 Angelica 的 FFP {@code ShaderManager}
 *       失效程序与 UBO 绑定缓存，确保下一帧 FFP 绘制重新校验绑定。</li>
 * </ol>
 * 若运行环境未安装 Angelica，所有方法自动静默退回到原生 LWJGL 3。</p>
 */
public final class AngelicaBridge {

    private static volatile boolean initialized;
    private static volatile boolean available;

    private static MethodHandle mhBindTexture;
    private static MethodHandle mhDeleteTexture;
    private static MethodHandle mhGenTextures;
    private static MethodHandle mhTexParameteri;
    private static MethodHandle mhTexParameterf;
    private static MethodHandle mhTexImage2DByte;
    private static MethodHandle mhTexImage2DInt;
    private static MethodHandle mhTexSubImage2DByte;
    private static MethodHandle mhTexSubImage2DInt;
    private static MethodHandle mhPixelStorei;

    private static MethodHandle mhCtx;
    private static MethodHandle mhGetFfp;
    private static MethodHandle mhInvalidateProgram;

    private AngelicaBridge() {
    }

    private static void ensureInit() {
        if (initialized) {
            return;
        }
        synchronized (AngelicaBridge.class) {
            if (initialized) {
                return;
            }
            try {
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                Class<?> texCls = Class.forName("com.gtnewhorizons.angelica.glsm.GLSMTextures");
                mhBindTexture = lookup.findStatic(texCls, "glBindTexture",
                        MethodType.methodType(void.class, int.class, int.class));
                mhDeleteTexture = lookup.findStatic(texCls, "glDeleteTextures",
                        MethodType.methodType(void.class, int.class));
                mhGenTextures = lookup.findStatic(texCls, "glGenTextures",
                        MethodType.methodType(int.class));
                mhTexParameteri = lookup.findStatic(texCls, "glTexParameteri",
                        MethodType.methodType(void.class, int.class, int.class, int.class));
                mhTexParameterf = lookup.findStatic(texCls, "glTexParameterf",
                        MethodType.methodType(void.class, int.class, int.class, float.class));
                mhTexImage2DByte = lookup.findStatic(texCls, "glTexImage2D",
                        MethodType.methodType(void.class, int.class, int.class, int.class,
                                int.class, int.class, int.class, int.class, int.class, ByteBuffer.class));
                mhTexImage2DInt = lookup.findStatic(texCls, "glTexImage2D",
                        MethodType.methodType(void.class, int.class, int.class, int.class,
                                int.class, int.class, int.class, int.class, int.class, IntBuffer.class));
                mhTexSubImage2DByte = lookup.findStatic(texCls, "glTexSubImage2D",
                        MethodType.methodType(void.class, int.class, int.class, int.class, int.class,
                                int.class, int.class, int.class, int.class, ByteBuffer.class));
                mhTexSubImage2DInt = lookup.findStatic(texCls, "glTexSubImage2D",
                        MethodType.methodType(void.class, int.class, int.class, int.class, int.class,
                                int.class, int.class, int.class, int.class, IntBuffer.class));
                mhPixelStorei = lookup.findStatic(texCls, "glPixelStorei",
                        MethodType.methodType(void.class, int.class, int.class));

                try {
                    Class<?> glsmCls = Class.forName("com.gtnewhorizons.angelica.glsm.GLStateManager");
                    Class<?> ctxCls = Class.forName("com.gtnewhorizons.angelica.glsm.GLContextState");
                    Class<?> ffpCls = Class.forName("com.gtnewhorizons.angelica.glsm.ffp.ShaderManager");
                    mhCtx = lookup.findStatic(glsmCls, "ctx", MethodType.methodType(ctxCls));
                    mhGetFfp = lookup.findGetter(ctxCls, "ffp", ffpCls);
                    mhInvalidateProgram = lookup.findVirtual(ffpCls, "invalidateProgram",
                            MethodType.methodType(void.class));
                } catch (Throwable ignored) {
                    mhCtx = null;
                    mhGetFfp = null;
                    mhInvalidateProgram = null;
                }

                available = true;
                System.out.println("[MuoniumPlayer/AngelicaBridge] 已对接 Angelica GLSMTextures"
                        + (mhInvalidateProgram != null ? " + FFP ShaderManager" : ""));
            } catch (Throwable t) {
                available = false;
            } finally {
                initialized = true;
            }
        }
    }

    public static boolean isAvailable() {
        ensureInit();
        return available;
    }

    public static boolean glBindTexture(int target, int texture) {
        ensureInit();
        if (!available || mhBindTexture == null) {
            return false;
        }
        try {
            mhBindTexture.invokeExact(target, texture);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean glDeleteTextures(int texture) {
        ensureInit();
        if (!available || mhDeleteTexture == null) {
            return false;
        }
        try {
            mhDeleteTexture.invokeExact(texture);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int glGenTextures() {
        ensureInit();
        if (!available || mhGenTextures == null) {
            return -1;
        }
        try {
            return (int) mhGenTextures.invokeExact();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static boolean glTexParameteri(int target, int pname, int param) {
        ensureInit();
        if (!available || mhTexParameteri == null) {
            return false;
        }
        try {
            mhTexParameteri.invokeExact(target, pname, param);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean glTexParameterf(int target, int pname, float param) {
        ensureInit();
        if (!available || mhTexParameterf == null) {
            return false;
        }
        try {
            mhTexParameterf.invokeExact(target, pname, param);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean glPixelStorei(int pname, int param) {
        ensureInit();
        if (!available || mhPixelStorei == null) {
            return false;
        }
        try {
            mhPixelStorei.invokeExact(pname, param);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                       int border, int format, int type, ByteBuffer pixels) {
        ensureInit();
        if (!available || mhTexImage2DByte == null) {
            return false;
        }
        try {
            mhTexImage2DByte.invokeExact(target, level, internalFormat, width, height, border, format, type, pixels);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                       int border, int format, int type, IntBuffer pixels) {
        ensureInit();
        if (!available || mhTexImage2DInt == null) {
            return false;
        }
        try {
            mhTexImage2DInt.invokeExact(target, level, internalFormat, width, height, border, format, type, pixels);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                          int width, int height, int format, int type, ByteBuffer pixels) {
        ensureInit();
        if (!available || mhTexSubImage2DByte == null) {
            return false;
        }
        try {
            mhTexSubImage2DByte.invokeExact(target, level, xOffset, yOffset, width, height, format, type, pixels);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                          int width, int height, int format, int type, IntBuffer pixels) {
        ensureInit();
        if (!available || mhTexSubImage2DInt == null) {
            return false;
        }
        try {
            mhTexSubImage2DInt.invokeExact(target, level, xOffset, yOffset, width, height, format, type, pixels);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void invalidateFfpProgram() {
        ensureInit();
        if (!available || mhCtx == null || mhGetFfp == null || mhInvalidateProgram == null) {
            return;
        }
        try {
            Object ctx = mhCtx.invoke();
            if (ctx == null) {
                return;
            }
            Object ffp = mhGetFfp.invoke(ctx);
            if (ffp != null) {
                mhInvalidateProgram.invoke(ffp);
            }
        } catch (Throwable ignored) {
        }
    }
}

package com.muoniumplayer.compat.gl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * 纹理上传用的 GL 绑定。
 *
 * <h2>这个类现在只剩什么</h2>
 * 重写渲染层之前，这里是一整套 OpenGL 1.x 固定管线的模拟层：{@code glBegin/glVertex}、
 * 矩阵栈、属性栈、显示列表、{@code glTexEnvi} 的纹理环境……总共 400 多行，
 * 背后还有一个 43 KB 的 {@code FixedFunction} 把这些调用翻译成 core profile 的着色器与 VBO。
 * 那一整套已经删掉了：界面绘制现在由 Skia 完成，不再需要固定管线。
 *
 * <p>剩下的只有<b>纹理上传</b>相关的入口。这部分不是「界面渲染」而是「资源加载」：
 * 把解码好的像素传到显存。它没有旧管线的包袱，重写只会凭空引入 bug，
 * 所以保留，由 Skia 借用这些纹理来采样（见 {@code SkijaImages}）。
 *
 * <p>继承 {@code org.lwjgl.opengl.GL11} 只是为了让常量（{@code GL_TEXTURE_2D} 等）
 * 继续可以从这个类名访问，免得动那几个纹理类的 import。
 */
public class GL11 extends org.lwjgl.opengl.GL11 {

    /** Resolve on use so a window recreation cannot leave a stale device cache. */
    public static com.mojang.renderpearl.backend.opengl.GlStateManager state() {
        var device = com.mojang.blaze3d.systems.RenderSystem.getDevice();
        if (device instanceof com.muoniumplayer.mixin.FrontendDeviceAccessor accessor) {
            var backend = accessor.muonium$backend();
            return ((com.muoniumplayer.mixin.GlDeviceAccessor) backend).muonium$stateManager();
        }
        return LateGl.state(device);
    }

    public static boolean isTexture(Object texture) {
        return texture instanceof com.muoniumplayer.mixin.GlTextureAccessor
                || (texture != null && texture.getClass().getName().equals(LateGl.TEXTURE));
    }

    public static int textureId(Object texture) {
        if (texture instanceof com.muoniumplayer.mixin.GlTextureAccessor gl) return gl.muonium$glId();
        return LateGl.textureId(texture);
    }

    // Both RenderPearl implementation classes are package-private in 26.4.
    // Cache only their access paths. Re-resolve the device and actual texture on every call.
    private static final class LateGl {
        private static final String TEXTURE = "com.mojang.renderpearl.backend.opengl.GlTexture";
        private static final java.lang.invoke.MethodHandle ID;
        private static final java.lang.invoke.MethodHandle STATE;
        static {
            try {
                var lookup = java.lang.invoke.MethodHandles.lookup();
                var frontend = com.mojang.renderpearl.frontend.FrontendGpuDevice.class;
                var owner = frontend.getClassLoader();
                var backend = frontend.getDeclaredField("backend");
                var state = Class.forName("com.mojang.renderpearl.backend.opengl.GlDevice", false, owner)
                        .getDeclaredMethod("stateManager");
                var id = Class.forName(TEXTURE, false, owner).getDeclaredMethod("glId");
                if (!backend.trySetAccessible() || !state.trySetAccessible() || !id.trySetAccessible())
                    throw new IllegalAccessException("RenderPearl OpenGL views are unavailable");
                ID = lookup.unreflect(id).asType(java.lang.invoke.MethodType.methodType(int.class, Object.class));
                var device = lookup.unreflectGetter(backend).asType(
                        java.lang.invoke.MethodType.methodType(state.getDeclaringClass(), Object.class));
                STATE = java.lang.invoke.MethodHandles.filterReturnValue(device, lookup.unreflect(state));
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
        static com.mojang.renderpearl.backend.opengl.GlStateManager state(Object device) {
            try {
                return (com.mojang.renderpearl.backend.opengl.GlStateManager) STATE.invokeExact(device);
            } catch (Throwable failure) {
                throw new IllegalStateException("Cannot read current OpenGL state", failure);
            }
        }
        static int textureId(Object texture) {
            try {
                return (int) ID.invokeExact(texture);
            } catch (Throwable failure) {
                throw new IllegalStateException("Cannot read lyric texture id", failure);
            }
        }
    }

    protected GL11() {
    }

    // ---------------- 纹理对象 ----------------

    /** 走 MC 的 {@code GlStateManager}，让它的绑定缓存与真实状态保持一致。 */
    public static void glBindTexture(int target, int texture) {
        if (target == org.lwjgl.opengl.GL11.GL_TEXTURE_2D) {
            state()._bindTexture(texture);
        }
        // A Skia draw can change the real binding without invalidating the game cache.
        org.lwjgl.opengl.GL11.glBindTexture(target, texture);
    }

    public static void glDeleteTextures(int texture) {
        // 先让 Skia 侧指向这个纹理的视图作废，顺序反了就是悬垂引用：
        // Skia 会拿一个已经不存在的纹理名去采样。
        com.muoniumplayer.render.skija.SkijaImages.invalidate(texture);
        state()._deleteTexture(texture);
    }

    public static int glGenTextures() {
        return state()._genTexture();
    }

    public static void glTexParameteri(int target, int pname, int param) {
        org.lwjgl.opengl.GL11.glTexParameteri(target, pname, param);
    }

    // 26.4 设备缓存不包含纹理参数、视口和像素解包布局。
    public static void glTexParameterf(int target, int pname, float param) {
        org.lwjgl.opengl.GL11.glTexParameterf(target, pname, param);
    }

    // ---------------- 像素上传 ----------------

    public static void glPixelStorei(int pname, int param) {
        org.lwjgl.opengl.GL11.glPixelStorei(pname, param);
    }

    public static void glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                    int border, int format, int type, ByteBuffer pixels) {
        try (GlUnpack ignored = new GlUnpack()) {
            org.lwjgl.opengl.GL11.glTexImage2D(target, level, internalFormat, width, height, border,
                    format, type, pixels);
        }
    }

    public static void glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                    int border, int format, int type, IntBuffer pixels) {
        try (GlUnpack ignored = new GlUnpack()) {
            org.lwjgl.opengl.GL11.glTexImage2D(target, level, internalFormat, width, height, border,
                    format, type, pixels);
        }
    }

    public static void glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                       int width, int height, int format, int type, ByteBuffer pixels) {
        try (GlUnpack ignored = new GlUnpack()) {
            org.lwjgl.opengl.GL11.glTexSubImage2D(target, level, xOffset, yOffset, width, height,
                    format, type, pixels);
        }
    }

    public static void glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                       int width, int height, int format, int type, IntBuffer pixels) {
        try (GlUnpack ignored = new GlUnpack()) {
            org.lwjgl.opengl.GL11.glTexSubImage2D(target, level, xOffset, yOffset, width, height,
                    format, type, pixels);
        }
    }
}

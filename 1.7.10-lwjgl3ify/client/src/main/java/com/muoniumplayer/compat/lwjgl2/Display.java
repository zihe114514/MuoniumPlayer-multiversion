package com.muoniumplayer.compat.lwjgl2;

/**
 * 1.7.10 GTNH (lwjgl3ify 3.x + SDL3) 下的 Display 兼容层。
 * 直接委托给 lwjgl3ify 提供的 {@code org.lwjglx.opengl.Display}。
 */
public final class Display {

    private Display() {
    }

    public static long getWindowHandle() {
        try {
            return org.lwjglx.opengl.Display.getWindow();
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static int getWidth() {
        try {
            int w = org.lwjglx.opengl.Display.getWidth();
            if (w > 0) return w;
        } catch (Throwable ignored) {
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        return mc == null ? 0 : mc.displayWidth;
    }

    public static int getHeight() {
        try {
            int h = org.lwjglx.opengl.Display.getHeight();
            if (h > 0) return h;
        } catch (Throwable ignored) {
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        return mc == null ? 0 : mc.displayHeight;
    }

    public static boolean isVisible() {
        try {
            return org.lwjglx.opengl.Display.isVisible();
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean isActive() {
        try {
            return org.lwjglx.opengl.Display.isActive();
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * 获取 Windows HWND（用于 CursorUtils 切换鼠标指针样式）。
     * 优先走 SDL3（lwjgl3ify 3.x），失败时自动回退 GLFW（旧版 lwjgl3ify 2.x）；
     * 非 Windows 或获取失败时返回 0，调用方会自动走安全降级。
     */
    public static long getHwnd() {
        long handle = getWindowHandle();
        if (handle == 0L) {
            return 0L;
        }
        try {
            Class<?> sdlVideo = Class.forName("org.lwjgl.sdl.SDLVideo");
            Class<?> sdlProps = Class.forName("org.lwjgl.sdl.SDLProperties");
            int props = (int) sdlVideo.getMethod("SDL_GetWindowProperties", long.class).invoke(null, handle);
            if (props != 0) {
                String propName = (String) sdlVideo.getField("SDL_PROP_WINDOW_WIN32_HWND_POINTER").get(null);
                long hwnd = (long) sdlProps.getMethod("SDL_GetPointerProperty", int.class, CharSequence.class, long.class)
                        .invoke(null, props, propName, 0L);
                if (hwnd != 0L) {
                    return hwnd;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> glfwWin32 = Class.forName("org.lwjgl.glfw.GLFWNativeWin32");
            return (long) glfwWin32.getMethod("glfwGetWin32Window", long.class).invoke(null, handle);
        } catch (Throwable ignored) {
            return 0L;
        }
    }
}

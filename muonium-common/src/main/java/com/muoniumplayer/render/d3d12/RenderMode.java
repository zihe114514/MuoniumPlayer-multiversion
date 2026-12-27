package com.muoniumplayer.render.d3d12;

import java.util.Locale;

/** Local preference and the last observed renderer. Changes take effect at a safe frame boundary. */
public final class RenderMode {
    private RenderMode() {}
    private static final boolean WINDOWS = System.getProperty("os.name", "").startsWith("Windows")
            && java.util.Set.of("amd64", "x86_64").contains(System.getProperty("os.arch", "").toLowerCase(Locale.ROOT));
    private static final boolean BOOT_DX = Boolean.getBoolean("muonium.dx12.enabled");
    private static final int BOOT_FPS = Math.max(1, Math.min(240, Integer.getInteger("muonium.dx12.fps", 60)));
    private static volatile boolean requested = BOOT_DX;
    private static volatile int fps = BOOT_FPS;
    private static volatile String host = "OpenGL", adapter = "等待窗口就绪", status = "跟随游戏";
    private static volatile String detail = "界面使用游戏当前的图形设备。";
    private static volatile boolean active;

    public static boolean requested() { return requested; }
    public static boolean windowsX64() { return WINDOWS; }
    public static int fps() { return fps; }
    public static void limit(int rate) { fps = Math.max(1, Math.min(240, rate)); }
    public static String key() { return requested ? "dx12" : "host"; }
    public static void load(String value, int rate) {
        requested = "dx12".equals(value) || (value.isEmpty() && BOOT_DX);
        fps = rate <= 0 ? BOOT_FPS : Math.min(rate, 240);
    }
    public static void select(boolean dx) {
        // Only an actual switch requests a new session. Keep the observed state
        // when the settings sheet reapplies the current choice after a failure.
        if (requested == dx) return;
        requested = dx;
        if (dx && !active) {
            status = "等待初始化";
            detail = "下一次界面绘制时检查 DX12 可用性。";
        }
    }
    public static boolean eligible() { return requested && WINDOWS && !"Vulkan".equals(host); }
    public static String device() { return host + " · " + adapter; }
    public static String current() {
        if (requested && !WINDOWS) return host + " · DX12 需要 Windows x64";
        if (requested && "Vulkan".equals(host)) return "Vulkan · 请在游戏中切换为 OpenGL 并重启";
        if (active && !requested) return "正在切回 " + host;
        if (!requested) return host + " · 跟随游戏";
        return status;
    }
    public static String details() {
        if (!requested || !WINDOWS || "Vulkan".equals(host)) return "使用游戏的图形设备，不创建额外的 DX12 设备。";
        return detail;
    }
    public static void window(String name, String gpu) {
        host = name;
        adapter = gpu == null || gpu.isBlank() ? "显卡信息未提供" : gpu;
    }
    public static void starting() {
        active = false;
        status = host + " · 正在初始化 DX12";
        detail = "正在检查驱动、共享纹理和同步功能。";
    }
    public static void startingComposition() {
        active = false;
        status = host + " · 正在初始化 DirectComposition";
        detail = "正在创建 DXGI 交换链并预热绘制，期间界面跟随游戏。";
    }
    public static void composition(int width, int height, boolean fallback) {
        active = true;
        status = "DirectComposition · " + width + " × " + height;
        detail = fallback ? "当前画面依赖游戏纹理或顶层叠加，暂由游戏合成。"
                : "DX12 独立线程 · DXGI 三缓冲 · 独立 Present。播放进度与逐字高亮可在游戏帧间更新。";
    }
    public static void liveComposition(int width, int height) {
        active = true;
        status = "DirectComposition · " + width + " × " + height;
        detail = "实时采样游戏画面 · DX12 绘制透明图层 · DXGI 独立 Present。采样频率跟随游戏。";
    }
    public static void running(int width, int height, boolean live) {
        active = true;
        status = "Direct3D 12 · " + width + " × " + height;
        detail = (live ? "窗口线程实时采样，跟随游戏画面提交。" : "独立线程绘制，HUD 可复用上一帧。")
                + "RGBA8 三缓冲，双 Fence 同步，" + host + " 合成。";
    }
    public static void fallback(Throwable cause) {
        active = false;
        status = host + " · DX12 未启用";
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        String reason = String.valueOf(cause.getMessage());
        if (reason.contains("ABI")) detail = "原生库与模组版本不匹配，请使用同一构建的文件。";
        else if (reason.contains("external memory") || reason.contains("LUID") || reason.contains("node mask"))
            detail = "驱动不支持所需的共享纹理、同步或适配器匹配。请更新显卡驱动。";
        else if (cause instanceof java.io.IOException || cause instanceof UnsatisfiedLinkError)
            detail = "无法加载 DX12 原生库。请检查安装包、文件权限或启动器指定的 DLL。";
        else detail = "设备初始化或提交失败，已恢复游戏渲染。请查看 Muonium/DX12 或 Muonium/DComp 日志。";
    }
    public static void stopped() {
        active = false;
        status = host + " · 等待界面绘制";
        detail = "下一次界面绘制时检查 DX12 可用性。";
    }
}

package com.muoniumplayer.render.d3d12;

import java.util.Locale;

/** Local preference and the last observed renderer. Changes take effect at a safe frame boundary. */
public final class RenderMode {
    private RenderMode() {}
    private static final boolean WINDOWS = System.getProperty("os.name", "").startsWith("Windows")
            && java.util.Set.of("amd64", "x86_64").contains(System.getProperty("os.arch", "").toLowerCase(Locale.ROOT));
    private static final boolean BOOT_DX = WINDOWS && Boolean.getBoolean("muonium.dx12.enabled");
    /** Zero is reserved for old configurations without an explicit preference. */
    public static final int UNLIMITED = -1;
    private static final int BOOT_FPS = normalizeRate(Integer.getInteger("muonium.dx12.fps", 60));
    private static final boolean INDEPENDENT = !Boolean.getBoolean("muonium.dx12.probe")
            && Boolean.parseBoolean(System.getProperty("muonium.dx12.composition", "true"));
    public enum Backend {
        HOST("host", "跟随游戏"), DX12("dx12", "Direct3D 12"), VULKAN("vulkan", "Vulkan");
        public final String key, label;
        Backend(String key, String label) { this.key = key; this.label = label; }
    }
    private static volatile Backend selected = BOOT_DX ? Backend.DX12 : Backend.HOST;
    private static boolean independentOnly;
    private record FrameRate(int fps, long nanos, String label) {
        FrameRate(int fps) {
            this(fps, fps == UNLIMITED ? 0L : 1_000_000_000L / fps,
                    fps == UNLIMITED ? "无限制" : fps + " FPS");
        }
    }
    private static volatile FrameRate frameRate = new FrameRate(BOOT_FPS);
    private static volatile String host = "OpenGL", adapter = "等待窗口就绪", status = "跟随游戏";
    private static volatile String outputGpu;
    private static volatile String detail = "界面使用游戏当前的图形设备。";
    private static volatile boolean active;

    public static Backend selected() { return selected; }
    public static boolean requested() { return selected != Backend.HOST; }
    public static boolean vulkan() { return selected == Backend.VULKAN; }
    public static boolean gameVulkan() { return "Vulkan".equals(host); }
    public static boolean independent() { return WINDOWS && INDEPENDENT; }
    public static void requireIndependentOutput() { independentOnly = true; }
    public static boolean windowsX64() { return WINDOWS; }
    private static int normalizeRate(int rate) {
        return rate == UNLIMITED ? UNLIMITED : Math.max(1, Math.min(240, rate));
    }
    public static int fps() { return frameRate.fps; }
    public static String fpsLabel() { return frameRate.label; }
    public static long frameIntervalNanos() { return frameRate.nanos; }
    public static void limit(int rate) { frameRate = new FrameRate(normalizeRate(rate)); }
    public static String key() { return selected.key; }
    public static void load(String value, int rate) {
        selected = !WINDOWS ? Backend.HOST : "vulkan".equals(value) ? Backend.VULKAN
                : "dx12".equals(value) || ("".equals(value) && BOOT_DX) ? Backend.DX12 : Backend.HOST;
        limit(rate > 0 || rate == UNLIMITED ? rate : BOOT_FPS);
    }
    public static void select(boolean dx) {
        select(dx ? Backend.DX12 : Backend.HOST);
    }
    public static void select(Backend next) {
        // Only an actual switch requests a new session. Keep the observed state
        // when the settings sheet reapplies the current choice after a failure.
        if (selected == next || !WINDOWS) return;
        selected = java.util.Objects.requireNonNull(next);
        outputGpu = null;
        if (requested()) {
            status = "等待初始化";
            detail = "下一次界面绘制时检查 " + selected.label + " 可用性。";
        }
    }
    public static boolean eligible() {
        return requested() && WINDOWS && (INDEPENDENT || (!independentOnly && !gameVulkan() && !vulkan()));
    }
    public static String device() {
        String game = host + " · " + adapter;
        String ui = outputGpu;
        return active && requested() && ui != null && !ui.isBlank() && !adapter.contains(ui)
                ? game + " / 界面 · " + ui : game;
    }
    public static String current() {
        if (requested() && !eligible()) return host + " · 独立呈现已关闭";
        if (active && !requested()) return "正在切回 " + host;
        if (!requested()) return host + " · 跟随游戏";
        return status;
    }
    public static String details() {
        if (!WINDOWS) return "界面跟随游戏渲染。独立 Direct3D 12 和 Vulkan 仅支持 Windows x64。";
        if (!requested()) return "使用游戏的图形设备，不创建额外的独立设备。";
        if (!eligible()) return "此选项需要 DirectComposition，请检查启动参数。";
        return detail;
    }
    public static void window(String name, String gpu) {
        host = name;
        adapter = gpu == null || gpu.isBlank() ? "显卡信息未提供" : gpu;
    }
    public static void starting() {
        active = false;
        outputGpu = null;
        status = host + " · 正在初始化 DX12";
        detail = "正在检查驱动、共享纹理和同步功能。";
    }
    public static void startingComposition() {
        active = false;
        outputGpu = null;
        status = host + " · 正在初始化 DirectComposition";
        detail = "正在准备 " + selected.label + " 和 DXGI 交换链，期间界面跟随游戏。";
    }
    public static void composition(int width, int height, boolean fallback, String gpu) {
        outputGpu = gpu;
        active = true;
        status = fallback ? host + " · 本帧含游戏合成图层" : "DirectComposition · " + width + " × " + height + " · " + selected.label;
        detail = fallback ? "依赖游戏纹理或顶层叠加的图层由游戏合成，恢复普通界面后自动切回。"
                : selected.label + " 独立线程 · DXGI 三缓冲 · 独立 Present。播放进度与逐字高亮可在游戏帧间更新。";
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
        status = host + (vulkan() ? " · 独立 Vulkan 未启用" : " · DX12 未启用");
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        String reason = String.valueOf(cause.getMessage());
        if (reason.contains("ABI")) detail = "原生库与模组版本不匹配，请使用同一构建的文件。";
        else if (vulkan()) detail = "请检查 Vulkan 1.2、同一显卡上的 DX12 共享纹理和时间线信号量支持。已恢复游戏渲染。";
        else if (reason.contains("external memory") || reason.contains("LUID") || reason.contains("node mask"))
            detail = "驱动不支持所需的共享纹理、同步或适配器匹配。请更新显卡驱动。";
        else if (cause instanceof java.io.IOException || cause instanceof UnsatisfiedLinkError)
            detail = "无法加载 DX12 原生库。请检查安装包、文件权限或启动器指定的 DLL。";
        else detail = "设备初始化或提交失败，已恢复游戏渲染。请查看 Muonium/DX12 或 Muonium/DComp 日志。";
    }
    public static void stopped() {
        active = false;
        outputGpu = null;
        status = host + " · 等待界面绘制";
        detail = "下一次界面绘制时检查独立渲染可用性。";
    }
}

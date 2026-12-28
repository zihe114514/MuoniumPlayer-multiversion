package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.render.d3d12.RenderMode;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

final class RenderingHudSection {
    private RenderingHudSection() {}

    static Category create() {
        return new Category("渲染方式", "选择播放器与 HUD 的图形后端", 0xFF4CA6ED, HudSettingsIcons.FULLSCREEN,
                new Group("界面渲染", HudSettingsIcons.FULLSCREEN,
                        backend(),
                        choice("独立渲染帧率", "只限制独立界面。实时玻璃和世界歌词跟随游戏帧率",
                                RenderMode::fpsLabel, RenderingHudSection::cycle,
                                new String[]{"30 FPS", "60 FPS", "90 FPS", "120 FPS", "144 FPS", "240 FPS", "无限制"},
                                RenderingHudSection::setRate, RenderMode::requested)),
                new Group("运行详情", HudSettingsIcons.INFO,
                        info("当前后端", "实际运行状态", RenderMode::current),
                        info("窗口与显卡", "游戏图形设备", RenderMode::device),
                        info("提交方式", "线程、缓冲与兼容性", RenderMode::details)));
    }

    private static Entry backend() {
        Entry entry = choice("渲染后端", "仅影响播放器和 HUD，初始化失败会自动回退",
                () -> RenderMode.selected().label,
                () -> RenderMode.select(switch (RenderMode.selected()) {
                    case HOST -> RenderMode.Backend.DX12;
                    case DX12 -> RenderMode.Backend.VULKAN;
                    case VULKAN -> RenderMode.Backend.HOST;
                }),
                new String[]{"跟随游戏", "Direct3D 12", "Vulkan"},
                choice -> {
                    for (RenderMode.Backend b : RenderMode.Backend.values())
                        if (b.label.equals(choice)) RenderMode.select(b);
                },
                new String[]{"默认。使用游戏的图形设备，显存占用较低。",
                        "Windows x64 独立呈现。游戏仍可使用 OpenGL 或 Vulkan，支持在游戏内切换。",
                        "用 Vulkan 独立绘制，DXGI 呈现。需要 Windows x64、Vulkan 1.2 和同显卡 DX12 互通。"});
        return RenderMode.windowsX64() ? entry : entry.restrictTo(RenderMode.Backend.HOST.label, "仅 Windows x64");
    }

    private static void setRate(String value) {
        switch (value) {
            case "无限制" -> RenderMode.limit(RenderMode.UNLIMITED);
            case "30 FPS", "60 FPS", "90 FPS", "120 FPS", "144 FPS", "240 FPS" ->
                    RenderMode.limit(Integer.parseInt(value.substring(0, value.indexOf(' '))));
        }
    }

    private static void cycle() {
        RenderMode.limit(switch (RenderMode.fps()) {
            case 30 -> 60;
            case 60 -> 90;
            case 90 -> 120;
            case 120 -> 144;
            case 144 -> 240;
            case 240 -> RenderMode.UNLIMITED;
            default -> 30;
        });
    }
}

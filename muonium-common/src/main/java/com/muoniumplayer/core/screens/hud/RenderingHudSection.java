package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.render.d3d12.RenderMode;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

final class RenderingHudSection {
    private RenderingHudSection() {}

    static Category create() {
        return new Category("渲染方式", "选择播放器与 HUD 的图形后端", 0xFF4CA6ED, HudSettingsIcons.FULLSCREEN,
                new Group("界面渲染", HudSettingsIcons.FULLSCREEN,
                        choice("渲染后端", "只影响本模组。切换在帧与帧之间生效，初始化失败时自动回退。",
                                () -> RenderMode.requested() ? "Direct3D 12" : "跟随游戏",
                                () -> RenderMode.select(!RenderMode.requested()),
                                new String[]{"跟随游戏", "Direct3D 12"},
                                choice -> RenderMode.select("Direct3D 12".equals(choice)),
                                new String[]{"默认。使用游戏的图形设备，显存占用较低。",
                                        "实验性。需要 Windows x64 和 OpenGL 窗口。独立呈现或共享纹理合成见运行详情。"}),
                        choice("独立渲染帧率", "只限制独立线程提交。实时玻璃与世界歌词跟随游戏，游戏帧率不变。",
                                () -> RenderMode.fps() + " FPS", RenderingHudSection::cycle,
                                new String[]{"30 FPS", "60 FPS", "90 FPS", "120 FPS", "144 FPS", "240 FPS"},
                                RenderingHudSection::setRate, RenderMode::requested)),
                new Group("运行详情", HudSettingsIcons.INFO,
                        info("当前后端", "实际运行状态", RenderMode::current),
                        info("窗口与显卡", "游戏图形设备", RenderMode::device),
                        info("提交方式", "线程、缓冲与兼容性", RenderMode::details)));
    }

    private static void setRate(String value) {
        switch (value) {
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
            default -> 30;
        });
    }
}

package com.muoniumplayer.core.screens.hud;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.ThemeColorSource;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;

import java.util.function.Consumer;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 外观设置分类的条目定义。 */
final class AppearanceHudSection {
    private AppearanceHudSection() {}

    static Category create() {
        Entry themeChoice = choice("播放器主题", "选择基础主题和玻璃效果",
                () -> NCMTheme.getCurrentName(), () -> applyTheme(NCMTheme.next()), themeChoices(), HudSettingsModel::setThemeChoice);

        return new Category("外观设置", hasGameUi() ? "播放器主题、真玻璃材质与布局" : "播放器主题与布局", 0xFFE59AC8, HudSettingsIcons.PALETTE,
                theme(themeChoice),
                layout(),
                glass().gameOnly());
    }

    private static Group theme(Entry themeChoice) {
        return new Group("主题与颜色", HudSettingsIcons.PALETTE,
            themeChoice,
            choice("全局配色", "跟随封面取色，切歌时自动更新",
                    () -> ThemeColorSource.current().getDisplayName(), ThemeColorSource::next,
                    ThemeColorSource.names(), ThemeColorSource::select).sample(MotionSample.COLOR),
            themeGrid());
    }

    private static Group layout() {
        return new Group("布局", HudSettingsIcons.RULER,
            slider(HudSetting.LYRIC_SEARCH_UI_SCALE,
                    "同时缩放选词窗口和文字，超过 1.5× 时窗口会变扁"));
    }

    // 这一节以「主题是真玻璃类（液态玻璃 / 琉璃）」为前提：别的主题下整节置灰，见 lockGlassGroup。
    private static Group glass() {
        return new Group("真玻璃材质", HudSettingsIcons.SPARKLE,
            toggle("播放器面板用真玻璃", "透出游戏画面。需选「液态玻璃」或「琉璃」主题",
                    () -> HudConfig.glassSurfacePlayer, () -> {
                        HudConfig.glassSurfacePlayer = !HudConfig.glassSurfacePlayer;
                        saveNow();
                    }),
            // 这四个开关说的是「哪一面用真玻璃」，不是各功能自己的总开关：标签带上「用真玻璃」，
            // 免得在这里看到「灵动岛」以为是在关掉灵动岛本身。
            toggle("灵动岛用真玻璃", "让岛内背景透出游戏画面，回弹胶囊除外",
                    () -> HudConfig.glassSurfaceIsland, () -> {
                        HudConfig.glassSurfaceIsland = !HudConfig.glassSurfaceIsland;
                        saveNow();
                    }),
            toggle("桌面歌词用真玻璃", "让歌词卡片透出游戏背景",
                    () -> HudConfig.glassSurfaceDesktopLyric, () -> {
                        HudConfig.glassSurfaceDesktopLyric = !HudConfig.glassSurfaceDesktopLyric;
                        saveNow();
                    }),
            toggle("设置界面用真玻璃", "让 HUD 编辑器透出游戏背景",
                    () -> HudConfig.glassSurfaceEditors, () -> {
                        HudConfig.glassSurfaceEditors = !HudConfig.glassSurfaceEditors;
                        saveNow();
                    }),
            experimentalGlass(),
            liveCapture(),
            choice("背景采集分辨率", "调低可减轻渲染负担，玻璃背后的画面会稍模糊",
                    () -> glassScaleName(HudConfig.glassBackdropScale), () -> setGlassScale(glassScaleName(HudConfig.glassBackdropScale == 1
                                    ? 2 : (HudConfig.glassBackdropScale == 2 ? 4 : 1))), GLASS_SCALE_CHOICES, new Consumer<String>() {
                        public void accept(String value) {
                            setGlassScale(value);
                        }
                    }),
            slider(HudSetting.GLASS_BLUR, "设为 0 可看清背景，保留玻璃质感"),
            slider(HudSetting.GLASS_TINT, "调高后底色更浓，背景更淡"),
            slider(HudSetting.GLASS_EDGE_GLOW, "设为 0 只关闭边缘高光"),
            // 四个模糊倍率各自只对「开着的那一面」生效：那一面关掉时置灰保留。
            slider(HudSetting.GLASS_BLUR_PLAYER, "开启面板真玻璃后生效，1× 跟随全局")
                    .lockedWhen(() -> !HudConfig.glassSurfacePlayer, "先开启「播放器面板用真玻璃」"),
            slider(HudSetting.GLASS_BLUR_ISLAND, "开启灵动岛真玻璃后生效，1× 跟随全局")
                    .lockedWhen(() -> !HudConfig.glassSurfaceIsland, "先开启「灵动岛用真玻璃」"),
            slider(HudSetting.GLASS_BLUR_LYRIC, "开启歌词真玻璃后生效，1× 跟随全局")
                    .lockedWhen(() -> !HudConfig.glassSurfaceDesktopLyric, "先开启「桌面歌词用真玻璃」"),
            slider(HudSetting.GLASS_BLUR_EDITORS, "开启设置界面真玻璃后生效，1× 跟随全局")
                    .lockedWhen(() -> !HudConfig.glassSurfaceEditors, "先开启「设置界面用真玻璃」"));
    }

    private static Entry experimentalGlass() {
        return toggle("真玻璃（实验·Mesa 渲染器）", "部分手机可能掉帧。MobileGlues 和 MobileGL 不支持",
                () -> HudConfig.glassMobileExperimental, () -> {
                    HudConfig.glassMobileExperimental = !HudConfig.glassMobileExperimental;
                    com.muoniumplayer.core.rendering.GlassMobileTier
                            .setUserOptIn(HudConfig.glassMobileExperimental);
                    saveNow();
                });
    }

    private static Entry liveCapture() {
        return toggle("实时背景采集", "玻璃背景从每秒 30 次改为逐帧更新，可能降低帧率",
                () -> HudConfig.glassRealtimeCapture, () -> {
                    HudConfig.glassRealtimeCapture = !HudConfig.glassRealtimeCapture;
                    saveNow();
                });
    }
}

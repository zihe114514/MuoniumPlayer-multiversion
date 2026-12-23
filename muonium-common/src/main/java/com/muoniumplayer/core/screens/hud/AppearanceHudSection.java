package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;

import java.util.function.Consumer;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 外观设置分类的条目定义。 */
final class AppearanceHudSection {
    private AppearanceHudSection() {}

    static Category create() {
        Entry themeChoice = choice("播放器主题", "一键换整套配色。",
                () -> NCMTheme.getCurrentName(), () -> applyTheme(NCMTheme.next()), themeChoices(), HudSettingsModel::setThemeChoice);

        return new Category("外观设置", "播放器主题、真玻璃材质与布局", 0xFFE59AC8, HudSettingsIcons.PALETTE,
                theme(themeChoice),
                layout(),
                glass());
    }

    private static Group theme(Entry themeChoice) {
        return new Group("主题与颜色", HudSettingsIcons.PALETTE,
            themeChoice,
            themeGrid());
    }

    private static Group layout() {
        return new Group("布局", HudSettingsIcons.RULER,
            slider(HudSetting.LYRIC_SEARCH_UI_SCALE,
                    "手动选词那个弹窗的整体大小，文字和间距一起放大。默认偏小，觉得字太小就调大。"
                    + "超过 1.5× 以后弹窗会变得偏扁。改完立刻生效。"));
    }

    // 这一节以「主题是真玻璃类（液态玻璃 / 琉璃）」为前提：别的主题下整节置灰，见 lockGlassGroup。
    private static Group glass() {
        return new Group("真玻璃材质", HudSettingsIcons.SPARKLE,
            toggle("播放器面板用真玻璃", "让播放器面板像真正的玻璃，能透出后面的游戏画面。"
                    + "要先把「播放器主题」换成「液态玻璃」或「琉璃」才有效。手机上不能用。",
                    () -> HudConfig.glassSurfacePlayer, () -> {
                        HudConfig.glassSurfacePlayer = !HudConfig.glassSurfacePlayer;
                        saveNow();
                    }),
            // 这四个开关说的是「哪一面用真玻璃」，不是各功能自己的总开关：标签带上「用真玻璃」，
            // 免得在这里看到「灵动岛」以为是在关掉灵动岛本身。
            toggle("灵动岛用真玻璃", "让顶部的灵动岛也用真玻璃。"
                    + "「回弹胶囊」样式不支持。",
                    () -> HudConfig.glassSurfaceIsland, () -> {
                        HudConfig.glassSurfaceIsland = !HudConfig.glassSurfaceIsland;
                        saveNow();
                    }),
            toggle("桌面歌词用真玻璃", "让屏幕下方的歌词卡片也用真玻璃。",
                    () -> HudConfig.glassSurfaceDesktopLyric, () -> {
                        HudConfig.glassSurfaceDesktopLyric = !HudConfig.glassSurfaceDesktopLyric;
                        saveNow();
                    }),
            toggle("设置界面用真玻璃", "让 HUD 编辑界面也用真玻璃。",
                    () -> HudConfig.glassSurfaceEditors, () -> {
                        HudConfig.glassSurfaceEditors = !HudConfig.glassSurfaceEditors;
                        saveNow();
                    }),
            experimentalGlass(),
            liveCapture(),
            choice("背景采集分辨率", "玻璃后面的画面用多清晰的图像。"
                    + "调小更省性能，但画面会略糊。电脑卡的话，调小这里比调低「玻璃模糊」更有效。",
                    () -> glassScaleName(HudConfig.glassBackdropScale), () -> setGlassScale(glassScaleName(HudConfig.glassBackdropScale == 1
                                    ? 2 : (HudConfig.glassBackdropScale == 2 ? 4 : 1))), GLASS_SCALE_CHOICES, new Consumer<String>() {
                        public void accept(String value) {
                            setGlassScale(value);
                        }
                    }),
            slider(HudSetting.GLASS_BLUR, "玻璃后面的画面有多模糊。0 是完全清晰（玻璃效果还在）。"),
            slider(HudSetting.GLASS_TINT, "玻璃自己的颜色有多浓。0 是完全透明，"
                    + "1 是几乎看不见后面，字最清楚。"),
            slider(HudSetting.GLASS_EDGE_GLOW, "玻璃边缘的亮光有多强。0 是没有亮光（玻璃效果还在）。"),
            // 四个模糊倍率各自只对「开着的那一面」生效：那一面关掉时置灰保留。
            slider(HudSetting.GLASS_BLUR_PLAYER, "单独调播放器面板这一面的模糊程度，是在上面「玻璃模糊」的基础上再乘的倍数。"
                    + "1 是和全局一样。只在「播放器面板用真玻璃」打开时有效。")
                    .lockedWhen(() -> !HudConfig.glassSurfacePlayer),
            slider(HudSetting.GLASS_BLUR_ISLAND, "单独调灵动岛的模糊倍数。灵动岛很小，"
                    + "太糊会看不清轮廓，所以默认比面板轻一些。只在「灵动岛用真玻璃」打开时有效。")
                    .lockedWhen(() -> !HudConfig.glassSurfaceIsland),
            slider(HudSetting.GLASS_BLUR_LYRIC, "单独调歌词卡片的模糊倍数。歌词卡片后面通常是"
                    + "亮的天空和树叶，糊一点字才看得清。只在「桌面歌词用真玻璃」打开时有效。")
                    .lockedWhen(() -> !HudConfig.glassSurfaceDesktopLyric),
            slider(HudSetting.GLASS_BLUR_EDITORS, "单独调 HUD 编辑界面的模糊倍数。"
                    + "编辑时要看清控件，调低一点会更清楚。只在「设置界面用真玻璃」打开时有效。")
                    .lockedWhen(() -> !HudConfig.glassSurfaceEditors));
    }

    private static Entry experimentalGlass() {
        return toggle("真玻璃（实验·Mesa 渲染器）", "实验功能，只在部分手机上出现。"
                + "开了真玻璃可能会卡，卡了就关掉。"
                + "用 MobileGlues 或 MobileGL 时这一项无效。",
                () -> HudConfig.glassMobileExperimental, () -> {
                    HudConfig.glassMobileExperimental = !HudConfig.glassMobileExperimental;
                    com.muoniumplayer.core.rendering.GlassMobileTier
                            .setUserOptIn(HudConfig.glassMobileExperimental);
                    saveNow();
                });
    }

    private static Entry liveCapture() {
        return toggle("实时背景采集", "让玻璃后面的画面每一帧都跟着游戏动，更流畅。"
                + "默认是每秒更新 30 次。"
                + "这个功能比较吃性能，电脑配置好再开，"
                + "配置一般开着会掉帧。"
                + "关掉不影响真玻璃的其它效果。",
                () -> HudConfig.glassRealtimeCapture, () -> {
                    HudConfig.glassRealtimeCapture = !HudConfig.glassRealtimeCapture;
                    saveNow();
                });
    }
}

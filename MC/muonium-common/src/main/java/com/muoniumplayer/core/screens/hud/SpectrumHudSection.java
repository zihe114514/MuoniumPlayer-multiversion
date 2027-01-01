package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 音乐频谱分类的条目定义。 */
final class SpectrumHudSection {
    private SpectrumHudSection() {}

    static Category create() {
        Entry spectrumColorChoice = choice("频谱配色", "跟随主题或从专辑封面取色",
                () -> HudConfig.spectrumColorSource == 1 ? "封面取色" : "跟随主题",
                () -> { HudConfig.spectrumColorSource = 1 - HudConfig.spectrumColorSource; saveNow(); },
                new String[]{"跟随主题", "封面取色"},
                value -> { HudConfig.spectrumColorSource = "封面取色".equals(value) ? 1 : 0; saveNow(); }).sample(MotionSample.COLOR)
                // 频谱关着时置灰保留（配色是频谱的一部分）。
                .lockedWhen(() -> !HudConfig.spectrumEnabled, "先开启「音乐频谱」");

        return new Category("音乐频谱", "跟着音乐跳动的柱状频谱", 0xFFB58CFF, HudSettingsIcons.NOTE,
                display(),
                inGame(),
                player(),
                colors(spectrumColorChoice));
    }

    private static Group display() {
        return new Group("显示", HudSettingsIcons.NOTE,
            toggle("音乐频谱", "用跳动的柱形显示音乐频谱",
                    () -> HudConfig.spectrumEnabled,
                    () -> { HudConfig.spectrumEnabled = !HudConfig.spectrumEnabled; saveNow(); }),
            toggle("游戏内显示", "在游戏画面底部显示频谱",
                    () -> HudConfig.spectrumInHud,
                    () -> { HudConfig.spectrumInHud = !HudConfig.spectrumInHud; saveNow(); })
                    .lockedWhen(() -> !HudConfig.spectrumEnabled, "先开启「音乐频谱」"),
            toggle("播放器内显示", "在播放栏和全屏歌词页显示频谱",
                    () -> HudConfig.spectrumInPlayer,
                    () -> { HudConfig.spectrumInPlayer = !HudConfig.spectrumInPlayer; saveNow(); })
                    .lockedWhen(() -> !HudConfig.spectrumEnabled, "先开启「音乐频谱」"));
    }

    private static Group inGame() {
        return new Group("游戏内样式", HudSettingsIcons.NOTE,
            choice("频谱风格", "全宽铺开，或在中间为快捷栏留空",
                    () -> HudConfig.spectrumHudStyle == 1 ? "两侧留空" : "底部全宽",
                    () -> { HudConfig.spectrumHudStyle = HudConfig.spectrumHudStyle == 1 ? 0 : 1; saveNow(); },
                    new String[]{"底部全宽", "两侧留空"},
                    value -> { HudConfig.spectrumHudStyle = "两侧留空".equals(value) ? 1 : 0; saveNow(); })
                    .illustrate(Preview.SPECTRUM)
                    .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInHud, "开启音乐频谱和游戏内显示"),
            // 柱数只被「底部全宽」样式读取（MusicSpectrumRenderer 只在 fullWidth 分支里取 barLimit）；
            // 「两侧留空」是固定两翼，这一项对它没有作用，所以该样式下置灰。
            choice("全宽频谱柱数", "柱数越多越密，选「自定义」可细调",
                    () -> spectrumBarCountPresetLabel(),
                    () -> { HudConfig.spectrumBarCountPreset = (HudConfig.spectrumBarCountPreset + 1) % SPECTRUM_BAR_COUNT_CHOICES.length; saveNow(); },
                    SPECTRUM_BAR_COUNT_CHOICES, HudSettingsModel::setSpectrumBarCountPreset).sample(MotionSample.SPECTRUM)
                    .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInHud
                            || HudConfig.spectrumHudStyle == 1, "开启游戏内频谱并选择「底部全宽」"),
            // 自定义柱数是「全宽频谱柱数 = 自定义」这一档的延伸：没选到那一档时收起。
            slider(HudSetting.SPECTRUM_BAR_COUNT_CUSTOM, "精确调整全宽频谱的密度",
                    () -> HudConfig.spectrumEnabled && HudConfig.spectrumInHud
                            && HudConfig.spectrumBarCountPreset == 5));
    }

    private static Group player() {
        return new Group("播放器样式", HudSettingsIcons.NOTE,
            choice("全屏播放器频谱", "铺满底部，或分列在左右两侧",
                    () -> HudConfig.spectrumFullscreenStyle == 1 ? "两侧铺开" : "底部全宽",
                    () -> { HudConfig.spectrumFullscreenStyle = HudConfig.spectrumFullscreenStyle == 1 ? 0 : 1; saveNow(); },
                    new String[]{"底部全宽", "两侧铺开"},
                    value -> { HudConfig.spectrumFullscreenStyle = "两侧铺开".equals(value) ? 1 : 0; saveNow(); })
                    .illustrate(Preview.SPECTRUM)
                    .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInPlayer, "开启音乐频谱和播放器内显示"));
    }

    // 下面三项游戏内与播放器内两条路径共用（MusicSpectrumRenderer 的 opacity / heightScale / 配色），
    // 所以只跟频谱总开关走，不跟某一侧。
    private static Group colors(Entry spectrumColorChoice) {
        return new Group("配色与外观", HudSettingsIcons.PALETTE,
            spectrumColorChoice,
            slider(HudSetting.SPECTRUM_OPACITY, "调低可减少对游戏画面的遮挡")
                    .lockedWhen(() -> !HudConfig.spectrumEnabled, "先开启「音乐频谱」"),
            slider(HudSetting.SPECTRUM_HEIGHT, "调整频谱柱的显示高度")
                    .lockedWhen(() -> !HudConfig.spectrumEnabled, "先开启「音乐频谱」"));
    }
}

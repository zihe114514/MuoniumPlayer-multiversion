package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 音乐频谱分类的条目定义。 */
final class SpectrumHudSection {
    private SpectrumHudSection() {}

    static Category create() {
        Entry spectrumColorChoice = choice("频谱配色", "用主题色，还是跟着专辑封面变色。",
                () -> HudConfig.spectrumColorSource == 1 ? "封面取色" : "跟随主题",
                () -> { HudConfig.spectrumColorSource = 1 - HudConfig.spectrumColorSource; saveNow(); },
                new String[]{"跟随主题", "封面取色"},
                value -> { HudConfig.spectrumColorSource = "封面取色".equals(value) ? 1 : 0; saveNow(); })
                // 频谱关着时置灰保留（配色是频谱的一部分）。
                .lockedWhen(() -> !HudConfig.spectrumEnabled);

        return new Category("音乐频谱", "跟着音乐跳动的柱状频谱", 0xFFB58CFF, HudSettingsIcons.NOTE,
                display(),
                inGame(),
                player(),
                colors(spectrumColorChoice));
    }

    private static Group display() {
        return new Group("显示", HudSettingsIcons.NOTE,
            toggle("音乐频谱", "在屏幕上显示跟着音乐跳动的柱子。关掉不影响播放。",
                    () -> HudConfig.spectrumEnabled,
                    () -> { HudConfig.spectrumEnabled = !HudConfig.spectrumEnabled; saveNow(); }),
            toggle("游戏内显示", "游戏画面底部显示频谱。",
                    () -> HudConfig.spectrumInHud,
                    () -> { HudConfig.spectrumInHud = !HudConfig.spectrumInHud; saveNow(); })
                    .lockedWhen(() -> !HudConfig.spectrumEnabled),
            toggle("播放器内显示", "在播放器底部和全屏歌词页显示频谱。颜色跟随主题或封面。",
                    () -> HudConfig.spectrumInPlayer,
                    () -> { HudConfig.spectrumInPlayer = !HudConfig.spectrumInPlayer; saveNow(); })
                    .lockedWhen(() -> !HudConfig.spectrumEnabled));
    }

    private static Group inGame() {
        return new Group("游戏内样式", HudSettingsIcons.NOTE,
            choice("频谱风格", "频谱铺满底部，还是分成左右两块、把中间留给快捷栏。",
                    () -> HudConfig.spectrumHudStyle == 1 ? "两侧留空" : "底部全宽",
                    () -> { HudConfig.spectrumHudStyle = HudConfig.spectrumHudStyle == 1 ? 0 : 1; saveNow(); },
                    new String[]{"底部全宽", "两侧留空"},
                    value -> { HudConfig.spectrumHudStyle = "两侧留空".equals(value) ? 1 : 0; saveNow(); })
                    .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInHud),
            // 柱数只被「底部全宽」样式读取（MusicSpectrumRenderer 只在 fullWidth 分支里取 barLimit）；
            // 「两侧留空」是固定两翼，这一项对它没有作用，所以该样式下置灰。
            choice("全宽频谱柱数", "柱子有多少根，越多越细密。选「自定义」可以用下面的滑块随便调。",
                    () -> spectrumBarCountPresetLabel(),
                    () -> { HudConfig.spectrumBarCountPreset = (HudConfig.spectrumBarCountPreset + 1) % SPECTRUM_BAR_COUNT_CHOICES.length; saveNow(); },
                    SPECTRUM_BAR_COUNT_CHOICES, HudSettingsModel::setSpectrumBarCountPreset)
                    .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInHud
                            || HudConfig.spectrumHudStyle == 1),
            // 自定义柱数是「全宽频谱柱数 = 自定义」这一档的延伸：没选到那一档时收起。
            slider(HudSetting.SPECTRUM_BAR_COUNT_CUSTOM, "自己定柱子有几根。",
                    () -> HudConfig.spectrumEnabled && HudConfig.spectrumInHud
                            && HudConfig.spectrumBarCountPreset == 5));
    }

    private static Group player() {
        return new Group("播放器样式", HudSettingsIcons.NOTE,
            choice("全屏播放器频谱", "铺满播放器底部，还是分成左右两块。",
                    () -> HudConfig.spectrumFullscreenStyle == 1 ? "两侧铺开" : "底部全宽",
                    () -> { HudConfig.spectrumFullscreenStyle = HudConfig.spectrumFullscreenStyle == 1 ? 0 : 1; saveNow(); },
                    new String[]{"底部全宽", "两侧铺开"},
                    value -> { HudConfig.spectrumFullscreenStyle = "两侧铺开".equals(value) ? 1 : 0; saveNow(); })
                    .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInPlayer));
    }

    // 下面三项游戏内与播放器内两条路径共用（MusicSpectrumRenderer 的 opacity / heightScale / 配色），
    // 所以只跟频谱总开关走，不跟某一侧。
    private static Group colors(Entry spectrumColorChoice) {
        return new Group("配色与外观", HudSettingsIcons.PALETTE,
            spectrumColorChoice,
            slider(HudSetting.SPECTRUM_OPACITY, "频谱有多透明。一直开着的话，调低一点不那么挡视线。")
                    .lockedWhen(() -> !HudConfig.spectrumEnabled),
            slider(HudSetting.SPECTRUM_HEIGHT, "频谱有多高。")
                    .lockedWhen(() -> !HudConfig.spectrumEnabled));
    }
}

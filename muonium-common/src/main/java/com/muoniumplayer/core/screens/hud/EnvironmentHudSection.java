package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsSettings;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 场景声学分类的条目定义。 */
final class EnvironmentHudSection {
    private EnvironmentHudSection() {}

    static Category create() {
        return new Category("场景声学", "按听者所处的环境实时修饰播放输出", 0xFF65C18C, HudSettingsIcons.SPEED,
                // 总开关自己不该带条件：原先挂的是 worldLyricsEnabled（3D 歌词的开关），
                // 两个功能并不相干，结果 3D 歌词关着时整个场景声学都看不到。
                master(),
                effects());
    }

    private static Group master() {
        return new Group("总开关与强度", HudSettingsIcons.SPEED,
            toggle("场景声学", "让你听到的音乐跟着所在环境变。关掉后音乐保持原样，也不耗性能。",
                    AcousticsSettings::isEnabled,
                    () -> AcousticsSettings.setEnabled(!AcousticsSettings.isEnabled())),
            choice("声场强度", "环境效果有多明显。",
                    () -> Math.round(AcousticsSettings.strengthPercent() / 25f) * 25 + "%",
                    () -> AcousticsSettings.setStrengthPercent(
                            AcousticsSettings.strengthPercent() >= 100 ? 25
                                    : AcousticsSettings.strengthPercent() / 25 * 25 + 25),
                    new String[] {"25%", "50%", "75%", "100%"}, v -> { })
                    .lockedWhen(() -> !AcousticsSettings.isEnabled()));
    }

    // 三种环境是各自的触发条件；总开关关着时它们全部置灰保留。
    private static Group effects() {
        return new Group("环境效果", HudSettingsIcons.SPEED,
            toggle("水面之下", "潜到水下时，音乐听起来是闷闷的。",
                    AcousticsSettings::isSubmersion,
                    () -> AcousticsSettings.setSubmersion(!AcousticsSettings.isSubmersion()))
                    .lockedWhen(() -> !AcousticsSettings.isEnabled()),
            toggle("封闭空间", "在洞里或封闭的房间里时，音乐带回声。",
                    AcousticsSettings::isEnclosure,
                    () -> AcousticsSettings.setEnclosure(!AcousticsSettings.isEnclosure()))
                    .lockedWhen(() -> !AcousticsSettings.isEnabled()),
            toggle("降水天气", "下雨、下雪、打雷时，把音乐调小一点，让雨声更清楚。",
                    AcousticsSettings::isRainfall,
                    () -> AcousticsSettings.setRainfall(!AcousticsSettings.isRainfall()))
                    .lockedWhen(() -> !AcousticsSettings.isEnabled()));
    }
}

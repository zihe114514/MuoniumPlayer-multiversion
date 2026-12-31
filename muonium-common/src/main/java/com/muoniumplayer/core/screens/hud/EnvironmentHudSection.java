package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsSettings;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 场景声学分类的条目定义。 */
final class EnvironmentHudSection {
    private EnvironmentHudSection() {}

    private static final String[] STRENGTH = {"25%", "50%", "75%", "100%"};

    static void selectStrength(String label, java.util.function.IntConsumer write) {
        for (int i = 0; i < STRENGTH.length; i++) {
            if (STRENGTH[i].equals(label)) {
                write.accept((i + 1) * 25);
                return;
            }
        }
    }

    static Category create() {
        return new Category("场景声学", "让音乐随周围环境变化", 0xFF65C18C, HudSettingsIcons.SPEED,
                // 总开关自己不该带条件：原先挂的是 worldLyricsEnabled（3D 歌词的开关），
                // 两个功能并不相干，结果 3D 歌词关着时整个场景声学都看不到。
                master(),
                effects());
    }

    private static Group master() {
        return new Group("总开关与强度", HudSettingsIcons.SPEED,
            toggle("场景声学", "音乐随水下、天气和室内环境变化",
                    AcousticsSettings::isEnabled,
                    () -> AcousticsSettings.setEnabled(!AcousticsSettings.isEnabled())),
            choice("声场强度", "调节环境对声音的影响",
                    () -> Math.round(AcousticsSettings.strengthPercent() / 25f) * 25 + "%",
                    () -> AcousticsSettings.setStrengthPercent(
                            AcousticsSettings.strengthPercent() >= 100 ? 25
                                    : AcousticsSettings.strengthPercent() / 25 * 25 + 25),
                    STRENGTH, value -> selectStrength(value, AcousticsSettings::setStrengthPercent))
                    .sample(MotionSample.ROOM)
                    .lockedWhen(() -> !AcousticsSettings.isEnabled(), "先开启「场景声学」"));
    }

    // 三种环境是各自的触发条件；总开关关着时它们全部置灰保留。
    private static Group effects() {
        return new Group("环境效果", HudSettingsIcons.SPEED,
            toggle("水面之下", "潜入水下时让音乐变得低沉",
                    AcousticsSettings::isSubmersion,
                    () -> AcousticsSettings.setSubmersion(!AcousticsSettings.isSubmersion())).sample(MotionSample.WATER)
                    .lockedWhen(() -> !AcousticsSettings.isEnabled(), "先开启「场景声学」"),
            toggle("封闭空间", "在洞穴和封闭房间里加入回声",
                    AcousticsSettings::isEnclosure,
                    () -> AcousticsSettings.setEnclosure(!AcousticsSettings.isEnclosure())).sample(MotionSample.ECHO)
                    .lockedWhen(() -> !AcousticsSettings.isEnabled(), "先开启「场景声学」"),
            toggle("降水天气", "雨雪或雷暴时稍微降低音乐音量",
                    AcousticsSettings::isRainfall,
                    () -> AcousticsSettings.setRainfall(!AcousticsSettings.isRainfall())).sample(MotionSample.RAIN)
                    .lockedWhen(() -> !AcousticsSettings.isEnabled(), "先开启「场景声学」"));
    }
}

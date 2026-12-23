package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.cine.CineSettings;
import com.muoniumplayer.core.ncm.music.MusicSpin;
import com.muoniumplayer.core.ncm.music.TransparentMode;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.HudSetting;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 娱乐分类的条目定义。 */
final class EntertainmentHudSection {
    private EntertainmentHudSection() {}

    static Category create() {
        return new Category("娱乐", "整活特效：跟着节拍压扁、转圈、甩头与自动运镜", 0xFFB58CFF, HudSettingsIcons.SPEED,
                transparent(),
                spin(),
                camera());
    }

    private static Group transparent() {
        return new Group("通透模式", HudSettingsIcons.SPEED,
            toggle("通透模式", "整活特效：跟着音乐节拍，把附近的生物和玩家像果冻一样压扁再弹回来。只有你自己看得到。",
                    TransparentMode::isEnabled,
                    () -> TransparentMode.setEnabled(!TransparentMode.isEnabled())),
            // 通透模式关着时，它的三个参数置灰保留。
            toggle("镜头跟随压扁", "开了以后自己的视角也跟着上下晃，第一人称会颠。关掉则视角不动。",
                    TransparentMode::cameraFollows,
                    () -> TransparentMode.setCameraFollows(!TransparentMode.cameraFollows()))
                    .lockedWhen(() -> !TransparentMode.isEnabled()),
            slider(HudSetting.TRANSPARENT_COMPRESSION,
                    "鼓点最响的时候压多扁。50% 就是压到一半高。")
                    .lockedWhen(() -> !TransparentMode.isEnabled()),
            slider(HudSetting.TRANSPARENT_WIDTH,
                    "压扁的同时往两边胖多少。50% 就是胖一半。")
                    .lockedWhen(() -> !TransparentMode.isEnabled()));
    }

    // 陀螺模式与通透模式是两个互不相干的特效（各自一份配置文件，实现里互不读取），
    // 只是共用同一套弹簧积分器参数。它的总开关不带任何前置条件。
    private static Group spin() {
        return new Group("陀螺模式", HudSettingsIcons.SPEED,
            toggle("陀螺模式", "整活特效：跟着音乐节拍，让人物每一拍转一下，默认四拍一圈。什么歌都能自动卡上拍。",
                    MusicSpin::isEnabled,
                    () -> MusicSpin.setEnabled(!MusicSpin.isEnabled())),
            // 陀螺模式关着时，它的参数与头部加戏置灰保留。
            choice("转给谁看", "「只本机画面」只有你自己看得到。另外两档别人也看得到，但在服务器上像作弊软件，可能被封号，风险自负。",
                    MusicSpin::modeLabel,
                    MusicSpin::cycleMode,
                    MusicSpin.modeLabels(),
                    MusicSpin::setModeByLabel)
                    .lockedWhen(() -> !MusicSpin.isEnabled()),
            choice("转谁", "你自己屏幕上，谁跟着音乐转。选了会让别人也看到的档位时，转的永远是你自己。",
                    MusicSpin::rangeLabel,
                    MusicSpin::cycleRange,
                    MusicSpin.rangeLabels(),
                    MusicSpin::setRangeByLabel)
                    .lockedWhen(() -> !MusicSpin.isEnabled()),
            slider(HudSetting.SPIN_STEP,
                    "每一拍转多少度。90° 是四拍一圈，180° 是两拍一圈。歌越快转得越快。")
                    .lockedWhen(() -> !MusicSpin.isEnabled()),
            slider(HudSetting.SPIN_BASE_SPEED,
                    "两拍之间也慢慢转，而不是停住等下一拍。0 是只在拍点上转。数值越大转得越快。")
                    .lockedWhen(() -> !MusicSpin.isEnabled()),
            toggle("头乱晃", "让头部也跟着动，有左右乱晃、低头旋转、360°转头三种。暂停时头会慢慢转回来。",
                    MusicSpin::isHeadShakeEnabled,
                    () -> MusicSpin.setHeadShakeEnabled(!MusicSpin.isHeadShakeEnabled()))
                    .lockedWhen(() -> !MusicSpin.isEnabled()),
            choice("头部动作", "乱晃是左右摇加点头；低头旋转是头低着看地面；360°转头是头匀速转圈，四拍一圈。",
                    MusicSpin::headStyleLabel,
                    MusicSpin::cycleHeadStyle,
                    MusicSpin.headStyleLabels(),
                    MusicSpin::setHeadStyleByLabel)
                    .lockedWhen(() -> !MusicSpin.isEnabled() || !MusicSpin.isHeadShakeEnabled()),
            choice("头部给谁看", "「只本机画面」只有你自己看得到。选另一个，别人会看到你整个人跟着甩，可能被封号，风险自负。",
                    MusicSpin::headPacketLabel,
                    MusicSpin::cycleHeadPacket,
                    MusicSpin.headPacketLabels(),
                    MusicSpin::setHeadPacketByLabel)
                    .lockedWhen(() -> !MusicSpin.isEnabled() || !MusicSpin.isHeadShakeEnabled()));
    }

    private static Group camera() {
        return new Group("卡点运镜", HudSettingsIcons.SPEED,
            toggle("卡点运镜", "放着不动一段时间后，镜头自动跟着音乐节拍切换，像电影一样。你一动就还给你控制。",
                    CineSettings::isEnabled,
                    () -> CineSettings.setEnabled(!CineSettings.isEnabled())),
            idleTime(),
            choice("切换频率", "每个镜头多久切一次。拍数越少切得越快，像 MV 快切。副歌部分会自动切得更快一些。",
                    () -> CineSettings.shotBeats() + " 拍",
                    () -> CineSettings.setShotBeats(
                            CineSettings.shotBeats() >= 16 ? 2 : CineSettings.shotBeats() * 2),
                    new String[]{"2 拍", "4 拍", "8 拍", "16 拍"},
                    v -> CineSettings.setShotBeats(Integer.parseInt(v.replace(" 拍", "").trim())))
                    .lockedWhen(() -> !CineSettings.isEnabled()),
            choice("最短镜头", "每个镜头至少停多久。防止快歌切得太快看晕。默认 3 秒。",
                    () -> {
                        float f = CineSettings.minShotSeconds();
                        return f == (int) f ? (int) f + " 秒" : f + " 秒";
                    },
                    () -> CineSettings.setMinShotSeconds(
                            CineSettings.minShotSeconds() >= 12f ? 1f
                                    : Math.round((CineSettings.minShotSeconds() + 1f) * 10f) / 10f),
                    new String[]{"1 秒", "2 秒", "3 秒", "5 秒", "8 秒", "12 秒"},
                    v -> CineSettings.setMinShotSeconds(Float.parseFloat(v.replace(" 秒", "").trim())))
                    .lockedWhen(() -> !CineSettings.isEnabled()),
            speed(),
            choice("追踪柔度", "镜头跟得有多柔和。数值越大越柔。",
                    () -> String.format(java.util.Locale.ROOT, "%.1f 秒", CineSettings.trackingSoftness()),
                    () -> CineSettings.setTrackingSoftness(
                            CineSettings.nextTrackingSoftness(CineSettings.trackingSoftness())),
                    new String[]{"0.3 秒", "0.5 秒", "0.8 秒", "1.2 秒", "2 秒"},
                    v -> CineSettings.setTrackingSoftness(Float.parseFloat(v.replace(" 秒", ""))))
                    .lockedWhen(() -> !CineSettings.isEnabled()),
            landscapeRatio(),
            toggle("隐藏 HUD", "运镜时隐藏屏幕上的所有界面，退出后恢复。转场效果和黑边仍会显示。",
                    CineSettings::hideHud,
                    () -> CineSettings.setHideHud(!CineSettings.hideHud()))
                    .lockedWhen(() -> !CineSettings.isEnabled()),
            toggle("电影黑边", "屏幕上下各加一条黑边，像宽银幕电影。",
                    CineSettings::showCinematicBars,
                    () -> CineSettings.setShowCinematicBars(!CineSettings.showCinematicBars()))
                    .lockedWhen(() -> !CineSettings.isEnabled()),
            toggle("追踪生物", "允许镜头去拍附近正在走动的生物。敌对生物和蝙蝠不拍。",
                    CineSettings::enableMobFocus,
                    () -> CineSettings.setEnableMobFocus(!CineSettings.enableMobFocus()))
                    .lockedWhen(() -> !CineSettings.isEnabled()),
            transition());
    }

    private static Entry transition() {
        return choice("转场效果", "切换镜头时用什么过渡效果。选「全部随机」会每种都用。",
                () -> {
                    int m = CineSettings.transitionMask();
                    if (m == 0) return "硬切";
                    if (m == 0b00001) return "黑淡";
                    if (m == 0b00010) return "白淡";
                    if (m == 0b00100) return "横擦";
                    if (m == 0b01000) return "竖擦";
                    if (m == 0b10000) return "光圈";
                    if (m == CineSettings.TRANSITION_MASK_ALL) return "全部随机";
                    return "自定义 " + Integer.bitCount(m) + " 种";
                },
                () -> {
                    // 单选循环:黑淡→白淡→横擦→竖擦→光圈→硬切→黑淡;全开/自定义归位到黑淡
                    int m = CineSettings.transitionMask();
                    int next = switch (m) {
                        case 0b00001 -> 0b00010;
                        case 0b00010 -> 0b00100;
                        case 0b00100 -> 0b01000;
                        case 0b01000 -> 0b10000;
                        case 0b10000 -> 0b00001;
                        default -> 0b00001;
                    };
                    CineSettings.setTransitionMask(next);
                },
                new String[]{"硬切", "黑淡", "白淡", "横擦", "竖擦", "光圈", "全部随机", "自定义"},
                v -> CineSettings.setTransitionMask(switch (v) {
                    case "硬切" -> 0;
                    case "黑淡" -> 0b00001;
                    case "白淡" -> 0b00010;
                    case "横擦" -> 0b00100;
                    case "竖擦" -> 0b01000;
                    case "光圈" -> 0b10000;
                    default -> CineSettings.TRANSITION_MASK_ALL;
                }))
                .lockedWhen(() -> !CineSettings.isEnabled());
    }

    private static Entry idleTime() {
        return choice("挂机多久启动", "放着不动多少秒后开始运镜。太短的话，你刚停下来一会儿镜头就自己动了。",
                () -> {
                    int s = CineSettings.idleSeconds();
                    return s + " 秒";
                },
                () -> {
                    int s = CineSettings.idleSeconds();
                    int[] steps = {10, 30, 60, 120, 300, 600};
                    int idx = 0;
                    for (int i = 0; i < steps.length; i++) if (s >= steps[i]) idx = i;
                    idx = (idx + 1) % steps.length;
                    CineSettings.setIdleSeconds(steps[idx]);
                },
                new String[]{"10 秒", "30 秒", "60 秒", "2 分钟", "5 分钟", "10 分钟"},
                v -> {
                    int minutes = v.endsWith("分钟") ? Integer.parseInt(v.replace(" 分钟", "").replace("分钟", "").trim()) : 0;
                    CineSettings.setIdleSeconds(minutes > 0 ? minutes * 60 : 10);
                })
                .lockedWhen(() -> !CineSettings.isEnabled());
    }

    private static Entry speed() {
        return choice("运镜速度", "镜头自己移动有多快。0 是不移动，只切换镜头。2 以上会晃得比较厉害。",
                () -> {
                    float f = CineSettings.speedMultiplier();
                    return f == (int) f ? (int) f + "×" : f + "×";
                },
                () -> CineSettings.setSpeedMultiplier(Math.round(CineSettings.speedMultiplier() * 10f) >= 40f
                        ? 0f : Math.round((CineSettings.speedMultiplier() + 0.1f) * 10f) / 10f),
                new String[]{"0×", "0.5×", "0.7×", "1×", "1.5×", "2×", "3×", "4×"},
                v -> CineSettings.setSpeedMultiplier(
                        Float.parseFloat(v.replace("×", "").trim())))
                .lockedWhen(() -> !CineSettings.isEnabled());
    }

    private static Entry landscapeRatio() {
        return choice("环境镜头比例", "有多少镜头拍风景（而不是拍玩家和生物）。不合适的镜头会自动跳过。默认 50%。",
                () -> CineSettings.environmentShotPercent() + "%",
                () -> CineSettings.setEnvironmentShotPercent(
                        switch (CineSettings.environmentShotPercent()) {
                            case 0 -> 25;
                            case 25 -> 50;
                            case 50 -> 75;
                            case 75 -> 100;
                            default -> 0;
                        }),
                new String[]{"0%", "25%", "50%", "75%", "100%"},
                v -> CineSettings.setEnvironmentShotPercent(Integer.parseInt(v.replace("%", ""))))
                .lockedWhen(() -> !CineSettings.isEnabled());
    }
}

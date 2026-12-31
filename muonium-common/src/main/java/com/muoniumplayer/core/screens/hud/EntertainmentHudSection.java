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
        return new Category("娱乐", "节拍特效与自动运镜", 0xFFB58CFF, HudSettingsIcons.SPEED,
                transparent(),
                spin(),
                camera());
    }

    private static Group transparent() {
        return new Group("通透模式", HudSettingsIcons.SPEED,
            toggle("通透模式", "让附近玩家和生物随节拍压扁回弹，仅自己可见",
                    TransparentMode::isEnabled,
                    () -> TransparentMode.setEnabled(!TransparentMode.isEnabled())).sample(MotionSample.SQUASH),
            // 通透模式关着时，它的三个参数置灰保留。
            toggle("镜头跟随压扁", "第一人称视角随节拍上下晃动",
                    TransparentMode::cameraFollows,
                    () -> TransparentMode.setCameraFollows(!TransparentMode.cameraFollows()))
                    .lockedWhen(() -> !TransparentMode.isEnabled(), "先开启「通透模式」"),
            slider(HudSetting.TRANSPARENT_COMPRESSION,
                    "鼓点处压低的高度，50% 为原高的一半")
                    .lockedWhen(() -> !TransparentMode.isEnabled(), "先开启「通透模式」"),
            slider(HudSetting.TRANSPARENT_WIDTH,
                    "压低时向两侧伸展的比例")
                    .lockedWhen(() -> !TransparentMode.isEnabled(), "先开启「通透模式」"));
    }

    // 陀螺模式与通透模式是两个互不相干的特效（各自一份配置文件，实现里互不读取），
    // 只是共用同一套弹簧积分器参数。它的总开关不带任何前置条件。
    private static Group spin() {
        return new Group("陀螺模式", HudSettingsIcons.SPEED,
            toggle("陀螺模式", "让人物随节拍转动，默认四拍一圈",
                    MusicSpin::isEnabled,
                    () -> MusicSpin.setEnabled(!MusicSpin.isEnabled())).sample(MotionSample.SPIN),
            // 陀螺模式关着时，它的参数与头部加戏置灰保留。
            choice("转给谁看", "选「只本机画面」仅自己可见。同步到服务器可能触发反作弊并导致封号",
                    MusicSpin::modeLabel,
                    MusicSpin::cycleMode,
                    MusicSpin.modeLabels(),
                    MusicSpin::setModeByLabel)
                    .lockedWhen(() -> !MusicSpin.isEnabled(), "先开启「陀螺模式」"),
            choice("转谁", "选择本机画面中旋转的对象。对外同步时只旋转自己",
                    MusicSpin::rangeLabel,
                    MusicSpin::cycleRange,
                    MusicSpin.rangeLabels(),
                    MusicSpin::setRangeByLabel)
                    .lockedWhen(() -> !MusicSpin.isEnabled(), "先开启「陀螺模式」"),
            slider(HudSetting.SPIN_STEP,
                    "90° 每四拍转一圈，180° 每两拍转一圈")
                    .lockedWhen(() -> !MusicSpin.isEnabled(), "先开启「陀螺模式」"),
            slider(HudSetting.SPIN_BASE_SPEED,
                    "调节两拍间的转速，设为 0 只在拍点转动")
                    .lockedWhen(() -> !MusicSpin.isEnabled(), "先开启「陀螺模式」"),
            toggle("头乱晃", "跟随节拍摇头或旋转，暂停后缓缓回正",
                    MusicSpin::isHeadShakeEnabled,
                    () -> MusicSpin.setHeadShakeEnabled(!MusicSpin.isHeadShakeEnabled()))
                    .lockedWhen(() -> !MusicSpin.isEnabled(), "先开启「陀螺模式」"),
            choice("头部动作", "乱晃会摇头点头，低头旋转朝向地面，360° 转头每四拍一圈",
                    MusicSpin::headStyleLabel,
                    MusicSpin::cycleHeadStyle,
                    MusicSpin.headStyleLabels(),
                    MusicSpin::setHeadStyleByLabel).sample(MotionSample.HEAD)
                    .lockedWhen(() -> !MusicSpin.isEnabled() || !MusicSpin.isHeadShakeEnabled(), "开启陀螺模式和头乱晃"),
            choice("头部给谁看", "选「只本机画面」仅自己可见。对外同步可能导致封号",
                    MusicSpin::headPacketLabel,
                    MusicSpin::cycleHeadPacket,
                    MusicSpin.headPacketLabels(),
                    MusicSpin::setHeadPacketByLabel)
                    .lockedWhen(() -> !MusicSpin.isEnabled() || !MusicSpin.isHeadShakeEnabled(), "开启陀螺模式和头乱晃"));
    }

    private static Group camera() {
        return new Group("卡点运镜", HudSettingsIcons.SPEED,
            toggle("卡点运镜", "挂机后跟随节拍切镜，恢复操作即退出",
                    CineSettings::isEnabled,
                    () -> CineSettings.setEnabled(!CineSettings.isEnabled())),
            idleTime(),
            choice("切换频率", "拍数越少切镜越快，副歌会加快切换",
                    () -> CineSettings.shotBeats() + " 拍",
                    () -> CineSettings.setShotBeats(
                            CineSettings.shotBeats() >= 16 ? 2 : CineSettings.shotBeats() * 2),
                    new String[]{"2 拍", "4 拍", "8 拍", "16 拍"},
                    v -> CineSettings.setShotBeats(Integer.parseInt(v.replace(" 拍", "").trim())))
                    .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」"),
            choice("最短镜头", "限制切镜速度，默认每镜至少 3 秒",
                    () -> {
                        float f = CineSettings.minShotSeconds();
                        return f == (int) f ? (int) f + " 秒" : f + " 秒";
                    },
                    () -> CineSettings.setMinShotSeconds(
                            CineSettings.minShotSeconds() >= 12f ? 1f
                                    : Math.round((CineSettings.minShotSeconds() + 1f) * 10f) / 10f),
                    new String[]{"1 秒", "2 秒", "3 秒", "5 秒", "8 秒", "12 秒"},
                    v -> CineSettings.setMinShotSeconds(Float.parseFloat(v.replace(" 秒", "").trim())))
                    .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」"),
            speed(),
            choice("追踪柔度", "调高后镜头跟随更平缓",
                    () -> String.format(java.util.Locale.ROOT, "%.1f 秒", CineSettings.trackingSoftness()),
                    () -> CineSettings.setTrackingSoftness(
                            CineSettings.nextTrackingSoftness(CineSettings.trackingSoftness())),
                    new String[]{"0.3 秒", "0.5 秒", "0.8 秒", "1.2 秒", "2 秒"},
                    v -> CineSettings.setTrackingSoftness(Float.parseFloat(v.replace(" 秒", ""))))
                    .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」"),
            landscapeRatio(),
            toggle("隐藏 HUD", "运镜时隐藏 HUD，退出后恢复。保留转场和黑边",
                    CineSettings::hideHud,
                    () -> CineSettings.setHideHud(!CineSettings.hideHud()))
                    .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」"),
            toggle("电影黑边", "为运镜画面添加上下黑边",
                    CineSettings::showCinematicBars,
                    () -> CineSettings.setShowCinematicBars(!CineSettings.showCinematicBars())).sample(MotionSample.BARS)
                    .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」"),
            toggle("追踪生物", "跟拍附近移动的生物，跳过敌对生物和蝙蝠",
                    CineSettings::enableMobFocus,
                    () -> CineSettings.setEnableMobFocus(!CineSettings.enableMobFocus()))
                    .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」"),
            transition());
    }

    private static Entry transition() {
        return choice("转场效果", "选「全部随机」可混用不同转场",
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
                })).sample(MotionSample.CINEMA)
                .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」");
    }

    private static Entry idleTime() {
        return choice("挂机多久启动", "停止操作多久后自动运镜",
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
                .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」");
    }

    private static Entry speed() {
        return choice("运镜速度", "设为 0 只切镜头，超过 2 时晃动明显",
                () -> {
                    float f = CineSettings.speedMultiplier();
                    return f == (int) f ? (int) f + "×" : f + "×";
                },
                () -> CineSettings.setSpeedMultiplier(Math.round(CineSettings.speedMultiplier() * 10f) >= 40f
                        ? 0f : Math.round((CineSettings.speedMultiplier() + 0.1f) * 10f) / 10f),
                new String[]{"0×", "0.5×", "0.7×", "1×", "1.5×", "2×", "3×", "4×"},
                v -> CineSettings.setSpeedMultiplier(
                        Float.parseFloat(v.replace("×", "").trim())))
                .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」");
    }

    private static Entry landscapeRatio() {
        return choice("环境镜头比例", "风景镜头的目标占比，不合适的镜头会跳过",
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
                .lockedWhen(() -> !CineSettings.isEnabled(), "先开启「卡点运镜」");
    }
}

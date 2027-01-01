package com.muoniumplayer.core.screens.hud;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
import com.muoniumplayer.core.settings.HudSetting;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 常规设置分类的条目定义。 */
final class GeneralHudSection {
    private GeneralHudSection() {}

    static Category create() {
        return new Category("常规设置", "窗口、界面动画与外部播放器", 0xFF6FA8FF, HudSettingsIcons.VISIBILITY,
                window(),
                motion(),
                externalPlayer(),
                backup().gameOnly());
    }

    private static Group window() {
        return new Group("窗口与缩放", HudSettingsIcons.RULER,
            toggle("窗口自适应缩放",
                    hasGameUi() ? "跟随窗口大小缩放，独立于游戏的界面大小" : "随窗口大小自动调整界面布局",
                    NCMPlayerConfig::isWindowAdaptiveScaleEnabled,
                    NCMPlayerConfig::toggleWindowAdaptiveScale).sample(MotionSample.WINDOW));
    }

    private static Group motion() {
        return new Group("过渡与动画", HudSettingsIcons.SPEED,
            slider(HudSetting.PLAYER_FADE_SPEED,
                    "调节播放器打开与关闭时的渐变速度").sample(MotionSample.PLAYER),
            slider(HudSetting.PLAYER_UI_SWITCH_SPEED,
                    "调节切页、封面接力和浮层的速度").sample(MotionSample.PAGE));
    }

    private static Group externalPlayer() {
        return new Group("外部播放器", HudSettingsIcons.NOTE,
            choice("播放态来源", "镜像 Windows 的进度和歌词，声音仍由系统播放器输出",
                    () -> playbackFeedLabel(), () -> cyclePlaybackFeed(), new String[] {"内置播放器", "系统播放器镜像"},
                            HudSettingsModel::setPlaybackFeedChoice,
                            new String[] {hasGameUi() ? "用本模组自己放歌（默认）。" : "使用内置播放器播放音乐。",
                                    "跟着 Windows 里别的播放器显示歌名、进度和歌词。需要 Windows 10/11，且那个播放器支持系统媒体控制。"}).sample(MotionSample.FEED),
            action(() -> "系统媒体状态",
                    "检查系统播放器的连接和同步状态",
                    HudSettingsModel::probeExternalMedia,
                    () -> ExternalPlayback.supportsPlatform()).caption("检查状态"));
    }

    // 这三件事全部走预设系统，不另造一套导出：备份就是一份「我的模板」，
    // 恢复默认就是内置「默认」模板的套用页（有预览、套用前自动备份、可撤销）。
    // 备份里只有外观与音效设置，不含账号、歌单、缓存这类本地数据，也不含登录凭据。
    private static Group backup() {
        return new Group("备份与重置", HudSettingsIcons.RESTORE,
            action("备份当前设置",
                    "将外观和音效保存到「模板与缓存」",
                    HudSettingsModel::backupCurrentSettings).caption("立即备份"),
            action("从备份恢复",
                    "先预览备份，再选择是否套用",
                    PresetSettingsActions::manage).caption("选择备份"),
            action("恢复默认设置",
                    "只重置外观和音效，保留位置与画质，可撤销",
                    PresetSettingsActions::restoreDefaults).caption("预览默认设置"));
    }
}

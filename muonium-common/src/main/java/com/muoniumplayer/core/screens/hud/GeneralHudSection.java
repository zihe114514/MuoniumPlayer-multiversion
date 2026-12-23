package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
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
                backup());
    }

    private static Group window() {
        return new Group("窗口与缩放", HudSettingsIcons.RULER,
            toggle("窗口自适应缩放",
                    "按窗口实际大小显示播放器，不受游戏「界面大小」设置影响。",
                    NCMPlayerConfig::isWindowAdaptiveScaleEnabled,
                    NCMPlayerConfig::toggleWindowAdaptiveScale));
    }

    private static Group motion() {
        return new Group("过渡与动画", HudSettingsIcons.SPEED,
            slider(HudSetting.PLAYER_FADE_SPEED,
                    "播放器打开、关闭时淡入淡出的快慢。数值越大越快，1.0× 是默认。"),
            slider(HudSetting.PLAYER_UI_SWITCH_SPEED,
                    "控制栏目切换、封面接力和浮层动画。数值越大越快，默认 3.0×。"));
    }

    private static Group externalPlayer() {
        return new Group("外部播放器", HudSettingsIcons.NOTE,
            choice("播放态来源", "由谁来放歌。选「系统播放器镜像」后，这里只跟着显示系统里正在播的歌，自己不出声。",
                    () -> playbackFeedLabel(), () -> cyclePlaybackFeed(), new String[] {"内置播放器", "系统播放器镜像"},
                            HudSettingsModel::setPlaybackFeedChoice,
                            new String[] {"用本模组自己放歌（默认）。",
                                    "跟着 Windows 里别的播放器显示歌名、进度和歌词。需要 Windows 10/11，且那个播放器支持系统媒体控制。"}),
            action(() -> "系统媒体状态",
                    "镜像没跟上时，点这里看是哪一步出了问题。",
                    HudSettingsModel::probeExternalMedia,
                    () -> ExternalPlayback.supportsPlatform()));
    }

    // 这三件事全部走预设系统，不另造一套导出：备份就是一份「我的模板」，
    // 恢复默认就是内置「默认」模板的套用页（有预览、套用前自动备份、可撤销）。
    // 备份里只有外观与音效设置，不含账号、歌单、缓存这类本地数据，也不含登录凭据。
    private static Group backup() {
        return new Group("备份与重置", HudSettingsIcons.RESTORE,
            action("备份当前设置",
                    "把当前的外观和音效设置存成一份备份，不用命名。可以在「模板与缓存」里套用或删除。",
                    HudSettingsModel::backupCurrentSettings),
            action("从备份恢复",
                    "打开备份列表，选一份套用。套用前可以先预览。",
                    PresetSettingsActions::manage),
            action("恢复默认设置",
                    "把外观和音效设置恢复成初始值。位置和画质不会动，套用后可以撤销。",
                    PresetSettingsActions::restoreDefaults));
    }
}

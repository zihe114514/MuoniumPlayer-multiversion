package com.muoniumplayer.ui.settings;


import com.muoniumplayer.player.ExternalPlayback;
import com.muoniumplayer.render.SettingsIcons;
import com.muoniumplayer.settings.DesktopLayout;
import com.muoniumplayer.settings.PlayerPreferences;
import com.muoniumplayer.settings.PlayerSetting;

import static com.muoniumplayer.ui.settings.SettingsModel.*;

/** 常规设置分类的条目定义。 */
final class GeneralSection {
    private GeneralSection() {}

    static Category create() {
        return new Category("常规设置", "窗口、界面动画与外部播放器", 0xFF6FA8FF, SettingsIcons.VISIBILITY,
                window(),
                motion(),
                externalPlayer());
    }

    private static Group window() {
        return new Group("窗口与缩放", SettingsIcons.RULER,
            toggle("关闭时收起到托盘", "继续播放音乐。右键托盘图标选择退出，或按 Ctrl+Q 退出",
                    DesktopLayout::closeToTray, DesktopLayout::toggleCloseToTray),
            toggle("记住窗口大小", "下次启动时恢复窗口尺寸和最大化状态",
                    DesktopLayout::rememberSize, DesktopLayout::toggleRememberSize),
            toggle("窗口自适应缩放",
                    "随窗口调整界面。点击左上角标志或按 Ctrl+B 切换导航栏",
                    PlayerPreferences::isWindowAdaptiveScaleEnabled,
                    PlayerPreferences::toggleWindowAdaptiveScale).sample(MotionSample.WINDOW));
    }

    private static Group motion() {
        return new Group("过渡与动画", SettingsIcons.SPEED,
            slider(PlayerSetting.PLAYER_FADE_SPEED,
                    "调节打开播放器时的淡入速度").sample(MotionSample.PLAYER),
            slider(PlayerSetting.PLAYER_UI_SWITCH_SPEED,
                    "调节切页、封面接力和浮层的速度").sample(MotionSample.PAGE));
    }

    private static Group externalPlayer() {
        return new Group("外部播放器", SettingsIcons.NOTE,
            choice("播放态来源", "镜像 Windows 的进度和歌词，声音仍由系统播放器输出",
                    () -> playbackFeedLabel(), () -> cyclePlaybackFeed(), new String[] {"内置播放器", "系统播放器镜像"},
                            SettingsModel::setPlaybackFeedChoice,
                            new String[] {"使用内置播放器播放音乐。",
                                    "跟着 Windows 里别的播放器显示歌名、进度和歌词。需要 Windows 10/11，且那个播放器支持系统媒体控制。"}).sample(MotionSample.FEED),
            action(() -> "系统媒体状态",
                    "检查系统播放器的连接和同步状态",
                    SettingsModel::probeExternalMedia,
                    () -> ExternalPlayback.supportsPlatform()).caption("检查状态"));
    }
}

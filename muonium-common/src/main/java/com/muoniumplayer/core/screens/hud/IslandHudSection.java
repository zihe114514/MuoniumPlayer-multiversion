package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 灵动岛分类的条目定义。 */
final class IslandHudSection {
    private IslandHudSection() {}

    static Category create() {
        Entry islandStyleChoice = choice("灵动岛样式", "胶囊长什么样，多种风格可选。",
                () -> DownloadDynamicIsland.getStyleName(), () -> DownloadDynamicIsland.cycleStyle(), islandStyleChoices(), HudSettingsModel::setIslandStyle)
                // 灵动岛关着时样式选择置灰保留：先看得到有哪些样式，再决定开不开。
                .lockedWhen(() -> !HudConfig.dynamicIslandEnabled);

        return new Category("灵动岛", "顶部胶囊的外观、常驻内容和动画速度", 0xFF65A9FF, HudSettingsIcons.ISLAND,
                style(islandStyleChoice),
                search(),
                notifications(),
                content(),
                motion());
    }

    private static Group style(Entry islandStyleChoice) {
        return new Group("外观与尺寸", HudSettingsIcons.TUNE,
            toggle("灵动岛", "顶部那颗胶囊的总开关。",
                    () -> HudConfig.dynamicIslandEnabled, () -> {
                        HudConfig.dynamicIslandEnabled = !HudConfig.dynamicIslandEnabled;
                        saveNow();
                    }),
            islandStyleChoice,
            // 总开关关着时，下面的参数置灰保留（而不是收起）：先看得到能调什么，再决定开不开。
            slider(HudSetting.DYNAMIC_ISLAND_SCALE, "胶囊整体大小。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            slider(HudSetting.DYNAMIC_ISLAND_Y, "胶囊挂多高，越大越往下。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            slider(HudSetting.DYNAMIC_ISLAND_TEXT_SCALE, "胶囊里的文字大小。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            // 紧凑状态样式的宽度是写死的，这条滑条只对其它几款胶囊生效。
            slider(HudSetting.DYNAMIC_ISLAND_MAX_WIDTH, "胶囊平时多宽，内容长了自己撑开。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || HudConfig.dynamicIslandStyle == 2),
            // 「音乐胶囊」样式的专属参数：换了别的样式就没有这一项，收起。
            slider(HudSetting.ISLAND_MUSIC_CAPSULE_MAX_WIDTH, "短歌词伸展时胶囊跟着变宽，最大长度到这里为止，超出就滚动显示。",
                    () -> HudConfig.dynamicIslandEnabled && HudConfig.dynamicIslandStyle == 8),
            slider(HudSetting.DYNAMIC_ISLAND_PROGRESS_HEIGHT, "下载进度条的粗细。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            // 音乐卡五款样式都有（展开交互不分样式），所以只在总开关关着时置灰。
            slider(HudSetting.ISLAND_MINI_CARD_SCALE, "五款灵动岛展开音乐卡的整体大小。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            toggle("音乐卡 · 显示歌词", "灵动岛上显示正在唱的歌词。关掉则显示歌名和歌手。",
                    () -> HudConfig.islandMusicShowsLyric, () -> {
                        HudConfig.islandMusicShowsLyric = !HudConfig.islandMusicShowsLyric;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            toggle("可交互展开", "打开聊天栏时可展开音乐卡，操作播放与收藏；关闭后保持收起。",
                    () -> HudConfig.islandHoverExpand, () -> {
                        HudConfig.islandHoverExpand = !HudConfig.islandHoverExpand;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            choice("展开方式", "选择聊天栏中音乐卡的展开方式。",
                    HudSettingsModel::islandExpandTriggerName,
                    () -> {
                        HudConfig.islandExpandTrigger = HudConfig.islandExpandTrigger == 0 ? 1 : 0;
                        saveNow();
                    }, ISLAND_EXPAND_TRIGGER_CHOICES, HudSettingsModel::setIslandExpandTrigger)
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.islandHoverExpand));
    }

    // 岛内搜索不跟灵动岛总开关走：热键唤出的入口（IslandSearchOverlay.toggle）只看这一个开关，
    // 灵动岛关着时照样能用。锁住它会让人以为 Ctrl+F 不能用了。
    private static Group search() {
        return new Group("岛内搜索", HudSettingsIcons.SEARCH,
            toggle("岛内搜索", "游戏里按 Ctrl+F 直接搜歌，按键可以在键位设置里改。灵动岛关着也能用。",
                    () -> HudConfig.islandSearchEnabled, () -> {
                        HudConfig.islandSearchEnabled = !HudConfig.islandSearchEnabled;
                        saveNow();
                    }));
    }

    private static Group notifications() {
        return new Group("通知", HudSettingsIcons.NOTE,
            toggle("辅助通知", "显示一些不太重要的通知。下载进度这类重要通知不受影响。",
                    () -> HudConfig.islandAuxiliaryNotices,
                    () -> {
                        HudConfig.islandAuxiliaryNotices = !HudConfig.islandAuxiliaryNotices;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled).withToggleDefault(false));
    }

    private static Group content() {
        return new Group("常驻内容", HudSettingsIcons.TIMER,
            toggle("常驻灵动岛", "没下载也没通知时胶囊也一直挂着。下面几项要先开它。",
                    () -> HudConfig.dynamicIslandAlwaysOn, () -> {
                        HudConfig.dynamicIslandAlwaysOn = !HudConfig.dynamicIslandAlwaysOn;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            toggle("常驻 · 帧率", "状态页显示当前帧率。",
                    () -> HudConfig.dynamicIslandAmbientFps, () -> {
                        HudConfig.dynamicIslandAmbientFps = !HudConfig.dynamicIslandAmbientFps;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn),
            toggle("常驻 · 延迟", "状态页显示服务器延迟。单机或未进服时显示两个短横。",
                    () -> HudConfig.dynamicIslandAmbientPing, () -> {
                        HudConfig.dynamicIslandAmbientPing = !HudConfig.dynamicIslandAmbientPing;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn),
            toggle("常驻 · 时间", "状态页显示系统时间（时:分）。",
                    () -> HudConfig.dynamicIslandAmbientClock, () -> {
                        HudConfig.dynamicIslandAmbientClock = !HudConfig.dynamicIslandAmbientClock;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn),
            toggle("常驻 · 正在播放", "把当前歌曲作为一页参与轮换：左侧换成封面，右侧显示歌名与歌手。",
                    () -> HudConfig.dynamicIslandAmbientNowPlaying, () -> {
                        HudConfig.dynamicIslandAmbientNowPlaying = !HudConfig.dynamicIslandAmbientNowPlaying;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn),
            toggle("常驻 · 轮换显示", "关掉之后固定停在状态页；状态三项全关时才固定显示正在播放页。",
                    () -> HudConfig.dynamicIslandAmbientRotate, () -> {
                        HudConfig.dynamicIslandAmbientRotate = !HudConfig.dynamicIslandAmbientRotate;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn),
            slider(HudSetting.DYNAMIC_ISLAND_AMBIENT_STATUS,
                    "状态页（帧率/延迟/时间）每次停留多久。三个数字扫一眼就够，可以短一些。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.dynamicIslandAlwaysOn
                            || !HudConfig.dynamicIslandAmbientRotate),
            slider(HudSetting.DYNAMIC_ISLAND_AMBIENT_NOW_PLAYING,
                    "正在播放页每次停留多久。要读完歌名与歌手，通常需要比状态页更久。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.dynamicIslandAlwaysOn
                            || !HudConfig.dynamicIslandAmbientRotate));
    }

    private static Group motion() {
        return new Group("动画速度", HudSettingsIcons.SPEED,
            slider(HudSetting.DYNAMIC_ISLAND_COMPLETION_HOLD, "下载完成后结果停留多久再收起。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            slider(HudSetting.DYNAMIC_ISLAND_QUEUE_INTERVAL, "排队的两条通知之间至少间隔多久。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            choice("动画速度", "灵动岛弹出、收起、切换内容时的动画快慢。想分开调就选「自定义」。",
                    () -> islandSpeedName(), () -> cycleIslandSpeed(), new String[] {"慢", "标准", "快", "自定义"}, HudSettingsModel::setIslandSpeed,
                    new String[] {"动画慢一些，更柔和。",
                            "默认速度。",
                            "动画快一些，更利落。",
                            "下面的三个滑块分别调弹出、收起和切换内容。"}),
            slider(HudSetting.DYNAMIC_ISLAND_EXPAND_SPEED, "弹出得多快。数值越大越快。",
                    HudSettingsModel::islandSpeedCustom),
            slider(HudSetting.DYNAMIC_ISLAND_COLLAPSE_SPEED, "收起得多快。数值越大越快。",
                    HudSettingsModel::islandSpeedCustom),
            slider(HudSetting.DYNAMIC_ISLAND_CONTENT_SPEED, "灵动岛里内容切换的快慢。",
                    HudSettingsModel::islandSpeedCustom),
            slider(HudSetting.DYNAMIC_ISLAND_ENTRANCE_DURATION, "入场动画的时长。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            slider(HudSetting.DYNAMIC_ISLAND_OVERSHOOT, "入场结束时的回弹幅度，0 为不回弹。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
            slider(HudSetting.DYNAMIC_ISLAND_SPINNER_SPEED, "加载图标转多快。")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled));
    }
}

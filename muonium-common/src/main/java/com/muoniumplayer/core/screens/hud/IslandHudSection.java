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
        Entry islandStyleChoice = choice("灵动岛样式", "切换顶部胶囊的外观与动效",
                () -> DownloadDynamicIsland.getStyleName(), () -> DownloadDynamicIsland.cycleStyle(), islandStyleChoices(), HudSettingsModel::setIslandStyle)
                    .illustrate(Preview.ISLAND)
                // 灵动岛关着时样式选择置灰保留：先看得到有哪些样式，再决定开不开。
                .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」");

        return new Category("灵动岛", "胶囊外观、常驻信息与通知", 0xFF65A9FF, HudSettingsIcons.ISLAND,
                style(islandStyleChoice),
                search(),
                notifications(),
                content(),
                motion());
    }

    private static Group style(Entry islandStyleChoice) {
        return new Group("外观与尺寸", HudSettingsIcons.TUNE,
            toggle("灵动岛", "在屏幕顶部显示音乐和通知",
                    () -> HudConfig.dynamicIslandEnabled, () -> {
                        HudConfig.dynamicIslandEnabled = !HudConfig.dynamicIslandEnabled;
                        saveNow();
                    }),
            islandStyleChoice,
            // 总开关关着时，下面的参数置灰保留（而不是收起）：先看得到能调什么，再决定开不开。
            slider(HudSetting.DYNAMIC_ISLAND_SCALE, "等比缩放整颗胶囊")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            slider(HudSetting.DYNAMIC_ISLAND_Y, "调高后胶囊向下移")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            slider(HudSetting.DYNAMIC_ISLAND_TEXT_SCALE, "只调整岛内文字大小")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            // 紧凑状态样式的宽度是写死的，这条滑条只对其它几款胶囊生效。
            slider(HudSetting.DYNAMIC_ISLAND_MAX_WIDTH, "内容较长时会自动加宽")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || HudConfig.dynamicIslandStyle == 2, "需开启灵动岛，紧凑状态的宽度固定"),
            // 「音乐胶囊」样式的专属参数：换了别的样式就没有这一项，收起。
            slider(HudSetting.ISLAND_MUSIC_CAPSULE_MAX_WIDTH, "胶囊随短歌词伸展，超过最大长度后滚动显示",
                    () -> HudConfig.dynamicIslandEnabled && HudConfig.dynamicIslandStyle == 8),
            slider(HudSetting.DYNAMIC_ISLAND_PROGRESS_HEIGHT, "调整下载进度条的高度")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            // 音乐卡五款样式都有（展开交互不分样式），所以只在总开关关着时置灰。
            slider(HudSetting.ISLAND_MINI_CARD_SCALE, "调整灵动岛展开后的音乐卡大小")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            toggle("音乐卡 · 显示歌词", "显示当前歌词，关闭后显示歌名和歌手",
                    () -> HudConfig.islandMusicShowsLyric, () -> {
                        HudConfig.islandMusicShowsLyric = !HudConfig.islandMusicShowsLyric;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            toggle("可交互展开", "在聊天栏展开音乐卡，控制播放或收藏",
                    () -> HudConfig.islandHoverExpand, () -> {
                        HudConfig.islandHoverExpand = !HudConfig.islandHoverExpand;
                        saveNow();
                    }).sample(MotionSample.EXPAND).lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            choice("展开方式", "在聊天栏里如何打开音乐卡",
                    HudSettingsModel::islandExpandTriggerName,
                    () -> {
                        HudConfig.islandExpandTrigger = HudConfig.islandExpandTrigger == 0 ? 1 : 0;
                        saveNow();
                    }, ISLAND_EXPAND_TRIGGER_CHOICES, HudSettingsModel::setIslandExpandTrigger)
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.islandHoverExpand, "开启灵动岛和可交互展开"));
    }

    // 岛内搜索不跟灵动岛总开关走：热键唤出的入口（IslandSearchOverlay.toggle）只看这一个开关，
    // 灵动岛关着时照样能用。锁住它会让人以为 Ctrl+F 不能用了。
    private static Group search() {
        return new Group("岛内搜索", HudSettingsIcons.SEARCH,
            toggle("岛内搜索", "游戏内按 Ctrl+F 搜歌，可改键。关闭灵动岛后仍可用",
                    () -> HudConfig.islandSearchEnabled, () -> {
                        HudConfig.islandSearchEnabled = !HudConfig.islandSearchEnabled;
                        saveNow();
                    }));
    }

    private static Group notifications() {
        return new Group("通知", HudSettingsIcons.NOTE,
            toggle("辅助通知", "关闭次要提醒，不影响下载进度等重要通知",
                    () -> HudConfig.islandAuxiliaryNotices,
                    () -> {
                        HudConfig.islandAuxiliaryNotices = !HudConfig.islandAuxiliaryNotices;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」").withToggleDefault(false));
    }

    private static Group content() {
        return new Group("常驻内容", HudSettingsIcons.TIMER,
            toggle("常驻灵动岛", "无下载或通知时也保留顶部胶囊",
                    () -> HudConfig.dynamicIslandAlwaysOn, () -> {
                        HudConfig.dynamicIslandAlwaysOn = !HudConfig.dynamicIslandAlwaysOn;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            toggle("常驻 · 帧率", "在状态页显示游戏帧率",
                    () -> HudConfig.dynamicIslandAmbientFps, () -> {
                        HudConfig.dynamicIslandAmbientFps = !HudConfig.dynamicIslandAmbientFps;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn, "先开启「常驻灵动岛」"),
            toggle("常驻 · 延迟", "未连接服务器时显示「--」",
                    () -> HudConfig.dynamicIslandAmbientPing, () -> {
                        HudConfig.dynamicIslandAmbientPing = !HudConfig.dynamicIslandAmbientPing;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn, "先开启「常驻灵动岛」"),
            toggle("常驻 · 时间", "在状态页显示系统时间",
                    () -> HudConfig.dynamicIslandAmbientClock, () -> {
                        HudConfig.dynamicIslandAmbientClock = !HudConfig.dynamicIslandAmbientClock;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn, "先开启「常驻灵动岛」"),
            toggle("常驻 · 正在播放", "轮换显示封面、歌名和歌手",
                    () -> HudConfig.dynamicIslandAmbientNowPlaying, () -> {
                        HudConfig.dynamicIslandAmbientNowPlaying = !HudConfig.dynamicIslandAmbientNowPlaying;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn, "先开启「常驻灵动岛」"),
            toggle("常驻 · 轮换显示", "关闭后固定显示状态页，没有状态项时显示歌曲",
                    () -> HudConfig.dynamicIslandAmbientRotate, () -> {
                        HudConfig.dynamicIslandAmbientRotate = !HudConfig.dynamicIslandAmbientRotate;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                            || !HudConfig.dynamicIslandAlwaysOn, "先开启「常驻灵动岛」"),
            slider(HudSetting.DYNAMIC_ISLAND_AMBIENT_STATUS,
                    "每轮显示帧率、延迟和时间的时长")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.dynamicIslandAlwaysOn
                            || !HudConfig.dynamicIslandAmbientRotate, "开启常驻灵动岛和轮换显示"),
            slider(HudSetting.DYNAMIC_ISLAND_AMBIENT_NOW_PLAYING,
                    "每轮显示歌名和歌手的时间")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.dynamicIslandAlwaysOn
                            || !HudConfig.dynamicIslandAmbientRotate, "开启常驻灵动岛和轮换显示"));
    }

    private static Group motion() {
        return new Group("动画速度", HudSettingsIcons.SPEED,
            slider(HudSetting.DYNAMIC_ISLAND_COMPLETION_HOLD, "下载结果在岛上停留的时间")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            slider(HudSetting.DYNAMIC_ISLAND_QUEUE_INTERVAL, "两条通知之间的最短间隔")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            choice("动画速度", "选「自定义」可分别调节展开、收起和内容切换",
                    () -> islandSpeedName(), () -> cycleIslandSpeed(), new String[] {"慢", "标准", "快", "自定义"}, HudSettingsModel::setIslandSpeed,
                    new String[] {"动画慢一些，更柔和。",
                            "默认速度。",
                            "动画快一些，更利落。",
                            "下面的三个滑块分别调弹出、收起和切换内容。"}).sample(MotionSample.EXPAND),
            slider(HudSetting.DYNAMIC_ISLAND_EXPAND_SPEED, "调高后灵动岛展开更快",
                    HudSettingsModel::islandSpeedCustom),
            slider(HudSetting.DYNAMIC_ISLAND_COLLAPSE_SPEED, "调高后灵动岛收起更快",
                    HudSettingsModel::islandSpeedCustom),
            slider(HudSetting.DYNAMIC_ISLAND_CONTENT_SPEED, "切换岛内信息时的过渡速度",
                    HudSettingsModel::islandSpeedCustom),
            slider(HudSetting.DYNAMIC_ISLAND_ENTRANCE_DURATION, "从出现到停稳的时间")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            slider(HudSetting.DYNAMIC_ISLAND_OVERSHOOT, "调节入场末尾的回弹，0 为关闭")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"),
            slider(HudSetting.DYNAMIC_ISLAND_SPINNER_SPEED, "调节加载图标的旋转速度")
                    .lockedWhen(() -> !HudConfig.dynamicIslandEnabled, "先开启「灵动岛」"));
    }
}

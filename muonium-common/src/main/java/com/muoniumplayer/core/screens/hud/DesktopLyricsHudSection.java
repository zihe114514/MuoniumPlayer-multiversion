package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.core.widget.impl.BlossomLyricStyle;
import com.muoniumplayer.core.widget.impl.MusicLyricsWidget;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 歌词设置分类的条目定义。 */
final class DesktopLyricsHudSection {
    private DesktopLyricsHudSection() {}

    static Category create() {
        Entry osdStyleChoice = choice("桌面歌词样式", "经典用描边文字，Blossom 用毛玻璃卡片",
                () -> BlossomLyricStyle.currentStyleName(), () -> {
                    BlossomLyricStyle.cycleStyle();
                    saveNow();
                }, blossomStyleChoices(), HudSettingsModel::setBlossomStyle,
                new String[] {"描边文字，经典样式。",
                        "毛玻璃卡片，字会逐个点亮。"})
                    .illustrate(Preview.LYRICS);

        return new Category("歌词设置", "桌面歌词的样式、配色与逐字动效", 0xFF8C7CFF, HudSettingsIcons.MIC,
                style(osdStyleChoice),
                currentLine(),
                otherLines(),
                glow(),
                karaoke(),
                layout(),
                blossom());
    }

    private static Group style(Entry osdStyleChoice) {
        return new Group("样式与大小", HudSettingsIcons.RULER,
            toggle("桌面歌词", "在屏幕下方显示歌词",
                    () -> lyricsEnabled(), () -> setLyricsEnabled(!lyricsEnabled())),
            // 样式选择是这一页最高频的操作，紧跟总开关。
            osdStyleChoice,
            slider(HudSetting.OSD_WIDTH, "超过这个宽度时自动换行"),
            slider(HudSetting.OSD_HEIGHT, "空间不足时优先显示原文"),
            osdAlignChoice());
    }

    private static Group currentLine() {
        return new Group("当前行", HudSettingsIcons.MIC,
            // 「取色跟随封面」只在经典样式下生效（Blossom 自带取色，不经过 followCoverColor）：
            // Blossom 下置灰保留。开着它时，两个取色器的值在经典样式下被封面取色覆盖，
            // 也置灰保留 —— 调色板没就绪时它们仍是兜底色。Blossom 下取色器照常生效
            // （MusicLyricsWidget 把两个颜色一并传给 Blossom 渲染），不受这个开关影响。
            toggle("桌面歌词取色跟随封面",
                    "经典样式下按封面取色，替代下方两种自定义颜色",
                    () -> HudConfig.osdLyricColorFollowCover, () -> {
                        HudConfig.osdLyricColorFollowCover = !HudConfig.osdLyricColorFollowCover;
                        saveNow();
                    }).lockedWhen(() -> HudConfig.osdLyricStyle == 1, "桌面歌词样式选「经典」"),
            color("当前歌词颜色", "正在演唱的这一行", ColorTarget.CURRENT)
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1 && HudConfig.osdLyricColorFollowCover, "先关闭「桌面歌词取色跟随封面」"),
            toggle("当前歌词特效", "演唱中的字会放大、发光，关闭后只变色",
                    () -> HudConfig.currentLyricEffectsEnabled, () -> {
                        HudConfig.currentLyricEffectsEnabled = !HudConfig.currentLyricEffectsEnabled;
                        saveNow();
                    }),
            toggle("OSD 逐字强调", "跟随演唱进度，逐字放大并点亮",
                    () -> HudConfig.osdKaraokeEmphasisEnabled, () -> {
                        HudConfig.osdKaraokeEmphasisEnabled = !HudConfig.osdKaraokeEmphasisEnabled;
                        saveNow();
                    }),
            slider(HudSetting.CURRENT_LINE_SCALE, "放大当前行，桌面和全屏歌词共用"));
    }

    private static Group otherLines() {
        return new Group("其它行", HudSettingsIcons.SUBTITLES,
            color("普通歌词颜色", "其他歌词行的字色", ColorTarget.NORMAL)
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1 && HudConfig.osdLyricColorFollowCover, "先关闭「桌面歌词取色跟随封面」"),
            toggle("普通歌词特效", "为其他行添加轻微光晕",
                    () -> HudConfig.normalLyricEffectsEnabled, () -> {
                        HudConfig.normalLyricEffectsEnabled = !HudConfig.normalLyricEffectsEnabled;
                        saveNow();
                    }),
            slider(HudSetting.NORMAL_OPACITY, "调低后更突出当前行"),
            slider(HudSetting.NORMAL_SCALE, "调节其他行的字号"),
            slider(HudSetting.NORMAL_GLOW, "调节非当前行的光晕亮度")
                    // 「普通歌词特效」关着时这条链路恒为 0（MusicLyricsWidget：开关 ? 强度 : 0），数值随之置灰。
                    .lockedWhen(() -> !HudConfig.normalLyricEffectsEnabled, "先开启「普通歌词特效」"));
    }

    private static Group glow() {
        return new Group("发光", HudSettingsIcons.SPARKLE,
            slider(HudSetting.CURRENT_GLOW, "调节演唱行的光晕亮度")
                    // 「当前歌词特效」关着时这条链路恒为 0（MusicLyricsWidget：开关 ? 强度 : 0），数值随之置灰。
                    .lockedWhen(() -> !HudConfig.currentLyricEffectsEnabled, "先开启「当前歌词特效」"),
            slider(HudSetting.FULLSCREEN_GLOW, "调节全屏歌词的光晕亮度"),
            // 「发光扩散」同时被当前行、普通行与全屏页几条链路读取，不只跟某一个开关，所以不置灰。
            slider(HudSetting.LYRIC_GLOW_SPREAD, "控制光晕向外延伸的范围"));
    }

    private static Group karaoke() {
        return new Group("逐字效果", HudSettingsIcons.CAPTION,
            slider(HudSetting.OSD_TRANSITION, "调节已唱和未唱部分的颜色过渡"),
            // 「逐字强调」关着时放大倍数置灰保留（开关 + 数值成对出现）。
            slider(HudSetting.OSD_PULSE, "开启 OSD 逐字强调后，调节每个字的放大幅度")
                    .lockedWhen(() -> !HudConfig.osdKaraokeEmphasisEnabled, "先开启「OSD 逐字强调」"),
            slider(HudSetting.OSD_SMOOTHNESS, "调高后逐字过渡更柔和"),
            slider(HudSetting.OSD_DUET_SPREAD, "调节对唱的左右间距，0 为合并"));
    }

    private static Group layout() {
        return new Group("排版与滚动", HudSettingsIcons.RULER,
            slider(HudSetting.NORMAL_SPACING, "调整相邻两行的距离"),
            slider(HudSetting.SCROLL_SMOOTHNESS, "调高后换行更平缓"),
            slider(HudSetting.SECONDARY_OPACITY, "调节译文和罗马音的可见度"),
            toggle("边缘淡出", "让歌词在上下边缘逐渐隐去",
                    () -> HudConfig.lyricEdgeFadeEnabled, () -> {
                        HudConfig.lyricEdgeFadeEnabled = !HudConfig.lyricEdgeFadeEnabled;
                        saveNow();
                    }),
            slider(HudSetting.EDGE_FADE, "控制上下边缘的渐隐范围"));
    }

    // 这五项只在 Blossom 卡片样式下参与绘制（读取方只有 BlossomLyricStyle），
    // 所以「桌面歌词样式 = 经典」时整节置灰保留：先看得到卡片能调什么，再决定换不换样式。
    // （样式选择器本身在页首「样式与大小」里，这里不再重复一份。）
    private static Group blossom() {
        return new Group("Blossom 卡片", HudSettingsIcons.PALETTE,
            slider(HudSetting.BLOSSOM_LINES, "卡片同时显示的歌词行数")
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1, "桌面歌词样式选「Blossom」"),
            slider(HudSetting.BLOSSOM_BLUR, "柔化歌词卡片背后的画面")
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1, "桌面歌词样式选「Blossom」"),
            slider(HudSetting.BLOSSOM_OPACITY, "调节歌词卡片的底色深浅")
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1, "桌面歌词样式选「Blossom」"),
            toggle("踩点描边", "让边框随鼓点闪亮，无需开启逐字强调",
                    () -> HudConfig.blossomRhythmBorder, () -> {
                        HudConfig.blossomRhythmBorder = !HudConfig.blossomRhythmBorder;
                        saveNow();
                    }).lockedWhen(() -> HudConfig.osdLyricStyle != 1, "桌面歌词样式选「Blossom」"),
            // 「踩点描边」关着时它的强度置灰保留：调一个不显示的描边没有意义。
            slider(HudSetting.BLOSSOM_BORDER, "调节鼓点触发的边框亮度")
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1 || !HudConfig.blossomRhythmBorder, "选择 Blossom 并开启踩点描边"));
    }
}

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
        Entry osdStyleChoice = choice("桌面歌词样式", "经典是描边文字，Blossom 是毛玻璃卡片。",
                () -> BlossomLyricStyle.currentStyleName(), () -> {
                    BlossomLyricStyle.cycleStyle();
                    saveNow();
                }, blossomStyleChoices(), HudSettingsModel::setBlossomStyle,
                new String[] {"描边文字，经典样式。",
                        "毛玻璃卡片，字会逐个点亮。"});

        return new Category("歌词设置", "屏幕下方的桌面歌词：样式、颜色、发光与逐字效果", 0xFF8C7CFF, HudSettingsIcons.MIC,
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
            toggle("桌面歌词", "在屏幕下方显示歌词。关掉后不显示，也不耗性能。",
                    () -> lyricsEnabled(), () -> setLyricsEnabled(!lyricsEnabled())),
            // 样式选择是这一页最高频的操作，紧跟总开关。
            osdStyleChoice,
            slider(HudSetting.OSD_WIDTH, "桌面歌词占多宽，太长自动换行。"),
            slider(HudSetting.OSD_HEIGHT, "桌面歌词的显示高度，放不下时优先保原文。"),
            osdAlignChoice());
    }

    private static Group currentLine() {
        return new Group("当前行", HudSettingsIcons.MIC,
            // 「取色跟随封面」只在经典样式下生效（Blossom 自带取色，不经过 followCoverColor）：
            // Blossom 下置灰保留。开着它时，两个取色器的值在经典样式下被封面取色覆盖，
            // 也置灰保留 —— 调色板没就绪时它们仍是兜底色。Blossom 下取色器照常生效
            // （MusicLyricsWidget 把两个颜色一并传给 Blossom 渲染），不受这个开关影响。
            toggle("桌面歌词取色跟随封面",
                    "歌词颜色自动跟着专辑封面走。只在经典样式下有效；开着时下面两个颜色设置不起作用。",
                    () -> HudConfig.osdLyricColorFollowCover, () -> {
                        HudConfig.osdLyricColorFollowCover = !HudConfig.osdLyricColorFollowCover;
                        saveNow();
                    }).lockedWhen(() -> HudConfig.osdLyricStyle == 1),
            color("当前歌词颜色", "当前唱到的字的颜色。", ColorTarget.CURRENT)
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1 && HudConfig.osdLyricColorFollowCover),
            toggle("当前歌词特效", "唱到的字放大、发光。关掉就只剩换色。",
                    () -> HudConfig.currentLyricEffectsEnabled, () -> {
                        HudConfig.currentLyricEffectsEnabled = !HudConfig.currentLyricEffectsEnabled;
                        saveNow();
                    }),
            toggle("OSD 逐字强调", "桌面歌词跟着演唱进度逐字变大变亮。",
                    () -> HudConfig.osdKaraokeEmphasisEnabled, () -> {
                        HudConfig.osdKaraokeEmphasisEnabled = !HudConfig.osdKaraokeEmphasisEnabled;
                        saveNow();
                    }),
            slider(HudSetting.CURRENT_LINE_SCALE, "当前行比其它行大多少。桌面歌词和全屏歌词共用。"));
    }

    private static Group otherLines() {
        return new Group("其它行", HudSettingsIcons.SUBTITLES,
            color("普通歌词颜色", "没唱到的字的颜色。", ColorTarget.NORMAL)
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1 && HudConfig.osdLyricColorFollowCover),
            toggle("普通歌词特效", "没唱到的行也发一点光，方便看清位置。关掉就是纯文字。",
                    () -> HudConfig.normalLyricEffectsEnabled, () -> {
                        HudConfig.normalLyricEffectsEnabled = !HudConfig.normalLyricEffectsEnabled;
                        saveNow();
                    }),
            slider(HudSetting.NORMAL_OPACITY, "其它行有多显眼，越低越不抢戏。"),
            slider(HudSetting.NORMAL_SCALE, "其它行的字号。"),
            slider(HudSetting.NORMAL_GLOW, "其它行的发光强度。")
                    // 「普通歌词特效」关着时这条链路恒为 0（MusicLyricsWidget：开关 ? 强度 : 0），数值随之置灰。
                    .lockedWhen(() -> !HudConfig.normalLyricEffectsEnabled));
    }

    private static Group glow() {
        return new Group("发光", HudSettingsIcons.SPARKLE,
            slider(HudSetting.CURRENT_GLOW, "正在唱的字的发光强度。")
                    // 「当前歌词特效」关着时这条链路恒为 0（MusicLyricsWidget：开关 ? 强度 : 0），数值随之置灰。
                    .lockedWhen(() -> !HudConfig.currentLyricEffectsEnabled),
            slider(HudSetting.FULLSCREEN_GLOW, "全屏歌词的发光强度。"),
            // 「发光扩散」同时被当前行、普通行与全屏页几条链路读取，不只跟某一个开关，所以不置灰。
            slider(HudSetting.LYRIC_GLOW_SPREAD, "光散开的范围。"));
    }

    private static Group karaoke() {
        return new Group("逐字效果", HudSettingsIcons.CAPTION,
            slider(HudSetting.OSD_TRANSITION, "唱过的字和没唱的字之间，过渡有多柔和。"),
            // 「逐字强调」关着时放大倍数置灰保留（开关 + 数值成对出现）。
            slider(HudSetting.OSD_PULSE, "正在唱的字放大多少。要先把上面的「OSD 逐字强调」打开。")
                    .lockedWhen(() -> !HudConfig.osdKaraokeEmphasisEnabled),
            slider(HudSetting.OSD_SMOOTHNESS, "逐字动画有多柔和。"),
            slider(HudSetting.OSD_DUET_SPREAD, "对唱时两行歌词左右分开多远。0 是不分开。"));
    }

    private static Group layout() {
        return new Group("排版与滚动", HudSettingsIcons.RULER,
            slider(HudSetting.NORMAL_SPACING, "上下两行歌词隔多远。"),
            slider(HudSetting.SCROLL_SMOOTHNESS, "歌词往上滚动有多柔和。"),
            slider(HudSetting.SECONDARY_OPACITY, "翻译和罗马音有多显眼。"),
            toggle("边缘淡出", "靠近上下边缘的歌词会渐渐变淡。",
                    () -> HudConfig.lyricEdgeFadeEnabled, () -> {
                        HudConfig.lyricEdgeFadeEnabled = !HudConfig.lyricEdgeFadeEnabled;
                        saveNow();
                    }),
            slider(HudSetting.EDGE_FADE, "离边缘多近开始变淡。"));
    }

    // 这五项只在 Blossom 卡片样式下参与绘制（读取方只有 BlossomLyricStyle），
    // 所以「桌面歌词样式 = 经典」时整节置灰保留：先看得到卡片能调什么，再决定换不换样式。
    // （样式选择器本身在页首「样式与大小」里，这里不再重复一份。）
    private static Group blossom() {
        return new Group("Blossom 卡片", HudSettingsIcons.PALETTE,
            slider(HudSetting.BLOSSOM_LINES, "卡片里同时显示几行歌词。")
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1),
            slider(HudSetting.BLOSSOM_BLUR, "卡片背景糊不糊。")
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1),
            slider(HudSetting.BLOSSOM_OPACITY, "卡片底色深不深。")
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1),
            toggle("踩点描边", "边框跟着鼓点亮一下。节拍直接从播放信号上测，不用先开「逐字强调」。",
                    () -> HudConfig.blossomRhythmBorder, () -> {
                        HudConfig.blossomRhythmBorder = !HudConfig.blossomRhythmBorder;
                        saveNow();
                    }).lockedWhen(() -> HudConfig.osdLyricStyle != 1),
            // 「踩点描边」关着时它的强度置灰保留：调一个不显示的描边没有意义。
            slider(HudSetting.BLOSSOM_BORDER, "边框闪多明显。")
                    .lockedWhen(() -> HudConfig.osdLyricStyle != 1 || !HudConfig.blossomRhythmBorder));
    }
}

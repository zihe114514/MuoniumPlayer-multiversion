package com.muoniumplayer.core.screens.hud;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.ncm.music.lyrics.LyricPriority;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.ncm.music.lyrics.LyricRequests;
import com.muoniumplayer.core.ncm.music.lyrics.LyricSourceMemory;
import com.muoniumplayer.core.screens.ncm.FullscreenLyricStyle;
import com.muoniumplayer.core.screens.ncm.foliabg.FoliaBackgroundOptions;

import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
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

        return new Category("歌词设置", hasGameUi() ? "游戏内歌词、获取顺序与全屏样式" : "歌词来源、全屏歌词与背景", 0xFF8C7CFF, HudSettingsIcons.MIC,
                style(osdStyleChoice).gameOnly(),
                currentLine().gameOnly(),
                otherLines().gameOnly(),
                glow().gameOnly(),
                karaoke().gameOnly(),
                layout().gameOnly(),
                blossom().gameOnly(),
                sources(),
                fullscreen(),
                background());
    }

    private static Entry pick(String label, String hint, String[] names, IntSupplier current, IntConsumer select) {
        return choice(label, hint, () -> names[current.getAsInt()], () -> {
            select.accept((current.getAsInt() + 1) % names.length);
            saveNow();
        }, names, text -> {
            int index = Arrays.asList(names).indexOf(text);
            if (index >= 0 && index != current.getAsInt()) select.accept(index);
        });
    }

    private static Group sources() {
        return new Group("歌词来源", HudSettingsIcons.SUBTITLES,
            pick("默认歌词来源", "单曲指定和手动选词优先", LyricSourceMemory.labels(),
                    () -> LyricSourceMemory.clamp(HudConfig.defaultLyricSource), LyricRequests::changeDefaultSource),
            toggle("优先在线歌词", "本地歌曲先找在线歌词，找不到再用本地文件",
                    () -> HudConfig.lyricPriority.onlineFirst(), () -> {
                        var p = HudConfig.lyricPriority;
                        LyricRequests.changePriority(new LyricPriority(p.formats(), p.providers(),
                                p.searchOthers(), !p.onlineFirst(), p.sourceFirst()));
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.lyricPriority.searchOthers(), "先开启「搜索其他音源」"),
            toggle("搜索其他音源", "自动匹配时，从其他平台补全歌词",
                    () -> HudConfig.lyricPriority.searchOthers(), () -> {
                        var p = HudConfig.lyricPriority;
                        LyricRequests.changePriority(new LyricPriority(p.formats(), p.providers(),
                                !p.searchOthers(), p.onlineFirst(), p.sourceFirst()));
                        saveNow();
                    }),
            pick("优先比较", "第一项相同时，再比较另一项", new String[]{"歌词格式", "歌词音源"},
                    () -> HudConfig.lyricPriority.sourceFirst() ? 1 : 0, index -> {
                        var p = HudConfig.lyricPriority;
                        LyricRequests.changePriority(new LyricPriority(p.formats(), p.providers(),
                                p.searchOthers(), p.onlineFirst(), index == 1));
                    }).lockedWhen(() -> !HudConfig.lyricPriority.searchOthers(), "先开启「搜索其他音源」"),
            order("歌词音源优先级", "拖动排序，自动匹配时优先选用靠前的音源", LyricPriority.Order.PROVIDER),
            order("歌词格式优先级", "拖动排序，越靠前的格式越优先", LyricPriority.Order.FORMAT));
    }

    private static Entry order(String label, String hint, LyricPriority.Order order) {
        return action(label, hint, () -> LyricRequests.changePriority(order.reset(HudConfig.lyricPriority)))
                .priority(order).lockedWhen(() -> !HudConfig.lyricPriority.searchOthers(), "先开启「搜索其他音源」");
    }

    private static Group fullscreen() {
        String[] styles = Arrays.stream(FullscreenLyricStyle.values())
                .map(FullscreenLyricStyle::getDisplayName).toArray(String[]::new);
        return new Group("全屏歌词", HudSettingsIcons.FULLSCREEN,
            pick("全屏歌词样式", "切换排版和演唱动效", styles,
                    () -> FullscreenLyricStyle.current().ordinal(), i -> HudConfig.fullscreenLyricStyle = i).sample(MotionSample.FULLSCREEN),
            slider(HudSetting.LYRIC_FONT_SCALE, "调整舞台歌词的文字大小"),
            slider(HudSetting.CURRENT_WORD_SCALE, "放大正在唱的字词"),
            slider(HudSetting.FULLSCREEN_GLOW, "调节全屏歌词的光晕亮度"),
            toggle("未到行模糊", "淡化还没唱到的歌词", () -> HudConfig.fullscreenLyricEdgeBlur, () -> {
                HudConfig.fullscreenLyricEdgeBlur = !HudConfig.fullscreenLyricEdgeBlur;
                saveNow();
            }),
            toggle("字词旋转", "让流光中的字词轻轻转动", () -> HudConfig.luminousWordRotation, () -> {
                HudConfig.luminousWordRotation = !HudConfig.luminousWordRotation;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.LUMINOUS
                    || FullscreenLyricStyle.current() == FullscreenLyricStyle.LUMINOUS_CLASSIC),
            toggle("指示线", "连接云阶里错落的词组", () -> HudConfig.partitaGuideLines, () -> {
                HudConfig.partitaGuideLines = !HudConfig.partitaGuideLines;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.PARTITA),
            toggle("背景几何体", "在浮名文字背后显示几何图形", () -> HudConfig.fumeGeometricBackground, () -> {
                HudConfig.fumeGeometricBackground = !HudConfig.fumeGeometricBackground;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.FUME),
            toggle("表情气泡", "在群唱对话中穿插表情", () -> HudConfig.cappellaEmojiEnabled, () -> {
                HudConfig.cappellaEmojiEnabled = !HudConfig.cappellaEmojiEnabled;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.CAPPELLA),
            toggle("浮尘", "在镜台前后加入飘动的微粒", () -> HudConfig.dioramaDust, () -> {
                HudConfig.dioramaDust = !HudConfig.dioramaDust;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.DIORAMA),
            toggle("齿轮装饰", "显示时计周围的齿轮", () -> HudConfig.pendoloGearDecor, () -> {
                HudConfig.pendoloGearDecor = !HudConfig.pendoloGearDecor;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.PENDOLO));
    }

    private static boolean fluid() {
        return FoliaBackgroundOptions.currentKind() == FoliaBackgroundOptions.KIND_QPLAYER_FLUID;
    }

    private static Group background() {
        return new Group("全屏背景", HudSettingsIcons.PALETTE,
            pick("歌词背景", "选择封面、流体或场景", FoliaBackgroundOptions.KIND_LABELS.clone(),
                    FoliaBackgroundOptions::currentKind, FoliaBackgroundOptions::applyKind).sample(MotionSample.BACKGROUND),
            pick("流体算法", "改变色块的形状和流动方式", FoliaBackgroundOptions.fluidNames(),
                    FoliaBackgroundOptions::fluidIndex, FoliaBackgroundOptions::selectFluid)
                    .lockedWhen(() -> !fluid(), "歌词背景选「QPlayer 流体」"),
            toggle("静态流体", "保留配色，停止流动", () -> HudConfig.fullscreenLyricFluidStatic, () -> {
                HudConfig.fullscreenLyricFluidStatic = !HudConfig.fullscreenLyricFluidStatic;
                saveNow();
            }).lockedWhen(() -> !fluid(), "歌词背景选「QPlayer 流体」"));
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
                    }).sample(MotionSample.WORDS),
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

package com.muoniumplayer.ui.settings;


import com.muoniumplayer.lyrics.providers.LyricPriority;
import com.muoniumplayer.render.SettingsIcons;
import com.muoniumplayer.lyrics.providers.LyricRequests;
import com.muoniumplayer.lyrics.providers.LyricSourceMemory;
import com.muoniumplayer.ui.player.FullscreenLyricStyle;
import com.muoniumplayer.ui.player.foliabg.FoliaBackgroundOptions;

import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import com.muoniumplayer.settings.PlayerConfig;
import com.muoniumplayer.settings.PlayerSetting;

import static com.muoniumplayer.ui.settings.SettingsModel.*;

/** 歌词设置分类的条目定义。 */
final class LyricsSection {
    private LyricsSection() {}

    static Category create() {
        return new Category("歌词设置", "歌词来源、全屏歌词与背景", 0xFF8C7CFF, SettingsIcons.MIC,
                sources(),
                preferences(),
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

    private static Group preferences() {
        return new Group("歌词偏好", SettingsIcons.SUBTITLES,
                toggle("显示副歌词", "有译文或音译时一同显示", () -> PlayerConfig.showSecondaryLyrics,
                        () -> PlayerConfig.showSecondaryLyrics = !PlayerConfig.showSecondaryLyrics),
                toggle("优先罗马音", "同时有译文和罗马音时先显示罗马音", () -> PlayerConfig.preferRomanization,
                        () -> PlayerConfig.preferRomanization = !PlayerConfig.preferRomanization)
                        .lockedWhen(() -> !PlayerConfig.showSecondaryLyrics, "先开启显示副歌词"),
                toggle("AMLL 逐字歌词", "匹配歌词时允许使用 AMLL", () -> PlayerConfig.preferAmllLyrics,
                        () -> PlayerConfig.preferAmllLyrics = !PlayerConfig.preferAmllLyrics),
                toggle("QQ 音乐逐字歌词", "匹配 QQ 音乐歌词时使用逐字时间轴", () -> PlayerConfig.preferQqQrcLyrics,
                        () -> PlayerConfig.preferQqQrcLyrics = !PlayerConfig.preferQqQrcLyrics));
    }

    private static Group sources() {
        return new Group("歌词来源", SettingsIcons.SUBTITLES,
            pick("默认歌词来源", "单曲指定和手动选词优先", LyricSourceMemory.labels(),
                    () -> LyricSourceMemory.clamp(PlayerConfig.defaultLyricSource), LyricRequests::changeDefaultSource),
            toggle("优先在线歌词", "本地歌曲先找在线歌词，找不到再用本地文件",
                    () -> PlayerConfig.lyricPriority.onlineFirst(), () -> {
                        var p = PlayerConfig.lyricPriority;
                        LyricRequests.changePriority(new LyricPriority(p.formats(), p.providers(),
                                p.searchOthers(), !p.onlineFirst(), p.sourceFirst()));
                        saveNow();
                    }).lockedWhen(() -> !PlayerConfig.lyricPriority.searchOthers(), "先开启「搜索其他音源」"),
            toggle("搜索其他音源", "自动匹配时，从其他平台补全歌词",
                    () -> PlayerConfig.lyricPriority.searchOthers(), () -> {
                        var p = PlayerConfig.lyricPriority;
                        LyricRequests.changePriority(new LyricPriority(p.formats(), p.providers(),
                                !p.searchOthers(), p.onlineFirst(), p.sourceFirst()));
                        saveNow();
                    }),
            pick("优先比较", "第一项相同时，再比较另一项", new String[]{"歌词格式", "歌词音源"},
                    () -> PlayerConfig.lyricPriority.sourceFirst() ? 1 : 0, index -> {
                        var p = PlayerConfig.lyricPriority;
                        LyricRequests.changePriority(new LyricPriority(p.formats(), p.providers(),
                                p.searchOthers(), p.onlineFirst(), index == 1));
                    }).lockedWhen(() -> !PlayerConfig.lyricPriority.searchOthers(), "先开启「搜索其他音源」"),
            order("歌词音源优先级", "拖动排序，自动匹配时优先选用靠前的音源", LyricPriority.Order.PROVIDER),
            order("歌词格式优先级", "拖动排序，越靠前的格式越优先", LyricPriority.Order.FORMAT));
    }

    private static Entry order(String label, String hint, LyricPriority.Order order) {
        return action(label, hint, () -> LyricRequests.changePriority(order.reset(PlayerConfig.lyricPriority)))
                .priority(order).lockedWhen(() -> !PlayerConfig.lyricPriority.searchOthers(), "先开启「搜索其他音源」");
    }

    private static Group fullscreen() {
        String[] styles = Arrays.stream(FullscreenLyricStyle.values())
                .map(FullscreenLyricStyle::getDisplayName).toArray(String[]::new);
        return new Group("全屏歌词", SettingsIcons.FULLSCREEN,
            pick("全屏歌词样式", "切换排版和演唱动效", styles,
                    () -> FullscreenLyricStyle.current().ordinal(), i -> PlayerConfig.fullscreenLyricStyle = i).sample(MotionSample.FULLSCREEN),
            slider(PlayerSetting.LYRIC_FONT_SCALE, "调整舞台歌词的文字大小"),
            slider(PlayerSetting.CURRENT_WORD_SCALE, "放大正在唱的字词"),
            slider(PlayerSetting.FULLSCREEN_GLOW, "调节全屏歌词的光晕亮度"),
            toggle("未到行模糊", "淡化还没唱到的歌词", () -> PlayerConfig.fullscreenLyricEdgeBlur, () -> {
                PlayerConfig.fullscreenLyricEdgeBlur = !PlayerConfig.fullscreenLyricEdgeBlur;
                saveNow();
            }),
            toggle("字词旋转", "让流光中的字词轻轻转动", () -> PlayerConfig.luminousWordRotation, () -> {
                PlayerConfig.luminousWordRotation = !PlayerConfig.luminousWordRotation;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.LUMINOUS
                    || FullscreenLyricStyle.current() == FullscreenLyricStyle.LUMINOUS_CLASSIC),
            toggle("指示线", "连接云阶里错落的词组", () -> PlayerConfig.partitaGuideLines, () -> {
                PlayerConfig.partitaGuideLines = !PlayerConfig.partitaGuideLines;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.PARTITA),
            toggle("背景几何体", "在浮名文字背后显示几何图形", () -> PlayerConfig.fumeGeometricBackground, () -> {
                PlayerConfig.fumeGeometricBackground = !PlayerConfig.fumeGeometricBackground;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.FUME),
            toggle("表情气泡", "在群唱对话中穿插表情", () -> PlayerConfig.cappellaEmojiEnabled, () -> {
                PlayerConfig.cappellaEmojiEnabled = !PlayerConfig.cappellaEmojiEnabled;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.CAPPELLA),
            toggle("浮尘", "在镜台前后加入飘动的微粒", () -> PlayerConfig.dioramaDust, () -> {
                PlayerConfig.dioramaDust = !PlayerConfig.dioramaDust;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.DIORAMA),
            toggle("齿轮装饰", "显示时计周围的齿轮", () -> PlayerConfig.pendoloGearDecor, () -> {
                PlayerConfig.pendoloGearDecor = !PlayerConfig.pendoloGearDecor;
                saveNow();
            }, () -> FullscreenLyricStyle.current() == FullscreenLyricStyle.PENDOLO));
    }

    private static boolean fluid() {
        return FoliaBackgroundOptions.currentKind() == FoliaBackgroundOptions.KIND_QPLAYER_FLUID;
    }

    private static Group background() {
        return new Group("全屏背景", SettingsIcons.PALETTE,
            pick("歌词背景", "选择封面、流体或场景", FoliaBackgroundOptions.KIND_LABELS.clone(),
                    FoliaBackgroundOptions::currentKind, FoliaBackgroundOptions::applyKind).sample(MotionSample.BACKGROUND),
            pick("流体算法", "改变色块的形状和流动方式", FoliaBackgroundOptions.fluidNames(),
                    FoliaBackgroundOptions::fluidIndex, FoliaBackgroundOptions::selectFluid)
                    .lockedWhen(() -> !fluid(), "歌词背景选「QPlayer 流体」"),
            toggle("静态流体", "保留配色，停止流动", () -> PlayerConfig.fullscreenLyricFluidStatic, () -> {
                PlayerConfig.fullscreenLyricFluidStatic = !PlayerConfig.fullscreenLyricFluidStatic;
                saveNow();
            }).lockedWhen(() -> !fluid(), "歌词背景选「QPlayer 流体」"));
    }
}

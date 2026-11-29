package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 全局设置左栏每个分类配哪枚 lucide 图标 —— 对应 SPlayer {@code settings/schema.ts} 里
 * 各 {@code SettingCategory.icon}。
 *
 * <p>与 SPlayer 同名的分类用它同一枚图标：常规设置 {@code cog}、播放设置 {@code play}、
 * 歌词设置 {@code mic-2}、外观设置 {@code palette}、本地与缓存 {@code hard-drive}、
 * 关于 {@code info}。SPlayer 没有的几个本模组特有的分类（3D 歌词、灵动岛、歌曲信息卡、
 * 音乐频谱、娱乐、场景声学）按语义挑最接近的一枚。</p>
 *
 * <p>按分类<b>标题</b>匹配（{@code HudSettingsModel.Category.id} 多数是空串，标题才是稳定标识）。
 * 模型是七棵版本树共用的那一份，所以这十二个标题是齐的；但仍然保留 {@link #fallback} ——
 * 以后新加分类忘了在这里登记时，左栏不至于整个画不出来。</p>
 */
final class SPlayerSettingsCategories {

    /** SPlayer 的常规设置用的是 {@code lucide/cog}；主界面图标表没有 cog，用同一族的 settings-2。 */
    static final String GENERAL = SPlayerIcons.COG;

    private static final Map<String, String> BY_TITLE = new LinkedHashMap<>();

    static {
        BY_TITLE.put("常规设置", SPlayerIcons.COG);
        BY_TITLE.put("播放设置", SPlayerIcons.PLAY);
        BY_TITLE.put("歌词设置", SPlayerIcons.MIC_VOCAL);
        BY_TITLE.put("3D 歌词", SPlayerIcons.AUDIO_LINES);
        BY_TITLE.put("灵动岛", SPlayerIcons.SPARKLES);
        BY_TITLE.put("歌曲信息卡", SPlayerIcons.ALBUM);
        BY_TITLE.put("音乐频谱", SPlayerIcons.AUDIO_WAVEFORM);
        BY_TITLE.put("外观设置", SPlayerIcons.PALETTE);
        BY_TITLE.put("娱乐", SPlayerIcons.PARTY_POPPER);
        BY_TITLE.put("场景声学", SPlayerIcons.HEADPHONES);
        BY_TITLE.put("模板与缓存", SPlayerIcons.HARD_DRIVE);
        BY_TITLE.put("关于", SPlayerIcons.INFO);
    }

    private SPlayerSettingsCategories() {
    }

    static String iconFor(com.muoniumplayer.core.screens.hud.HudSettingsModel.Category category) {
        if (category == null) return GENERAL;
        String icon = BY_TITLE.get(category.title);
        if (icon != null) return icon;
        icon = fallback(category);
        // 表里登记了、但字形数据里没有这枚（图标表改名或裁剪时会出现）：宁可退回齿轮，也不画一块空白。
        return SPlayerIcons.has(icon) ? icon : GENERAL;
    }

    /** 认不出的标题按 id 猜一次，再不行回到通用齿轮。 */
    static String fallback(com.muoniumplayer.core.screens.hud.HudSettingsModel.Category category) {
        String id = category.id == null ? "" : category.id.toLowerCase(Locale.ROOT);
        if (id.contains("lyric")) return SPlayerIcons.CAPTIONS;
        if (id.contains("theme") || id.contains("appearance")) return SPlayerIcons.PALETTE;
        if (id.contains("preset")) return SPlayerIcons.LIBRARY;
        if (id.contains("cache") || id.contains("storage")) return SPlayerIcons.DATABASE;
        return GENERAL;
    }
}

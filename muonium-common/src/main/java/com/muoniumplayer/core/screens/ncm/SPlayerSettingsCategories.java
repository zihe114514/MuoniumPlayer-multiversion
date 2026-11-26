package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 全局设置左栏每个分类配哪枚 lucide 图标 —— 对应 SPlayer {@code settings/schema.ts} 里
 * 各 {@code SettingCategory.icon}。
 *
 * <p>按分类<b>标题</b>匹配（{@code HudSettingsModel.Category.id} 多数是空串，标题才是稳定标识）。
 * 七棵版本树的分类集合略有出入，所以认不出的标题走 {@link #fallback}，绝不因为少一枚图标
 * 让整个菜单画不出来。</p>
 */
final class SPlayerSettingsCategories {

    /** SPlayer 的常规设置用的是 {@code lucide/cog}；主界面图标表没有 cog，用同一族的 settings-2。 */
    static final String GENERAL = SPlayerIcons.COG;

    private static final Map<String, String> BY_TITLE = new LinkedHashMap<>();

    static {
        BY_TITLE.put("常用", SPlayerIcons.STAR);
        BY_TITLE.put("歌词样式", SPlayerIcons.CAPTIONS);
        BY_TITLE.put("3D 歌词", SPlayerIcons.AUDIO_LINES);
        BY_TITLE.put("面板与卡片", SPlayerIcons.LAYOUT_GRID);
        BY_TITLE.put("灵动岛", SPlayerIcons.SPARKLES);
        BY_TITLE.put("播放", SPlayerIcons.PLAY);
        BY_TITLE.put("娱乐", SPlayerIcons.PARTY_POPPER);
        BY_TITLE.put("界面与主题", SPlayerIcons.PALETTE);
        BY_TITLE.put("信息栏与封面", SPlayerIcons.ALBUM);
        BY_TITLE.put("模板预设", SPlayerIcons.LIBRARY);
        BY_TITLE.put("缓存与公告", SPlayerIcons.DATABASE);
    }

    private SPlayerSettingsCategories() {
    }

    static String iconFor(com.muoniumplayer.core.screens.hud.HudSettingsModel.Category category) {
        if (category == null) return GENERAL;
        String icon = BY_TITLE.get(category.title);
        return icon != null ? icon : fallback(category);
    }

    /** 认不出的标题按 id / 图标码位猜一次，再不行回到通用齿轮。 */
    static String fallback(com.muoniumplayer.core.screens.hud.HudSettingsModel.Category category) {
        String id = category.id == null ? "" : category.id.toLowerCase(Locale.ROOT);
        if (id.contains("lyric")) return SPlayerIcons.CAPTIONS;
        if (id.contains("theme") || id.contains("appearance")) return SPlayerIcons.PALETTE;
        if (id.contains("preset")) return SPlayerIcons.LIBRARY;
        if (id.contains("cache") || id.contains("storage")) return SPlayerIcons.DATABASE;
        return GENERAL;
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 模型仍负责分类和排序。这里只定义侧栏视觉分段与图标。 */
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
        BY_TITLE.put("渲染方式", SPlayerIcons.MONITOR);
        BY_TITLE.put("账号与音源", SPlayerIcons.USER_ROUND);
        BY_TITLE.put("娱乐", SPlayerIcons.PARTY_POPPER);
        BY_TITLE.put("场景声学", SPlayerIcons.HEADPHONES);
        BY_TITLE.put("模板与缓存", SPlayerIcons.HARD_DRIVE);
        BY_TITLE.put("关于", SPlayerIcons.INFO);
    }

    static String section(String title) {
        return switch (title) {
            case "常规设置" -> "播放器";
            case "3D 歌词" -> "游戏内";
            case "外观设置" -> "界面与效果";
            case "模板与缓存", "缓存管理" -> "管理";
            default -> "";
        };
    }

    static String caption(String title) {
        return title.endsWith("设置") ? title.substring(0, title.length() - 2) : title;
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

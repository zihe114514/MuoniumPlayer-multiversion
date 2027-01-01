package com.muoniumplayer.core.rendering;

/**
 * 灵动岛音量/仪表图标的码位（合并图标字体 {@code muonium/fonts/muonium-icons.ttf} 的 E070 段）。
 *
 * <p>历史上单独成字体：fontello 的每一批导出都从私用区起始码位重新编号，与状态图标在
 * U+E902~E904 上码位相同但字形完全不同。2026-12-08 合并进 {@code muonium-icons.ttf} 时按
 * 源字体分块重映射，撞码消除；但<b>状态与音量两族字形依然是两批来源</b>，取字形时仍要按
 * 常量类（{@link IslandVolumeIcons} 对 {@link IslandStatusIcons}）对上，不能只看段内偏移。</p>
 *
 * <p>字形来源是 fontello 的 elusive 一组（原包码位 U+E800 volume-off、U+E801 volume-down、
 * U+E802 volume、U+E803 volume-up、U+E804 gauge），为了对上用户给的编号，导出后把 cmap
 * 逆序重映射到 U+E902~U+E906，字形轮廓逐像素未变。</p>
 */
public final class IslandVolumeIcons {

    /** 仪表盘：帧率（常驻状态行与静止时的左侧标记）。 */
    public static final String GAUGE = "\ue070";
    /** 喇叭 + 三道声波：音量高档。 */
    public static final String VOLUME_HIGH = "\ue071";
    /** 喇叭 + 两道声波：音量中档。 */
    public static final String VOLUME_MID = "\ue072";
    /** 喇叭 + 一道声波：音量低档。 */
    public static final String VOLUME_LOW = "\ue073";
    /** 无声波的喇叭：静音 / 极低音量。 */
    public static final String VOLUME_MUTE = "\ue074";

    private IslandVolumeIcons() {
    }
}

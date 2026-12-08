package com.muoniumplayer.core.rendering;

/**
 * 灵动岛状态/结果图标的码位（合并图标字体 {@code muonium/fonts/muonium-icons.ttf} 的 E060 段）。
 *
 * <p>历史上与 {@link FontelloIcons} 分成两份字体：两者都是 fontello 导出，但批次不同，
 * 私用区码位互相冲突（旧包已占 U+E800~E802）。2026-12-08 十份 PUA 字体合并进
 * {@code muonium-icons.ttf} 时按源字体分块重映射，冲突消除；常量类保持独立，取字形
 * 仍按类对段。</p>
 */
public final class IslandStatusIcons {

    /** A-Z：排序 / 字体设置。 */
    public static final String SORT_AZ = "\ue060";
    /** 上传托盘：网易云上报进行中。 */
    public static final String UPLOAD = "\ue061";
    /** 下载托盘：下载进行中 / 下载相关结果。 */
    public static final String DOWNLOAD = "\ue062";
    /** 时钟：系统时间。 */
    public static final String CLOCK = "\ue063";
    /** 对勾：一切"成功"结果统一用这一枚。 */
    public static final String SUCCESS = "\ue064";
    /** 链条：连接成功 / 网络延迟。 */
    public static final String LINK = "\ue065";
    /** 心跳：帧率（静止时的常驻标记）。 */
    public static final String PULSE = "\ue066";

    private IslandStatusIcons() {
    }
}

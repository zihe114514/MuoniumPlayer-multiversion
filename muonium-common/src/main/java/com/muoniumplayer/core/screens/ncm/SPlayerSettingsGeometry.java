package com.muoniumplayer.core.screens.ncm;

/**
 * SPlayer 全局设置弹层的设计像素布局，对应 {@code SettingsContent.vue} 的那几个 UnoCSS 类名。
 *
 * <p>左栏 {@code w-70 p-5}、菜单行 {@code h-10.5}、右栏 {@code py-6 px-8}、条目卡 {@code px-4 py-3.5}、
 * 控件列 {@code w-50}。全部以 SPlayer 的 CSS 像素为单位写死，再统一经 {@link SPlayerStyle#px}
 * 折成播放器逻辑单位 —— 与主界面同一根尺子，换窗口、换缩放都不另起一套数。</p>
 */
final class SPlayerSettingsGeometry {

    static final double SIDEBAR = 280;
    static final double PAD = 20;
    static final double MENU_ROW = 42;
    static final double MENU_GAP = 4;
    /** 右栏 {@code px-8}：内容区两侧留白。 */
    static final double CONTENT_X = 32;
    /** 右栏 {@code py-6}：上下留白。 */
    static final double CONTENT_TOP = 24;
    static final double ROW_PAD_X = 16;
    static final double ROW_PAD_Y = 14;
    /** 条目卡之间的 {@code gap-2.5}。 */
    static final double ROW_GAP = 10;
    static final double ROW_RADIUS = 12;
    static final double ROW_MIN_HEIGHT = 56;
    static final double CONTROL_WIDTH = 200;
    /** 分区之间的 {@code mb-8}。 */
    static final double SECTION_GAP = 32;
    static final double SECTION_TITLE = 18;
    /** 分区标题到第一张卡之间的 {@code mb-3}。 */
    static final double SECTION_TITLE_GAP = 12;
    static final double TITLE = 24;
    static final double BODY = 16;
    static final double SMALL = 14;
    static final double TINY = 12;

    /** 分区头总高：标题一行 + {@code mb-3} + 与上一分区之间的 {@code mb-8}。 */
    static double sectionHeight() {
        return SECTION_GAP + SECTION_TITLE + SECTION_TITLE_GAP;
    }

    /** 对话框 {@code width=min(1024px, 100vw-40px)}。 */
    static double dialogWidth(double hostWidth) {
        return Math.max(1, Math.min(1024, Math.min(hostWidth - 40, hostWidth - 24)));
    }

    /** 对话框 {@code height=75vh}。 */
    static double dialogHeight(double hostHeight) {
        return Math.max(1, Math.min(hostHeight * .75, Math.min(hostHeight - 40, hostHeight - 24)));
    }

    /** 右栏宽度：总宽减去左栏，再扣掉 {@code px-8} 两侧。 */
    static double contentWidth(double dialogWidth) {
        return Math.max(1, dialogWidth - SIDEBAR - CONTENT_X * 2);
    }

    /** 条目卡片的高度：取「标签块」与「控件」里较高的那个，再上下各加 {@code py-3.5}。 */
    static double rowHeight(double labelHeight, double controlHeight) {
        return Math.max(ROW_MIN_HEIGHT, Math.max(labelHeight, controlHeight) + ROW_PAD_Y * 2);
    }

    private SPlayerSettingsGeometry() {
    }
}

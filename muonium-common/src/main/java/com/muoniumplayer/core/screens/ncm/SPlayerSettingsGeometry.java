package com.muoniumplayer.core.screens.ncm;

/**
 * SPlayer 全局设置弹层的设计像素布局，对应 {@code SettingsContent.vue} 的那几个 UnoCSS 类名。
 *
 * <p>左栏 {@code w-70 p-5}、菜单行 {@code h-10.5}、右栏 {@code py-6 px-8}、条目卡 {@code px-4 py-3.5}、
 * 控件列 {@code w-50}。全部以 SPlayer 的 CSS 像素为单位写死，再统一经 {@link SPlayerStyle#px}
 * 折成播放器逻辑单位 —— 与主界面同一根尺子，换窗口、换缩放都不另起一套数。</p>
 */
final class SPlayerSettingsGeometry {

    /** SPlayer 对话框的设计宽度：{@code min(1024px, 100vw - 40px)} 里的那个 1024。 */
    static final double DESIGN_WIDTH = 1024;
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

    /**
     * 这一层自己的 CSS 像素 → 逻辑单位系数。
     *
     * <p>不能用 {@link SPlayerStyle#px}：那个 0.6 是给「900 逻辑单位宽的播放器主界面」定的折算，
     * 用到对话框上会把整层缩成 0.6 倍——窗口变小、控件列变窄、字也变小，而留白仍按逻辑单位给，
     * 于是读起来就是「缩进比例很怪」。对话框按 SPlayer 的规则自己定尺寸：放得下就 1:1，
     * 放不下才整体等比缩小。</p>
     */
    static double unit(double hostWidth) {
        double width = dialogWidth(hostWidth);
        return width >= DESIGN_WIDTH ? 1.0 : Math.max(.35, width / DESIGN_WIDTH);
    }

    /** 对话框宽度（逻辑单位）：{@code min(1024px, 100vw - 40px)}，再保证至少 1。 */
    static double dialogWidth(double hostWidth) {
        return Math.max(1, Math.min(DESIGN_WIDTH, hostWidth - 40));
    }

    /** 分区头自身高度：标题一行 + 到第一张卡的 {@code mb-3}。 */
    static double sectionHeight() {
        return SECTION_TITLE + SECTION_TITLE_GAP;
    }

    /** 对话框 {@code height=75vh}。 */
    static double dialogHeight(double hostHeight) {
        return Math.max(1, Math.min(hostHeight * .75, hostHeight - 40));
    }

    /** 右栏宽度：总宽减去左栏，再扣掉 {@code px-8} 两侧。 */
    static double contentWidth(double dialogWidth) {
        return Math.max(1, dialogWidth - SIDEBAR - CONTENT_X * 2);
    }

    /**
     * 条目卡片的高度：取「标签块」与「控件」里较高的那个，再上下各加 {@code py-3.5}。
     *
     * <p>入参和返回值都是<b>逻辑单位</b>，{@code pad} 由调用方按本层缩放算好传入。
     * 不要在这里除以主界面的 {@code SPlayerStyle.UNIT} 再乘回来：那是另一把尺子（0.6），
     * 混用会把标签块放大 1.67 倍，卡片于是比 SPlayer 原版高出一大截。</p>
     */
    static double rowHeight(double labelHeight, double controlHeight) {
        return Math.max(labelHeight, controlHeight) + ROW_PAD_Y * 2;
    }

    private SPlayerSettingsGeometry() {
    }
}

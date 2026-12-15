package com.muoniumplayer.core.screens.ncm;

/**
 * SPlayer 全局设置弹层的设计像素布局，对应 {@code SettingsContent.vue} 的那几个 UnoCSS 类名。
 *
 * <p>左栏 {@code w-70 p-5}、菜单行 {@code h-10.5}、右栏 {@code py-6 px-8}、条目卡 {@code px-4 py-3.5}、
 * 控件列 {@code w-50}。全部以 SPlayer 的 CSS 像素为单位写死，再统一经 {@link #unit} 折成
 * 播放器逻辑单位。</p>
 */
final class SPlayerSettingsGeometry {

    /** SPlayer 对话框的设计宽度：{@code min(1024px, 100vw - 40px)} 里的那个 1024。 */
    static final double DESIGN_WIDTH = 1024;
    /** SPlayer 对话框 {@code height=75vh} 在参考窗口（800 高）下的高度。 */
    static final double DESIGN_HEIGHT = 600;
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
    /**
     * 圆角三档，单位是 SPlayer 的 CSS 像素（{@code rounded-md/lg/xl}），绘制时经 {@link #unit} 折算。
     *
     * <p>不要拿 {@code SPlayerStyle.RADIUS_*} 来用：那几个常量<b>已经</b>乘过主界面的 0.6，
     * 再当像素喂给 {@code u()} 就被缩了两次——这正是卡片看着像直角的原因。</p>
     */
    static final double RADIUS_MD = 6;
    static final double RADIUS_LG = 8;
    static final double RADIUS_XL = 12;
    static final double ROW_RADIUS = 12;
    static final double ROW_MIN_HEIGHT = 56;
    static final double CONTROL_WIDTH = 200;
    /** 分区之间的 {@code mb-8}。 */
    static final double SECTION_GAP = 32;
    /**
     * {@code h3 text-lg} 的行盒高。Tailwind 的预设是 28，但 SPlayer 实测（截图：卡片顶 66 −
     * {@code py-6} 24 − {@code mb-3} 12）是 30：用户字体 YaHei 的行高计算比预设高 2px。
     */
    static final double SECTION_TITLE_LINE = 30;
    /** 分区标题到第一张卡之间的 {@code mb-3}。 */
    static final double SECTION_TITLE_GAP = 12;
    static final double TITLE = 24;
    static final double BODY = 16;
    static final double SMALL = 14;
    static final double TINY = 12;
    /** Tailwind 默认行高：{@code text-base} 16/24。 */
    static final double BODY_LINE = 24;
    /** Tailwind 默认行高：{@code text-sm} 14/20。 */
    static final double SMALL_LINE = 20;

    // ---- 左栏的纵向节奏（p-5 起算，全部由 SettingsContent.vue 的类名推出来）----
    /**
     * {@code h2 text-2xl} 的墨迹中心。行盒是 20..52，但字在行盒里按字体自己的 ascent/descent 分布，
     * 墨迹中心比行盒中心低约 2.5px。这里取 SPlayer 截图实测值（对话框顶 + 38.5）。
     */
    static final double TITLE_CENTER_Y = 38.5;
    /** 紧跟 {@code mb-1} 的 {@code p text-sm} 的墨迹中心，同为截图实测（对话框顶 + 66.5）。 */
    static final double SUBTITLE_CENTER_Y = 66.5;
    /**
     * 标题行（「设置」+ 副标题 + 右侧「编辑 HUD」按钮）的可点区域高度。
     *
     * <p>按钮要有真实的命中矩形才能收到点击；这块区域向下不越过搜索框（{@link #SEARCH_TOP} 之前）。</p>
     */
    static final double TITLE_HIT_HEIGHT = 84;
    /** 再隔 {@code mb-5}（20）：搜索框从 96 起，高 34（{@code SInput} medium）。 */
    static final double SEARCH_TOP = 96;
    static final double SEARCH_HEIGHT = 34;
    /**
     * 搜索框下 {@code mb-4}（16）：菜单从这里开始。实测 SPlayer 截图首行顶在 149
     * （96 + 34 + 16 + 3），比类名推出来的多 3px，按实测走。
     */
    static final double MENU_TOP = 149;
    /**
     * 菜单到底部的预留：底部行 {@code pt-4}（16）+ 按钮 28 + {@code p-5} 下沿 20。
     * 菜单自己不滚到底时这段留白是空的，正好是 SPlayer {@code mt-auto} 把页脚推到底的效果。
     */
    static final double MENU_BOTTOM_RESERVE = 64;
    /** 底部仓库行：{@code pt-4} 之上是菜单，按钮行自身 28 高，贴 p-5 的下沿。 */
    static final double FOOTER_BOTTOM = 20;
    static final double FOOTER_HEIGHT = 28;

    /**
     * 这一层自己的 CSS 像素 → 逻辑单位系数。
     *
     * <p>先把播放器的逻辑宽还原成 SPlayer 的 CSS 像素（÷ {@link SPlayerStyle#UNIT}，主界面是
     * 「900 逻辑宽对 1440px」），再按 SPlayer 自己的规则算：对话框 {@code min(1024px, 100vw - 40px)}、
     * 字号不缩放，窗口放得下 1024 时整层 1:1，放不下才等比缩小。最后再乘回 {@code UNIT} 折成逻辑单位。</p>
     *
     * <p>不能直接拿逻辑宽当 CSS 像素用：928 逻辑宽会被当成「928px 的窗口」，于是
     * {@code unit = (928 - 40) / 1024}，对话框永远占满 {@code 宿主宽 - 40} —— 那正是
     * 「设置几乎盖住整个播放器」的成因。按 1440 的基准折算后，对话框占宿主宽的 71%，
     * 和 SPlayer 在 1440 窗口里的比例一致。</p>
     */
    static double unit(double hostWidth) {
        double css = hostWidth / SPlayerStyle.UNIT;
        return SPlayerStyle.UNIT * Math.min(1.0, Math.max(.35, (css - 40) / DESIGN_WIDTH));
    }

    /** 对话框宽度（逻辑单位）：{@code min(1024px, 100vw - 40px)}。 */
    static double dialogWidth(double hostWidth) {
        return Math.max(1, Math.min(DESIGN_WIDTH * unit(hostWidth), hostWidth * .86));
    }

    /** 分区头自身高度：标题一行 + 到第一张卡的 {@code mb-3}。 */
    static double sectionHeight() {
        return SECTION_TITLE_LINE + SECTION_TITLE_GAP;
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
    static double rowHeight(double labelHeight, double controlHeight, double pad) {
        return Math.max(labelHeight, controlHeight) + pad * 2;
    }

    private SPlayerSettingsGeometry() {
    }
}

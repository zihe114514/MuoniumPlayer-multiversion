package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.control.SliderScale;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.rendering.ui.ScrollInput;

import java.util.ArrayList;
import java.util.List;

/**
 * 工作室设置栏正文的<b>行布局与滚动</b>：把选中组件对应的设置项排成行，算出每行的矩形。只算不画。
 *
 * <p>与设置页同源 —— 条目全部来自 {@link HudSettingsModel}，所以工作室里看到的就是设置页里的同一批项。</p>
 *
 * <h2>一份几何、三处消费</h2>
 * {@link #layout} 每帧算一次；绘制（{@link StudioRowPainter}）、鼠标判定（{@link StudioEdit}）、键盘提交都只读它。</p>
 *
 * <h2>行卡规格（SPlayer）</h2>
 * 卡片高 = max(标签块, 控件) + 上下各 9；标签块 = 标题一行 24 + 说明 2 + 行数×20。
 */
public final class StudioPanel {

    /**
     * 行布局用的字宽度量：一段文字在<b>设计像素</b>下的宽度。
     *
     * <p>生产环境量真实字体；单测里字体系统没起，换成「一个字符算一个字号」的估算。布局只关心
     * 「说明会折成几行、按钮要多宽」，两种度量下几何关系一致。</p>
     */
    public interface TextMetrics {
        double designWidth(String text, double size, boolean bold);
    }

    /** 默认度量：真实字体。 */
    private static final TextMetrics REAL = (text, size, bold) ->
            StudioSkin.width(StudioSkin.font(size, bold), text) / StudioSkin.unit();

    private static TextMetrics metrics = REAL;

    /** 换掉度量（测试用）。传 {@code null} 回到真实字体。 */
    public static void metrics(TextMetrics value) {
        metrics = value == null ? REAL : value;
    }

    /** 一段文字的设计宽。 */
    static double width(String text, double size, boolean bold) {
        return text == null || text.isEmpty() ? 0 : metrics.designWidth(text, size, bold);
    }

    /** 一行：一个设置项，或一行分节标题。 */
    public static final class Row {
        /** 分节标题行时为 {@code null}。 */
        public final HudSettingsModel.Entry entry;
        /** 分节标题行的标题；普通行为 {@code null}。 */
        public final String sectionTitle;
        public final HudItem.Rect box;
        /** 右侧控件整体占的矩形（开关 / 滑条含数值框 / 下拉触发器 / 色块 / 按钮）。 */
        public final HudItem.Rect control;
        /** 标签与说明占的矩形。 */
        public final HudItem.Rect label;
        /** 说明折成了几行（绘制与量高共用）。 */
        public final int descriptionLines;
        final List<String> lines;
        /** 此刻能不能操作（可见且没被锁死）。 */
        public final boolean interactive;
        /** 滑条的轨道；非滑条为 {@code null}。 */
        public final HudItem.Rect track;
        /** 滑条右侧的数值框；非滑条为 {@code null}。 */
        public final HudItem.Rect field;
        /** 按钮真正画出来的矩形（按文字宽收缩、靠右）；非按钮为 {@code null}。 */
        public final HudItem.Rect button;

        Row(HudSettingsModel.Entry entry, String sectionTitle, HudItem.Rect box, HudItem.Rect control,
            HudItem.Rect label, List<String> lines, boolean interactive,
            HudItem.Rect track, HudItem.Rect field, HudItem.Rect button) {
            this.entry = entry;
            this.sectionTitle = sectionTitle;
            this.box = box;
            this.control = control;
            this.label = label;
            this.lines = lines;
            this.descriptionLines = lines.size();
            this.interactive = interactive;
            this.track = track;
            this.field = field;
            this.button = button;
        }

        /** 这一行真正接受点击的那块：开关允许点击整行，按钮按绘制矩形，其余按控件整体。 */
        public HudItem.Rect hitBox() {
            if (entry != null && entry.kind == HudSettingsModel.Kind.TOGGLE) return box;
            return button != null ? button : control;
        }
    }

    /** 本帧的结果：可见行 + 内容总高 + 当前的滚动量。 */
    public static final class Layout {
        public final List<Row> rows;
        public final double contentHeight;
        public final double scroll;
        /** 正文区（布局轴）：浮层要夹在它里面。 */
        public final HudItem.Rect body;

        Layout(List<Row> rows, double contentHeight, double scroll, HudItem.Rect body) {
            this.rows = rows;
            this.contentHeight = contentHeight;
            this.scroll = scroll;
            this.body = body;
        }

        /** 这一帧里某个条目所在的那一行；被滚出视野时为 {@code null}。 */
        public Row of(HudSettingsModel.Entry entry) {
            for (Row row : rows) if (row.entry == entry) return row;
            return null;
        }
    }

    private double scroll;
    private double targetScroll;

    /** 同一个面板每个条目至多一份量高，不保留字体或画布。切字号、换字体、调宽度后失效。 */
    private record Measure(double controlWidth, double block, double height, List<String> lines) {}
    private final java.util.Map<HudSettingsModel.Entry, Measure> sizes = new java.util.IdentityHashMap<>();
    private double lastUnit, lastWidth;
    private long lastRevision;
    private TextMetrics lastMetrics;

    private void verifyMetrics(double width) {
        long revision = metrics == REAL ? StudioSkin.font(SettingsMetrics.SMALL, false).metricsRevision() : 0;
        if (width != lastWidth || lastUnit != StudioSkin.unit() || metrics != lastMetrics || revision != lastRevision) {
            sizes.clear();
            lastWidth = width;
            lastUnit = StudioSkin.unit();
            lastMetrics = metrics;
            lastRevision = revision;
        }
    }

    void advanceWheel(Layout layout, int wheel, double frameMs, boolean blocked) {
        if (blocked || layout == null) {
            targetScroll = scroll;
            return;
        }
        double max = Math.max(0, layout.contentHeight - layout.body.height);
        double next = ScrollInput.target(scroll, targetScroll, wheel, StudioSkin.u(48), layout.body.height);
        targetScroll = Math.max(0, Math.min(max, next));
        scroll = ScrollInput.advance(scroll, targetScroll, frameMs);
    }

    void scrollTo(double position, Layout layout) {
        scroll = targetScroll = StudioGeometry.clamp(position, 0, Math.max(0, layout.contentHeight - layout.body.height));
    }

    public double scroll() {
        return scroll;
    }

    /** 条目在当前环境能不能操作：可见且没被锁死。 */
    public static boolean usable(HudSettingsModel.Entry entry) {
        return entry.isVisible() && !entry.isLocked();
    }

    /** 这一类条目在工作室里摆不摆：主题色卡网格是跨整行的预设墙，放不进侧栏，留在设置页。 */
    public static boolean shownInStudio(HudSettingsModel.Entry entry) {
        return entry.isVisible() && entry.kind != HudSettingsModel.Kind.THEME_GRID && entry.priority() == null;
    }

    // ──────────────── 条目来源 ────────────────

    /** 选中组件那一页的分节：{@code [标题, 条目列表]}，与设置页的分组一一对应。 */
    public static List<Object[]> groupsFor(HudItem item) {
        String category = categoryOf(item);
        List<Object[]> out = new ArrayList<Object[]>();
        if (category == null) return out;
        for (HudSettingsModel.Category c : HudSettingsModel.categories()) {
            if (!category.equals(c.title)) continue;
            for (HudSettingsModel.Group group : c.groups) {
                // 全屏页和歌词获取策略留在全局设置，避免把排序操作渲染成重置按钮。
                if (item == HudItem.LYRICS && ("歌词来源".equals(group.title)
                        || "全屏歌词".equals(group.title) || "全屏背景".equals(group.title))) continue;
                List<HudSettingsModel.Entry> entries = new ArrayList<HudSettingsModel.Entry>();
                for (HudSettingsModel.Entry entry : group.entries) {
                    if (shownInStudio(entry)) entries.add(entry);
                }
                if (!entries.isEmpty()) out.add(new Object[] {group.title, entries});
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static List<HudSettingsModel.Entry> entriesOf(Object[] group) {
        return (List<HudSettingsModel.Entry>) group[1];
    }

    /** 组件与它在全局设置里那一页的对应关系（按标题找，标题是本模型的稳定标识）。 */
    public static String categoryOf(HudItem item) {
        return switch (item) {
            case INFO -> "歌曲信息卡";
            case LYRICS -> "歌词设置";
            case ISLAND -> "灵动岛";
            case SPECTRUM -> "音乐频谱";
            case WORLD_LYRICS -> "3D 歌词";
        };
    }

    // ──────────────────────────── 布局 ────────────────────────────

    /**
     * 算本帧的行。
     *
     * @param body 设置栏正文区（布局轴）：行画在它里面、随滚动量上下移动
     */
    public Layout layout(HudItem item, HudItem.Rect body) {
        verifyMetrics(body.width);
        List<Row> rows = new ArrayList<Row>();
        // 内容总高单独累计，不由「当前滚动量」反推：那个写法在夹取之后再算一次时会漂一截，
        // 到底之后还能再往下滚几十像素。
        double total = 0;
        boolean firstSection = true;
        double gap = StudioSkin.u(5);
        double padX = StudioSkin.u(12);
        for (Object[] group : groupsFor(item)) {
            double top = firstSection ? 0 : StudioSkin.u(17);
            double titleH = StudioSkin.u(SettingsMetrics.SECTION_TITLE_LINE);
            double titleGap = StudioSkin.u(7);
            double headerY = total - scroll;
            if (headerY + top + titleH >= -gap && headerY <= body.height) {
                HudItem.Rect title = new HudItem.Rect(body.x, body.y + headerY + top, body.width, titleH);
                rows.add(new Row(null, (String) group[0], title, new HudItem.Rect(0, 0, 0, 0), title,
                        List.of(), false, null, null, null));
            }
            total += top + titleH + titleGap;
            firstSection = false;
            for (HudSettingsModel.Entry entry : entriesOf(group)) {
                Measure size = sizes.get(entry);
                if (size == null || entry.kind == HudSettingsModel.Kind.ACTION) {
                    size = measure(entry, body.width);
                    sizes.put(entry, size);
                }
                double h = size.height;
                double at = total - scroll;
                if (at + h >= -gap && at <= body.height) {
                    rows.add(row(entry, body, at, size, padX));
                }
                total += h + gap;
            }
        }
        double contentHeight = Math.max(0, total - gap);
        // 滚动夹到 [0, 内容高 - 视口]。内容不够一屏时贴顶。
        double max = Math.max(0, contentHeight - body.height);
        if (scroll > max || scroll < 0) {
            scroll = Math.max(0, Math.min(scroll, max));
            return layout(item, body);
        }
        return new Layout(rows, contentHeight, scroll, body);
    }

    public static double rowHeight(HudSettingsModel.Entry entry, double width) {
        return measure(entry, width).height;
    }

    private static Measure measure(HudSettingsModel.Entry entry, double width) {
        double controlW = StudioSkin.u(controlWidth(entry));
        List<String> lines = StudioText.wrap(entry.description, labelWidth(width, controlW), SettingsMetrics.SMALL, false);
        double block = StudioSkin.u(SettingsMetrics.BODY_LINE + (lines.isEmpty()
                ? 0 : 2 + lines.size() * SettingsMetrics.SMALL_LINE));
        return new Measure(controlW, block, Math.max(block, StudioSkin.u(SettingsMetrics.CONTROL_H))
                + StudioSkin.u(18), List.copyOf(lines));
    }

    /** 标签可用的宽度：卡片宽减左右内边距、控件列，再与控件隔 16。 */
    private static double labelWidth(double width, double controlW) {
        return Math.max(1, width - StudioSkin.u(24) - controlW - StudioSkin.u(12));
    }

    /** 控件列宽（设计像素）。滑条、下拉、色块占满整列；开关与按钮只占需要的那块。 */
    public static double controlWidth(HudSettingsModel.Entry entry) {
        return switch (entry.kind) {
            case TOGGLE -> SettingsMetrics.SWITCH_W;
            case ACTION -> buttonWidth(entry);
            case CHOICE -> {
                String[] values = entry.getChoices();
                if (values.length == 0) yield buttonWidth(entry);
                double widest = 0;
                for (String label : values) widest = Math.max(widest, width(label, SettingsMetrics.SMALL, false));
                yield StudioGeometry.clamp(widest + 40, 119, StudioSkin.CONTROL_WIDTH);
            }
            default -> StudioSkin.CONTROL_WIDTH;
        };
    }

    /** 按钮宽：文字宽 + 左右各 10px 内边距。 */
    private static double buttonWidth(HudSettingsModel.Entry entry) {
        return width(buttonText(entry), SettingsMetrics.SMALL, false) + SettingsMetrics.BUTTON_PAD_X * 2;
    }

    /** 按钮上写什么：动作按钮用它的当前文案，没有就写「执行」。 */
    public static String buttonText(HudSettingsModel.Entry entry) {
        return entry.actionText();
    }

    private static HudItem.Rect zero() {
        return new HudItem.Rect(0, 0, 0, 0);
    }

    private static Row row(HudSettingsModel.Entry entry, HudItem.Rect body, double offset, Measure size, double padX) {
        double h = size.height, controlW = size.controlWidth;
        double controlH = StudioSkin.u(SettingsMetrics.CONTROL_H);
        double y = body.y + offset;
        double block = Math.max(size.block, controlH);
        double top = y + (h - block) * .5;
        double controlX = body.x + body.width - padX - controlW;
        HudItem.Rect control = new HudItem.Rect(controlX, top + (block - controlH) * .5, controlW, controlH);
        HudItem.Rect label = new HudItem.Rect(body.x + padX, top,
                labelWidth(body.width, controlW), block);
        HudItem.Rect track = null, field = null, button = null;
        if (entry.kind == HudSettingsModel.Kind.SLIDER) {
            // 滑条在左、数值框在右，中间隔 8。
            double fieldW = StudioSkin.u(SettingsMetrics.FIELD_W);
            track = new HudItem.Rect(control.x, control.y, SliderScale.trackWidth(control.width, StudioSkin.unit()), control.height);
            field = new HudItem.Rect(control.right() - fieldW, control.y, fieldW, control.height);
        } else if (entry.kind == HudSettingsModel.Kind.ACTION
                || entry.kind == HudSettingsModel.Kind.CHOICE && entry.getChoices().length == 0) {
            // 按钮高 32（比控件列矮 2），在列里垂直居中。
            double buttonH = StudioSkin.u(SettingsMetrics.BUTTON_H);
            button = new HudItem.Rect(control.x, control.y + (control.height - buttonH) * .5, control.width, buttonH);
        }
        return new Row(entry, null, new HudItem.Rect(body.x, y, body.width, h), control, label,
                size.lines, usable(entry), track, field, button);
    }

    // ──────────────────────────── 滚动 ────────────────────────────

    /** 滚动：{@code delta} 为格数，一格滚 48 个设计像素。 */
    public void scrollBy(double delta) {
        scroll -= delta * StudioSkin.u(48);
        targetScroll = scroll;
    }

    /** 把滚动钉到 0（换组件时回到顶上）。 */
    public void resetScroll() {
        scroll = targetScroll = 0;
    }

    /** 指针落在哪一行的控件上；不在任何可操作的控件上返回 {@code null}。分节标题与锁死的行都不接点击。 */
    public static Row rowAt(Layout layout, double px, double py) {
        if (!layout.body.contains(px, py)) return null;
        for (Row row : layout.rows) {
            if (row.entry == null || !row.interactive) continue;
            if (row.hitBox().contains(px, py)) return row;
        }
        return null;
    }
}

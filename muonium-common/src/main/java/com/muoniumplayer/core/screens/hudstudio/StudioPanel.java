package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hud.HudSettingsModel;

import java.util.ArrayList;
import java.util.List;

/**
 * 工作室右侧设置栏的内容：把选中组件对应的设置项排成可点、可拖的行。
 *
 * <p>与设置页同源 —— 条目全部来自 {@link HudSettingsModel}，取值的读写、可选档位、以及「开关关着时置灰」
 * 的判定都复用它，所以工作室里看到的就是设置页里的同一批项，改了立刻落到同一份配置上，不存在两套口径。</p>
 *
 * <h2>为什么这里不摆取色器</h2>
 * 颜色项要做成取色器得带一块 HSV 面板与浮层，那是设置页里的整套交互。工作室这一栏的位置与尺寸优先，
 * 颜色、模板、缓存这些留在设置页；这里跳过 {@code COLOR} / {@code THEME_GRID} 行，其它照搬。</p>
 *
 * <h2>布局与命中</h2>
 * 与界面层同一条纪律：{@link #layout} 每帧算一次行矩形，绘制与命中都只读它。滚动只改内容偏移，
 * 不改行高。</p>
 */
public final class StudioPanel {

    /** 一行：一个设置项。 */
    public static final class Row {
        public final HudSettingsModel.Entry entry;
        public final HudItem.Rect box;
        /** 右侧控件（开关、下拉胶囊或滑条）的矩形。 */
        public final HudItem.Rect control;
        /** 标签与说明占的矩形。 */
        public final HudItem.Rect label;
        /** 标签折行的行数（绘制与量高共用）。 */
        public final int descriptionLines;
        public final boolean interactive;

        Row(HudSettingsModel.Entry entry, HudItem.Rect box, HudItem.Rect control, HudItem.Rect label,
            int descriptionLines, boolean interactive) {
            this.entry = entry;
            this.box = box;
            this.control = control;
            this.label = label;
            this.descriptionLines = descriptionLines;
            this.interactive = interactive;
        }
    }

    /** 本帧的结果：可见行 + 内容总高 + 当前的滚动量。 */
    public static final class Layout {
        public final List<Row> rows;
        public final double contentHeight;
        public final double scroll;

        Layout(List<Row> rows, double contentHeight, double scroll) {
            this.rows = rows;
            this.contentHeight = contentHeight;
            this.scroll = scroll;
        }
    }

    private static final double ROW_GAP = 6;
    private static final double ROW_PAD_X = 12;
    private static final double ROW_PAD_Y = 9;
    private static final double CONTROL_W = 76;
    private static final double CONTROL_GAP = 10;
    /** 一行说明的字号（设计像素）与每行高度。 */
    private static final double DESC_FONT = 11, DESC_LINE = 15;
    private static final double LABEL_FONT = 13, LABEL_LINE = 17;
    /** 拖动滑条时，指针离开轨道多少像素仍算在拖（手感用）。 */
    private static final double SLIDER_GRAB_BAND = 12;

    private double scroll;
    private HudSettingsModel.Entry draggingSlider;

    public double scroll() {
        return scroll;
    }

    public void clearDrag() {
        draggingSlider = null;
    }

    public boolean isDraggingSlider() {
        return draggingSlider != null;
    }

    /** 选中组件对应的设置项。找不到对应分类时返回空表（顶栏照常可用）。 */
    private static List<HudSettingsModel.Entry> entriesFor(HudItem item) {
        String category = categoryOf(item);
        List<HudSettingsModel.Entry> out = new ArrayList<HudSettingsModel.Entry>();
        if (category == null) return out;
        for (HudSettingsModel.Category c : HudSettingsModel.categories()) {
            if (!category.equals(c.title)) continue;
            for (HudSettingsModel.Group group : c.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    if (!entry.isVisible()) continue;
                    if (entry.kind == HudSettingsModel.Kind.COLOR) continue;
                    if (entry.kind == HudSettingsModel.Kind.THEME_GRID) continue;
                    out.add(entry);
                }
            }
        }
        return out;
    }

    /** 组件与它在全局设置里那一页的对应关系（按标题找，标题是本模型的稳定标识）。 */
    private static String categoryOf(HudItem item) {
        return switch (item) {
            case INFO -> "歌曲信息卡";
            case LYRICS -> "歌词设置";
            case ISLAND -> "灵动岛";
            case SPECTRUM -> "音乐频谱";
            case WORLD_LYRICS -> "3D 歌词";
        };
    }

    /**
     * 算本帧的行。
     *
     * @param unit  一个设计像素的布局轴大小
     * @param width 设置栏宽（布局轴）
     * @param bodyH 可滚区域高（布局轴）
     */
    public Layout layout(HudItem item, double x, double y, double width, double bodyH, double unit) {
        List<Row> rows = new ArrayList<Row>();
        // 内容总高单独累计，不由「当前滚动量」反推：那个写法在夹取之后再算一次时会漂一截，
        // 到底之后还能再往下滚几十像素。
        double total = 0;
        for (HudSettingsModel.Entry entry : entriesFor(item)) {
            double h = rowHeight(entry, width, unit);
            double cursor = total - scroll;
            // 只保留与可见区相交的行：行数可能上百，全算一遍没必要。
            if (cursor + h >= -ROW_GAP && cursor <= bodyH) {
                double boxY = y + cursor;
                double controlW = controlWidth(entry, unit);
                double controlX = x + width - ROW_PAD_X * unit - controlW;
                double controlH = entry.kind == HudSettingsModel.Kind.SLIDER ? 22 * unit : 26 * unit;
                double controlY = boxY + (h - controlH) * .5;
                HudItem.Rect label = new HudItem.Rect(x + ROW_PAD_X * unit, boxY,
                        Math.max(1, controlX - x - ROW_PAD_X * unit * 2 - CONTROL_GAP * unit), h);
                rows.add(new Row(entry,
                        new HudItem.Rect(x + 6 * unit, boxY, width - 12 * unit, h),
                        new HudItem.Rect(controlX, controlY, controlW, controlH),
                        label, descriptionLines(entry, label.width, unit),
                        !entry.isLocked()));
            }
            total += h + ROW_GAP * unit;
        }
        double contentHeight = Math.max(0, total - ROW_GAP * unit);
        // 滚动夹到 [0, 内容高 - 视口]。内容不够一屏时贴顶。
        double max = Math.max(0, contentHeight - bodyH);
        if (scroll > max) {
            scroll = max;
            return layout(item, x, y, width, bodyH, unit);
        }
        if (scroll < 0) {
            scroll = 0;
            return layout(item, x, y, width, bodyH, unit);
        }
        return new Layout(rows, contentHeight, scroll);
    }

    /** 行高：标签一行 + 说明最多两行，两侧内边距。 */
    private static double rowHeight(HudSettingsModel.Entry entry, double width, double unit) {
        double textWidth = Math.max(1, width - ROW_PAD_X * unit * 2 - CONTROL_GAP * unit
                - controlWidth(entry, unit));
        int lines = descriptionLines(entry, textWidth, unit);
        return ROW_PAD_Y * 2 * unit + LABEL_LINE * unit + (lines > 0 ? lines * DESC_LINE * unit : 0);
    }

    /** 说明占几行：面板窄，一行带省略号即止（绘制与行高用同一个数）。 */
    private static int descriptionLines(HudSettingsModel.Entry entry, double textWidth, double unit) {
        return entry.description == null || entry.description.isEmpty() ? 0 : 1;
    }

    private static double controlWidth(HudSettingsModel.Entry entry, double unit) {
        if (entry.kind == HudSettingsModel.Kind.TOGGLE) return 40 * unit;
        return CONTROL_W * unit;
    }

    /** 滚动：{@code delta} 为格数，一格滚 {@code 48} 个设计像素。 */
    public void scrollBy(double delta, double unit) {
        scroll -= delta * 48 * unit;
    }

    /** 指针下的行；不在任何行上返回 {@code null}。 */
    public Row rowAt(Layout layout, double px, double py) {
        for (Row row : layout.rows) if (row.box.contains(px, py)) return row;
        return null;
    }

    /**
     * 按下。返回 true 表示这一按被设置栏吃掉（调用方要把舞台闸掉）。
     *
     * <p>滑条按下即开始拖（拖到哪值就到哪），开关与下拉在松开时才生效 —— 见 {@link #release}。</p>
     */
    public boolean press(Layout layout, double px, double py, double unit) {
        Row row = rowAt(layout, px, py);
        if (row == null || !row.interactive) return false;
        if (row.entry.kind == HudSettingsModel.Kind.SLIDER) {
            draggingSlider = row.entry;
            applySliderTo(row, px);
            return true;
        }
        return true;
    }

    /**
     * 松开。返回是否要落盘。
     *
     * <p>只有按下与松开在同一行上才触发：按住开关拖到别处再松开不算点击（与桌面按钮一致）。</p>
     */
    public boolean release(Layout layout, double px, double py, double unit) {
        boolean dirty = false;
        if (draggingSlider != null) {
            applySliderValueAt(layout, draggingSlider, px);
            draggingSlider = null;
            return true;
        }
        Row row = rowAt(layout, px, py);
        if (row == null || !row.interactive || !row.control.contains(px, py)) return false;
        HudSettingsModel.Entry entry = row.entry;
        switch (entry.kind) {
            case TOGGLE -> {
                entry.activate();
                dirty = true;
            }
            case CHOICE -> {
                // 循环到下一档：与设置页里点一下换下一档完全同一条路径。
                String[] choices = entry.getChoices();
                if (choices.length > 0) {
                    int current = 0;
                    for (int i = 0; i < choices.length; i++) if (choices[i].equals(entry.getValueText())) current = i;
                    entry.setChoice(choices[(current + 1) % choices.length]);
                } else {
                    entry.activate();
                }
                dirty = true;
            }
            case ACTION -> {
                entry.activate();
                dirty = true;
            }
            default -> {
            }
        }
        return dirty;
    }

    /** 拖动中：指针在哪里，值就是哪里。 */
    public boolean drag(Layout layout, double px, double py, double unit) {
        if (draggingSlider == null) return false;
        applySliderValueAt(layout, draggingSlider, px);
        return true;
    }

    /** 拖动中指针可能已离开那一行的矩形：滑条按它自己的轨道算，所以只要还在轨道附近就继续。 */
    private void applySliderValueAt(Layout layout, HudSettingsModel.Entry entry, double px) {
        for (Row row : layout.rows) {
            if (row.entry != entry) continue;
            applySliderTo(row, px);
            return;
        }
        // 行被滚出可见区：按上一帧的轨道继续没有意义，直接结束这一段拖动。
        draggingSlider = null;
    }

    private void applySliderTo(Row row, double px) {
        if (row.entry.setting == null) return;
        double t = (px - row.control.x) / Math.max(1, row.control.width);
        t = StudioGeometry.clamp(t, 0, 1);
        float value = (float) (row.entry.setting.getMin() + t * (row.entry.setting.getMax() - row.entry.setting.getMin()));
        row.entry.setting.setValue(value);
    }
}

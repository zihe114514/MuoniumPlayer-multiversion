package com.muoniumplayer.core.screens.hudstudio;

import java.util.ArrayList;
import java.util.List;

/**
 * HUD 工作室的界面层：顶栏与设置栏的<b>布局与命中</b>。只算不画。
 *
 * <p>与 {@link StudioDrag} 同一条纪律 —— 一份几何、两处消费：每帧先在这里把所有矩形算出来，
 * 绘制与鼠标判定都只读它。绘制一套坐标、点击时再抄一套，是最容易错位的做法。</p>
 *
 * <h2>单位</h2>
 * 全部是<b>布局轴</b>像素（与 HUD 真实渲染同轴）。{@code unit} 是一个设计像素换到布局轴之后的大小，
 * 由调用方按窗口给（与设置页的 {@code u()} 同口径），所以窗口小了整套界面跟着缩。</p>
 *
 * <h2>命中优先级</h2>
 * 界面层在舞台之上：指针落在顶栏或设置栏里时，舞台这一帧不接操作（调用方据此把左键与滚轮闸掉）。</p>
 */
public final class StudioChrome {

    /** 顶栏里的一格：一个组件的名字标签 + 它的眼睛开关。 */
    public static final class Slot {
        public final HudItem item;
        /** 整格的矩形（命中用）。 */
        public final HudItem.Rect box;
        /** 眼睛开关的矩形。 */
        public final HudItem.Rect eye;
        /** 名字标签的矩形（眼睛左边那一段）。 */
        public final HudItem.Rect label;

        Slot(HudItem item, HudItem.Rect box, HudItem.Rect eye, HudItem.Rect label) {
            this.item = item;
            this.box = box;
            this.eye = eye;
            this.label = label;
        }
    }

    /** 顶栏 / 设置栏上的一个按钮。 */
    public static final class Button {
        public final String id;
        public final String text;
        public final HudItem.Rect box;

        Button(String id, String text, HudItem.Rect box) {
            this.id = id;
            this.text = text;
            this.box = box;
        }
    }

    /** 本帧的全部矩形。每次 {@link #layout} 重新生成，绘制与命中读同一份。 */
    public static final class Frame {
        /** 顶栏整条胶囊。 */
        public final HudItem.Rect bar;
        public final List<Slot> slots;
        public final List<Button> buttons;
        /** 设置栏；折叠时为 {@code null}。 */
        public final HudItem.Rect panel;
        /** 设置栏的标题条（从这里拖动整块面板）。 */
        public final HudItem.Rect panelGrip;
        /** 设置栏里滚动区域的矩形。 */
        public final HudItem.Rect panelBody;
        /** 设置栏标题条上的折叠按钮。 */
        public final HudItem.Rect panelToggle;
        /** 设置栏此刻的呈现进度（0..1），动画只改透明度与偏移。 */
        public final double panelAlpha;
        /** 顶栏的呈现进度（0..1）。 */
        public final double barAlpha;

        Frame(HudItem.Rect bar, List<Slot> slots, List<Button> buttons, HudItem.Rect panel,
              HudItem.Rect panelGrip, HudItem.Rect panelBody, HudItem.Rect panelToggle,
              double panelAlpha, double barAlpha) {
            this.bar = bar;
            this.slots = slots;
            this.buttons = buttons;
            this.panel = panel;
            this.panelGrip = panelGrip;
            this.panelBody = panelBody;
            this.panelToggle = panelToggle;
            this.panelAlpha = panelAlpha;
            this.barAlpha = barAlpha;
        }

        /** 指针是否落在界面层里（顶栏，或未折叠的设置栏）。 */
        public boolean overChrome(double x, double y) {
            if (barAlpha > .01 && bar.contains(x, y)) return true;
            return panel != null && panelAlpha > .01 && panel.contains(x, y);
        }

        /** 指针下的按钮；没有返回 {@code null}。 */
        public Button buttonAt(double x, double y) {
            for (Button button : buttons) if (button.box.contains(x, y)) return button;
            return null;
        }

        /** 指针下的眼睛开关所属的组件；没有返回 {@code null}。 */
        public HudItem eyeAt(double x, double y) {
            for (Slot slot : slots) if (slot.eye.contains(x, y)) return slot.item;
            return null;
        }

        /** 指针下的组件标签所属的组件；没有返回 {@code null}。 */
        public HudItem slotAt(double x, double y) {
            for (Slot slot : slots) if (slot.box.contains(x, y)) return slot.item;
            return null;
        }
    }

    // ──────────────── 设计尺寸（乘 unit 换到布局轴） ────────────────

    private static final double BAR_H = 44;
    private static final double BAR_RADIUS = 14;
    private static final double BAR_PAD_X = 10;
    private static final double BAR_GAP = 4;
    private static final double SLOT_PAD_X = 10;
    private static final double SLOT_H = 32;
    private static final double EYE_SIZE = 16;
    private static final double EYE_GAP = 8;
    private static final double BUTTON_H = 30;
    private static final double BUTTON_PAD_X = 14;
    private static final double BAR_TOP = 14;
    /** 按钮文字的宽度按字号估：18px 字号下一个汉字约 18、一个拉丁字符约 10。 */
    private static final double CJK_ADVANCE = 18, LATIN_ADVANCE = 10;
    /** 顶栏在整条进出时间线里出现的那一段（见 StudioClock#layer）。 */
    private static final double BAR_IN_AT = .25, BAR_IN_TO = .75;
    private static final double PANEL_IN_AT = .45, PANEL_IN_TO = 1.0;
    /** 顶栏与设置栏进场时从各自的方向滑入的距离。 */
    private static final double BAR_SLIDE = 16, PANEL_SLIDE = 24;

    // ──────────────── 设置栏的持久状态 ────────────────

    private final double panelWidth;
    private double panelX = Double.NaN, panelY = Double.NaN;
    private boolean panelCollapsed;
    /** 正在拖设置栏标题条时，指针相对面板左上角的偏移。 */
    private double gripDX, gripDY;
    private boolean gripping;

    public StudioChrome(double panelWidth) {
        this.panelWidth = panelWidth;
    }

    public boolean isPanelCollapsed() {
        return panelCollapsed;
    }

    public void setPanelCollapsed(boolean collapsed) {
        panelCollapsed = collapsed;
    }

    /** 开始拖设置栏。{@code x/y} 是按下点（布局轴）。 */
    public void beginGrip(double x, double y) {
        gripping = true;
        gripDX = x - panelX;
        gripDY = y - panelY;
    }

    public void endGrip() {
        gripping = false;
    }

    public boolean isGripping() {
        return gripping;
    }

    /** 把设置栏拖到 {@code x/y}（布局轴），面板左上角跟着指针减去按下时的偏移。 */
    public void dragTo(double x, double y, double screenW, double screenH, double unit) {
        panelX = x - gripDX;
        panelY = y - gripDY;
        clampPanel(screenW, screenH, unit, 0);
    }

    /** 让面板整块留在屏幕里；{@code bodyH} 是折叠后的高度（只含标题条）。 */
    private void clampPanel(double screenW, double screenH, double unit, double bodyH) {
        double w = panelWidth * unit;
        double h = (GRIP_H + bodyH) * unit;
        double margin = 8 * unit;
        panelX = StudioGeometry.clamp(panelX, margin, Math.max(margin, screenW - w - margin));
        panelY = StudioGeometry.clamp(panelY, margin, Math.max(margin, screenH - h - margin));
    }

    private static final double GRIP_H = 44;
    private static final double PANEL_RADIUS = 16;
    private static final double PANEL_TOP = 76;
    /** 设置栏默认高度占屏幕的比例，留出上下边距。 */
    private static final double PANEL_BODY_MAX = 520;

    /**
     * 算出本帧的全部矩形。
     *
     * @param progress 整条进出时间线的原始进度（{@code StudioClock#raw}），0..1
     * @param shown    顶栏与面板是否已经可以交互（进场到一半就接点击会错位，调用方决定）
     */
    public Frame layout(double screenW, double screenH, double unit, double progress) {
        double barAlpha = ease(slice(progress, BAR_IN_AT, BAR_IN_TO));
        double panelAlpha = ease(slice(progress, PANEL_IN_AT, PANEL_IN_TO));

        // ── 顶栏：先量每一格，再按总宽居中 ──
        double[] widths = new double[HudItem.values().length];
        double total = 0;
        for (HudItem item : HudItem.values()) {
            widths[item.ordinal()] = slotWidth(item, unit);
            total += widths[item.ordinal()];
        }
        String[] texts = {"恢复默认", "完成"};
        double[] buttonWidths = new double[texts.length];
        double buttonsTotal = 0;
        for (int i = 0; i < texts.length; i++) {
            buttonWidths[i] = BUTTON_PAD_X * 2 * unit + textWidth(texts[i], unit);
            buttonsTotal += buttonWidths[i] + (i > 0 ? BAR_GAP * unit : 0);
        }
        // 分隔线：组件格与按钮之间留一条竖线。
        double divider = unit;
        double contentW = BAR_PAD_X * 2 * unit + total + (HudItem.values().length - 1) * BAR_GAP * unit
                + divider + BAR_PAD_X * unit + buttonsTotal;
        double barW = contentW;
        double barX = (screenW - barW) * .5;
        double barY = BAR_TOP * unit + (1 - barAlpha) * -BAR_SLIDE * unit;
        HudItem.Rect bar = new HudItem.Rect(barX, barY, barW, BAR_H * unit);

        List<Slot> slots = new ArrayList<Slot>();
        double cursor = barX + BAR_PAD_X * unit;
        for (HudItem item : HudItem.values()) {
            double w = widths[item.ordinal()];
            double slotY = barY + (BAR_H * unit - SLOT_H * unit) * .5;
            double eyeSize = EYE_SIZE * unit;
            double eyeX = cursor + w - SLOT_PAD_X * unit - eyeSize;
            double eyeY = slotY + (SLOT_H * unit - eyeSize) * .5;
            double labelX = cursor + SLOT_PAD_X * unit;
            slots.add(new Slot(item,
                    new HudItem.Rect(cursor, slotY, w, SLOT_H * unit),
                    new HudItem.Rect(eyeX, eyeY, eyeSize, eyeSize),
                    new HudItem.Rect(labelX, slotY, Math.max(0, eyeX - EYE_GAP * unit - labelX), SLOT_H * unit)));
            cursor += w + BAR_GAP * unit;
        }
        cursor += divider + BAR_PAD_X * unit;
        List<Button> buttons = new ArrayList<Button>();
        for (int i = 0; i < texts.length; i++) {
            double by = barY + (BAR_H * unit - BUTTON_H * unit) * .5;
            buttons.add(new Button(i == 0 ? "reset" : "done", texts[i],
                    new HudItem.Rect(cursor, by, buttonWidths[i], BUTTON_H * unit)));
            cursor += buttonWidths[i] + BAR_GAP * unit;
        }

        // ── 设置栏 ──
        if (Double.isNaN(panelX) || Double.isNaN(panelY)) {
            double w = panelWidth * unit;
            panelX = screenW - w - 16 * unit;
            panelY = PANEL_TOP * unit;
        }
        double bodyH = Math.min(PANEL_BODY_MAX * unit, screenH - panelY - 16 * unit);
        if (bodyH < 80 * unit) bodyH = 80 * unit;
        clampPanel(screenW, screenH, unit, panelCollapsed ? 0 : bodyH / unit);
        double slideX = (1 - panelAlpha) * PANEL_SLIDE * unit;
        HudItem.Rect panel = null, grip = null, body = null, toggle = null;
        if (panelAlpha > .003) {
            double w = panelWidth * unit;
            double h = (GRIP_H + (panelCollapsed ? 0 : bodyH / unit)) * unit;
            panel = new HudItem.Rect(panelX + slideX, panelY, w, h);
            grip = new HudItem.Rect(panel.x, panel.y, w, GRIP_H * unit);
            body = new HudItem.Rect(panel.x, panel.y + GRIP_H * unit, w,
                    Math.max(0, panel.height - GRIP_H * unit));
            double toggleSize = 28 * unit;
            toggle = new HudItem.Rect(panel.x + panel.width - 12 * unit - toggleSize,
                    panel.y + (GRIP_H * unit - toggleSize) * .5, toggleSize, toggleSize);
        }
        return new Frame(bar, slots, buttons, panel, grip, body, toggle, panelAlpha, barAlpha);
    }

    /** 一格的宽：两边内边距 + 名字 + 间隔 + 眼睛。 */
    private static double slotWidth(HudItem item, double unit) {
        return SLOT_PAD_X * 2 * unit + textWidth(item.title, unit) + EYE_GAP * unit + EYE_SIZE * unit;
    }

    /** 估算一段文字的宽度（布局轴）。只用于排布；真正绘制时由字体量。 */
    public static double textWidth(String text, double unit) {
        double advance = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            advance += c >= 0x2E80 ? CJK_ADVANCE : LATIN_ADVANCE;
        }
        return advance * unit;
    }

    /** 整条时间线里 {@code [from, to]} 这一段走了多少（0..1），与 {@code StudioClock#layer} 同式。 */
    private static double slice(double progress, double from, double to) {
        return StudioGeometry.clamp((progress - from) / Math.max(1e-6, to - from), 0, 1);
    }

    private static double ease(double t) {
        return t <= 0 ? 0 : t >= 1 ? 1 : 1 - Math.pow(1 - t, 3);
    }
}

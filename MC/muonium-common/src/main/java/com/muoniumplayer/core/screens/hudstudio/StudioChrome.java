package com.muoniumplayer.core.screens.hudstudio;

import java.util.ArrayList;
import java.util.List;

/**
 * HUD 工作室的界面层：顶栏与设置栏的<b>布局与命中</b>。只算不画。
 *
 * <p>与 {@link StudioDrag} 同一条纪律 —— 一份几何、两处消费：每帧先在这里把所有矩形算出来，
 * 绘制与鼠标判定都只读它。</p>
 *
 * <h2>顶栏为什么只在设置栏左边居中</h2>
 * 顶栏与设置栏是同一层里的两块。按整屏居中时，顶栏右端会钻到设置栏下面（上一版就是这个症状：
 * 「恢复默认」被压掉半截）。所以顶栏按「设置栏左侧那块空着的地方」居中；设置栏折叠时回到整屏居中。</p>
 *
 * <h2>单位</h2>
 * 全部是<b>布局轴</b>像素（与 HUD 真实渲染同轴）。{@code unit} 是一个设计像素换到布局轴之后的大小。
 * 文字宽度用调用方给的真实字体度量（{@link TextMetrics}）换算，不靠「一个汉字算 18」那种估算 ——
 * 估大时按钮之间挤，估小时文字顶出胶囊。</p>
 */
public final class StudioChrome {

    /** 真实字体度量：返回一段文字在设计像素下的宽度。 */
    public interface TextMetrics {
        double designWidth(String text);
    }

    /** 顶栏里的一格：组件名 + 眼睛开关。 */
    public static final class Slot {
        public final HudItem item;
        public final HudItem.Rect box;
        public final HudItem.Rect eye;
        public final HudItem.Rect label;
        /** 组件图标；宽为 0 表示这个窗口太窄，不画图标（名字和眼睛照常）。 */
        public final HudItem.Rect icon;

        Slot(HudItem item, HudItem.Rect box, HudItem.Rect eye, HudItem.Rect label, HudItem.Rect icon) {
            this.item = item;
            this.box = box;
            this.eye = eye;
            this.label = label;
            this.icon = icon;
        }
    }

    /** 顶栏 / 设置栏上的一个按钮：一枚图标 + 一段文字。 */
    public static final class Button {
        public final String id;
        public final String text;
        public final HudItem.Rect box;
        /** 按钮图标；宽为 0 表示这个窗口太窄，不画图标。 */
        public final HudItem.Rect icon;
        public final HudItem.Rect label;

        Button(String id, String text, HudItem.Rect box, HudItem.Rect icon, HudItem.Rect label) {
            this.id = id;
            this.text = text;
            this.box = box;
            this.icon = icon;
            this.label = label;
        }
    }

    /** 本帧的全部矩形。每次 {@link #layout} 重新生成，绘制与命中读同一份。 */
    public static final class Frame {
        public final HudItem.Rect bar;
        public final List<Slot> slots;
        public final List<Button> buttons;
        /** 设置栏；折叠时仍是一条只含标题的矮条，完全不显示时为 {@code null}。 */
        public final HudItem.Rect panel;
        public final HudItem.Rect panelGrip;
        public final HudItem.Rect panelBody;
        public final HudItem.Rect panelToggle;
        /** 标题区与正文之间的那条分隔线；正文收起时为 {@code null}。 */
        public final HudItem.Rect panelDivider;
        /** 组件格与按钮之间的那条竖分隔线；没有按钮时为 {@code null}。 */
        public final HudItem.Rect barDivider;
        public final double panelAlpha;
        public final double barAlpha;

        Frame(HudItem.Rect bar, List<Slot> slots, List<Button> buttons, HudItem.Rect panel,
              HudItem.Rect panelGrip, HudItem.Rect panelBody, HudItem.Rect panelToggle,
              HudItem.Rect panelDivider, HudItem.Rect barDivider, double panelAlpha, double barAlpha) {
            this.bar = bar;
            this.slots = slots;
            this.buttons = buttons;
            this.panel = panel;
            this.panelGrip = panelGrip;
            this.panelBody = panelBody;
            this.panelToggle = panelToggle;
            this.panelDivider = panelDivider;
            this.barDivider = barDivider;
            this.panelAlpha = panelAlpha;
            this.barAlpha = barAlpha;
        }

        /** 指针是否落在界面层里（顶栏，或未折叠的设置栏）。 */
        public boolean overChrome(double x, double y) {
            if (barAlpha > .01 && bar.contains(x, y)) return true;
            return panel != null && panelAlpha > .01 && panel.contains(x, y);
        }

        public Button buttonAt(double x, double y) {
            for (Button button : buttons) if (button.box.contains(x, y)) return button;
            return null;
        }

        public HudItem eyeAt(double x, double y) {
            for (Slot slot : slots) if (slot.eye.contains(x, y)) return slot.item;
            return null;
        }

        public HudItem slotAt(double x, double y) {
            for (Slot slot : slots) if (slot.box.contains(x, y)) return slot.item;
            return null;
        }

        /** 设置栏此刻是否折叠（正文高度为 0）。 */
        public boolean panelCollapsed() {
            return panel != null && panelBody != null && panelBody.height <= 0;
        }
    }

    // ──────────────── 设计尺寸（乘 unit 换到布局轴） ────────────────
    // 全部取自 StudioSkin：几何与画法读同一份，不再各猜一套。

    private static final double BAR_H = StudioSkin.BAR_H;
    private static final double BAR_RADIUS = StudioSkin.BAR_RADIUS;
    private static final double BAR_PAD = StudioSkin.BAR_PAD;
    private static final double SLOT_GAP = StudioSkin.SLOT_GAP;
    private static final double SLOT_PAD = StudioSkin.SLOT_PAD;
    private static final double SLOT_H = StudioSkin.SLOT_H;
    /** 眼睛开关：和图标同宽的一个方块，命中范围比图标本身大一圈。 */
    private static final double EYE_SIZE = 18;
    private static final double EYE_GAP = 8;
    private static final double BAR_BUTTON_H = StudioSkin.BAR_BUTTON_H;
    private static final double BAR_BUTTON_PAD = StudioSkin.BAR_BUTTON_PAD;
    private static final double DIVIDER_GAP = StudioSkin.DIVIDER_GAP;
    private static final double BAR_TOP = StudioSkin.BAR_TOP;
    private static final double SCREEN_MARGIN = StudioSkin.SCREEN_MARGIN;

    private static final double GRIP_H = StudioSkin.GRIP_H;
    private static final double PANEL_TOP = StudioSkin.PANEL_TOP;
    /** 正文的设计高度：悬浮窗的一块固定大小，只在小窗口里才被屏幕高度压短。 */
    private static final double PANEL_BODY_H = 560;

    /** 顶栏在整条进出时间线里出现的那一段（见 StudioClock#layer）。 */
    private static final double BAR_IN_AT = .15, BAR_IN_TO = .65;
    private static final double PANEL_IN_AT = .40, PANEL_IN_TO = 1.0;
    private static final double BAR_SLIDE = 12, PANEL_SLIDE = 18;

    // ──────────────── 设置栏的持久状态 ────────────────

    private final double panelWidth;
    private final TextMetrics metrics;
    private double panelX = Double.NaN, panelY = Double.NaN;
    private boolean panelCollapsed;
    private final com.muoniumplayer.core.rendering.ui.motion.Tween expansion =
            new com.muoniumplayer.core.rendering.ui.motion.Tween(1, 255,
                    com.muoniumplayer.core.rendering.ui.motion.SettingsMotion.CSS_EASE);
    private double opening = 1;
    private double islandClearance;
    private boolean firstRun;
    private double lastWidth, lastHeight;

    void firstRun() {
        firstRun = true;
        panelCollapsed = true;
        expansion.jump(0);
        opening = 0;
    }

    // Keep the island, toolbar and preset switcher independently reachable even at GUI scale 2.
    private double toolbarTop(double height, double unit) {
        return firstRun ? Math.min(height * .16, 36) + 6 * unit : Math.max(islandClearance, BAR_TOP * unit);
    }

    private double panelTop(double height, double unit) {
        return firstRun ? toolbarTop(height, unit) + (BAR_H + StudioPresets.HEIGHT + 16) * unit
                : SCREEN_MARGIN * unit;
    }
    private double gripDX, gripDY;
    private boolean gripping;

    public StudioChrome(double panelWidth, TextMetrics metrics) {
        this.panelWidth = panelWidth;
        this.metrics = metrics;
    }

    public boolean isPanelCollapsed() {
        return panelCollapsed;
    }

    public void setPanelCollapsed(boolean collapsed) {
        panelCollapsed = collapsed;
    }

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
        // 按它此刻的真实高度夹：以前按「折叠高度」夹，展开的面板往下拖能拖出屏幕一截。
        clampPanel(screenW, screenH, unit, bodyHeight(screenH, unit));
    }

    /** 正文此刻的设计高度：展开时是一块固定大小，屏幕矮才压短；折叠时为 0。 */
    private double bodyHeight(double screenH, double unit) {
        return opening * fullBodyHeight(screenH, unit);
    }

    private double fullBodyHeight(double screenH, double unit) {
        double fit = screenH / unit - SCREEN_MARGIN * 2 - GRIP_H;
        if (firstRun) fit = (screenH - panelTop(screenH, unit)) / unit - SCREEN_MARGIN - GRIP_H;
        return Math.min(PANEL_BODY_H, Math.max(0, fit));
    }

    private void clampPanel(double screenW, double screenH, double unit, double bodyDesignH) {
        double w = panelWidth * unit;
        double h = (GRIP_H + bodyDesignH) * unit;
        double margin = SCREEN_MARGIN * unit;
        panelX = StudioGeometry.clamp(panelX, margin, Math.max(margin, screenW - w - margin));
        double top = panelTop(screenH, unit);
        panelY = StudioGeometry.clamp(panelY, top, Math.max(top, screenH - h - margin));
    }

    /** 折叠和展开时也使用实际绘制高度来命中，避免不可见正文拦截舞台。 */
    Frame animate(double screenW, double screenH, double unit, double progress, long now, HudItem.Rect island) {
        opening = expansion.update(panelCollapsed ? 0 : 1, now);
        islandClearance = island == null ? 0 : Math.min(screenH * .17, island.bottom() + 10 * unit);
        return arrange(screenW, screenH, unit, progress);
    }

    double expansion() { return opening; }

    public Frame layout(double screenW, double screenH, double unit, double progress) {
        opening = panelCollapsed ? 0 : 1;
        expansion.jump(opening);
        return arrange(screenW, screenH, unit, progress);
    }

    private Frame arrange(double screenW, double screenH, double unit, double progress) {
        double barAlpha = ease(slice(progress, BAR_IN_AT, BAR_IN_TO));
        double panelAlpha = ease(slice(progress, PANEL_IN_AT, PANEL_IN_TO));

        // ── 设置栏先算：顶栏要知道自己还剩多少横向空间 ──
        if (screenW != lastWidth || screenH != lastHeight) {
            panelX = screenW - panelWidth * unit - 16 * unit;
            panelY = firstRun ? panelTop(screenH, unit) : PANEL_TOP * unit;
            lastWidth = screenW;
            lastHeight = screenH;
        }
        // 高度只看屏幕有多高，不看它此刻被拖到哪：悬浮窗拖到哪里都是同一块大小。
        // （以前按「离屏幕底还剩多少」算，往上一拖它就变长。）
        double bodyDesignH = fullBodyHeight(screenH, unit) * opening;
        boolean stacked = !firstRun && fitBar(unit, panelX - SCREEN_MARGIN * 2 * unit) == null;
        double stackedTop = Math.max(panelTop(screenH, unit), islandClearance);
        if (stacked) bodyDesignH = Math.min(bodyDesignH,
                Math.max(0, (screenH - stackedTop) / unit - GRIP_H - BAR_H - SCREEN_MARGIN - BAR_TOP * .5));
        clampPanel(screenW, screenH, unit, bodyDesignH);
        if (stacked) {
            double reserve = (BAR_H + SCREEN_MARGIN + BAR_TOP * .5) * unit;
            panelY = Math.max(stackedTop, Math.min(panelY,
                    screenH - reserve - (GRIP_H + bodyDesignH) * unit));
        }
        double slideX = (1 - panelAlpha) * PANEL_SLIDE * unit;
        HudItem.Rect panel = null, grip = null, body = null, toggle = null, divider = null;
        if (panelAlpha > .003) {
            double w = panelWidth * unit;
            double h = (GRIP_H + bodyDesignH) * unit;
            double padX = StudioSkin.PANEL_PAD * unit;
            double line = Math.max(1, unit);
            panel = new HudItem.Rect(panelX + slideX, panelY, w, h);
            grip = new HudItem.Rect(panel.x, panel.y, w, GRIP_H * unit);
            // 正文从标题分隔线下面开始，左右各缩进，底部留白；下沿与分隔线之间由画法裁剪。
            body = new HudItem.Rect(panel.x + padX, panel.y + GRIP_H * unit + StudioSkin.BODY_TOP * unit,
                    Math.max(0, w - padX * 2), Math.max(0, h - GRIP_H * unit - (StudioSkin.BODY_TOP + StudioSkin.BODY_BOTTOM) * unit));
            double size = StudioSkin.TOGGLE_SIZE * unit;
            toggle = new HudItem.Rect(panel.right() - padX - size,
                    panel.y + (GRIP_H * unit - size) * .5, size, size);
            if (bodyDesignH > 0) {
                // 分隔线是底板的一部分：命中算在标题条里（按下即拖动），所以不让它单独吃点击。
                divider = new HudItem.Rect(panel.x + padX, panel.y + GRIP_H * unit - line * .5,
                        w - padX * 2, line);
            }
        }

        // ── 顶栏：按真实字宽排版，在「设置栏左侧」那块区域里居中 ──
        // 顶栏放在哪、多紧凑，分两步定：
        //   ① 试着放在「设置栏左边」：正常 → 收内边距与间隔 → 去掉图标，取第一个塞得进的；
        //   ② 左边连去图标都放不下（窗口窄到顶栏和设置栏并排站不开）：改放到设置栏<b>下方</b>，
        //      用整条屏宽 —— 那里放得下完整的顶栏，不用砍任何东西。
        double availLeft = SCREEN_MARGIN * unit;
        // 右栏还在淡入时就按落定的位置排顶栏，不在中途重新居中。
        double availRight = firstRun ? screenW - SCREEN_MARGIN * unit
                : Math.min(screenW, panelX) - SCREEN_MARGIN * unit;
        double availWidth = Math.max(1, availRight - availLeft);
        double fullWidth = screenW - SCREEN_MARGIN * 2 * unit;

        Fit fit = fitBar(unit, availWidth);
        boolean beside = fit != null;
        if (!beside) {
            // 放到设置栏下面：设置栏是被拖来拖去的悬浮窗，所以这里按它的实际下沿算。
            availLeft = SCREEN_MARGIN * unit;
            availWidth = fullWidth;
            fit = fitBar(unit, availWidth);
        }
        if (fit == null) {
            double compact = barWidth(1, 6, 1, 6, 0, 0);
            unit = fullWidth / compact;
            fit = new Fit(fullWidth, 6, 1, 6, 0, 0);
        }
        double slotPad = fit.slotPad, gap = fit.gap, divGap = fit.divGap, icons = fit.icons;
        double buttonIcons = fit.buttonIcons;

        double shownW = Math.min(fit.width, availWidth);
        double barX = availLeft + (availWidth - shownW) * .5;
        // 与设置栏并排时贴屏幕顶；改放到下面时接在设置栏底边之下（留一格间距）。
        double top = beside ? toolbarTop(screenH, unit)
                : Math.max(BAR_TOP * unit, panelY + (GRIP_H + bodyDesignH + BAR_TOP * .5) * unit);
        double barY = top + (1 - barAlpha) * -BAR_SLIDE * unit;
        HudItem.Rect bar = new HudItem.Rect(barX, barY, shownW, BAR_H * unit);

        List<Slot> slots = new ArrayList<Slot>();
        double cursor = barX + BAR_PAD * unit;
        for (HudItem item : HudItem.values()) {
            double labelW = metrics.designWidth(item.title) * unit;
            double icon = icons * unit;
            double iconGap = icons > 0 ? StudioSkin.SLOT_ICON_GAP * unit : 0;
            double w = slotPad * 2 * unit + icon + iconGap + labelW + EYE_GAP * unit + EYE_SIZE * unit;
            double slotY = barY + (BAR_H * unit - SLOT_H * unit) * .5;
            double eyeSize = EYE_SIZE * unit;
            double eyeX = cursor + w - slotPad * unit - eyeSize;
            double eyeY = slotY + (SLOT_H * unit - eyeSize) * .5;
            double labelX = cursor + slotPad * unit + icon + iconGap;
            slots.add(new Slot(item,
                    new HudItem.Rect(cursor, slotY, w, SLOT_H * unit),
                    new HudItem.Rect(eyeX, eyeY, eyeSize, eyeSize),
                    new HudItem.Rect(labelX, slotY, Math.max(0, labelW), SLOT_H * unit),
                    // 图标在格子里垂直居中；宽为 0 的矩形 = 这个窗口里不画。
                    new HudItem.Rect(cursor + slotPad * unit, slotY + (SLOT_H * unit - icon) * .5, icon, icon)));
            cursor += w + gap * unit;
        }
        // 组件格与按钮之间一条竖线：上下各留 DIVIDER_GAP。
        double lineW = Math.max(1, unit);
        cursor += divGap * unit;
        HudItem.Rect barDivider = new HudItem.Rect(cursor, barY + divGap * unit, lineW,
                BAR_H * unit - divGap * 2 * unit);
        cursor += lineW + divGap * unit;
        List<Button> buttons = new ArrayList<Button>();
        String[] ids = {"reset", "done"};
        String[] texts = {"恢复默认", "完成"};
        for (int i = 0; i < ids.length; i++) {
            double icon = buttonIcons * unit;
            double iconGap = buttonIcons > 0 ? StudioSkin.SLOT_ICON_GAP * unit : 0;
            double textW = metrics.designWidth(texts[i]) * unit;
            double inner = StudioSkin.BAR_BUTTON_PAD * unit;
            double w = inner * 2 + icon + iconGap + textW;
            double by = barY + (BAR_H * unit - BAR_BUTTON_H * unit) * .5;
            double bx = cursor;
            buttons.add(new Button(ids[i], texts[i], new HudItem.Rect(bx, by, w, BAR_BUTTON_H * unit),
                    new HudItem.Rect(bx + inner, by + (BAR_BUTTON_H * unit - icon) * .5, icon, icon),
                    new HudItem.Rect(bx + inner + icon + iconGap, by, textW, BAR_BUTTON_H * unit)));
            cursor += w + gap * unit;
        }
        return new Frame(bar, slots, buttons, panel, grip, body, toggle, divider, barDivider,
                panelAlpha, barAlpha);
    }

    /** 顶栏在给定可用宽度里选出的排法。 */
    private static final class Fit {
        final double width;
        final double slotPad, gap, divGap;
        /** 每枚图标的设计宽；0 = 这个窗口里不画。 */
        final double icons, buttonIcons;

        Fit(double width, double slotPad, double gap, double divGap, double icons, double buttonIcons) {
            this.width = width;
            this.slotPad = slotPad;
            this.gap = gap;
            this.divGap = divGap;
            this.icons = icons;
            this.buttonIcons = buttonIcons;
        }
    }

    /**
     * 顶栏塞进 {@code availWidth} 的最宽松排法：正常 → 收内边距与间隔 → 去掉图标。
     * 连去图标都放不下时返回 {@code null}，由调用方换地方放。
     */
    private Fit fitBar(double unit, double availWidth) {
        double icon = StudioSkin.SLOT_ICON, buttonIcon = StudioSkin.BAR_BUTTON_ICON;
        double w = barWidth(unit, SLOT_PAD, SLOT_GAP, DIVIDER_GAP, icon, buttonIcon);
        if (w <= availWidth) return new Fit(w, SLOT_PAD, SLOT_GAP, DIVIDER_GAP, icon, buttonIcon);
        w = barWidth(unit, 6, 1, 6, icon, buttonIcon);
        if (w <= availWidth) return new Fit(w, 6, 1, 6, icon, buttonIcon);
        // 窗口实在窄：组件格里只留名字和眼睛，按钮只留文字。功能一样不少。
        w = barWidth(unit, 6, 1, 6, 0, 0);
        if (w <= availWidth) return new Fit(w, 6, 1, 6, 0, 0);
        return null;
    }

    /** 只用于排版预算：整条顶栏的宽度（布局轴）。{@code icons} 是每枚图标的设计宽（0 = 不画）。 */
    private double barWidth(double unit, double slotPad, double gap, double divGap,
                            double icons, double buttonIcons) {
        double iconBlock = icons > 0 ? icons + StudioSkin.SLOT_ICON_GAP : 0;
        double total = BAR_PAD * 2 + (HudItem.values().length - 1) * gap;
        for (HudItem item : HudItem.values()) {
            total += slotPad * 2 + iconBlock + metrics.designWidth(item.title) + EYE_GAP + EYE_SIZE;
        }
        total += 2 * divGap + 1;
        total += buttonWidthDesign("恢复默认", buttonIcons) + gap + buttonWidthDesign("完成", buttonIcons);
        return total * unit;
    }

    /** 一枚顶栏按钮的设计宽：内边距 ×2 + 图标 + 间距 + 文字。{@code icons} 为 0 时没有图标。 */
    private double buttonWidthDesign(String text, double icons) {
        double iconBlock = icons > 0 ? icons + StudioSkin.SLOT_ICON_GAP : 0;
        return BAR_BUTTON_PAD * 2 + iconBlock + metrics.designWidth(text);
    }

    /** 整条时间线里 {@code [from, to]} 这一段走了多少（0..1），与 {@code StudioClock#layer} 同式。 */
    private static double slice(double progress, double from, double to) {
        return StudioGeometry.clamp((progress - from) / Math.max(1e-6, to - from), 0, 1);
    }

    private static double ease(double t) {
        return t <= 0 ? 0 : t >= 1 ? 1 : 1 - Math.pow(1 - t, 3);
    }
}

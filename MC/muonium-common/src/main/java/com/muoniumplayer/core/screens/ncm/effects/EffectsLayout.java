package com.muoniumplayer.core.screens.ncm.effects;

/** 音效工作台自己的布局轴；绘制、命中与滚动共用这份几何。 */
public final class EffectsLayout {

    public record Box(double x, double y, double width, double height) {
        public double right() { return x + width; }
        public double bottom() { return y + height; }
        public double centerX() { return x + width * .5; }
        public double centerY() { return y + height * .5; }
        public boolean contains(double px, double py) {
            return width > 0 && height > 0 && px >= x && py >= y && px < right() && py < bottom();
        }
        public Box inset(double amount) {
            double dx = Math.min(Math.max(0, amount), width * .5);
            double dy = Math.min(Math.max(0, amount), height * .5);
            return new Box(x + dx, y + dy, Math.max(0, width - dx * 2), Math.max(0, height - dy * 2));
        }
        public Box offset(double dx, double dy) { return new Box(x + dx, y + dy, width, height); }
        public Box intersect(Box other) {
            double left = Math.max(x, other.x), top = Math.max(y, other.y);
            return new Box(left, top, Math.max(0, Math.min(right(), other.right()) - left),
                    Math.max(0, Math.min(bottom(), other.bottom()) - top));
        }
    }

    /** 宿主保持播放器布局轴，工作台内部使用设计轴；两者之间只做一次等比换算。 */
    public record Viewport(double hostWidth, double hostHeight, double unitsPerLayout) {
        public Viewport {
            if (!Double.isFinite(hostWidth) || !Double.isFinite(hostHeight)
                    || !Double.isFinite(unitsPerLayout) || unitsPerLayout <= 0) {
                throw new IllegalArgumentException("工作台坐标倍率和尺寸必须有效");
            }
            hostWidth = Math.max(0, hostWidth);
            hostHeight = Math.max(0, hostHeight);
        }
        public double width() { return hostWidth * unitsPerLayout; }
        public double height() { return hostHeight * unitsPerLayout; }
        public double renderScale() { return 1.0 / unitsPerLayout; }
        public double toDesign(double coordinate) { return coordinate * unitsPerLayout; }
        public double toLayout(double coordinate) { return coordinate / unitsPerLayout; }
        public Box toLayout(Box box) {
            return new Box(toLayout(box.x), toLayout(box.y), toLayout(box.width), toLayout(box.height));
        }
    }

    /** 宽度最多占宿主的 74%，宽屏优先按面板高度收至 3:2。 */
    public static final double SURFACE_WIDTH_RATIO = .74;
    private static final double PANEL_ASPECT = 1.5;
    // 侧栏、内边距和双列混音器需要 928 个设计单位，再给右侧滑条留出余量。
    private static final double WIDE_PANEL_WIDTH = 960;
    public static final double SURFACE_HEIGHT_RATIO = .78;
    public static final double NAVIGATION_WIDTH = 222;

    public final Box surface;
    public final Box navigation;
    public final Box toolbar;
    public final Box viewport;
    public final Box status;
    public final boolean rail;
    public final boolean usable;

    private EffectsLayout(Box surface, Box navigation, Box toolbar, Box viewport, Box status,
                          boolean rail, boolean usable) {
        this.surface = surface;
        this.navigation = navigation;
        this.toolbar = toolbar;
        this.viewport = viewport;
        this.status = status;
        this.rail = rail;
        this.usable = usable;
    }

    public static EffectsLayout calculate(double width, double height, double entranceOffset) {
        if (!Double.isFinite(width) || !Double.isFinite(height) || !Double.isFinite(entranceOffset)) {
            throw new IllegalArgumentException("工作台尺寸必须是有限数值");
        }
        width = Math.max(0, width);
        height = Math.max(0, height);
        double margin = Math.min(20, Math.min(width, height) * .03);
        double h = height * SURFACE_HEIGHT_RATIO;
        double w = Math.min(width * SURFACE_WIDTH_RATIO, Math.max(WIDE_PANEL_WIDTH, h * PANEL_ASPECT));
        double y = Math.max(margin, Math.min(height - h - margin,
                (height - h) * .5 + entranceOffset));
        Box surface = new Box((width - w) * .5, y, w, h);
        boolean rail = w >= 780 && h >= 430;
        double navWidth = rail ? NAVIGATION_WIDTH : 0;
        double header = Math.min(52, h);
        double navHeight = rail ? 0 : Math.min(44, Math.max(0, h - header));
        Box navigation = rail
                ? new Box(surface.x + 10, surface.y + 92, navWidth - 20, Math.max(0, h - 152))
                : new Box(surface.x + 12, surface.y + header, Math.max(0, w - 24), navHeight);
        double padding = rail ? 24 : Math.min(20, w * .035);
        double contentX = surface.x + navWidth + padding;
        double contentWidth = Math.max(0, w - navWidth - padding * 2);
        double top = Math.min(surface.bottom(), surface.y + (rail ? 12 : header + navHeight + 6));
        double footerHeight = Math.min(36, Math.max(0, surface.bottom() - top));
        double toolbarHeight = Math.min(rail ? 112 : 98, Math.max(0, surface.bottom() - footerHeight - 24 - top));
        Box toolbar = new Box(contentX, top, contentWidth, toolbarHeight);
        Box viewport = new Box(contentX, toolbar.bottom(), contentWidth,
                Math.max(0, surface.bottom() - footerHeight - 8 - toolbar.bottom()));
        Box status = new Box(contentX, surface.bottom() - footerHeight,
                contentWidth, footerHeight);
        return new EffectsLayout(surface, navigation, toolbar, viewport, status, rail, w >= 280 && h >= 260);
    }

    EffectsLayout toolbarRows(boolean secondRow) {
        double height = Math.min(secondRow ? (rail ? 112 : 98) : 62, Math.max(0, status.y - 24 - toolbar.y));
        if (height == toolbar.height) return this;
        Box bar = new Box(toolbar.x, toolbar.y, toolbar.width, height);
        Box content = new Box(viewport.x, bar.bottom(), viewport.width, Math.max(0, status.y - 8 - bar.bottom()));
        return new EffectsLayout(surface, navigation, bar, content, status, rail, usable);
    }

    /** 滚动条借用外侧留白，窄列最后一枚开关和复位按钮仍能完整点击。 */
    Box scrollArea(Box pane) {
        double gutter = Math.max(0, Math.min(12, surface.right() - pane.right() - 4));
        return new Box(pane.x(), pane.y(), pane.width() + gutter, pane.height());
    }

    boolean splitEffects() {
        // 以单行工具栏计算空间，不能让窄屏搜索框反过来改变本帧的布局选择。
        return viewport.width >= 648 && status.y - toolbar.y - 62 - 8 >= 308;
    }

    /** 上方为可滚动的效果阵列，下方独立编辑。滚轮与触屏按同一条水平分界线分流。 */
    record Browser(Box filters, Box search, Box list, Box pager, Box detail, int columns, int rows) {
        static final int PITCH = 54;

        int lines(int count) { return (count + columns - 1) / columns; }
        boolean scrollable(int count) { return lines(count) > rows; }

        Box cell(int index, int count, double offset) {
            double width = scrollable(count) ? list.width : detail.width;
            double step = (width + 8) / columns;
            return new Box(list.x + index % columns * step,
                    list.y + index / columns * PITCH + 4 - offset, step - 8, PITCH - 8);
        }

        int pages(int count) { return Math.max(1, (lines(count) + rows - 1) / rows); }

        int page(double offset, int count) {
            double last = Math.max(0, (lines(count) - rows) * PITCH);
            if (offset >= last - .01) return pages(count) - 1;
            return (int) Math.floor(offset / list.height);
        }

        double pageTarget(double offset, int direction, int count) {
            int next = (int) (direction > 0 ? Math.floor(offset / list.height + .0001) + 1
                    : Math.ceil(offset / list.height - .0001) - 1);
            return Math.max(0, Math.min((lines(count) - rows) * PITCH, next * list.height));
        }

        boolean overList(double x, double y) {
            return x >= list.x && x <= detail.right() + 12 && y >= filters.y && y < detail.y;
        }
    }

    Browser browser() {
        double w = viewport.width, x = viewport.x, top = viewport.y + 6;
        double searchWidth = Math.min(226, Math.max(160, w * .255));
        Box search = new Box(viewport.right() - searchWidth, top, searchWidth, 34);
        Box filters = new Box(x, top, w - searchWidth - 18, 34);
        int columns = Math.min(6, Math.max(3, (int) ((w - 42) / 252)));
        int rows = viewport.height >= 440 ? 2 : 1;
        Box list = new Box(x, search.bottom() + 10, w - (rows > 1 ? 46 : 0), Browser.PITCH * rows);
        Box pager = new Box(viewport.right() - 30, list.y + 4, 30, list.height - 8);
        double detailTop = list.bottom() + 15;
        Box detail = new Box(x, detailTop, w, Math.max(0, viewport.bottom() - detailTop));
        return new Browser(filters, search, list, pager, detail, columns, rows);
    }

    /** 效果封面留在原位，长参数列在其右侧滚动。高度不足时随正文显示精简说明。 */
    record Editor(Box cover, Box controls) {
        static Editor fit(Box pane) {
            if (pane.width < 648 || pane.height < 290) return new Editor(null, pane);
            double w = Math.min(300, Math.max(208, pane.width * .315));
            return new Editor(new Box(pane.x, pane.y, w, Math.min(464, pane.height)),
                    new Box(pane.x + w + 22, pane.y, pane.width - w - 22, pane.height));
        }
    }

    EffectsLayout inPane(Box pane) {
        return new EffectsLayout(surface, navigation, toolbar, pane, status, rail, usable);
    }

    record StageGrid(double x, double top, int count, int columns, double cellWidth) {
        static StageGrid fit(double x, double top, double width, boolean sixChannels) {
            int columns = width < (sixChannels ? 720 : 450) ? 3 : 6;
            return grid(x, top, width, 6, columns);
        }

        static StageGrid routing(double x, double top, double width, int count) {
            return grid(x, top, width, count, width < 320 ? 2 : count);
        }

        private static StageGrid grid(double x, double top, double width, int count, int columns) {
            return new StageGrid(x, top, count, columns, (width - 6 * (columns - 1)) / columns);
        }

        Box cell(int index) {
            return new Box(x + (index % columns) * (cellWidth + 6), top + (index / columns) * 36, cellWidth, 30);
        }

        double nextTop() { return top + ((count + columns - 1) / columns) * 36; }
    }

    public static Box chart(Box card) {
        return new Box(card.x + 40, card.y + 40, Math.max(1, card.width - 58), Math.max(1, card.height - 76));
    }

    public static double frequencyX(double frequency, Box plot) {
        if (!Double.isFinite(frequency) || frequency <= 0) throw new IllegalArgumentException("非法频率");
        return plot.x + clamp(Math.log(frequency / 20.0) / Math.log(1000.0)) * plot.width;
    }

    public static double gainY(double gain, Box plot) {
        if (!Double.isFinite(gain)) throw new IllegalArgumentException("非法增益");
        return plot.y + (1 - clamp((gain + 12) / 24)) * plot.height;
    }

    public static double gainAtY(double y, Box plot) {
        if (!Double.isFinite(y)) throw new IllegalArgumentException("非法坐标");
        return 12 - clamp((y - plot.y) / Math.max(1, plot.height)) * 24;
    }

    private static double clamp(double value) { return Math.max(0, Math.min(1, value)); }
}

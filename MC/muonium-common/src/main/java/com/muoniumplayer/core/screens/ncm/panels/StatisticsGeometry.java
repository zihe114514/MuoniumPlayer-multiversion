package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/** Pure responsive geometry shared by the statistics sections and their tests. */
final class StatisticsGeometry {
    private StatisticsGeometry() {
    }

    static int overviewColumns(double width) {
        return width < SPlayerStyle.px(620) ? 2 : 5;
    }

    static int chartColumns(double width) {
        return width >= SPlayerStyle.px(980) ? 3 : width >= SPlayerStyle.px(640) ? 2 : 1;
    }

    static int rankingColumns(double width) {
        return width >= SPlayerStyle.px(900) ? 3 : width >= SPlayerStyle.px(600) ? 2 : 1;
    }

    static int rowsFor(int items, int columns) {
        int safeColumns = Math.max(1, columns);
        return Math.max(0, (Math.max(0, items) + safeColumns - 1) / safeColumns);
    }

    static double cellWidth(double width, int columns, double gap) {
        int safeColumns = Math.max(1, columns);
        return Math.max(1.0, (Math.max(1.0, width) - gap * (safeColumns - 1)) / safeColumns);
    }

    static double gridHeight(int rows, double rowHeight, double rowGap) {
        int safeRows = Math.max(0, rows);
        return safeRows == 0 ? 0.0 : safeRows * Math.max(0.0, rowHeight)
                + Math.max(0, safeRows - 1) * Math.max(0.0, rowGap);
    }

    // Let the last card occupy the whole row when it would otherwise sit alone.
    static double span(double width, int columns, double gap, int index, int count) {
        return index == count - 1 && index % columns == 0 ? width : cellWidth(width, columns, gap);
    }

    static final double RANK_TOP = SPlayerStyle.px(48);
    static final double FEATURE = SPlayerStyle.px(60);
    static final double ROW = SPlayerStyle.px(44);
    static final double INSET = SPlayerStyle.px(10);

    static double rankTop(int index) {
        return index == 0 ? RANK_TOP : RANK_TOP + FEATURE + SPlayerStyle.px(4) + (index - 1) * ROW;
    }

    static double rankHeight(int count) {
        return count == 0 ? SPlayerStyle.px(150) : rankTop(count) + INSET;
    }

    static int rankAt(double x, double y, double width, int count) {
        if (x < INSET || x >= width - INSET || y < RANK_TOP) return -1;
        if (y < RANK_TOP + FEATURE) return count > 0 ? 0 : -1;
        if (y < rankTop(1)) return -1;
        // Compare the painted boundaries directly. Dividing by a fractional row height can round down.
        for (int index = 1; index < count; index++) {
            if (y < rankTop(index + 1)) return index;
        }
        return -1;
    }

    record CalendarGrid(int leading, int days, double width, double height) {
        int columns() {
            return (leading + days + 6) / 7;
        }

        double stepX() {
            return width / columns();
        }

        double stepY() {
            return height / 7;
        }

        int dayAt(double x, double y) {
            if (!(x >= 0 && x < width && y >= 0 && y < height)) return -1;
            int index = (int) (x / stepX()) * 7 + (int) (y / stepY()) - leading;
            return index >= 0 && index < days ? index : -1;
        }
    }
}

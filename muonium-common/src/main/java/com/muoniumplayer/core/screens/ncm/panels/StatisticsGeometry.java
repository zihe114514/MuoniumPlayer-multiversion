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
}

package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatisticsGeometryTest {
    @Test
    void overviewSwitchesFromFiveColumnsToTwoWithoutZeroWidthCards() {
        double threshold = SPlayerStyle.px(620);
        assertEquals(2, StatisticsGeometry.overviewColumns(threshold - .1));
        assertEquals(5, StatisticsGeometry.overviewColumns(threshold));
        assertEquals(3, StatisticsGeometry.rowsFor(5, StatisticsGeometry.overviewColumns(threshold - .1)));
        assertTrue(StatisticsGeometry.gridHeight(3, SPlayerStyle.px(82), SPlayerStyle.px(12))
                > SPlayerStyle.px(182));
        assertTrue(StatisticsGeometry.cellWidth(1, StatisticsGeometry.overviewColumns(1), SPlayerStyle.px(12)) > 0);
    }

    @Test
    void chartAndRankingRowsStackAtTheSameBreakpoints() {
        double compact = SPlayerStyle.px(640);
        double chartWide = SPlayerStyle.px(980);
        double rankingWide = SPlayerStyle.px(900);
        assertEquals(1, StatisticsGeometry.chartColumns(compact - .1));
        assertEquals(2, StatisticsGeometry.rankingColumns(compact));
        assertEquals(3, StatisticsGeometry.chartColumns(chartWide));
        assertEquals(3, StatisticsGeometry.rankingColumns(rankingWide));
        assertEquals(1, StatisticsGeometry.rowsFor(3, StatisticsGeometry.rankingColumns(rankingWide)));
        assertEquals(2, StatisticsGeometry.rowsFor(3, 2));
        assertEquals(3, StatisticsGeometry.rowsFor(3, 1));
    }

    @Test
    void gridHeightDoesNotIncludeAnExtraTrailingGap() {
        double row = SPlayerStyle.px(218);
        double gap = SPlayerStyle.px(16);
        assertEquals(row, StatisticsGeometry.gridHeight(1, row, gap));
        assertEquals(row * 2 + gap, StatisticsGeometry.gridHeight(2, row, gap));
        assertEquals(0, StatisticsGeometry.gridHeight(0, row, gap));
    }
}

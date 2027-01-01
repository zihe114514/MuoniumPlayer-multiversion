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

    @Test
    void lastCardFillsAnOtherwiseEmptyHalfRow() {
        assertEquals(400, StatisticsGeometry.span(400, 2, 10, 4, 5));
        assertEquals(400, StatisticsGeometry.span(400, 2, 10, 2, 3));
        assertEquals(195, StatisticsGeometry.span(400, 2, 10, 1, 3));
        assertEquals(130, StatisticsGeometry.span(410, 3, 10, 2, 3));
    }

    @Test
    void everyCalendarDayMapsToItsOwnSlotIncludingPartialWeeks() {
        for (int leading = 0; leading < 7; leading++) {
            var grid = new StatisticsGeometry.CalendarGrid(leading, 90, 213, 72);
            for (int slot = 0; slot < 7 * grid.columns(); slot++) {
                int day = slot - leading;
                assertEquals(day < 0 || day >= 90 ? -1 : day,
                        grid.dayAt((slot / 7 + .5) * grid.stepX(), (slot % 7 + .5) * grid.stepY()));
            }
            assertEquals(-1, grid.dayAt(213, 0));
            assertEquals(-1, grid.dayAt(0, 72));
            assertEquals(-1, grid.dayAt(Double.NaN, 20));
        }
    }

    @Test
    void rankClicksExcludePaddingAndRespectShortListsAndRowEdges() {
        double width = 180;
        for (int i = 0; i < 10; i++) {
            double top = StatisticsGeometry.rankTop(i);
            assertEquals(i, StatisticsGeometry.rankAt(40, top, width, 10));
            assertEquals(-1, StatisticsGeometry.rankAt(40, top, width, i));
            assertEquals(-1, StatisticsGeometry.rankAt(0, top, width, 10));
        }
        assertEquals(-1, StatisticsGeometry.rankAt(40, StatisticsGeometry.rankTop(1) - 1, width, 10));
        assertEquals(-1, StatisticsGeometry.rankAt(40, StatisticsGeometry.rankHeight(10), width, 10));
    }

    @Test
    void entranceStartsOnDataAndStaysSettledThroughRefresh() {
        StatisticsMotion motion = new StatisticsMotion();
        motion.sample(-150_000_000L, false);
        motion.sample(0L, true);
        assertEquals(0, motion.enter(0, 380));
        motion.sample(100_000_000L, true);
        assertTrue(motion.enter(0, 380) > 0 && motion.enter(0, 380) < 1);
        assertEquals(0, motion.enter(150, 380));
        motion.sample(530_000_000L, true);
        assertEquals(1, motion.enter(150, 380));
        motion.sample(5_000_000_000L, true);
        assertEquals(1, motion.enter(150, 380));
    }

    @Test
    void durationsCoverShortSessionsAndLongTotals() {
        assertEquals("0 秒", StatisticsCharts.duration(0));
        assertEquals("45 秒", StatisticsCharts.duration(45));
        assertEquals("59 分", StatisticsCharts.duration(3599));
        assertEquals("1 小时", StatisticsCharts.duration(3600));
        assertEquals("17 小时 1 分", StatisticsCharts.duration(61_260));
    }
}

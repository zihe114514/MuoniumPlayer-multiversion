package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.ncm.music.acoustics.TrackField;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EffectsRegionTest {
    @Test
    void trackClickRequiresOriginalFieldAndMovementUsesFrozenOrigin() {
        var field = TrackField.initial(2);
        var drag = TrackGesture.begin(field, 1, 0, 10, 20, 100);
        assertTrue(drag.click(field, false));
        assertFalse(drag.click(TrackField.initial(2), false));
        assertFalse(drag.click(field, true));
        assertFalse(drag.moving(field, 13, 20, false));
        assertTrue(drag.moving(field, 14, 20, false));
        assertTrue(drag.moving(field, 11, 20, true));
        assertFalse(drag.moving(TrackField.initial(6), 90, 20, true));
        assertEquals(field.x(1, 0) + .1, drag.right(20), 1e-6);
        assertEquals(field.y(1, 0) - .1, drag.front(30), 1e-6);
    }

    @Test
    void stageGridReservesSecondRowOnlyWhenNarrow() {
        assertEquals(108, EffectsLayout.StageGrid.routing(0, 0, 319, 5).nextTop());
        assertEquals(36, EffectsLayout.StageGrid.routing(0, 0, 320, 5).nextTop());
        for (boolean six : new boolean[]{true, false}) {
            int threshold = six ? 720 : 450;
            for (int width : new int[]{threshold - 1, threshold}) {
                var grid = EffectsLayout.StageGrid.fit(10, 20, width, six);
                assertEquals(width + 10, grid.cell(5).right(), 1e-6);
                assertEquals(width < threshold ? 92 : 56, grid.nextTop());
                assertEquals(grid.cell(5).bottom() + 6, grid.nextTop());
            }
        }
    }
}

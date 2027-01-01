package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.ncm.music.acoustics.TrackField;
import com.muoniumplayer.core.viper.ViperPresetEditor;
import com.muoniumplayer.core.viper.ViperWorkbenchCatalog;
import com.muoniumplayer.core.viper.ViperWorkbenchCatalog.Category;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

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
    void allEffectGroupsHaveDistinctSymbolsAndStableEditingIdentities() {
        ViperPresetEditor draft = ViperPresetEditor.overDefaults();
        var rows = EffectBrowser.rows(draft, Category.COMMON, "");
        assertEquals(draft.groupCount(), rows.size());
        var symbols = new HashSet<EffectsPaint.Icon>();
        var ids = new HashSet<Integer>();
        for (EffectBrowser.Entry entry : rows) {
            assertEquals(draft.groupIndex(entry.key()), entry.group());
            assertTrue(ids.add(entry.group()), "重复分组 " + entry.key());
            var symbol = EffectsIcons.group(entry.key());
            assertNotEquals(EffectsPaint.Icon.EFFECTS, symbol, entry.key());
            assertTrue(symbols.add(symbol), "重复图标 " + entry.key());
        }
        assertEquals(ViperWorkbenchCatalog.COMMON_GROUPS,
                rows.stream().filter(row -> row.section() == Category.COMMON).map(EffectBrowser.Entry::key).toList());
        var bass = draft.groupIndex("bass");
        draft.setBooleanQuiet(bass, draft.fieldIndex(bass, "enable"), true);
        var active = EffectBrowser.rows(draft, Category.ENABLED, "");
        assertEquals(EffectBrowser.enabledCount(draft), active.size());
        assertTrue(active.stream().allMatch(row -> row.enable() >= 0 && row.on()));
        assertTrue(active.stream().anyMatch(row -> row.group() == bass));
        var result = EffectBrowser.rows(draft, Category.COMMON, "  JDsPReVerb ");
        assertEquals(1, result.size());
        assertEquals(draft.groupIndex("jdspReverb"), result.get(0).group());
        assertTrue(EffectBrowser.rows(draft, Category.SPACE, "").stream().allMatch(row -> row.section() == Category.SPACE));
    }

    @Test
    void positionsRetargetFromTheVisiblePointAndHoldUntilReleased() {
        TrackMotion motion = new TrackMotion();
        TrackField stereo = TrackField.initial(2), six = TrackField.initial(6);
        motion.sample(stereo, 0, 0, 300, -1);
        motion.sample(six, 0, 0, 300, -1);
        assertEquals(stereo.y(0, 0), motion.y(0), 1e-8);
        motion.sample(six, 0, 65_000_000, 300, -1);
        double shown = motion.y(0);
        assertTrue(shown < stereo.y(0, 0) && shown > six.y(0, 0));
        motion.sample(stereo, 0, 65_000_000, 300, -1);
        assertEquals(shown, motion.y(0), 1e-8);
        motion.sample(stereo, 0, 465_000_000, 300, 0);
        assertEquals(shown, motion.y(0), 1e-8);
        motion.sample(stereo, 0, 480_000_000, 300, -1);
        assertEquals(shown, motion.y(0), 1e-8);
        motion.sample(stereo, 0, 850_000_000, 300, -1);
        assertEquals(stereo.y(0, 0), motion.y(0));
        motion.sample(six, 0, 860_000_000, 0, -1);
        assertEquals(six.y(0, 0), motion.y(0));
        assertEquals(1, motion.reveal(5, 860_000_000));
    }

    @Test
    void scrollBeforeMeasuringNewPageNeverInheritsThePreviousLimit() {
        var position = new EffectsMotion.Scroll();
        position.bounds(40, 200, 0);
        position.reset();
        position.move(54, 0, 200);
        assertEquals(54, position.target());
        assertEquals(0, position.value(10_000_000));
        position.bounds(350, 200, 10_000_000);
        assertEquals(54, position.value(250_000_000));
        position.reset();
        position.move(500, 250_000_000, 200);
        position.bounds(220, 200, 275_000_000);
        assertEquals(20, position.target());
        assertEquals(20, position.value(500_000_000));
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

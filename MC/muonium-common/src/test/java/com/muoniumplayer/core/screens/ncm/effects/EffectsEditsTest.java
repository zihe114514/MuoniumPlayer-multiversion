package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.viper.ViperEqualizerModel;
import com.muoniumplayer.core.viper.ViperPresetEditor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EffectsEditsTest {
    private final EffectsEdits edits = new EffectsEdits();
    private final ViperPresetEditor editor = ViperPresetEditor.overDefaults();
    private final ViperEqualizerModel eq = new ViperEqualizerModel(editor);

    @Test
    void oneGestureHasOneUndoAndNoOpKeepsRedo() {
        var before = editor.copy();
        double start = eq.gains()[5];
        eq.setBandGainQuiet(5, 1);
        eq.setBandGainQuiet(5, 2);
        assertTrue(edits.finish(before, editor));
        var restored = edits.undo(editor);
        assertEquals(start, new ViperEqualizerModel(restored).gains()[5]);
        assertFalse(edits.canUndo());
        assertFalse(edits.finish(restored.copy(), restored));
        assertTrue(edits.canRedo());
        assertEquals(2, new ViperEqualizerModel(edits.redo(restored)).gains()[5]);
    }

    @Test
    void historyBoundsAndNewBranch() {
        for (int i = 0; i < 40; i++) {
            var before = editor.copy();
            eq.setBandGainQuiet(5, 1 + i % 2);
            assertTrue(edits.finish(before, editor));
        }
        var current = editor;
        for (int i = 0; i < 32; i++) current = edits.undo(current);
        assertFalse(edits.canUndo());
        assertTrue(edits.canRedo());
        var before = current.copy();
        new ViperEqualizerModel(current).setBandGainQuiet(5, 3);
        assertTrue(edits.finish(before, current));
        assertFalse(edits.canRedo());
    }

    @Test
    void retrySameRevisionAndIgnoreDuplicateOrOldCallbacks() {
        var first = edits.submit(editor);
        assertNull(edits.submit(editor));
        double saved = eq.gains()[5];
        var before = editor.copy();
        eq.setBandGainQuiet(5, 3);
        assertTrue(edits.finish(before, editor));
        assertEquals(saved, new ViperEqualizerModel(first.snapshot()).gains()[5]);
        var second = edits.submit(editor);
        assertEquals(EffectsEdits.Result.CURRENT, edits.complete(second, "disk"));
        assertTrue(edits.saving());
        assertEquals(EffectsEdits.Result.EARLIER, edits.complete(first, null));
        assertEquals("disk", edits.error());
        var retry = edits.submit(editor);
        assertNotNull(retry);
        assertEquals(EffectsEdits.Result.STALE, edits.complete(second, null));
        assertTrue(edits.saving());
        assertEquals(EffectsEdits.Result.CURRENT, edits.complete(retry, null));
        assertNull(edits.error());
        assertFalse(edits.saving());
        assertNull(edits.submit(editor));
    }

    @Test
    void switchingPresetIgnoresLateResult() {
        var old = edits.submit(editor);
        edits.reset();
        var current = edits.submit(editor);
        assertEquals(EffectsEdits.Result.STALE, edits.complete(old, "late"));
        assertNull(edits.error());
        assertTrue(edits.saving());
        assertEquals(EffectsEdits.Result.CURRENT, edits.complete(current, null));
        assertFalse(edits.saving());
    }
}

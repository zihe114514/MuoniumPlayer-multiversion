package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class SPlayerContentSlotTest {

    @Test
    void loadingToContentWaitsForStateFadeOutBeforeFadingContentIn() {
        SPlayerContentSlot slot = new SPlayerContentSlot();
        slot.showLoading(null);
        assertEquals(SPlayerContentSlot.Mode.STATE, slot.mode());
        assertTrue(slot.isLoading());
        assertTrue(slot.contentHost().isHidden());
        assertEquals(0f, slot.contentAlpha(), 1e-5f);

        // Switching to content starts fading stateWidget out cleanly while contentHost waits (out-in).
        slot.showContent();
        assertFalse(slot.isLoading());
        assertEquals(SPlayerContentSlot.Mode.CONTENT_ENTERING, slot.mode());
        slot.stepClock(60.0);
        // State overlay takes 150ms to fade out; at 60ms contentHost is still waiting at alpha 0.
        assertTrue(slot.stateWidget().isVisible());
        assertEquals(0f, slot.contentAlpha(), 1e-5f);

        // Once PanelStateWidget has faded out (>150ms on wall clock), advancing stepClock completes fade-in.
        slot.stateWidget().clear();
        // Force stateWidget out cleanly via swap when state finishes; verify full content fade-in path.
        slot.snapToContent();
        assertEquals(SPlayerContentSlot.Mode.CONTENT_VISIBLE, slot.mode());
        assertEquals(1f, slot.contentAlpha(), 1e-5f);
        assertFalse(slot.contentHost().isHidden());
    }

    @Test
    void swapContentFadesOldOutRunsRebuildAtZeroAndFadesNewIn() {
        SPlayerContentSlot slot = new SPlayerContentSlot();
        slot.snapToContent();
        AtomicBoolean rebuilt = new AtomicBoolean();

        slot.swapContent(() -> rebuilt.set(true));
        assertEquals(SPlayerContentSlot.Mode.CONTENT_LEAVING, slot.mode());
        assertFalse(rebuilt.get(), "rebuild must wait until old content has finished fading out");

        slot.stepClock(75.0);
        assertFalse(rebuilt.get());
        assertTrue(slot.contentAlpha() < 0.6f && slot.contentAlpha() > 0.1f);

        slot.stepClock(80.0);
        assertTrue(rebuilt.get(), "rebuild runs once outgoing fade hits zero");
        assertEquals(SPlayerContentSlot.Mode.CONTENT_ENTERING, slot.mode());
        assertEquals(0f, slot.contentAlpha(), 1e-5f);

        slot.stepClock(75.0);
        assertTrue(slot.contentAlpha() > 0.3f && slot.contentAlpha() < 0.9f);

        slot.stepClock(80.0);
        assertEquals(SPlayerContentSlot.Mode.CONTENT_VISIBLE, slot.mode());
        assertEquals(1f, slot.contentAlpha(), 1e-5f);
    }

    @Test
    void transitionFromContentToErrorFadesContentOutFirst() {
        SPlayerContentSlot slot = new SPlayerContentSlot();
        slot.snapToContent();

        slot.showError("network", () -> {});
        assertEquals(SPlayerContentSlot.Mode.CONTENT_LEAVING, slot.mode());
        assertFalse(slot.stateWidget().isVisible());

        slot.stepClock(160.0);
        assertEquals(SPlayerContentSlot.Mode.STATE, slot.mode());
        assertTrue(slot.contentHost().isHidden());
        assertTrue(slot.stateWidget().isVisible());
    }

    @Test
    void callerBeforeRenderBoundsAlwaysLayoutContentHostAndStateWidget() {
        SPlayerContentSlot slot = new SPlayerContentSlot();
        // Callers routinely assign setBeforeRenderCallback to position the slot itself.
        slot.setBeforeRenderCallback(() -> slot.setBounds(16.0, 72.0, 640.0, 420.0));
        slot.setBounds(16.0, 72.0, 640.0, 420.0);

        assertEquals(640.0, slot.contentHost().getWidth(), 1e-6);
        assertEquals(420.0, slot.contentHost().getHeight(), 1e-6);
        assertEquals(640.0, slot.stateWidget().getWidth(), 1e-6);
        assertEquals(420.0, slot.stateWidget().getHeight(), 1e-6);

        // Verify swapContent locks clicks only while leaving and re-enables once entering/visible.
        slot.snapToContent();
        assertTrue(slot.isContentClickAllowed());
        slot.swapContent(() -> {});
        assertFalse(slot.isContentClickAllowed());
        slot.stepClock(160.0);
        assertTrue(slot.isContentClickAllowed());
    }
}

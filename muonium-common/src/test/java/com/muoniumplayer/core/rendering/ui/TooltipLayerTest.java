package com.muoniumplayer.core.rendering.ui;

import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TooltipLayerTest {
    private final Panel dialog = new Panel().setBounds(30, 20, 320, 200);
    private final ScrollPanel list = new ScrollPanel();
    private final Panel button = new Panel().setBounds(160, -8, 28, 24);
    private boolean enabled = true;
    private final TooltipLayer layer = new TooltipLayer(() -> enabled);

    TooltipLayerTest() {
        dialog.addChild(list);
        list.setBounds(12, 50, 290, 76);
        list.addChild(button);
    }

    private float frame(long millis, double y) {
        layer.beginFrame();
        layer.offer(dialog, button, 210, y);
        return layer.finishFrame(millis * 1_000_000L, 450, 140);
    }

    @Test
    void partiallyClippedRowOnlyAcceptsItsVisiblePortionAndUsesDialogBounds() {
        assertEquals(0f, frame(0, 66));
        assertNull(layer.anchor());
        assertEquals(0f, frame(600, 74));
        assertEquals(.5f, frame(1120, 74));
        assertEquals(1f, frame(1190, 74));
        assertSame(button, layer.anchor());
        var position = TooltipPlacement.place(button.getX() + button.getWidth()/2, button.getY(),
                button.getY() + button.getHeight(), 36, 18, dialog.getX()+6, dialog.getY()+6,
                dialog.getX()+dialog.getWidth()-6, dialog.getY()+dialog.getHeight()-6);
        assertTrue(position.y() >= dialog.getY()+6);
        assertTrue(position.y()+18 < list.getY());
        assertEquals(0f, frame(1250, 66));
        assertNull(layer.anchor());
        assertEquals(0f, frame(1260, 74));
    }

    @Test
    void menuHiddenAncestorAndMissingCandidateResetDelay() {
        frame(-600, 74);
        assertEquals(1f, frame(0, 74));
        enabled = false;
        assertEquals(0f, frame(10, 74));
        enabled = true;
        assertEquals(0f, frame(20, 74));
        list.setHidden(true);
        assertEquals(0f, frame(650, 74));
        assertNull(layer.anchor());
        list.setHidden(false);
        frame(700, 74);
        layer.beginFrame();
        assertEquals(0f, layer.finishFrame(1_500_000_000L, 450, 140));
        assertNull(layer.anchor());
    }

    @Test
    void lastPaintedCandidateWinsWithoutInheritingPreviousDelay() {
        frame(0, 74);
        var upper = new Panel().setBounds(172, 42, 28, 24);
        dialog.addChild(upper);
        layer.beginFrame();
        layer.offer(dialog, button, 210, 74);
        layer.offer(dialog, upper, 210, 74);
        assertEquals(0f, layer.finishFrame(800_000_000L, 450, 140));
        assertSame(upper, layer.anchor());
        upper.setAlpha(0);
        layer.beginFrame();
        layer.offer(dialog, button, 210, 74);
        layer.offer(dialog, upper, 210, 74);
        assertEquals(0f, layer.finishFrame(850_000_000L, 450, 140));
        assertSame(button, layer.anchor());
    }
}

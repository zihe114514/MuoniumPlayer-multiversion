package com.muoniumplayer.core.rendering.ui;

import com.muoniumplayer.core.rendering.ui.container.Panel;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TooltipPlacementTest {
    @Test void headerFlipsBelowButBottomBarStaysAbove() {
        assertEquals(new TooltipPlacement(280, 56),
                TooltipPlacement.place(385, 32, 52, 110, 16, 10, 25, 390, 260));
        assertEquals(new TooltipPlacement(10, 210),
                TooltipPlacement.place(25, 230, 252, 110, 16, 10, 25, 390, 260));
    }

    @Test void shortWindowKeepsBothEdgesInside() {
        var p = TooltipPlacement.place(25, 20, 30, 30, 20, 10, 10, 50, 40);
        assertTrue(p.y() >= 10 && p.y() + 20 <= 40);
    }

    @Test void libraryActionBelowTheHeaderFlipsInsideTheContentViewport() {
        var p = TooltipPlacement.place(602, 76, 98, 108, 16, 144, 76, 618, 345);
        assertEquals(102, p.y());
        assertTrue(p.x() + 108 <= 618);
    }

    @Test void pooledSongActionStartsANewDelayEvenIfThePointerDidNotMove() throws ReflectiveOperationException {
        var root = new Panel().setBounds(0, 0, 320, 180);
        root.enableTooltipLayer(() -> true);
        var rowButton = new Panel().setBounds(12, 8, 32, 24).setTooltip("下一首播放");
        root.addChild(rowButton);
        var field = AbstractWidget.class.getDeclaredField("tooltipLayer");
        field.setAccessible(true);
        var layer = (TooltipLayer) field.get(root);
        layer.offer(root, rowButton, 18, 10);
        assertEquals(0, layer.finishFrame(0, 450, 140));
        assertEquals(1, layer.finishFrame(700_000_000L, 450, 140));
        rowButton.resetForReuse();
        assertNull(layer.anchor());
        layer.beginFrame();
        layer.offer(root, rowButton, 18, 10);
        assertEquals(0, layer.finishFrame(710_000_000L, 450, 140));
    }
}

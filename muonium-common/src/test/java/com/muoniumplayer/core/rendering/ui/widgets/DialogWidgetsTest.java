package com.muoniumplayer.core.rendering.ui.widgets;

import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.control.ButtonContent;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DialogWidgetsTest {
    @Test
    void resizingRemovesThePreviousTextLimitAndKeepsTheIconCentered() {
        ButtonContent content = new ButtonContent();
        content.layout(54, 12, 5, 80, 0);
        assertEquals(6, content.iconCenter());
        assertEquals(17, content.textLeft());
        assertEquals(37, content.textLimit());
        content.layout(12, 12, 5, 80, 0);
        assertEquals(0, content.textLimit());
        content.layout(125, 12, 5, 80, 0);
        assertEquals(20, content.iconCenter());
        assertEquals(31, content.textLeft());
        assertEquals(-1, content.textLimit());
        content.layout(60, 0, 0, 40, 10);
        assertEquals(10, content.textLeft());
        content.layout(10, 16, 0, 0, Double.NEGATIVE_INFINITY);
        assertEquals(5, content.iconCenter());
    }

    @Test
    void primaryActionRechecksAvailabilityAndFiresOnce() {
        AtomicBoolean enabled = new AtomicBoolean();
        AtomicInteger clicks = new AtomicInteger();
        RoundedButtonWidget button = new RoundedButtonWidget("", null);
        button.onPrimaryClick(enabled::get, clicks::incrementAndGet);
        assertTrue(button.onMouseClicked(1, 1, 0));
        assertEquals(0, clicks.get());
        enabled.set(true);
        assertFalse(button.onMouseClicked(1, 1, 1));
        assertTrue(button.onMouseClicked(1, 1, 0));
        button.setClickable(false);
        assertFalse(button.onMouseClicked(1, 1, 0));
        assertEquals(1, clicks.get());
    }

    @Test
    void loadingOrDisabledBetweenFramesBlocksPlayerButton() {
        AtomicBoolean loading = new AtomicBoolean();
        AtomicBoolean disabled = new AtomicBoolean();
        AtomicInteger calls = new AtomicInteger();
        SPlayerButton button = SPlayerButton.icon("play", SPlayerButton.Variant.SECONDARY)
                .loading(loading::get).disabled(disabled::get);
        button.setOnClickCallback((x, y, key) -> calls.incrementAndGet() > 0);
        loading.set(true);
        assertFalse(button.onMouseClicked(1, 1, 0));
        loading.set(false);
        disabled.set(true);
        assertFalse(button.onMouseClicked(1, 1, 0));
        disabled.set(false);
        assertTrue(button.onMouseClicked(1, 1, 0));
        assertEquals(1, calls.get());
    }

    @Test
    void dialogOwnsClicksAndAppliesParentOpacityOnce() {
        Panel host = new Panel();
        host.setBounds(480, 320);
        host.setAlpha(.5f);
        Panel dialog = DialogWidgets.dialog(host);
        assertTrue(dialog.onMouseClicked(1, 1, 0));
        assertTrue(dialog.onMouseClicked(1, 1, 1));
        assertEquals(456, DialogWidgets.fit(520, host.getWidth()));
        assertEquals(1, DialogWidgets.fit(20, 8));
        DialogWidgets.center(dialog, 300, 200, .5, 14);
        assertEquals(90, dialog.getRelativeX());
        assertEquals(67, dialog.getRelativeY());
        RoundedRectWidget plate = DialogWidgets.background(dialog, 12, () -> 0);
        assertEquals(AbstractWidget.GlassMode.SHEET, plate.getGlassMode());
        DialogWidgets.stroke(plate, 12, () -> 0, () -> 1);
        var stroke = plate.getChildren().get(0);
        assertFalse(stroke.isClickable());
        assertEquals(.25f, stroke.getAlpha());
        var card = DialogWidgets.card(dialog, new RoundedRectWidget(), 10);
        assertEquals(AbstractWidget.GlassMode.RIM, card.getGlassMode());
        assertEquals(10, card.getRadius());
        var wash = new DialogWidgets.Wash(false, 10).tint(0, 1).alphas(.25, .75);
        card.addChild(wash);
        assertFalse(wash.isClickable());
        assertEquals(.25f, wash.getAlpha());
    }
}

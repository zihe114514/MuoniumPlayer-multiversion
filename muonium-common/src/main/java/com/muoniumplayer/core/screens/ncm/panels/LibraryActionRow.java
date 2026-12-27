package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** Shared feedback for navigable rows, including taps completed between two frames. */
abstract class LibraryActionRow extends PanelItemEntrance.Card {
    private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();

    @Override public boolean onMouseClicked(double x, double y, int button) {
        boolean handled = super.onMouseClicked(x, y, button);
        if (handled) feedback.click();
        return handled;
    }

    final void paintFeedback(double mouseX, double mouseY, boolean arrow) {
        boolean over = testHovered(mouseX, mouseY);
        feedback.update(over, over && com.muoniumplayer.compat.lwjgl2.Mouse.isButtonDown(0));
        double hover = feedback.hover(), press = feedback.press();
        if (hover + press == 0) return;
        fill(getX(), getY(), getWidth(), getHeight(), RADIUS_MD,
                a(mix(onSurface(), primary(), press), hover * .05 + press * .1, getAlpha()));
        if (arrow) SPlayerIcons.draw(SPlayerIcons.CHEVRON_RIGHT, getX() + getWidth() - px(28 - hover * 4 + press * 2),
                getY() + getHeight() / 2, px(18), a(onSurfaceVariant(), hover, getAlpha()));
    }

    @Override public void onViewportExit() {
        feedback.reset();
        super.onViewportExit();
    }

    @Override public void finishTransientAnimations() {
        feedback.reset();
        super.finishTransientAnimations();
    }
}

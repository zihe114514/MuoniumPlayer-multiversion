package com.muoniumplayer.core.rendering.ui.widgets;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;

import java.util.function.Supplier;

/** 字体、矢量和贴图图标共用的点击脉冲与悬停底色。图案的绘制和资源归属由子类负责。 */
abstract class InteractiveIconWidget<T extends InteractiveIconWidget<T>> extends AbstractWidget<T> {
    private static final float INK = 40f / 255f;
    private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();

    @Override
    public void resetForReuse() {
        super.resetForReuse();
        feedback.reset();
    }

    @Override
    public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
        feedback.click();
        return super.onMouseClicked(relativeX, relativeY, mouseButton);
    }

    final void renderInteractionFeedback() {
        feedback.update(isHovering());
        float opacity = getAlpha() * INK;
        drawLayer(opacity * feedback.hover());
        drawLayer(opacity * feedback.press());
    }

    private void drawLayer(float alpha) {
        if (alpha <= 0) return;
        double size = getWidth();
        roundedRect(getX(), getY() + (getHeight() - size) * .5, size, size, size * .5 - .5,
                reAlpha(getHexColor(), alpha));
    }

    final void drawFallback(CFontRenderer font, Supplier<String> glyph) {
        if (font == null || glyph == null) return;
        String text = glyph.get();
        if (text == null || text.isEmpty()) return;
        font.drawString(text, getX() + (getWidth() - font.getStringWidth(text)) * .5,
                getY() + (getHeight() - font.getFontHeight()) * .5, getHexColor());
    }
}

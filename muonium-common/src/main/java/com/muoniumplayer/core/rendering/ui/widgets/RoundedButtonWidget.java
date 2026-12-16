package com.muoniumplayer.core.rendering.ui.widgets;

import com.muoniumplayer.core.rendering.ui.control.ButtonContent;
import com.muoniumplayer.core.rendering.font.CFontRenderer;

import java.awt.Color;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** 圆角按钮。普通标题默认居中，带图标的标题在子组件绘制前按当前宽度排版。 */
public class RoundedButtonWidget extends RoundedRectWidget {

    private final LabelWidget lw;
    private Runnable layoutContent;

    /** 在分发时再次检查可用性，避免上一帧可用、点击时已经失效。 */
    public void onPrimaryClick(BooleanSupplier enabled, Runnable action) {
        setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            if (enabled == null || enabled.getAsBoolean()) action.run();
            return true;
        });
    }

    public ButtonContent arrange(Supplier<String> glyph, Supplier<String> text, CFontRenderer font,
                                 double iconSize, double gap, boolean trim) {
        ButtonContent content = new ButtonContent();
        layoutContent = () -> {
            String mark = glyph == null ? null : glyph.get();
            String caption = text == null ? null : text.get();
            double icon = mark == null || mark.isEmpty() ? 0 : iconSize;
            double width = caption == null || caption.isEmpty() ? 0 : font.getStringWidthD(caption);
            content.layout(getWidth(), icon, icon > 0 && width > 0 ? gap : 0, width,
                    trim ? 0 : Double.NEGATIVE_INFINITY);
        };
        return content;
    }

    @Override
    protected void beforeRenderChildren(double mouseX, double mouseY) {
        if (layoutContent != null) layoutContent.run();
    }

    public RoundedButtonWidget(Supplier<String> label, CFontRenderer fr) {
        lw = new LabelWidget(label, fr);

        this.addChild(lw);
        lw.setClickable(false);

        lw.setBeforeRenderCallback(() -> lw.center());

        this.setShouldOverrideMouseCursor(true);
    }

    public RoundedButtonWidget(String label, CFontRenderer fr) {
        this(() -> label, fr);
    }

    public RoundedButtonWidget setTextColor(int color) {
        lw.setColor(color);
        return this;
    }

    public RoundedButtonWidget setTextColor(Color color) {
        lw.setColor(color);
        return this;
    }

}

package com.muoniumplayer.core.rendering.ui.widgets;

import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;

import java.awt.Color;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;

/** 弹层的基础组件。宿主决定动效、层次和颜色，子层沿用父组件的透明度。 */
public final class DialogWidgets {
    private DialogWidgets() {
    }

    public static Panel dialog(AbstractWidget<?> host) {
        Panel dialog = new Panel();
        host.addChild(dialog);
        dialog.setOnClickCallback((x, y, button) -> true);
        return dialog;
    }

    public static double fit(double preferred, double available) {
        return Math.max(1, Math.min(preferred, available - 24));
    }

    public static void center(Panel dialog, double width, double height, double presentation, double travel) {
        AbstractWidget<?> host = dialog.getParent();
        dialog.setBounds(width, height);
        dialog.setAlpha((float) presentation);
        dialog.setPosition((host.getWidth() - width) * .5,
                (host.getHeight() - height) * .5 + (1 - presentation) * travel);
    }

    public static RoundedRectWidget background(Panel dialog, double radius, IntSupplier color) {
        RoundedRectWidget plate = new RoundedRectWidget();
        dialog.addChild(plate);
        plate.setClickable(false).setRadius(radius);
        plate.setGlassSheet(GlassLook.Surface.PLAYER);
        plate.setBeforeRenderCallback(() -> {
            plate.setMargin(0);
            plate.setColor(color.getAsInt());
            plate.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1f));
        });
        return plate;
    }

    public static <T extends RoundedRectWidget> T card(AbstractWidget<?> host, T card, double radius) {
        host.addChild(card);
        card.setRadius(radius);
        card.setGlassRim(GlassLook.Surface.PLAYER);
        return card;
    }

    public static void placeCard(RoundedRectWidget card, double inset, double top, double height,
                                 double slide, int rgb, float fill) {
        card.setBounds(Math.max(1, card.getParent().getWidth() - inset * 2), Math.max(1, height));
        card.setPosition(inset + slide, top);
        card.setColor(rgb);
        card.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, fill));
    }

    public static void stroke(AbstractWidget<?> host, double radius, IntSupplier color, DoubleSupplier alpha) {
        Stroke outline = new Stroke(radius);
        host.addChild(outline);
        outline.setClickable(false).setBeforeRenderCallback(() -> {
            outline.setBounds(Math.max(1, host.getWidth()), Math.max(1, host.getHeight()));
            outline.setPosition(0, 0);
            outline.setColor(color.getAsInt());
            outline.setAlpha((float) Math.max(0, Math.min(1, alpha.getAsDouble())));
        });
    }

    private static final class Stroke extends AbstractWidget<Stroke> {
        private final double radius;

        private Stroke(double radius) {
            this.radius = radius;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            if (getAlpha() <= .004f) return;
            roundedOutline(getX(), getY(), getWidth(), getHeight(), radius, 1, getColor());
        }
    }

    /** 只覆盖宿主指定的区域，透明度从两个端点分别乘入。 */
    public static final class Wash extends AbstractWidget<Wash> {
        private final boolean horizontal;
        private final double radius;
        private int from, to;
        private double fromAlpha = 1, toAlpha = 1;

        public Wash(boolean horizontal, double radius) {
            this.horizontal = horizontal;
            this.radius = radius;
            setClickable(false);
        }

        public Wash tint(int from, int to) {
            this.from = from;
            this.to = to;
            return this;
        }

        public Wash alphas(double from, double to) {
            fromAlpha = from;
            toAlpha = to;
            return this;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = getAlpha();
            if (alpha <= .004f) return;
            Color head = new Color(reAlpha(from, (float) (fromAlpha * alpha)), true);
            Color tail = new Color(reAlpha(to, (float) (toAlpha * alpha)), true);
            if (horizontal) {
                roundedRectGradientHorizontal(getX(), getY(), getWidth(), getHeight(), radius, head, tail);
            } else {
                roundedRectGradientVertical(getX(), getY(), getWidth(), getHeight(), radius, head, tail);
            }
        }
    }
}

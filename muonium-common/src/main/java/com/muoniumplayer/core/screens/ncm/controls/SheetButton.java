package com.muoniumplayer.core.screens.ncm.controls;

import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.rendering.ui.theme.UiColors;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedButtonWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** 弹层文字按钮。宿主只提供布局和动作，配色、玻璃底和交互反馈随帧更新。 */
public final class SheetButton extends RoundedButtonWidget {
    public enum Tone { NORMAL, PRIMARY, CONFIRMED, DESTRUCTIVE }

    private boolean tonal;

    /** Opt in to the listening sheet’s pill controls without changing other dialogs. */
    public void useTonalStyle() {
        tonal = true;
    }

    private Tone tone = Tone.NORMAL;
    private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();

    public SheetButton(Panel host, Supplier<String> text, CFontRenderer font, double radius, Runnable action) {
        this(host, text, font, radius, null, action);
    }

    public SheetButton(Panel host, Supplier<String> text, CFontRenderer font, double radius,
                BooleanSupplier enabled, Runnable action) {
        super(text, font);
        host.addChild(this);
        setGlassRim(GlassLook.Surface.PLAYER);
        setRadius(radius);
        onPrimaryClick(enabled, () -> {
            feedback.click();
            action.run();
        });
    }

    @Override
    public void resetForReuse() {
        super.resetForReuse();
        tonal = false;
        feedback.reset();
    }

    public void tone(Tone tone) {
        this.tone = tone;
    }

    /** 一行均分，左右各 16，列间隔 8。 */
    public void place(double y, int column, int count, double height) {
        double width = Math.max(1, (getParentWidth() - 32 - 8 * (count - 1)) / count);
        setBounds(width, height);
        setPosition(16 + column * (width + 8), y);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        feedback.update(isClickable() && isHovering());
        float hover = feedback.hover();
        boolean solid = tone == Tone.PRIMARY || tone == Tone.CONFIRMED
                || tone == Tone.DESTRUCTIVE && isHovering();
        int background = NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND);
        int fill = switch (tone) {
            case NORMAL -> UiColors.mixOpaque(background, NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER), hover);
            case PRIMARY -> UiColors.mixOpaque(NCMScreen.getColor(NCMScreen.ColorType.ACCENT),
                    NCMScreen.getColor(NCMScreen.ColorType.ACCENT_HOVER), hover);
            case CONFIRMED -> UiColors.mixOpaque(0x53C68C, 0xFFFFFF, hover * .12);
            case DESTRUCTIVE -> UiColors.mixOpaque(background, 0xF1767D, .3 + hover * .55);
        };
        int text = tone == Tone.NORMAL ? NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT) : 0xFFFFFF;
        if (tonal) {
            int primary = NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT);
            if (tone == Tone.NORMAL) {
                fill = UiColors.mixOpaque(fill, NCMScreen.getColor(NCMScreen.ColorType.ACCENT), .10 + .11 * hover);
            } else if (tone == Tone.PRIMARY) {
                text = com.muoniumplayer.core.screens.ncm.SPlayerStyle.onPrimary();
            } else {
                int tint = tone == Tone.CONFIRMED ? 0x53C68C : 0xF1767D;
                fill = UiColors.mixOpaque(background, tint, .13 + .17 * hover);
                text = UiColors.mixOpaque(primary, tint, .44);
            }
        }
        setColor(UiColors.mixOpaque(fill, tonal ? text : 0xFFFFFF, feedback.press() * .12));
        setTextColor(text);
        setFillAlpha(solid ? 1f : GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1f));
        super.onRender(mouseX, mouseY);
    }
}

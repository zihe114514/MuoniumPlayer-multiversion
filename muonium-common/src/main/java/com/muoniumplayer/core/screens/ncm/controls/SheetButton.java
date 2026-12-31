package com.muoniumplayer.core.screens.ncm.controls;

import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.control.ButtonContent;
import com.muoniumplayer.core.rendering.ui.widgets.DialogText;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.screens.ncm.NcmExpressivePalette;
import com.muoniumplayer.party.ui.ListeningGlyph;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.rendering.ui.theme.UiColors;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedButtonWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** 弹层文字按钮。宿主只提供布局和动作，配色、玻璃底和交互反馈随帧更新。 */
public final class SheetButton extends RoundedButtonWidget {
    public enum Tone { NORMAL, PRIMARY, CONFIRMED, DESTRUCTIVE, GHOST, ACCENT }

    private boolean tonal;
    private int ink;
    private boolean iconOnly;

    /** 一起听的控件共用同一条墨迹中线。空间不足先收文字，保留图标与悬停说明。 */
    public void useTonalStyle(Supplier<String> glyph, double size) {
        tonal = true;
        LabelWidget label = caption();
        ButtonContent layout = new ButtonContent();
        label.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        label.setBeforeRenderCallback(() -> {
            double width = label.getFont().getStringWidthD(label.getLabel());
            String current = glyph == null ? null : glyph.get();
            boolean hasIcon = current != null && !current.isEmpty();
            iconOnly = hasIcon && width > 0 && getWidth() < width + size + 11;
            double mark = hasIcon ? size : 0;
            layout.layout(getWidth(), mark, hasIcon && !iconOnly && width > 0 ? 5 : 0,
                    iconOnly ? 0 : width, 0);
            label.setMaxWidth(iconOnly ? 0 : layout.textLimit());
            label.setPosition(layout.textLeft(), DialogText.inkTop(label, getHeight() * .5) + feedback.press());
        });
        if (glyph != null) {
            ListeningGlyph.add(this, glyph, size, layout::iconCenter,
                    () -> getHeight() * .5 + feedback.press(), () -> ink);
            setTooltip(() -> iconOnly ? label.getLabel() : "");
        }
    }

    private Tone tone = Tone.NORMAL;
    private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();

    public SheetButton(Panel host, Supplier<String> text, CFontRenderer font, double radius, Runnable action) {
        this(host, text, font, radius, null, action);
    }

    public SheetButton(Panel host, Supplier<String> text, CFontRenderer font, double radius,
                BooleanSupplier enabled, Runnable action) {
        this((AbstractWidget<?>) host, text, font, radius, enabled, action);
    }

    public SheetButton(AbstractWidget<?> host, Supplier<String> text, CFontRenderer font, double radius,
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
        iconOnly = false;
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
            case NORMAL, GHOST, ACCENT -> UiColors.mixOpaque(background, NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER), hover);
            case PRIMARY -> UiColors.mixOpaque(NCMScreen.getColor(NCMScreen.ColorType.ACCENT),
                    NCMScreen.getColor(NCMScreen.ColorType.ACCENT_HOVER), hover);
            case CONFIRMED -> UiColors.mixOpaque(0x53C68C, 0xFFFFFF, hover * .12);
            case DESTRUCTIVE -> UiColors.mixOpaque(background, 0xF1767D, .3 + hover * .55);
        };
        int text = tone == Tone.NORMAL ? NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT) : 0xFFFFFF;
        float opacity = 1;
        if (tonal) {
            NcmExpressivePalette palette = NcmExpressivePalette.live();
            int primary = palette.text();
            int accent = palette.primary();
            solid = tone == Tone.PRIMARY;
            switch (tone) {
                case PRIMARY -> {
                    fill = UiColors.mixOpaque(accent, palette.primaryHover(), hover);
                    text = palette.onPrimary();
                }
                case NORMAL, GHOST -> {
                    fill = primary;
                    opacity = (tone == Tone.GHOST ? 0 : .065f) + hover * .085f + feedback.press() * .075f;
                    text = primary;
                }
                case ACCENT, CONFIRMED, DESTRUCTIVE -> {
                    fill = tone == Tone.ACCENT ? accent : tone == Tone.CONFIRMED ? palette.success() : palette.error();
                    opacity = .11f + .09f * hover + .06f * feedback.press();
                    text = UiColors.mixOpaque(primary, fill, .58);
                }
            }
            setRadius(getHeight() * .5);
        }
        ink = text;
        setColor(UiColors.mixOpaque(fill, tonal ? text : 0xFFFFFF, feedback.press() * .12));
        setTextColor(text);
        setFillAlpha(solid ? 1f : GlassLook.washAlpha(GlassLook.Surface.PLAYER, opacity));
        super.onRender(mouseX, mouseY);
    }
}

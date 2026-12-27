package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** Always lays out the icon, two lines and the action around the same center. */
final class LibraryEmptyView extends Panel {
    private String icon, title, detail, label;
    private Runnable action;
    private final SPlayerButton button = new SPlayerButton(null, () -> label, SPlayerButton.Variant.SECONDARY)
            .cornerLimit(px(6));

    LibraryEmptyView() {
        setClickable(false);
        button.onPrimaryClick(() -> action.run());
        addChild(button);
    }

    void configure(String symbol, String heading, String hint, String caption, Runnable click) {
        icon = symbol;
        title = heading;
        detail = hint;
        label = caption;
        action = click;
    }

    @Override public void onRender(double mouseX, double mouseY) {
        double cx = getX() + getWidth() / 2;
        double cy = getY() + getHeight() / 2;
        double space = Math.min(1, getHeight() / px(184));
        float alpha = getAlpha();
        boolean compact = space < .68;
        if (!compact) SPlayerIcons.draw(icon, cx, cy - px(51) * space, px(48) * space,
                a(onSurfaceVariant(), .25, alpha));
        textCentered(textBase(false), title, getX(), cy - px(compact ? 23 : 1), getWidth(),
                a(onSurfaceVariant(), .82, alpha));
        if (!compact) textCentered(textSm(false), detail, getX(), cy + px(22) * space, getWidth(),
                a(onSurfaceVariant(), .56, alpha));
        double width = Math.min(getWidth(), Math.max(px(106), button.preferredWidth(px(36))));
        button.setBounds((getWidth() - width) / 2, getHeight() / 2 + (compact ? 0 : px(44) * space), width, px(36));
    }
}

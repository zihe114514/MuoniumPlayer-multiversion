package com.muoniumplayer.core.screens.ncm;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.update.Announcement;
import com.muoniumplayer.core.update.AnnouncementChecker;
import com.muoniumplayer.core.update.AnnouncementImageCache;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.other.BrowserUtils;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaShapes;
import io.github.humbleui.types.Rect;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** Home owns the optional artwork. The update dialog uses a compact text-only row. */
public final class LoaderPromotionCard extends Panel {
    private final boolean home;
    private final AnnouncementButton action, close;
    private Announcement card;
    private AnnouncementImageCache images;
    private boolean ready;
    private long copiedUntil;

    public LoaderPromotionCard(boolean home) {
        this.home = home;
        setHidden(true);
        action = new AnnouncementButton(this, NcmExpressive::labelFont, AnnouncementButton.Style.LINK,
                SPlayerIcons.LINK, this::caption, this::open);
        close = home ? new AnnouncementButton(this, NcmExpressive::labelFont, AnnouncementButton.Style.CLOSE,
                SPlayerIcons.CLOSE, () -> "", () -> {
                    if (card != null) AnnouncementChecker.dismissPromotion(card);
                }) : null;
    }

    private String caption() {
        if (frameNanos() < copiedUntil) return "已复制";
        return card == null || card.linkText().isEmpty() ? "了解更多" : card.linkText();
    }

    private void open() {
        if (card == null || card != AnnouncementChecker.loaderPromotion(home)
                || !AnnouncementChecker.isLinkAllowed(card.link())) return;
        if (!BrowserUtils.open(card.link())) {
            KeyboardUtils.setClipboardString(card.link());
            copiedUntil = frameNanos() + 2_000_000_000L;
        }
    }

    public void release() {
        if (images != null) images.close();
        images = null;
        ready = false;
        card = null;
    }

    public double place(double x, double y, double width, double heightBudget) {
        Announcement next = hasGameUi() && width >= 265 && heightBudget >= (home ? 205 : 360)
                ? AnnouncementChecker.loaderPromotion(home) : null;
        boolean changed = next != card;
        if (changed) {
            release();
            card = next;
            copiedUntil = 0;
            if (home && card != null && width >= 480 && !card.image().isEmpty()) {
                images = new AnnouncementImageCache();
                images.request(card.image());
            }
        }
        if (images != null && !ready && images.state(card.image()) == AnnouncementImageCache.State.READY) {
            ready = true;
            changed = true;
        }
        if (home && changed) NCMScreen.getInstance().invalidateTransitionContent();
        setHidden(card == null);
        if (card == null) return 0;
        double height = home ? 72 : 44;
        setBounds(x, y, width, height);
        double button = width < 345 ? 40 : 116;
        action.place(frameNanos(), width - button - (home ? 50 : 6), (height - 34) / 2, button, 34);
        if (home) close.place(frameNanos(), width - 40, (height - 30) / 2, 30, 30);
        return height + 8;
    }

    @Override public void onRender(double mx, double my) {
        if (card == null) return;
        var p = NcmExpressivePalette.live();
        double x = getX(), y = getY(), w = getWidth(), h = getHeight();
        float alpha = getAlpha();
        SkijaShapes.roundedRectGradient(x, y, w, h, 14, a(mix(p.container(), p.primary(), .17), .96, alpha),
                a(p.container(), .92, alpha), true);
        stroke(x, y, w, h, 14, 1, a(p.primary(), .18, alpha));
        double left = 14;
        if (ready && w >= 480) {
            images.draw(card.image(), SkijaGfx.canvas(), Rect.makeXYWH((float)x + 10, (float)y + 10,
                    84, 52), 9, false, alpha);
            left = 106;
        }
        double limit = action.getRelativeX() - left - 8;
        boolean two = home && !card.body().isEmpty();
        var title = NcmExpressive.labelFont();
        var body = NcmExpressive.captionFont();
        if (title != null) text(title, card.title(), x + left, y + (two ? 24 : h / 2), limit, a(p.text(), 1, alpha));
        if (two && body != null) text(body, card.body(), x + left, y + 48, limit, a(p.muted(), 1, alpha));
    }
}

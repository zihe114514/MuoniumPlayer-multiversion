package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;

/**
 * Distributed SPlayer content-area container matching SPlayer-Next's
 * {@code <Transition name="fade" mode="out-in" :duration="150">}.
 *
 * <p>Page headers (title, subtitle, cover, tabs, search box, action buttons) live as
 * persistent siblings outside this slot and never unmount or re-animate when data arrives.
 * Only the content host and {@link PanelStateWidget} live inside this slot and swap via pure
 * 150ms opacity {@code out-in} transitions.</p>
 */
public final class SPlayerContentSlot extends Panel {

    private static final double FADE_MILLIS = 150.0;
    private static final double MAX_FRAME_MILLIS = 64.0;

    enum Mode {
        STATE,
        CONTENT_LEAVING,
        CONTENT_ENTERING,
        CONTENT_VISIBLE
    }

    private final class ContentHostPanel extends Panel {
        boolean allowsInput() {
            return SPlayerContentSlot.this.mode == Mode.CONTENT_VISIBLE
                    || SPlayerContentSlot.this.mode == Mode.CONTENT_ENTERING;
        }

        @Override
        protected boolean shouldClickChildren(double mouseX, double mouseY) {
            return this.allowsInput();
        }
    }

    private final ContentHostPanel contentHost = new ContentHostPanel();
    private final PanelStateWidget stateWidget = new PanelStateWidget();

    private Mode mode = Mode.STATE;
    private float contentAlpha = 0f;
    private double fadeT = 1.0;
    private float fadeFromAlpha = 1f;
    private long lastNanos;
    private Runnable pendingSwap;

    public SPlayerContentSlot() {
        this.setClickable(false);
        this.contentHost.setClickable(false);
        this.contentHost.setAlpha(0f);
        this.contentHost.setHidden(true);
        this.stateWidget.setClickable(false);
        this.addChild(this.contentHost);
        this.addChild(this.stateWidget);
    }

    public Panel contentHost() {
        return this.contentHost;
    }

    public PanelStateWidget stateWidget() {
        return this.stateWidget;
    }

    public boolean isLoading() {
        return this.stateWidget.isLoading();
    }

    public boolean isTransitionRunning() {
        return this.mode == Mode.CONTENT_LEAVING || this.mode == Mode.CONTENT_ENTERING
                || this.stateWidget.isVisible();
    }

    /** Transition into loading spinner; fades visible content out cleanly before showing state. */
    public void showLoading(String label) {
        this.showStateAction(() -> this.stateWidget.loading(label));
    }

    public void showEmpty(String icon, String message) {
        this.showStateAction(() -> this.stateWidget.empty(icon, message));
    }

    public void showError(String detail, Runnable retry) {
        this.showStateAction(() -> this.stateWidget.error(detail, retry));
    }

    public void showEmptyOrFailed(String icon, boolean failed, String detail, String emptyMessage, Runnable retry) {
        this.showStateAction(() -> this.stateWidget.emptyOrFailed(icon, failed, detail, emptyMessage, retry));
    }

    public void showSearchLoading() {
        this.showStateAction(this.stateWidget::searchLoading);
    }

    public void showSearchEmpty() {
        this.showStateAction(this.stateWidget::searchEmpty);
    }

    public void showSearchError(String detail, Runnable retry) {
        this.showStateAction(() -> this.stateWidget.searchError(detail, retry));
    }

    /**
     * Transition out of state (or finish pending content leave) and fade {@code contentHost} in
     * once any outgoing state overlay has completely faded out ({@code mode="out-in"}).
     */
    public void showContent() {
        this.pendingSwap = null;
        this.stateWidget.clear();
        if (this.mode == Mode.CONTENT_VISIBLE || this.mode == Mode.CONTENT_ENTERING) {
            return;
        }
        if (this.mode == Mode.CONTENT_LEAVING && this.contentAlpha > .02f) {
            this.fadeFromAlpha = this.contentAlpha;
            this.mode = Mode.CONTENT_ENTERING;
            this.fadeT = 0.0;
            this.contentHost.setHidden(false);
            this.contentHost.setClickable(false);
            return;
        }
        this.mode = Mode.CONTENT_ENTERING;
        this.fadeFromAlpha = 0f;
        this.contentAlpha = 0f;
        this.fadeT = this.stateWidget.isVisible() ? -1.0 : 0.0;
        this.contentHost.setAlpha(0f);
        this.contentHost.setHidden(this.stateWidget.isVisible());
    }

    /**
     * Swap the contents inside {@link #contentHost()} (e.g. tab/filter change) using an
     * {@code out-in} 150ms fade so rebuilt items never pop abruptly.
     */
    public void swapContent(Runnable rebuild) {
        if (this.mode == Mode.STATE && !this.stateWidget.isVisible()) {
            if (rebuild != null) rebuild.run();
            this.showContent();
            return;
        }
        this.stateWidget.clear();
        if ((this.mode == Mode.CONTENT_VISIBLE || this.mode == Mode.CONTENT_ENTERING
                || this.mode == Mode.CONTENT_LEAVING) && this.contentAlpha > .02f) {
            this.pendingSwap = () -> {
                if (rebuild != null) rebuild.run();
                this.showContent();
            };
            this.beginLeave();
            return;
        }
        if (rebuild != null) rebuild.run();
        this.showContent();
    }

    /** Immediately jump to content visible without waiting (used for initial cached restore). */
    public void snapToContent() {
        this.pendingSwap = null;
        this.stateWidget.clear();
        this.mode = Mode.CONTENT_VISIBLE;
        this.contentAlpha = 1f;
        this.fadeT = 1.0;
        this.contentHost.setAlpha(1f);
        this.contentHost.setHidden(false);
        this.contentHost.setClickable(false);
    }

    /** 请求提前完成或连续切换时只替换回调，正在淡出的那一帧不应重新计时。 */
    private void beginLeave() {
        if (this.mode == Mode.CONTENT_LEAVING) return;
        this.mode = Mode.CONTENT_LEAVING;
        this.fadeFromAlpha = this.contentAlpha;
        this.fadeT = 0.0;
    }

    private void showStateAction(Runnable action) {
        if (this.mode == Mode.CONTENT_VISIBLE || this.mode == Mode.CONTENT_ENTERING
                || this.mode == Mode.CONTENT_LEAVING) {
            if (this.contentAlpha > .02f) {
                this.pendingSwap = () -> {
                    this.mode = Mode.STATE;
                    this.contentAlpha = 0f;
                    this.contentHost.setAlpha(0f);
                    this.contentHost.setHidden(true);
                    action.run();
                };
                this.beginLeave();
                return;
            }
        }
        this.pendingSwap = null;
        this.mode = Mode.STATE;
        this.contentAlpha = 0f;
        this.contentHost.setAlpha(0f);
        this.contentHost.setHidden(true);
        action.run();
    }

    @Override
    public SPlayerContentSlot setBounds(double x, double y, double width, double height) {
        super.setBounds(x, y, width, height);
        this.layoutChildren();
        return this;
    }

    @Override
    public SPlayerContentSlot setBounds(double width, double height) {
        super.setBounds(width, height);
        this.layoutChildren();
        return this;
    }

    private void layoutChildren() {
        double width = Math.max(1.0, this.getWidth());
        double height = Math.max(1.0, this.getHeight());
        this.contentHost.setBounds(0, 0, width, height);
        this.stateWidget.setBounds(0, 0, width, height);
    }

    /** Deterministic frame step usable both in rendering and headless tests. */
    void stepClock(double frameMillis) {
        if (this.mode == Mode.CONTENT_LEAVING) {
            this.fadeT = Math.min(1.0, this.fadeT + frameMillis / FADE_MILLIS);
            this.contentAlpha = Math.max(0f, (float) (this.fadeFromAlpha * (1.0 - this.fadeT)));
            this.contentHost.setAlpha(this.contentAlpha);
            if (this.fadeT >= 1.0 || this.contentAlpha <= .004f) {
                this.contentAlpha = 0f;
                this.contentHost.setAlpha(0f);
                this.contentHost.setHidden(true);
                Runnable next = this.pendingSwap;
                this.pendingSwap = null;
                if (next != null) {
                    next.run();
                } else {
                    this.mode = Mode.STATE;
                }
            }
            return;
        }
        if (this.mode == Mode.CONTENT_ENTERING) {
            if (this.fadeT < 0.0) {
                this.contentHost.setAlpha(0f);
                this.contentHost.setHidden(true);
                if (!this.stateWidget.isVisible()) {
                    this.fadeT = 0.0;
                    this.contentHost.setHidden(false);
                } else {
                    return;
                }
            }
            this.fadeT = Math.min(1.0, this.fadeT + frameMillis / FADE_MILLIS);
            this.contentAlpha = Math.min(1f, (float) (this.fadeFromAlpha + (1.0 - this.fadeFromAlpha) * this.fadeT));
            this.contentHost.setAlpha(this.contentAlpha);
            this.contentHost.setHidden(false);
            if (this.fadeT >= 1.0) {
                this.contentAlpha = 1f;
                this.contentHost.setAlpha(1f);
                this.mode = Mode.CONTENT_VISIBLE;
            }
        }
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        this.layoutChildren();
        this.stepClock(this.advanceMillis());
        super.onRender(mouseX, mouseY);
    }

    @Override
    protected void beforeRenderChildren(double mouseX, double mouseY) {
        this.layoutChildren();
        super.beforeRenderChildren(mouseX, mouseY);
    }

    private double advanceMillis() {
        long now = com.muoniumplayer.core.screens.ncm.SPlayerStyle.frameNanos();
        long previous = this.lastNanos;
        this.lastNanos = now;
        if (previous == 0L) return 0.0;
        return Math.min(MAX_FRAME_MILLIS, Math.max(0.0, (now - previous) / 1_000_000.0));
    }

    Mode mode() {
        return this.mode;
    }

    float contentAlpha() {
        return this.contentAlpha;
    }

    boolean isContentClickAllowed() {
        return this.contentHost.allowsInput();
    }
}

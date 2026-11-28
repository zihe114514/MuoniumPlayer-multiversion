package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.render.skija.SkijaGfx;

/**
 * 参考 SPlayer 的 {@code SDialog} 样式的对话框外壳：遮罩、居中面板、进出场动画、点遮罩关闭。
 */
abstract class SPlayerDialog extends NCMPanel {

    /** 弹窗从 {@code scale(0.96)} 展开：参考 SPlayer 的 {@code dialog-in}。 */
    private static final double START_SCALE = .96;
    /** 遮罩不透明度：参考 SPlayer 的 {@code bg-black/40}。 */
    private static final double SCRIM_ALPHA = .40;
    private static final double MAX_HEIGHT_RATIO = .85;
    private static final double MARGIN = 16.0;

    private SPlayerSettingsMotion.Tween dialog = new SPlayerSettingsMotion.Tween(
            0, SPlayerSettingsMotion.DIALOG_IN_MS, SPlayerSettingsMotion.EXPO);
    private SPlayerSettingsMotion.Tween scrim = new SPlayerSettingsMotion.Tween(
            0, SPlayerSettingsMotion.OVERLAY_IN_MS, SPlayerSettingsMotion.EASE_OUT);

    private final double designWidth;
    private double externalAlpha = 1.0;
    private boolean closing;
    private double dialogX, dialogY, dialogWidth, dialogHeight;
    private double dialogScale = START_SCALE;

    private float dialogAlpha;

    protected SPlayerDialog(double designWidthCss) {
        this.designWidth = designWidthCss;
    }

    /** 参考 SPlayer 的 {@code px-5}。 */
    protected static final double INSET = SPlayerStyle.px(20);

    @Override
    public SPlayerDialog setAlpha(float alpha) {
        this.externalAlpha = Math.max(0.0, Math.min(1.0, alpha));
        super.setAlpha(1.0f);
        return this;
    }

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.setTransformations(() -> {
            if (this.dialogScale >= .9995 || this.dialogWidth <= 0.0 || this.dialogHeight <= 0.0) return;
            double cx = this.getX() + this.dialogX + this.dialogWidth * .5;
            double cy = this.getY() + this.dialogY + this.dialogHeight * .5;
            SkijaGfx.translate(cx, cy);
            SkijaGfx.scale(this.dialogScale, this.dialogScale);
            SkijaGfx.translate(-cx, -cy);
        });
        build();
    }

    protected abstract void build();

    protected abstract void renderDialog(long now, float alpha);

    /** 关闭对话框：点遮罩、ESC、右上角叉都走这里。 */
    public void requestClose() {
        if (this.closing) return;
        this.dialog = new SPlayerSettingsMotion.Tween(this.dialog.value(),
                SPlayerSettingsMotion.DIALOG_OUT_MS, SPlayerSettingsMotion.EASE_IN);
        this.scrim = new SPlayerSettingsMotion.Tween(this.scrim.value(),
                SPlayerSettingsMotion.OVERLAY_OUT_MS, SPlayerSettingsMotion.EASE_IN);
        this.closing = true;
        onCloseRequested();
    }

    /** 退场开始时的一次性收尾。 */
    protected void onCloseRequested() {
    }

    /**
     * 宿主（播放器界面）整个被关掉：没有退场动画可播了，但「关闭前该结算的东西」照常结算。
     *
     * <p>与 {@link #requestClose()} 走同一个 {@link #onCloseRequested()}，所以拖动中的本地值
     * 不会因为换了一种关法就被丢掉。调用方随后就把这一层摘除，不再渲染它。</p>
     */
    public void onHostClosed() {
        onCloseRequested();
        this.closing = true;
    }

    @Override
    protected boolean isDismissing() {
        return this.closing;
    }

    public boolean shouldClose() {
        return this.closing && this.dialog.value() <= 0.0 && this.scrim.value() <= 0.0;
    }

    protected double dialogX() {
        return this.dialogX;
    }

    protected double dialogY() {
        return this.dialogY;
    }

    protected double dialogWidth() {
        return this.dialogWidth;
    }

    protected double dialogHeight() {
        return this.dialogHeight;
    }

    protected float dialogAlpha() {
        return this.dialogAlpha;
    }

    protected double resolveWidth() {
        return Math.min(SPlayerStyle.px(this.designWidth),
                Math.max(1.0, this.getWidth() - SPlayerStyle.px(MARGIN) * 2));
    }

    protected double maxHeight() {
        return Math.max(1.0, Math.min(this.getHeight() * MAX_HEIGHT_RATIO,
                this.getHeight() - SPlayerStyle.px(MARGIN) * 2));
    }

    @Override
    public void onMouseClickReceived(double mouseX, double mouseY, int mouseButton) {
        if (this.closing) return;
        if (!insideDialog(mouseX, mouseY)) {
            if (mouseButton == 0) this.requestClose();
            return;
        }
        super.onMouseClickReceived(mouseX, mouseY, mouseButton);
    }

    protected boolean insideDialog(double hostX, double hostY) {
        return hostX >= this.dialogX && hostX <= this.dialogX + this.dialogWidth
                && hostY >= this.dialogY && hostY <= this.dialogY + this.dialogHeight;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        long now = SPlayerSettingsMotion.now();
        double shown = this.closing ? 0.0 : 1.0;
        double dialog = this.dialog.update(shown, now);
        double scrim = this.scrim.update(shown, now);
        this.dialogAlpha = (float) (this.externalAlpha * dialog);
        float scrimAlpha = (float) (this.externalAlpha * scrim);
        this.dialogScale = START_SCALE + (1.0 - START_SCALE) * dialog;
        if (this.dialogAlpha <= .003f && scrimAlpha <= .003f) return;

        double hostX = this.getX();
        double hostY = this.getY();
        double width = this.getWidth();
        double height = this.getHeight();

        this.dialogWidth = this.resolveWidth();
        this.dialogHeight = Math.min(this.maxHeight(), Math.max(1.0, measureHeight()));
        this.dialogX = (width - this.dialogWidth) * .5;
        this.dialogY = Math.max(0.0, (height - this.dialogHeight) * .5);

        SPlayerStyle.fill(hostX, hostY, width, height, 0, SPlayerStyle.a(0x000000, SCRIM_ALPHA, scrimAlpha));

        float alpha = this.dialogAlpha;
        if (alpha <= .003f) return;
        NcmExpressivePalette palette = NcmExpressivePalette.live();
        double left = hostX + this.dialogX;
        double top = hostY + this.dialogY;

        SPlayerStyle.shadowLg(left, top, this.dialogWidth, this.dialogHeight,
                SPlayerStyle.px(12), alpha);
        SPlayerStyle.fill(left, top, this.dialogWidth, this.dialogHeight, SPlayerStyle.px(12),
                SPlayerStyle.a(palette.container(), 1.0, alpha));
        SPlayerStyle.stroke(left, top, this.dialogWidth, this.dialogHeight, SPlayerStyle.px(12),
                SPlayerStyle.px(1), SPlayerStyle.a(palette.outline(), .30, alpha));

        // 内容一律用宿主相对坐标（dialogX()/dialogY()）书写，绘制前把画布平移到宿主原点。
        // SPlayerStyle 走的是屏幕绝对坐标，不平移的话内容会整体偏移一个宿主原点——容器在
        // hostX+dialogX、内容却在 dialogX，「标题压着容器左沿」就是这个缝。
        SkijaGfx.translate(hostX, hostY);
        renderDialog(now, alpha);
        SkijaGfx.translate(-hostX, -hostY);
    }

    protected abstract double measureHeight();

    /** 右上角的叉：参考 SPlayer 的 {@code SButton circle ghost small}。 */
    protected CloseButton closeIcon(Runnable action) {
        CloseButton button = new CloseButton(action);
        this.addChild(button);
        return button;
    }

    protected final class CloseButton extends Panel {
        private final SPlayerSettingsMotion.Tween hover =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.HOVER_MS, SPlayerSettingsMotion.EASE_OUT);
        private final Runnable action;

        CloseButton(Runnable action) {
            this.action = action;
            setClickable(true).setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                action.run();
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double size = SPlayerStyle.px(32);
            setPosition(SPlayerDialog.this.dialogX + SPlayerDialog.this.dialogWidth - SPlayerStyle.px(12) - size,
                    SPlayerDialog.this.dialogY + SPlayerStyle.px(12));
            setBounds(size, size);
            float alpha = SPlayerDialog.this.dialogAlpha;
            double h = hover.update(isHovering() ? 1 : 0, SPlayerSettingsMotion.now());
            if (h > .003) {
                SPlayerStyle.fill(getX(), getY(), size, size, size * .5,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .08 * h, alpha));
            }
            SPlayerIcons.draw(SPlayerIcons.CLOSE, getX() + size * .5, getY() + size * .5, SPlayerStyle.px(16),
                    SPlayerStyle.a(NcmExpressivePalette.live().muted(), .85 + .15 * h, alpha));
        }
    }
}

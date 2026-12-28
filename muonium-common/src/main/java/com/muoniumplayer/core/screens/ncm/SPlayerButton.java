package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.control.ButtonContent;
import com.muoniumplayer.core.rendering.ui.control.NotificationBadge;
import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.interfaces.SharedRenderingConstants;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.screens.ncm.panels.PanelLoadingWidget;
import com.muoniumplayer.core.screens.ncm.panels.IconGesture;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.RRect;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * SPlayer 的 {@code SButton}：圆形图标按钮与圆角胶囊按钮两种形态，四种外观变体。
 *
 * <ul>
 *   <li>{@link Variant#GHOST}：无底，悬停 {@code bg-on-surface/8}（播放栏图标、侧栏小按钮）。</li>
 *   <li>{@link Variant#TERTIARY}：{@code bg-on-surface/5}，悬停 /10（顶栏后退/前进、设置）。</li>
 *   <li>{@link Variant#SECONDARY}：{@code bg-primary/16}，悬停 /22（播放键、「添加到队列」）。</li>
 *   <li>{@link Variant#PRIMARY}：实心主色，文字 onPrimary（「立即播放」）。</li>
 * </ul>
 *
 * <p>交互细节与 {@code SButton} 对齐：按下时整枚按钮轻微缩小（{@code active:scale-*}），
 * 可选的 {@code v-ripple} 涟漪从按压点铺开；{@link #iconSwap} 是 {@code SIconSwap}
 * （0.3s 透明度 + 缩放交叉交换两枚图标）；{@link #loading} 是 {@code SLoading}
 * （禁用点击，图标换成旋转的圆弧）。时长都按「界面切换动画速度」倍率折算，与面板转场同一档。</p>
 *
 * <p>宽高由调用方每帧给出；圆形按钮传相同宽高即可。整枚按钮在 Skija 画布上直接绘制。</p>
 */
public class SPlayerButton extends AbstractWidget<SPlayerButton> implements SharedRenderingConstants {

    public enum Variant { GHOST, TERTIARY, SECONDARY, PRIMARY }

    /** {@code SIconSwap} 的基准时长（0.3s）。 */
    private static final double ICON_SWAP_MS = 300.0;
    /** 隐藏的那一枚图标缩到多大（{@code .s-icon-swap-hidden}）。 */
    private static final double ICON_SWAP_HIDDEN_SCALE = .25;
    /** {@code v-ripple}：铺开 0.8s、抬起后淡出 0.6s，都是 {@code cubic-bezier(0.2, 0, 0, 1)}。 */
    private static final double RIPPLE_GROW_MS = 800.0;
    private static final double RIPPLE_FADE_MS = 600.0;
    private static final double RIPPLE_OPACITY = .2;

    private final ButtonContent content = new ButtonContent();
    private final Supplier<String> icon;
    private final Supplier<String> label;
    private Variant variant;
    private CFontRenderer font = SPlayerStyle.textSm(false);
    private double iconSize = SPlayerStyle.px(20);
    private double cornerLimit = Double.POSITIVE_INFINITY;
    private boolean primaryTint;
    private double travelX, travelY;
    private float tilt;

    private BooleanSupplier active = () -> false;
    private BooleanSupplier disabled = () -> false;
    private BooleanSupplier badge = () -> false;
    private Supplier<Boolean> solidIcon = () -> false;
    /** {@code SIconSwap} 的 on 槽；为 null 时按钮只有一枚图标。 */
    private Supplier<String> iconOn;
    private BooleanSupplier iconSwapActive = () -> false;
    private BooleanSupplier loading = () -> false;
    private final ActionFeedback feedback = new ActionFeedback();
    /** 图标交换进度：0 = 完全 off，1 = 完全 on。 */
    private double swap;
    private double swapFrom;
    private long swapStartedAt;
    private double swapTarget;
    private float activeLevel = -1f;
    private float disabledLevel = -1f;
    private float badgeLevel = -1f;
    private float solidLevel = -1f;
    private final IconGesture activation = new IconGesture();
    private final IconTransition changingIcon = new IconTransition();

    /** 只给播放器首开的离屏准备使用。不推进悬停、涟漪和图标交换。 */
    public void prepareIcon() {
        int tint = SPlayerStyle.a(active.getAsBoolean() ? SPlayerStyle.primary() : SPlayerStyle.onSurface(), 1);
        String name = icon.get();
        if (name != null) SPlayerIcons.drawWithFallback(name, 16, 16, iconSize, tint, false);
        String alternate = iconOn == null ? null : iconOn.get();
        if (alternate != null) SPlayerIcons.drawWithFallback(alternate, 16, 16, iconSize, tint, false);
    }

    public boolean hasPointerFeedback() {
        return isHovering() || feedback.hover() != 0f || feedback.moving() || activation.moving() || rippleVisible;
    }

    /** Validate the neutral icon. A moving hover is redrawn with its original hit/tooltip callbacks. */
    public boolean stableIcon(PlayerBarCache part) {
        part.watch(this, feedback.hover() != 0f || activation.moving());
        return !hasTransformations() && !rippleVisible && !feedback.moving()
                && !loading.getAsBoolean() && activeLevel == (active.getAsBoolean() ? 1f : 0f)
                && disabledLevel == (disabled.getAsBoolean() ? 1f : 0f)
                && badgeLevel == (badge.getAsBoolean() ? 1f : 0f)
                && solidLevel == (Boolean.TRUE.equals(solidIcon.get()) ? 1f : 0f)
                && (iconOn == null ? changingIcon.stable(icon.get())
                        : swap == (iconSwapActive.getAsBoolean() ? 1.0 : 0.0));
    }

    // 首次显示直接采用当前状态。反向时从最后绘制的位置接续。
    private static float stateLevel(float previous, boolean enabled) {
        float target = enabled ? 1f : 0f;
        return previous < 0 ? target : SPlayerStyle.approach(previous, target);
    }
    private boolean rippleVisible;
    private boolean rippleFading;
    private double rippleX;
    private double rippleY;
    private long rippleStartedAt;
    private long rippleFadedAt;

    public SPlayerButton(Supplier<String> icon, Supplier<String> label, Variant variant) {
        this.icon = icon == null ? () -> null : icon;
        this.label = label == null ? () -> null : label;
        this.variant = variant;
        useClickBounds();
        this.setShouldOverrideMouseCursor(true);
    }

    /** 只有图标在圆底内移动，徽标、点击范围和涟漪中心不跟着偏移。 */
    public SPlayerButton iconMotion(double dx, double dy, float degrees) {
        travelX = SPlayerStyle.px(dx);
        travelY = SPlayerStyle.px(dy);
        tilt = degrees;
        return this;
    }

    /** 圆形图标按钮。 */
    public static SPlayerButton icon(String icon, Variant variant) {
        return new SPlayerButton(() -> icon, null, variant);
    }

    public static SPlayerButton icon(Supplier<String> icon, Variant variant) {
        return new SPlayerButton(icon, null, variant);
    }

    /** 带文字的胶囊按钮。 */
    public static SPlayerButton pill(String icon, String label, Variant variant) {
        return new SPlayerButton(() -> icon, () -> label, variant);
    }

    /** Keep the same press transform and ripple clip for rectangular page actions. */
    public SPlayerButton cornerLimit(double radius) {
        cornerLimit = Math.max(0, radius);
        return this;
    }

    public SPlayerButton font(CFontRenderer font) {
        this.font = font;
        return this;
    }

    public SPlayerButton iconSize(double iconSize) {
        this.iconSize = iconSize;
        return this;
    }

    /** 图标/文字走主色（SButton 的 {@code type="primary"}），而不是 onSurface。 */
    public SPlayerButton primaryTint(boolean primaryTint) {
        this.primaryTint = primaryTint;
        return this;
    }

    /** 激活态（如队列已展开）：GHOST 变体按 tertiary 的底色画。 */
    public SPlayerButton active(BooleanSupplier active) {
        this.active = active;
        return this;
    }

    public SPlayerButton disabled(BooleanSupplier disabled) {
        this.disabled = disabled;
        return this;
    }

    /** 右上角未读小圆点。 */
    public SPlayerButton badge(BooleanSupplier badge) {
        this.badge = badge;
        return this;
    }

    public SPlayerButton solidIcon(Supplier<Boolean> solidIcon) {
        this.solidIcon = solidIcon;
        return this;
    }

    /**
     * {@code SIconSwap}：{@code active} 为真时显示 {@code on}，否则显示构造时传入的那一枚。
     * 两枚图标按 {@code cubic-bezier(0.2, 0, 0, 1)} 交叉淡入淡出，隐藏的那一枚缩到 0.25。
     */
    public SPlayerButton iconSwap(String on, BooleanSupplier active) {
        return this.iconSwap(() -> on, active);
    }

    public SPlayerButton iconSwap(Supplier<String> on, BooleanSupplier active) {
        this.iconOn = on;
        this.iconSwapActive = active == null ? () -> false : active;
        return this;
    }

    /** {@code loading}：禁用点击，图标换成旋转的 {@code SLoading} 圆弧。 */
    public SPlayerButton loading(BooleanSupplier loading) {
        this.loading = loading == null ? () -> false : loading;
        return this;
    }

    /** 图标交换的当前进度：0 为 off、1 为 on。给探针测试读，不参与布局。 */
    public double swapProgressForTest() {
        return this.swap;
    }

    public SPlayerButton variant(Variant variant) {
        this.variant = variant;
        return this;
    }

    /** 胶囊按钮按内容需要的宽度（{@code px-4} 内边距、图标与文字 {@code gap-1.5}）。 */
    public double preferredWidth(double height) {
        String text = this.label.get();
        String glyph = this.icon.get();
        if (text == null || text.isEmpty()) return height;
        double width = SPlayerStyle.px(16) * 2 + this.font.getStringWidthD(text);
        if (glyph != null) width += this.iconSize + SPlayerStyle.px(6);
        return width;
    }

    @Override
    public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
        if (disabled.getAsBoolean() || loading.getAsBoolean()) return false;
        boolean handled = super.onMouseClicked(relativeX, relativeY, mouseButton);
        if (handled && (mouseButton == 0 || mouseButton == 1)) {
            // A complete click (or touch tap) may arrive between two polls.
            feedback.click();
            activation.fire();
            advanceRipple(true, getX() + relativeX, getY() + relativeY, SPlayerStyle.frameNanos());
        }
        return handled;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        long frameNow = SPlayerStyle.frameNanos();
        boolean isLoading = this.loading.getAsBoolean();
        boolean off = this.disabled.getAsBoolean();
        boolean disabledNow = off || isLoading;
        this.setClickable(!disabledNow);
        boolean hovered = testHovered(mouseX, mouseY);
        boolean pressed = hovered && !disabledNow
                && com.muoniumplayer.compat.lwjgl2.Mouse.isButtonDown(0);
        feedback.update(hovered && !disabledNow, pressed, frameNow);
        activeLevel = stateLevel(activeLevel, this.active.getAsBoolean());
        disabledLevel = stateLevel(disabledLevel, disabledNow);
        badgeLevel = stateLevel(badgeLevel, this.badge.getAsBoolean());
        solidLevel = stateLevel(solidLevel, Boolean.TRUE.equals(this.solidIcon.get()));
        // 圆钮可整体浮起，长胶囊只轻微收紧，避免左右两端碰到相邻按钮。
        float pressScale = getWidth() <= getHeight() * 1.2 ? feedback.scale()
                : 1f - .04f * feedback.press() + .014f * feedback.rebound();
        boolean wasPlaying = swapTarget == 1;
        this.advanceIconSwap(frameNow);
        if (iconOn != null && wasPlaying != (swapTarget == 1) && !activation.moving()) activation.fire();
        if (activation.moving()) activation.advance(frameNow, SheetClock.speed());
        this.advanceRipple(pressed, mouseX, mouseY, frameNow);
        float alpha = this.getAlpha() * (1f - .6f * disabledLevel);
        double x = this.getX();
        double y = this.getY();
        double width = this.getWidth();
        double height = this.getHeight();
        double radius = Math.min(height * .5, cornerLimit);
        double centerX = x + width * .5;
        double centerY = y + height * .5;

        // {@code active:scale-*}：底、图标、涟漪一起绕中心缩小，整枚按钮才像被按下去。
        boolean scaled = Math.abs(pressScale - 1f) > .001f;
        if (scaled) {
            api.getGLStateManager().pushMatrix();
            api.getGLStateManager().translate(centerX, centerY, 0);
            api.getGLStateManager().scale(pressScale, pressScale, 1);
            api.getGLStateManager().translate(-centerX, -centerY, 0);
        }
        try {
            this.paint(frameNow, centerX, centerY, x, y, width, height, radius, alpha, isLoading);
        } finally {
            if (scaled) api.getGLStateManager().popMatrix();
        }
    }

    private void paint(long frameNow, double centerX, double centerY, double x, double y, double width,
                       double height, double radius, float alpha, boolean isLoading) {
        int onSurface = SPlayerStyle.onSurface();
        int primary = SPlayerStyle.primary();
        int ink = this.primaryTint ? primary : onSurface;
        float hover = feedback.hover(), press = feedback.press();
        switch (this.variant) {
            case GHOST: {
                double base = activeLevel * (this.primaryTint ? .10 : .08);
                double level = base + .08 * hover + .06 * press;
                SPlayerStyle.fill(x, y, width, height, radius,
                        SPlayerStyle.a(this.primaryTint ? primary : onSurface, level, alpha));
                break;
            }
            case TERTIARY: {
                double level = .05 + .05 * hover + .06 * press + .07 * activeLevel;
                if (activeLevel > 0) ink = SPlayerStyle.mix(ink, primary, activeLevel);
                SPlayerStyle.fill(x, y, width, height, radius,
                        SPlayerStyle.a(this.primaryTint ? primary : onSurface,
                                this.primaryTint ? level + .03 : level, alpha));
                break;
            }
            case SECONDARY: {
                double level = .16 + .06 * hover + .06 * press;
                SPlayerStyle.fill(x, y, width, height, radius, SPlayerStyle.a(primary, level, alpha));
                ink = primary;
                break;
            }
            case PRIMARY: {
                int fill = SPlayerStyle.mix(primary, onSurface, .12 * hover);
                SPlayerStyle.fill(x, y, width, height, radius, SPlayerStyle.a(fill, 1.0, alpha));
                ink = SPlayerStyle.onPrimary();
                break;
            }
            default:
                break;
        }

        String text = this.label.get();
        int inkColor = SPlayerStyle.a(ink, 1.0, alpha);
        boolean solid = solidLevel >= .5f;
        if (text == null || text.isEmpty()) {
            if (isLoading) {
                this.drawLoading(centerX, centerY, inkColor);
            } else if (this.iconOn != null) {
                this.drawIconSwap(centerX, centerY, inkColor, solid);
            } else {
                String glyph = this.icon.get();
                if (!activation.moving() && changingIcon.willChange(glyph)) activation.fire();
                changingIcon.update(glyph, frameNow);
                if (glyph != null && changingIcon.previous() != null) {
                    double t = changingIcon.mix();
                    double distance = changingIcon.direction() * iconSize * .28;
                    SPlayerIcons.drawWithFallback(changingIcon.previous(), centerX, centerY - distance * t,
                            iconSize * (1 - .32 * t), SPlayerStyle.a(ink, 1 - t, alpha), solid);
                    activation.paint(glyph, centerX, centerY + distance * (1 - t),
                            iconSize * (.68 + .32 * t), SPlayerStyle.a(ink, t, alpha), solid);
                } else if (glyph != null) {
                    double amount = hover * (1 - .65 * press) + .32 * feedback.rebound();
                    double iconX = centerX + travelX * amount;
                    double iconY = centerY + travelY * amount;
                    float rotation = tilt * (hover + .65f * activeLevel + .20f * press - .16f * feedback.rebound());
                    if (rotation == 0) {
                        drawGlyph(glyph, iconX, iconY, ink, alpha, solid);
                    } else {
                        SkijaGfx.pushMatrix();
                        try {
                            SkijaGfx.translate(iconX, iconY);
                            SkijaGfx.rotateZ(rotation);
                            drawGlyph(glyph, 0, 0, ink, alpha, solid);
                        } finally {
                            SkijaGfx.popMatrix();
                        }
                    }
                }
            }
        } else {
            String glyph = this.icon.get();
            content.layout(width, glyph == null ? 0 : iconSize, glyph == null ? 0 : SPlayerStyle.px(6),
                    font.getStringWidthD(text), SPlayerStyle.px(10));
            if (glyph != null) {
                if (isLoading) drawLoading(x + content.iconCenter(), centerY, inkColor);
                else activation.paint(glyph, x + content.iconCenter(), centerY, iconSize, inkColor, solid);
            }
            double available = width - content.textLeft();
            if (available > 0) SPlayerStyle.text(font, text, x + content.textLeft(), centerY, available, inkColor);
        }

        if (badgeLevel > 0f) {
            double dot = SPlayerStyle.px(7);
            NotificationBadge.draw(x + width - dot * .9, y + dot * .9, dot * .5,
                    badgeLevel, alpha, SPlayerStyle.px(1.5), SPlayerStyle.panel());
        }

        // 涟漪压在图标之上（指令把它 append 到按钮末尾），并裁在按钮自己的圆角里（overflow: hidden）。
        if (this.rippleVisible) {
            Canvas canvas = SkijaGfx.canvas();
            if (canvas != null) {
                double grow = TransitionCurveCache.MOTION.at(this.animAge(frameNow, this.rippleStartedAt, RIPPLE_GROW_MS));
                double fade = this.rippleFading
                        ? 1.0 - TransitionCurveCache.MOTION.at(this.animAge(frameNow, this.rippleFadedAt, RIPPLE_FADE_MS)) : 1.0;
                int rippleColor = SPlayerStyle.a(ink, RIPPLE_OPACITY * fade, alpha);
                if ((rippleColor >>> 24) != 0) {
                    // 半径取「中心到最远角」：铺满时刚好盖住整枚按钮。
                    double full = Math.hypot(Math.max(Math.abs(rippleX - x), Math.abs(x + width - rippleX)),
                            Math.max(Math.abs(rippleY - y), Math.abs(y + height - rippleY)));
                    RRect clip = RRect.makeXYWH((float) x, (float) y, (float) width, (float) height, (float) radius);
                    canvas.save();
                    try {
                        canvas.clipRRect(clip, true);
                        SPlayerStyle.circle(this.rippleX, this.rippleY, full * grow, rippleColor);
                    } finally {
                        canvas.restore();
                    }
                }
                if (this.rippleFading && this.animAge(frameNow, this.rippleFadedAt, RIPPLE_FADE_MS) >= 1.0) {
                    this.rippleVisible = false;
                }
            }
        }
    }

    private void drawGlyph(String glyph, double x, double y, int ink, float alpha, boolean solid) {
        if (solidLevel == 0f || solidLevel == 1f) {
            activation.paint(glyph, x, y, iconSize, SPlayerStyle.a(ink, 1, alpha), solid);
        } else {
            double size = iconSize * (1 + .56 * solidLevel * (1 - solidLevel));
            SPlayerIcons.drawWithFallback(glyph, x, y, size, SPlayerStyle.a(ink, 1 - solidLevel, alpha), false);
            SPlayerIcons.drawWithFallback(glyph, x, y, size, SPlayerStyle.a(ink, solidLevel, alpha), true);
        }
    }

    @Override
    public void finishTransientAnimations() {
        activation.reset();
        super.finishTransientAnimations();
    }

    @Override
    public void resetForReuse() {
        super.resetForReuse();
        feedback.reset();
        changingIcon.clear();
        activation.reset();
        rippleVisible = rippleFading = false;
        activeLevel = disabledLevel = badgeLevel = solidLevel = -1;
    }

    /** 按下沿起一朵新的涟漪（圆心是指针按下的位置）；抬起沿开始淡出。 */
    private void advanceRipple(boolean pressed, double mouseX, double mouseY, long now) {
        if (pressed) {
            if (!this.rippleVisible || this.rippleFading) {
                this.rippleVisible = true;
                this.rippleFading = false;
                this.rippleStartedAt = now;
                this.rippleX = mouseX;
                this.rippleY = mouseY;
            }
            return;
        }
        if (this.rippleVisible && !this.rippleFading) {
            this.rippleFading = true;
            this.rippleFadedAt = now;
        }
    }

    /** 两枚图标交换：按墙钟推进，半路反向从当前进度接着走而不是从头来。 */
    void advanceIconSwap(long now) {
        boolean active = this.iconOn != null && this.iconSwapActive.getAsBoolean();
        double target = active ? 1.0 : 0.0;
        if (this.swapTarget != target) {
            this.swapTarget = target;
            this.swapFrom = this.swap;
            this.swapStartedAt = now;
        }
        if (this.swap == target) return;
        double age = this.animAge(now, this.swapStartedAt, ICON_SWAP_MS * Math.abs(target - this.swapFrom));
        this.swap = this.swapFrom + (target - this.swapFrom) * TransitionCurveCache.MOTION.at(age);
        if (age >= 1.0) this.swap = target;
    }

    private void drawIconSwap(double centerX, double centerY, int argb, boolean solid) {
        if (this.swap <= .001) {
            String glyph = this.icon.get();
            if (glyph != null) activation.paint(glyph, centerX, centerY, this.iconSize, argb, solid);
            return;
        }
        if (this.swap >= .999) {
            String on = this.iconOn.get();
            if (on != null) activation.paint(on, centerX, centerY, this.iconSize, argb, solid);
            return;
        }
        double[] frame = iconSwapFrame(this.swap);
        String off = this.icon.get();
        String on = this.iconOn.get();
        if (off != null && frame[0] > .004) {
            activation.paint(off, centerX, centerY, this.iconSize * frame[1],
                    SPlayerStyle.a(argb, frame[0], (argb >>> 24) / 255f), solid);
        }
        if (on != null && frame[2] > .004) {
            activation.paint(on, centerX, centerY, this.iconSize * frame[3],
                    SPlayerStyle.a(argb, frame[2], (argb >>> 24) / 255f), solid);
        }
    }

    /**
     * {@code SIconSwap} 在进度 {@code swap}（0 = off、1 = on）时的四元组：
     * {@code [off 透明度, off 缩放, on 透明度, on 缩放]}。绘制与测试共用这一份计算。
     */
    static double[] iconSwapFrame(double swap) {
        double t = Math.max(0.0, Math.min(1.0, swap));
        return new double[]{
                1.0 - t,
                1.0 + (ICON_SWAP_HIDDEN_SCALE - 1.0) * t,
                t,
                ICON_SWAP_HIDDEN_SCALE + (1.0 - ICON_SWAP_HIDDEN_SCALE) * t,
        };
    }

    /**
     * {@code SLoading}：转子的画法只有一份，在 {@link PanelLoadingWidget#paintRotorArgb}。
     * 转角直接由 {@code nanoTime} 算出（1s 一圈、线性），无状态；这里用带透明度的入口，
     * 是因为墨色本来就在跟着悬停/禁用变化。
     */
    private void drawLoading(double centerX, double centerY, int argb) {
        double degrees = (SPlayerStyle.frameNanos() % 1_000_000_000L) / 1_000_000.0 * .36;
        PanelLoadingWidget.paintRotorArgb(centerX, centerY, this.iconSize, (float) degrees, argb);
    }

    /** 一段动画走了多久（0..1），时长按「界面切换动画速度」倍率折算。 */
    private double animAge(long now, long startedAt, double baseMillis) {
        double duration = Math.max(1.0, baseMillis / SheetClock.speed());
        return Math.max(0.0, Math.min(1.0, (now - startedAt) / 1_000_000.0 / duration));
    }
}

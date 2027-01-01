package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
import com.muoniumplayer.core.utils.cursor.CursorUtils;

import java.util.function.Consumer;

/**
 * SPlayer 的搜索框（{@code SInput} 的 medium + round + clearable 那一档）：
 * 一枚 {@code h-9 px-3 rounded-full} 的胶囊，左边 {@code size-4 text-on-surface-variant/40} 的放大镜，
 * 有内容时右边多一枚 {@code x}；聚焦时底色、边框、光环一起变，宽度从 {@code w-40} 长到 {@code w-56}。
 *
 * <p>颜色与尺寸的过渡是 CSS 的一句
 * {@code transition-[border-color,box-shadow,background-color,width,opacity] duration-250}，
 * 这里全部由同一个 0..1 的「聚焦程度」驱动（{@link CssTransition}），所以宽度和颜色总是同步走。</p>
 *
 * <p>文字输入仍交给现成的 {@link TextFieldWidget}；本类只负责外壳、图标、占位符和清空键。
 * 占位符自己画而不是交给文本框：文本框的占位色是「正文色 × 0.3」，给不出
 * {@code placeholder:text-on-surface-variant/40}；垂直公式照抄文本框那一条，输入第一个字时不会跳。</p>
 */
public final class SPlayerSearchField extends Panel {
    /** {@code h-9}、{@code px-3}、{@code gap-2}。 */
    private static final double HEIGHT = SPlayerStyle.px(36);
    private static final double PADDING_X = SPlayerStyle.px(12);
    private static final double GAP = SPlayerStyle.px(8);
    /** 前置放大镜 {@code size-4}；清空键 {@code size-3.5}。 */
    private static final double ICON = SPlayerStyle.px(16);
    private static final double CLEAR_ICON = SPlayerStyle.px(14);
    /** {@code w-40 focus-within:w-56}。 */
    private static final double WIDTH = SPlayerStyle.px(160);
    private static final double FOCUSED_WIDTH = SPlayerStyle.px(224);
    /** {@code border}（1px）与聚焦时的 {@code ring-2}（向外 2px）。 */
    private static final double RING = SPlayerStyle.px(2);
    private static final double TRANSITION_MS = 250.0;
    private static final String PLACEHOLDER = "搜索";

    private final TextFieldWidget field = new TextFieldWidget(SPlayerStyle.textSm(false));
    /** 0 = 未聚焦，1 = 聚焦。 */
    private final CssTransition focus = new CssTransition(TRANSITION_MS, TransitionCurveCache.MOTION_LAGGING);
    private float hover;
    /** 清空键的淡入程度；有内容才出现。 */
    private float clearShown;
    private float clearHover;
    private final IconGesture lens = new IconGesture();
    private final IconGesture erase = new IconGesture();
    private boolean hadFocus;
    private final ActionFeedback clearFeedback = new ActionFeedback();
    private boolean pointerDown;
    private boolean enabled = true;

    private String hint = PLACEHOLDER;
    private String symbol = SPlayerIcons.SEARCH;

    SPlayerSearchField hint(String text, String icon) {
        hint = text;
        symbol = icon;
        return this;
    }

    public SPlayerSearchField() {
        this.setClickable(true);
        this.setShouldOverrideMouseCursor(true);
        this.field.drawUnderline(false);
        this.field.setPlaceholder("");
        this.addChild(this.field);
        this.setBeforeRenderCallback(() -> {
            double textLeft = PADDING_X + ICON + GAP;
            double textWidth = this.getWidth() - textLeft - PADDING_X;
            if (this.clearShown > .01f) textWidth -= CLEAR_ICON + GAP;
            this.field.setBounds(textLeft, 0, Math.max(1.0, textWidth), this.getHeight());
            // 未聚焦时的正文走 disabledTextColour，聚焦后走 enabledColor：两处都给主文字色。
            this.field.setColor(SPlayerStyle.onSurface());
            this.field.setDisabledTextColor(SPlayerStyle.onSurface());
            this.field.setEnabled(this.enabled);
        });
    }

    public String text() {
        return this.field.getText();
    }

    public SPlayerSearchField setText(String text) {
        this.field.setText(text);
        return this;
    }

    public SPlayerSearchField setTextChangedCallback(Consumer<String> listener) {
        this.field.setTextChangedCallback(listener::accept);
        return this;
    }

    SPlayerSearchField onSubmit(Consumer<String> submit) {
        field.setOnKeyTypedCallback((character, key) -> {
            if (!enabled || !isFocused() || (key != Keyboard.KEY_RETURN && key != Keyboard.KEY_NUMPADENTER))
                return false;
            field.setFocused(false);
            submit.accept(text().strip());
            return true;
        });
        return this;
    }

    public boolean isFocused() {
        return this.field.isFocused();
    }

    /**
     * SPlayer 的 {@code :disabled}：整枚 {@code opacity-50 cursor-not-allowed}，不再响应点击
     * （歌手页切到「专辑」那一栏时搜索框就是这样）。
     */
    public SPlayerSearchField setEnabled(boolean enabled) {
        if (!enabled) this.field.setFocused(false);
        this.field.setEnabled(enabled);
        this.enabled = enabled;
        return this;
    }

    public void requestFocus() {
        this.field.setFocused(true);
    }

    /** 聚焦并全选已有内容（快捷键聚焦时用）。 */
    public void requestFocusSelectAll() {
        this.requestFocus();
        this.field.getTextField().selectAll();
    }

    /** 高度固定为 {@code h-9}。 */
    public static double height() {
        return HEIGHT;
    }

    /**
     * 推进聚焦过渡并返回此刻该有的宽度。给外面的布局每帧调一次：宽度是这一帧布局的输入，
     * 必须先推进再量，否则会比颜色晚一帧。
     */
    public double layoutWidth(long now) {
        this.focus.setTarget(this.enabled && this.field.isFocused() ? 1.0 : 0.0, now);
        return WIDTH + (FOCUSED_WIDTH - WIDTH) * this.focus.advance(now);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        long now = SPlayerStyle.frameNanos();
        double f = this.focus.advance(now);
        double x = this.getX();
        double y = this.getY();
        double w = this.getWidth();
        double h = this.getHeight();
        // 禁用时整枚 opacity-50。
        float alpha = this.getAlpha() * (this.enabled ? 1f : .5f);
        int onSurface = SPlayerStyle.onSurface();
        int onSurfaceVariant = SPlayerStyle.onSurfaceVariant();
        int primary = SPlayerStyle.primary();
        boolean inside = RenderSystem.isHovered(mouseX, mouseY, x, y, w, h);
        boolean focused = this.field.isFocused();
        if (focused && !hadFocus) lens.fire();
        hadFocus = focused;

        // 点到了外面：这一下多半被别的控件吃掉，到不了文本框自己的失焦逻辑，只能每帧看鼠标。
        boolean down = Mouse.isButtonDown(0);
        if (down && !this.pointerDown && !inside) this.field.setFocused(false);
        this.pointerDown = down;

        this.hover = SPlayerStyle.approach(this.hover, inside && !focused ? 1f : 0f);
        boolean clearable = !this.field.getText().isEmpty();
        this.clearShown = SPlayerStyle.approach(this.clearShown, clearable ? 1f : 0f);
        double clearLeft = w - PADDING_X - CLEAR_ICON;
        boolean overClear = enabled && clearable && clearShown > .5f && inside && mouseX >= x + clearLeft - GAP * .5;
        clearFeedback.update(overClear);
        clearHover = clearFeedback.hover();

        double radius = h * .5;
        // 底色：默认 on-surface/3，悬停 /10；聚焦 on-surface/8。
        double background = lerp(lerp(.03, .10, this.hover), .08, f);
        // 聚焦时的 ring-2 ring-primary/20：从边框外沿再向外 2px 的一圈。
        if (f > .004) {
            SPlayerStyle.stroke(x - RING, y - RING, w + RING * 2, h + RING * 2, radius + RING, RING,
                    SPlayerStyle.a(primary, .20 * f, alpha));
        }
        SPlayerStyle.fill(x, y, w, h, radius, SPlayerStyle.a(onSurface, background, alpha));
        // 边框：默认 on-surface/15（悬停 /25），聚焦换成主色。
        int borderColor = SPlayerStyle.mix(onSurface, primary, f);
        double borderAlpha = lerp(lerp(.15, .25, this.hover), 1.0, f);
        SPlayerStyle.stroke(x, y, w, h, radius, SPlayerStyle.px(1),
                SPlayerStyle.a(borderColor, borderAlpha, alpha));

        double centerY = y + h * .5;
        lens.draw(symbol, x + PADDING_X + ICON * .5, centerY, ICON * (1 + .09 * f),
                SPlayerStyle.a(SPlayerStyle.mix(onSurfaceVariant, primary, f), .78 + .22 * f, alpha));
        // 占位符：没有内容且未聚焦时才出现；垂直公式与 TextField.getRenderOffsetY 相同。
        if (!focused && this.field.getText().isEmpty() && this.field.isEnabled()) {
            CFontRenderer font = SPlayerStyle.textSm(false);
            double available = w - PADDING_X * 2 - ICON - GAP;
            if (available > 0) font.drawString(SPlayerStyle.truncate(font, hint, available), x + PADDING_X + ICON + GAP,
                    centerY - font.getFontHeight() * .5, SPlayerStyle.a(onSurfaceVariant, .85, alpha));
        }
        if (this.clearShown > .01f) {
            double cx = x + clearLeft + CLEAR_ICON * .5;
            SPlayerStyle.circle(cx, centerY, CLEAR_ICON * .82 * clearShown,
                    SPlayerStyle.a(primary, .13 * clearHover + .15 * clearFeedback.press(), alpha * clearShown));
            erase.draw(SPlayerIcons.CLOSE, cx, centerY, CLEAR_ICON * clearFeedback.scale() * (.7 + .3 * clearShown),
                    SPlayerStyle.a(SPlayerStyle.mix(onSurfaceVariant, primary, clearHover),
                            lerp(.60, 1.0, clearHover), alpha * clearShown));
        }
    }

    private static double lerp(double from, double to, double t) {
        return from + (to - from) * t;
    }

    @Override
    public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
        if (!this.enabled) return true;
        if (mouseButton != 0) return false;
        boolean clearable = !this.field.getText().isEmpty();
        double clearLeft = this.getWidth() - PADDING_X - CLEAR_ICON;
        if (clearable && this.clearShown > .5f && relativeX >= clearLeft - GAP * .5) {
            // 只清内容，焦点留给输入框（SInput：mousedown.prevent 保留焦点，宽度不会回缩）。
            clearFeedback.click();
            erase.fireBriefly();
            lens.fire();
            this.requestFocus();
            this.field.setText("");
            return true;
        }
        this.requestFocus();
        return true;
    }

    @Override
    public boolean onKeyTyped(char character, int keyCode) {
        boolean handled = super.onKeyTyped(character, keyCode);
        // 文本框自己放行 ESC（否则模态浮层关不掉）；聚焦的搜索框在这里接住它：只失焦，不往下传。
        if (this.field.isFocused() && keyCode == Keyboard.KEY_ESCAPE) {
            this.field.setFocused(false);
            return true;
        }
        return handled;
    }

    @Override
    public long getHoveringCursorType() {
        if (!this.enabled) return CursorUtils.NOT_ALLOWED;
        return this.clearHover > .5f ? CursorUtils.HAND : CursorUtils.TEXT;
    }
}

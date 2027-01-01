package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedButtonWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.rendering.font.CFontRenderer;

import java.util.function.Supplier;

/**
 * 电台一族（{@code RadioHubPanel / DifmPanel / BroadcastPanel}）共用的 chip 排版与配色。
 *
 * <p>视觉口径与私人 FM 页的场景 chip 一致：高 17、圆角 6、玻璃薄底；选中 = 强调色实底。
 * 宽度按文案实测量（字体图集晚于首帧就绪时第一帧按估算宽摆位，下一帧自然校正），
 * 游标从左往右走，调用方自己决定换行/接续。</p>
 */
final class RadioChips {

    static final double CHIP_HEIGHT = 17.0;
    private static final double CHIP_GAP = 8.0;

    private RadioChips() {
    }

    /** 排版一枚 chip：宽度 = 文案宽 + 16 内边距，位置取游标并推进它。 */
    static void layout(RoundedButtonWidget chip, String label, double[] cursor, double y) {
        double textWidth = FontManager.pf12.getStringWidthD(label == null ? "" : label);
        chip.setBounds(Math.max(28.0, textWidth + 16.0), CHIP_HEIGHT);
        if (cursor != null) {
            chip.setPosition(cursor[0], y);
            cursor[0] += chip.getWidth() + CHIP_GAP;
        }
    }

    /** 在按钮实例上保留上一帧的颜色和点击状态。刷新分类后旧控件连同状态自然释放。 */
    static final class Button extends RoundedButtonWidget {
        private final ActionFeedback feedback = new ActionFeedback();
        private float active = -1;

        Button(String text) { this(text, FontManager.pf12); }
        Button(String text, CFontRenderer font) { super(text, font); useClickBounds(); }
        Button(Supplier<String> text, CFontRenderer font) { super(text, font); useClickBounds(); }

        @Override
        public boolean onMouseClicked(double x, double y, int button) {
            boolean handled = super.onMouseClicked(x, y, button);
            if (handled && button == 0) feedback.click();
            return handled;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            feedback.update(isClickable() && testHovered(mouseX, mouseY));
            super.onRender(mouseX, mouseY);
        }

        float feedbackAlpha(float resting) {
            return resting + .055f * feedback.hover() + .09f * feedback.press();
        }

        @Override
        protected void afterRenderChildren(double mouseX, double mouseY) {
            if (feedback.hover() > 0 || feedback.moving()) {
                double inset = SPlayerStyle.px(1.4) * feedback.press();
                SPlayerStyle.stroke(getX() + inset, getY() + inset, getWidth() - inset * 2,
                        getHeight() - inset * 2, getHeight() * .5, SPlayerStyle.px(1),
                        SPlayerStyle.a(SPlayerStyle.primary(), .22 * feedback.hover() + .24 * feedback.press(), getAlpha()));
            }
        }
    }

    static void paint(Button chip, boolean selected, int accentColor) {
        chip.setRadius(chip.getHeight() * .5);
        chip.setGlassRim(GlassLook.Surface.PLAYER);
        float target = selected ? 1 : 0;
        chip.active = chip.active < 0 ? target : SPlayerStyle.approach(chip.active, target);
        int ink = SPlayerStyle.mix(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT), accentColor, chip.active);
        chip.setColor(ink);
        chip.setFillAlpha(chip.feedbackAlpha(.06f + .10f * chip.active));
        chip.setTextColor(ink);
    }
}

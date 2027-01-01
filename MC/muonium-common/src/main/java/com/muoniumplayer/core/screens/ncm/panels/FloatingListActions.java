package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * SPlayer 歌曲列表右下角的那一组浮动按钮（{@code SongList.vue} 的「浮动按钮」）：
 * {@code absolute right-6 bottom-5 flex flex-col gap-3}，两枚 40px 的圆形玻璃钮 ——
 * 上面一枚「回到顶部」，只在列表滚过 100px 之后出现；下面一枚「定位到正在播放」，
 * 只在当前曲确实在这份列表里时出现。各自 {@code fade} 进出，互不牵连。
 *
 * <p>外壳是 {@code rounded-full bg-surface-panel backdrop-blur-xl shadow-lg border border-primary/10}，
 * 里面那枚是 {@code SButton variant="bordered" type="primary"}：主色图标、主色 30% 的边框，
 * 悬停时提亮描边，按下和松开跟随同一条反馈曲线。</p>
 *
 * <p>挂在列表容器上（它是普通面板，不是滚动区），所以按钮浮在行之上、不跟着滚。
 * 列表末尾要给它们留出一行的空白，否则滚到底时最后一行右端会被钮压住。</p>
 */
public final class FloatingListActions extends Panel {
    /** {@code :size="40"}、{@code right-6}、{@code bottom-5}、{@code gap-3}、图标 {@code size-4.5}。 */
    private static final double SIZE = SPlayerStyle.px(40);
    private static final double RIGHT = SPlayerStyle.px(24);
    private static final double BOTTOM = SPlayerStyle.px(20);
    private static final double GAP = SPlayerStyle.px(12);
    private static final double ICON = SPlayerStyle.px(18);
    /** SPlayer 的回顶阈值：{@code scrollTop > 100}。 */
    public static final double SCROLL_TOP_THRESHOLD = SPlayerStyle.px(100);

    private final RoundedRectWidget scrollTop = shell();
    private final RoundedRectWidget locate = shell();
    private float topShown;
    private float locateShown;
    private final ActionFeedback topFeedback = new ActionFeedback();
    private final ActionFeedback locateFeedback = new ActionFeedback();

    public FloatingListActions(Runnable onScrollTop, Runnable onLocate) {
        this.setClickable(false);
        this.addChild(this.scrollTop, this.locate);
        this.scrollTop.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0 || this.topShown < .5f) return true;
            topFeedback.click();
            onScrollTop.run();
            return true;
        });
        this.locate.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0 || this.locateShown < .5f) return true;
            locateFeedback.click();
            onLocate.run();
            return true;
        });
        this.setBeforeRenderCallback(() -> {
            // 显隐走 alpha 而不是 setHidden：隐藏的控件回调整帧不跑，一旦藏掉就没有机会自己回来。
            // 所以淡入淡出由本容器统一驱动，两枚子控件只管画。
            this.topShown = SPlayerStyle.approach(this.topShown, this.showScrollTop ? 1f : 0f);
            this.locateShown = SPlayerStyle.approach(this.locateShown, this.showLocate ? 1f : 0f);
            double x = this.getWidth() - RIGHT - SIZE;
            double bottom = this.getHeight() - BOTTOM;
            // 两枚自下而上排：定位钮贴底；它不在时回顶钮落到这个位置。
            this.locate.setBounds(x, bottom - SIZE, SIZE, SIZE);
            this.scrollTop.setBounds(x, bottom - SIZE - (SIZE + GAP) * this.locateShown, SIZE, SIZE);
            this.locate.setAlpha(this.locateShown);
            this.scrollTop.setAlpha(this.topShown);
            // 完全淡出才真正藏掉：藏早了最后几帧的淡出就看不见了。
            this.locate.setHidden(this.locateShown <= .01f);
            this.scrollTop.setHidden(this.topShown <= .01f);
        });
    }

    private static RoundedRectWidget shell() {
        RoundedRectWidget shell = new RoundedRectWidget();
        shell.useClickBounds();
        shell.setClickable(true);
        shell.setShouldOverrideMouseCursor(true);
        shell.setGlassPlate(GlassLook.Surface.PLAYER);
        shell.setRadius(SIZE * .5);
        shell.setBeforeRenderCallback(() -> shell.setColor(SPlayerStyle.panel()));
        return shell;
    }

    private boolean showScrollTop;
    private boolean showLocate;

    /** 每帧由页面告诉它这两枚此刻该不该在。 */
    public void state(boolean canScrollTop, boolean canLocate) {
        this.showScrollTop = canScrollTop;
        this.showLocate = canLocate;
    }

    /** 边框、图标压在外壳之上，所以等两枚子控件都画完再画。 */
    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        this.paint(scrollTop, topShown, topFeedback, SPlayerIcons.ARROW_UP);
        this.paint(locate, locateShown, locateFeedback, SPlayerIcons.LOCATE);
    }

    private void paint(RoundedRectWidget button, float shown, ActionFeedback feedback, String icon) {
        if (shown <= .01f) {
            feedback.reset();
            return;
        }
        feedback.update(button.isHovering());
        float hover = feedback.hover();
        float alpha = button.getAlpha();
        double x = button.getX();
        double y = button.getY();
        SPlayerStyle.stroke(x, y, SIZE, SIZE, SIZE * .5, SPlayerStyle.px(1),
                SPlayerStyle.a(SPlayerStyle.primary(), .30 + .24 * hover, alpha));
        if (hover > 0 || feedback.moving()) {
            SPlayerStyle.circle(x + SIZE * .5, y + SIZE * .5, SIZE * .48 * (1 - .1 * feedback.press()),
                    SPlayerStyle.a(SPlayerStyle.primary(), .09 * hover + .12 * feedback.press(), alpha));
        }
        double dy = button == scrollTop ? SPlayerStyle.px(2.4) * (hover + feedback.rebound()) : 0;
        if (button == locate && feedback.rebound() > 0) {
            double ring = SIZE * (.26 + .18 * feedback.rebound());
            SPlayerStyle.stroke(x + SIZE * .5 - ring, y + SIZE * .5 - ring, ring * 2, ring * 2, ring,
                    SPlayerStyle.px(1.5), SPlayerStyle.a(SPlayerStyle.primary(), .42 * feedback.rebound(), alpha));
        }
        SPlayerIcons.draw(icon, x + SIZE * .5, y + SIZE * .5 - dy, ICON * feedback.scale(),
                SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
    }
}

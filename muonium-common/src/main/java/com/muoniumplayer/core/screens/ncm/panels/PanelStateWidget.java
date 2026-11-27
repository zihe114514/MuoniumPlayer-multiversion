package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.screens.ncm.NcmExpressive;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * 内容区的整页状态：SPlayer 各页面在「加载中 / 空状态 / 错误态」下居中画的那一组。
 *
 * <p>SPlayer 的每个列表页（{@code Collection} / {@code Artist} / {@code Daily} / {@code Cloud} …）
 * 在同一个 {@code <Transition name="fade" mode="out-in" :duration="150">} 里按条件切三块，
 * 结构完全一样，只是文案不同：</p>
 *
 * <pre>
 * 加载中   SLoading text-4xl primary/70  mb-4      容器 on-surface-variant/60
 *          text-sm「加载中」
 * 错误态   IconLucideTriangleAlert size-14 opacity-50 mb-4   容器 text-red-500/85
 *          text-sm font-medium mb-1 标题
 *          text-xs opacity-80 break-all max-w-xs mb-4 详情
 *          SButton type="primary" variant="secondary" 图标 refresh-cw「重试」
 * 空状态   图标 size-12 opacity-30 mb-3                   容器 on-surface-variant/50
 *          text-sm 文案
 * </pre>
 *
 * <p>三种状态之间同样按 {@code mode="out-in"} 的 150ms 淡出再淡入切换：旧的一组先退干净，
 * 新的一组才进来，两组不同框 —— 原来这里的占位转子是在原地被内容「啪」一下顶掉的。</p>
 *
 * <p>尺寸全部是 CSS 像素，经 {@link SPlayerStyle#px} 折算。</p>
 */
public final class PanelStateWidget extends AbstractWidget<PanelStateWidget> {

    /** 页面有哪一种整页状态。 */
    public enum Kind { LOADING, EMPTY, ERROR }

    /** {@code Transition :duration="150"}：每一半（出、入）的时长。 */
    private static final double FADE_MILLIS = 150.0;
    /** 一帧最多认的毫秒数：切后台回来不要一口气跳完。 */
    private static final double MAX_FRAME_MILLIS = 64.0;

    /** SPlayer {@code common.loading}。 */
    public static final String LOADING_LABEL = "加载中";
    /** 错误态标题；SPlayer 复用 {@code search.errorTitle}（「搜索失败」），这里是按页面语义写的。 */
    private static final String ERROR_TITLE = "加载失败";

    // ---- 加载中 ----
    /** {@code mb-4}。 */
    private static final double LOADING_GAP = SPlayerStyle.px(16);
    /** 容器 {@code text-on-surface-variant/60}。 */
    private static final float LOADING_TEXT_ALPHA = .60f;

    // ---- 空状态 ----
    /** 图标 {@code size-12}。 */
    private static final double EMPTY_ICON_SIZE = SPlayerStyle.px(48);
    /** 图标 {@code opacity-30}。 */
    private static final double EMPTY_ICON_OPACITY = .30;
    /** {@code mb-3}。 */
    private static final double EMPTY_GAP = SPlayerStyle.px(12);
    /** 容器 {@code text-on-surface-variant/50}。 */
    private static final float EMPTY_TEXT_ALPHA = .50f;

    // ---- 错误态 ----
    /** 图标 {@code size-14}。 */
    private static final double ERROR_ICON_SIZE = SPlayerStyle.px(56);
    /** 图标 {@code opacity-50}。 */
    private static final double ERROR_ICON_OPACITY = .50;
    /** {@code mb-4}。 */
    private static final double ERROR_ICON_GAP = SPlayerStyle.px(16);
    /** 标题与详情之间 {@code mb-1}。 */
    private static final double ERROR_TITLE_GAP = SPlayerStyle.px(4);
    /** 详情与按钮之间 {@code mb-4}。 */
    private static final double ERROR_DETAIL_GAP = SPlayerStyle.px(16);
    /** 详情 {@code max-w-xs}。 */
    private static final double ERROR_DETAIL_MAX_WIDTH = SPlayerStyle.px(320);
    /** 容器 {@code text-red-500/85}；{@code red-500} 是 Tailwind 的 {@code #ef4444}。 */
    private static final int ERROR_RGB = 0xEF4444;
    private static final double ERROR_ALPHA = .85;
    /** 详情 {@code opacity-80}。 */
    private static final double ERROR_DETAIL_OPACITY = .80;
    /** {@code SButton} medium：{@code h-9}，图标 {@code size-4.5}。 */
    private static final double RETRY_HEIGHT = SPlayerStyle.px(36);
    private static final double RETRY_ICON = SPlayerStyle.px(18);
    private static final String RETRY_LABEL = "重试";

    /** 没有详情行。空状态用；错误态见 {@link State#detailLines()}。 */
    private static final String[] NO_LINES = new String[0];

    private final PanelLoadingWidget spinner = new PanelLoadingWidget("");

    /**
     * 一组状态的完整描述，连同它<b>自己的</b>重试按钮。
     *
     * <p>按钮跟着每一组走，而不是整个控件共用一枚：{@code out-in} 切换时淡出的错误态与进入的
     * 新状态会同框，前者要保留按钮位（否则整块按「没有按钮」的高度重新居中，文字会往上跳），
     * 但不可点；后者若也是错误态，要一枚可点的。共用一枚就顾不过来。</p>
     */
    private static final class State {
        final Kind kind;
        /** 加载/空状态的文案，或错误态的详情。 */
        final String message;
        /** 空状态的图标名。 */
        final String icon;
        /** 错误态的「重试」；{@code null} 不画按钮。 */
        final Runnable retry;
        final SPlayerButton retryButton;
        /**
         * 错误详情折出来的行。{@link #NO_LINES} = 还没折；第一次要画的时候才折并缓存。
         *
         * <p>缓存在<b>这一组</b>上而不是控件上：淡出的旧组与进入的新组会在同一帧里各画一次，
         * 两组都是错误态而详情不同的话，共用的那份会被后算的顶掉。</p>
         */
        private String[] detailLines = NO_LINES;

        // —— 以下两项只在这一组被换下（淡出）之后才有意义 ——
        /** 被换下那一刻的浓度：从它接着往下淡，而不是先跳回全亮。 */
        private double leaveFrom = 1.0;
        /** 淡出进度：0 = 刚被换下，1 = 从 leaveFrom 起淡完了。 */
        private double leaveT;
        /** 下一个还在淡出的组；淡出中的各组串成一条链。 */
        private State leavingNext;

        State(Kind kind, String message, String icon, Runnable retry) {
            this.kind = kind;
            this.message = message == null ? "" : message;
            this.icon = icon;
            this.retry = retry;
            this.retryButton = retry == null ? null
                    : SPlayerButton.pill(SPlayerIcons.REFRESH, RETRY_LABEL, SPlayerButton.Variant.SECONDARY)
                    .font(SPlayerStyle.textSm(false)).iconSize(RETRY_ICON);
        }

        /** 详情折出来的行。 */
        String[] detailLines() {
            if (this.detailLines == NO_LINES) {
                this.detailLines = NcmExpressive.wrap(SPlayerStyle.textXs(false), this.message, ERROR_DETAIL_MAX_WIDTH);
            }
            return this.detailLines;
        }
    }

    /** 正在呈现的一组（进入中或已到位）；{@code null} = 没有整页状态（内容已就绪）。 */
    private State current;
    /** 淡出链的链头：正在淡出的那一组，后面还可能串着更早被换下的。 */
    private State leaving;

    /**
     * 进入中的一组的进度：0 = 还没开始显，1 = 完全显出来。
     * {@code < 0} = 在等淡出的各组退场（{@code out-in}：旧的没走干净，新的不进来）。
     */
    private double enterT = 1.0;
    /** 上一帧的 nanoTime，用来把淡入淡出按真实毫秒推进。 */
    private long lastFadeNanos;

    public PanelStateWidget() {
        this.setClickable(false);
    }

    /** 显示「加载中」。{@code label} 为空时用 SPlayer 的「加载中」。 */
    public PanelStateWidget loading(String label) {
        return this.show(new State(Kind.LOADING,
                label == null || label.trim().isEmpty() ? LOADING_LABEL : label, null, null));
    }

    /**
     * 显示空状态。{@code icon} 是 {@link SPlayerIcons} 里的名字；{@code null} 用 SPlayer 的 {@code music}。
     * 文案为空时用 SPlayer 的 {@code common.noData}（「暂无数据」）。
     */
    public PanelStateWidget empty(String icon, String message) {
        return this.show(new State(Kind.EMPTY,
                message == null || message.trim().isEmpty() ? "暂无数据" : message,
                icon == null ? SPlayerIcons.MUSIC : icon, null));
    }

    /** 显示错误态。{@code detail} 是异常信息，按 {@code break-all max-w-xs} 折在标题下面。 */
    public PanelStateWidget error(String detail, Runnable retry) {
        return this.show(new State(Kind.ERROR, detail, SPlayerIcons.TRIANGLE_ALERT, retry));
    }

    /** 整页状态结束：这一组淡出，内容区交还给调用方。 */
    public PanelStateWidget clear() {
        this.retire(this.current);
        this.current = null;
        return this;
    }

    /** 当前是否有整页状态（含正在淡出的那一组）。 */
    public boolean isVisible() {
        return this.current != null || this.leaving != null;
    }

    /** 当前是不是「加载中」。只看正在呈现的那一组，不关心它演到淡入的哪一段。 */
    public boolean isLoading() {
        return this.current != null && this.current.kind == Kind.LOADING;
    }

    private PanelStateWidget show(State next) {
        this.retire(this.current);
        this.current = next;
        // 新的一组要等淡出的各组都退干净才进；没有在淡出的，就立刻开始。
        this.enterT = this.leaving == null ? 0.0 : -1.0;
        return this;
    }

    /**
     * 把 {@code state} 送到淡出链的链头。
     *
     * <p>链上已有的不丢：直接覆盖会让正在淡出的那一组瞬间消失，画面闪一下 ——
     * 「加载中 → 失败 → 重试 → 加载中」这种快速切换里就会碰到。各组和各自的进度串在一起，
     * 150ms 内一定散场，不会越积越多。</p>
     */
    private void retire(State state) {
        if (state == null) return;
        // 从它当前的浓度接着往下淡。
        state.leaveFrom = state == this.current ? this.enterT : state.leaveFrom;
        state.leaveT = 0.0;
        state.leavingNext = this.leaving;
        this.leaving = state;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        // 每帧先把按钮全收掉：按钮是子控件，在 onRender 之后才画，这里设的状态就是这一帧的最终状态。
        // 漏收一帧它就会以旧的透明度留在屏幕上。
        this.hideButton(this.current);
        for (State state = this.leaving; state != null; state = state.leavingNext) this.hideButton(state);
        if (!this.isVisible()) return;

        final double frameMillis = this.advanceFadeClock();

        // 出：淡出链上的每一组按自己的进度推进；淡完的从链上摘掉，按钮一并撤出控件树。
        State previous = null;
        for (State state = this.leaving; state != null; ) {
            final State next = state.leavingNext;
            state.leaveT += frameMillis / FADE_MILLIS;
            if (state.leaveT >= 1.0) {
                if (previous == null) this.leaving = next;
                else previous.leavingNext = next;
                state.leavingNext = null;
                this.detachButton(state);
            } else {
                previous = state;
            }
            state = next;
        }

        // 入：等淡出的全走干净才开始；之后按真实毫秒推进。
        if (this.current != null) {
            if (this.enterT < 0.0 && this.leaving == null) this.enterT = 0.0;
            if (this.enterT >= 0.0) this.enterT = Math.min(1.0, this.enterT + frameMillis / FADE_MILLIS);
        }

        // 先画淡出的旧组、再画进入的新组：新组在上，和 SPlayer 的 DOM 顺序一致。
        for (State state = this.leaving; state != null; state = state.leavingNext) {
            this.drawState(state, (float) (state.leaveFrom * (1.0 - state.leaveT)), false);
        }
        if (this.current != null && this.enterT >= 0.0) {
            this.drawState(this.current, (float) this.enterT, true);
        }
    }

    /** 把这一组的按钮收成不可见、不可点。按钮还没挂进控件树时什么都不用做。 */
    private void hideButton(State state) {
        final SPlayerButton button = state == null ? null : state.retryButton;
        if (button == null || !this.getChildren().contains(button)) return;
        button.setHidden(true);
        button.setClickable(false);
        button.setAlpha(0f);
    }

    /** 这一组已经淡完：把它的按钮撤出控件树。不撤的话每换一次状态就多留一枚隐藏的子控件。 */
    private void detachButton(State state) {
        final SPlayerButton button = state.retryButton;
        if (button != null) this.getChildren().remove(button);
    }

    /** 推进并返回本帧毫秒数；第一帧与断档（>64ms）按 0 处理。 */
    private double advanceFadeClock() {
        final long now = System.nanoTime();
        final long previous = this.lastFadeNanos;
        this.lastFadeNanos = now;
        if (previous == 0L) return 0.0;
        return Math.min(MAX_FRAME_MILLIS, Math.max(0.0, (now - previous) / 1_000_000.0));
    }

    /**
     * 画一组状态。{@code fade} 是这一组当前的整体不透明度；每种状态自己的语义透明度再乘在它上面。
     *
     * <p>整组作为一个块<b>垂直居中</b>：SPlayer 的容器是 {@code flex-1 flex items-center justify-center}，
     * 转子、文字、按钮先在竖直方向排成一列，再把这一列整体居中 —— 不是把每一项各自居中。</p>
     *
     * @param entering 这一组是不是正在进入的那一组。淡出中的错误态保留按钮位（整块高度不变，
     *                 文字不跳），但按钮不可点 —— 同一时刻只让一处响应重试。
     */
    private void drawState(State state, float fade, boolean entering) {
        if (fade <= .004f) return;
        final double x = this.getX();
        final double y = this.getY();
        final double width = Math.max(1.0, this.getWidth());
        final double height = this.getHeight();
        final double centerX = x + width * .5;
        final float host = this.getAlpha();
        final CFontRenderer textFont = SPlayerStyle.textSm(false);
        final double textLine = lineHeight(textFont);

        if (state.kind == Kind.LOADING) {
            final double rotor = PanelLoadingWidget.PAGE_SIZE;
            final double block = rotor + LOADING_GAP + textLine;
            // 转子自己占一块顶对齐的方格，paint 会把它画在这块方格的正中。
            this.spinner.paint(x, y + (height - block) * .5, width, rotor, host, true, rotor,
                    (float) (PanelLoadingWidget.PAGE_ALPHA * fade));
            SPlayerStyle.text(textFont, state.message, x,
                    y + (height - block) * .5 + rotor + LOADING_GAP + textLine * .5, width,
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), LOADING_TEXT_ALPHA * fade, host));
            return;
        }

        final boolean isError = state.kind == Kind.ERROR;
        final double iconSize = isError ? ERROR_ICON_SIZE : EMPTY_ICON_SIZE;
        final double iconGap = isError ? ERROR_ICON_GAP : EMPTY_GAP;
        final int rgb = isError ? ERROR_RGB : SPlayerStyle.onSurfaceVariant();
        final double groupOpacity = isError ? ERROR_ALPHA : EMPTY_TEXT_ALPHA;

        final String[] detail = isError ? state.detailLines() : NO_LINES;
        final CFontRenderer detailFont = SPlayerStyle.textXs(false);
        final double detailLine = lineHeight(detailFont);
        final double detailHeight = detail.length * detailLine;

        // 标题：错误态固定「加载失败」，空状态就是它自己的文案。
        final String title = isError ? ERROR_TITLE : state.message;
        // 没有详情时不留标题与按钮之间那条缝（SPlayer 的 mb-4 长在详情上）。
        final double gaps = isError && detail.length > 0 ? ERROR_TITLE_GAP + ERROR_DETAIL_GAP : 0.0;
        // 按钮位只看「这组有没有重试」，不看它是不是正在进入：淡出时也留着，整块高度才不变。
        final SPlayerButton button = state.retryButton;
        final double block = iconSize + iconGap + textLine + gaps + detailHeight
                + (button != null ? RETRY_HEIGHT : 0.0);
        double cursor = y + (height - block) * .5;

        SPlayerIcons.draw(state.icon, centerX, cursor + iconSize * .5, iconSize,
                SPlayerStyle.a(rgb, groupOpacity * (isError ? ERROR_ICON_OPACITY : EMPTY_ICON_OPACITY) * fade, host));
        cursor += iconSize + iconGap;

        SPlayerStyle.text(isError ? SPlayerStyle.textSm(true) : textFont, title,
                x, cursor + textLine * .5, width,
                SPlayerStyle.a(rgb, groupOpacity * fade, host));
        cursor += textLine + (isError && detail.length > 0 ? ERROR_TITLE_GAP : 0.0);

        final int detailColor = SPlayerStyle.a(ERROR_RGB, ERROR_ALPHA * ERROR_DETAIL_OPACITY * fade, host);
        for (String line : detail) {
            SPlayerStyle.text(detailFont, line, centerX - ERROR_DETAIL_MAX_WIDTH * .5,
                    cursor + detailLine * .5, ERROR_DETAIL_MAX_WIDTH, detailColor);
            cursor += detailLine;
        }

        if (button != null) {
            // 按钮第一次真要画的时候才挂进控件树 —— 渲染与点击都只走 getChildren()。
            if (!this.getChildren().contains(button)) {
                this.addChild(button);
                button.setShouldOverrideMouseCursor(true);
                button.setOnClickCallback((px, py, mouseButton) -> {
                    // 只有「正在进入且已到位」的那一组才可点，所以重试动作直接取它自己的。
                    if (mouseButton != 0 || this.current != state) return false;
                    state.retry.run();
                    return true;
                });
            }
            // 尺寸与位置每帧给出，透明度跟这一组走。半透明途中不接点击。
            final double buttonWidth = button.preferredWidth(RETRY_HEIGHT);
            button.setBounds(centerX - buttonWidth * .5, cursor, buttonWidth, RETRY_HEIGHT);
            button.setHidden(false);
            button.setClickable(entering && fade >= .999f);
            button.setAlpha(host * fade);
        }
    }

    /** 字体还没解析出来时 {@code getFontHeight()} 是负数，那时退回 {@code text-sm} 的 CSS 行高。 */
    private static double lineHeight(CFontRenderer font) {
        final double box = font == null ? -1.0 : font.getFontHeight();
        return box > 0.0 ? box : SPlayerStyle.px(20);
    }
}

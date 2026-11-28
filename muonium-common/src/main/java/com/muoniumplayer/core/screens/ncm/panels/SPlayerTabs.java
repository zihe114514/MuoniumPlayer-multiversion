package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * SPlayer 的 {@code STabs type="bar" size="large"}：一排 {@code text-base h-10 px-3.5} 的文字标签，
 * 激活的那枚是主色加粗，底下压一条 {@code 24 × 3px} 的主色圆头短横。
 *
 * <p>短横是<b>滑</b>过去的：{@code transition-[left,width] duration-320 ease-[cubic-bezier(0.4,0,0.2,1)]}。
 * 所以它不挂在任何一枚标签下面，而是由容器自己按「当前标签的中心」一条连续地补间 ——
 * 切换时看到的是短横从旧标签滑到新标签，而不是旧的淡出、新的淡入。</p>
 *
 * <p>标签集可以换（歌手页的「专辑」只在有专辑时才出现）：{@link #tabs} 之后短横认新的下标。</p>
 */
public final class SPlayerTabs extends Panel {
    /** {@code h-10}、{@code px-3.5}、容器 {@code gap-3 pb-1}。 */
    private static final double TAB_HEIGHT = SPlayerStyle.px(40);
    private static final double TAB_PADDING_X = SPlayerStyle.px(14);
    private static final double TAB_GAP = SPlayerStyle.px(12);
    private static final double BOTTOM_PADDING = SPlayerStyle.px(4);
    /** 短横 {@code h-[3px]}、宽 24px，{@code bottom-0.5}（离容器底 2px）。 */
    private static final double BAR_WIDTH = SPlayerStyle.px(24);
    private static final double BAR_HEIGHT = SPlayerStyle.px(3);
    private static final double BAR_BOTTOM = SPlayerStyle.px(2);
    private static final double BAR_MS = 320.0;

    private final List<TabButton> tabButtons = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private int selected = -1;
    private Consumer<Integer> onSelect;
    /** 短横中心的补间：屏幕坐标。 */
    private double barCenter = Double.NaN;
    private double barFrom;
    private double barTarget = Double.NaN;
    private long barStartedAt;

    public SPlayerTabs() {
        this.setClickable(false);
        this.setBeforeRenderCallback(this::layout);
    }

    /** 换一套标签。已选下标超出范围时由调用方随后用 {@link #selected(int)} 指定。 */
    public SPlayerTabs tabs(String... labels) {
        this.tabButtons.clear();
        this.labels.clear();
        this.getChildren().clear();
        for (int index = 0; index < labels.length; index++) {
            this.labels.add(labels[index]);
            TabButton button = new TabButton(index);
            this.tabButtons.add(button);
            this.addChild(button);
        }
        return this;
    }

    public SPlayerTabs selected(int index) {
        this.selected = index;
        return this;
    }

    public int selected() {
        return this.selected;
    }

    public SPlayerTabs onSelect(Consumer<Integer> onSelect) {
        this.onSelect = onSelect;
        return this;
    }

    /** 整排的自然高度（含底部 {@code pb-1}）。 */
    public static double height() {
        return TAB_HEIGHT + BOTTOM_PADDING;
    }

    /** 整排的自然宽度：各标签宽之和加上它们之间的 {@code gap-3}。 */
    public double width() {
        double width = 0;
        for (TabButton button : this.tabButtons) width += button.naturalWidth();
        return width + Math.max(0, this.tabButtons.size() - 1) * TAB_GAP;
    }

    private void layout() {
        double x = 0;
        for (TabButton button : this.tabButtons) {
            button.setPosition(x, 0);
            button.setBounds(button.naturalWidth(), TAB_HEIGHT);
            x += button.getWidth() + TAB_GAP;
        }
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (this.selected < 0 || this.selected >= this.tabButtons.size()) return;
        TabButton active = this.tabButtons.get(this.selected);
        double next = active.getX() + active.getWidth() * .5;
        long now = System.nanoTime();
        // 第一次（或整排重排导致目标变了）直接落位：建页时不该从别处滑过来。
        if (Double.isNaN(this.barCenter) || Double.isNaN(this.barTarget)) {
            this.barCenter = next;
            this.barFrom = next;
            this.barTarget = next;
        } else if (next != this.barTarget) {
            this.barFrom = this.barCenter;
            this.barTarget = next;
            this.barStartedAt = now;
        }
        double age = (now - this.barStartedAt) / 1_000_000.0 / BAR_MS;
        this.barCenter = this.barFrom + (this.barTarget - this.barFrom)
                * TransitionCurveCache.MOTION_LAGGING.at(Math.max(0.0, Math.min(1.0, age)));
        double barTop = this.getY() + this.getHeight() - BAR_BOTTOM - BAR_HEIGHT;
        SPlayerStyle.fill(this.barCenter - BAR_WIDTH * .5, barTop, BAR_WIDTH, BAR_HEIGHT, BAR_HEIGHT * .5,
                SPlayerStyle.a(SPlayerStyle.primary(), 1.0, this.getAlpha()));
    }

    /** 一枚标签。宽度按常规与加粗两个字重里较宽的那个定，切换激活时整排不会抖。 */
    private final class TabButton extends Panel {
        private final int index;
        /** 激活程度（颜色在 200ms 里过渡）。 */
        private float activeShown;

        TabButton(int index) {
            this.index = index;
            this.setClickable(true);
            this.setShouldOverrideMouseCursor(true);
            this.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                if (mouseButton != 0 || SPlayerTabs.this.selected == this.index) return true;
                if (SPlayerTabs.this.onSelect != null) SPlayerTabs.this.onSelect.accept(this.index);
                return true;
            });
        }

        double naturalWidth() {
            String label = labels.get(this.index);
            return TAB_PADDING_X * 2 + Math.max(SPlayerStyle.textBase(false).getStringWidthD(label),
                    SPlayerStyle.textBase(true).getStringWidthD(label));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean active = SPlayerTabs.this.selected == this.index;
            this.activeShown = SPlayerStyle.approach(this.activeShown, active ? 1f : 0f);
            // 标签在页签元素里居中（SPlayer 的 tab 文字就是居中的），短横也按按钮中心摆——两者同中心。
            // 可用宽度给整个按钮：按钮宽本来就是「文字宽 + 两侧内边距」，严格大于文字宽，
            // 任何度量口径下都不会触发截断（曾按「按钮宽 − 两侧内边距」给，恰好等于文字宽，
            // 浮点一抖就整排截成一个「…」）。
            SPlayerStyle.textCentered(
                    active ? SPlayerStyle.textBase(true) : SPlayerStyle.textBase(false), labels.get(this.index),
                    this.getX(), this.getY() + this.getHeight() * .5, this.getWidth(),
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.onSurfaceVariant(), SPlayerStyle.primary(), this.activeShown),
                            1.0, this.getAlpha()));
        }
    }
}

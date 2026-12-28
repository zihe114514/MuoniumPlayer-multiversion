package com.muoniumplayer.core.rendering.ui;

import java.util.function.BooleanSupplier;

/** 每个可见区域只选一个提示。候选按绘制顺序覆盖，悬停计时随锚点切换或消失而重置。 */
final class TooltipLayer {
    private final BooleanSupplier enabled;
    private AbstractWidget<?> candidate;
    private AbstractWidget<?> anchor;
    private long sinceNanos;

    TooltipLayer(BooleanSupplier enabled) {
        this.enabled = enabled;
    }

    void beginFrame() {
        candidate = null;
    }

    void forget(AbstractWidget<?> button) {
        if (candidate == button) candidate = null;
        if (anchor == button) anchor = null;
    }

    void offer(AbstractWidget<?> layer, AbstractWidget<?> button, double mouseX, double mouseY) {
        if (!layer.testHovered(mouseX, mouseY) || button.getAlpha() <= .01f) return;
        // 滚动容器可能仍然绘制被裁掉的半行，沿用点击分发的视口判定。
        for (AbstractWidget<?> item = button; item != layer; item = item.getParent()) {
            if (item == null || item.isHidden() || !item.shouldClickChildren(mouseX, mouseY)) return;
        }
        candidate = button;
    }

    float finishFrame(long nowNanos, long delayMillis, long fadeMillis) {
        AbstractWidget<?> next = candidate != null && enabled.getAsBoolean() ? candidate : null;
        if (anchor != next) {
            anchor = next;
            sinceNanos = nowNanos;
        }
        if (anchor == null) return 0;
        double age = (nowNanos - sinceNanos) / 1_000_000.0;
        return (float) Math.max(0, Math.min(1, (age - delayMillis) / fadeMillis));
    }

    AbstractWidget<?> anchor() {
        return anchor;
    }
}

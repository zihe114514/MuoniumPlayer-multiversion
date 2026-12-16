package com.muoniumplayer.core.rendering.ui.control;

/**
 * 等高列表的可见区间 [first, end)。每个视口复用自己的窗口。
 * 物理行与逻辑行的绑定、退出通知、键盘焦点仍由控件树负责。
 */
public final class UniformRows {
    private int first;
    private int end;
    private double fraction;

    public void update(int count, double offset, double height, double stride, int before, int after) {
        if (count <= 0 || !(stride > 0)) {
            first = end = 0;
            fraction = 0;
            return;
        }
        double start = Math.max(0, offset);
        double base = Math.floor(start / stride);
        fraction = start / stride - base;
        first = (int) Math.min(count, Math.max(0, base - before));
        double bottom = Math.ceil((start + Math.max(0, height)) / stride);
        end = (int) Math.max(first, Math.min(count, bottom + after));
    }

    public int first() {
        return first;
    }

    public int end() {
        return end;
    }

    /** 固定槽位列表需要在滚动时保留首行露出的部分。 */
    public double fraction() {
        return fraction;
    }

    /** 读取当前槽位。数据可在绘制与输入之间缩短，不能沿用旧长度访问。 */
    public <T> T item(java.util.List<T> data, int slot) {
        if (slot < 0 || slot >= end - first || first + slot >= data.size()) return null;
        return data.get(first + slot);
    }

    public static double clampOffset(double offset, double content, double viewport) {
        return Math.max(0, Math.min(offset, content - viewport));
    }
}

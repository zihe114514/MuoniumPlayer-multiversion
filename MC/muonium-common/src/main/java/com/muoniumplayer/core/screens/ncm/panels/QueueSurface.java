package com.muoniumplayer.core.screens.ncm.panels;

/** 待播弹层与播放栏之间的交互契约。绘制和布局由 NCMScreen 负责。 */
public interface QueueSurface {

    /** 队列表面此刻是否处于打开状态（不含收起动画的尾段）。 */
    boolean isOpen();

    /** 收起动画播完之前仍然为 true：宿主据此决定要不要继续渲染这一帧。 */
    boolean isVisible();

    void setOpen(boolean open);

    default void toggle() {
        this.setOpen(!this.isOpen());
    }

    /** 触发按钮的右边缘（屏幕绝对 x）；表面贴着它对齐。 */
    void setAnchorRight(double right);

    /** 表面范围内的点击由它自己处理；返回 true 表示这一下已被吃掉，不再往下传。 */
    boolean consumeClick(double mouseX, double mouseY, int mouseButton);

    /** 滚轮停在表面里时，底下的歌单不能跟着一起滚。 */
    boolean capturesWheel(double mouseX, double mouseY);
}

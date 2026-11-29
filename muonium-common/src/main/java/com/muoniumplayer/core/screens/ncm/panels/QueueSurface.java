package com.muoniumplayer.core.screens.ncm.panels;

/**
 * 播放器底部那块「待播队列」表面的宿主契约：{@code NCMScreen} 只认这一组方法，
 * 不关心底下是经典布局的抽屉（{@link PlayQueuePanel}）还是 SPlayer 布局的弹层
 * （{@link QueuePopover}）。两者由 {@code NCMPlayerConfig.isSPlayerUiEnabled()} 二选一，
 * 不会同时存在。
 *
 * <p>坐标口径两者一致：宿主按内容区（{@code currentPanelBg}）的绝对坐标设 bounds，
 * {@link #setAnchorRight} 收的则是触发按钮的<b>屏幕绝对 x</b>，表面排版时自己减掉原点。</p>
 *
 * <p>装配与渲染（{@code onInit / setBounds / setAlpha / renderWidget}）不列在这里：两个实现
 * 都从 {@code NCMPanel} 继承，而那几个链式 setter 的返回类型是各实现自己的 {@code SELF}，
 * 接口上写不出一个对两边都成立的协变返回。宿主按 {@code NCMPanel} 调它们。</p>
 */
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

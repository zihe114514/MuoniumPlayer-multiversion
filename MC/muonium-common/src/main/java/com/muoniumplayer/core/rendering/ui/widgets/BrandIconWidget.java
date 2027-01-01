package com.muoniumplayer.core.rendering.ui.widgets;

import com.muoniumplayer.core.rendering.ui.AbstractWidget;

/**
 * 业务调用方提供图标绘制方法，控件负责位置和透明度。
 *
 * <p>做成组件而不是在父组件的回调里直接画：它要跟着父组件的 {@code alpha} 一起淡入淡出
 * （账号头像位的品牌层整层是靠 {@code veil} 的 alpha 切换的），而组件树的 alpha 是自动相乘的。</p>
 *
 * <p>尺寸在构造时就定死。{@code LabelWidget} 那种「渲染末尾回填尺寸」的组件不能在这里用：
 * 同一帧里旁边的文字要靠 {@code getWidth()} 算位置，而那时它还是 0。</p>
 */
public class BrandIconWidget extends AbstractWidget<BrandIconWidget> {

    @FunctionalInterface
    public interface Painter {
        void draw(double x, double y, double width, double height, int color);
    }

    private final Painter painter;

    public BrandIconWidget(Painter painter, double size) {
        this.painter = painter;
        this.setClickable(false);
        this.setBounds(size, size);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        painter.draw(this.getX(), this.getY(),
                this.getWidth(), this.getHeight(), this.getHexColor());
    }
}

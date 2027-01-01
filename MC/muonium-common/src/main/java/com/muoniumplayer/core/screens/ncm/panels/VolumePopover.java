package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.motion.ReversibleProgress;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.VolumeControl;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.RRect;

import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;

/**
 * 音量浮层（SPlayer {@code Toolbar.vue}）：悬停音量键时在它正上方弹出 {@code SPopover}，
 * {@code bg-surface-bright rounded-xl}，里面是一列 {@code w-7}：{@code h-30} 的<b>竖向</b>
 * {@code SSlider}（拇指 15、轨 5）加下方 {@code text-xs} 百分比。滚轮每次 ±5%。
 * 里面是与全屏页共用的 {@link VolumeControl}（拖动、滚轮步进、右键压游戏音乐都在它里面）。
 * 鼠标留在键或板上、或正在拖动时保持展开。
 */
final class VolumePopover extends AbstractWidget<VolumePopover> {
    private final SPlayerButton anchor;
    private final DoubleSupplier availableWidth;
    private final BooleanSupplier blocked;
    private final VolumeControl control = new VolumeControl();
    private final ReversibleProgress opening = new ReversibleProgress(480, 360, 48);
    private float reveal;
    private int displayed = -1;
    private String percent = "";
    private final ActionFeedback adjustment = new ActionFeedback();
    private boolean engaged;
    /** 最近一次指针还留在键或板上的时刻；离开后等一小段再收，给「挪到滑杆」留路。 */
    private long lastHoverNanos;
    private static final long CLOSE_DELAY_NANOS = 100_000_000L;
    /** 浮层自己的尺寸（CSS 像素口径，见 SPlayerStyle.UNIT）。 */
    private static final double SLIDER_HEIGHT = SPlayerStyle.px(120);
    private static final double PANEL_WIDTH = SPlayerStyle.px(28) + SPlayerStyle.px(24);
    private static final double PANEL_HEIGHT = SPlayerStyle.px(12) + SLIDER_HEIGHT
            + SPlayerStyle.px(8) + SPlayerStyle.px(16) + SPlayerStyle.px(8);
    private static final double GAP = SPlayerStyle.px(6);

    /** 浮层展开时它的矩形归它：点在上面不能落到底下的歌曲行。 */
    boolean covers(double mouseX, double mouseY) {
        return this.reveal > .3f && this.isHovered(mouseX, mouseY, getX(), getY(), getWidth(),
                getHeight() + GAP);
    }

    boolean acceptsWheel(double x, double y) {
        return covers(x, y) || (!anchor.isHidden() && isHovered(x, y, anchor.getX(), anchor.getY(),
                anchor.getWidth(), anchor.getHeight()));
    }

    VolumePopover(SPlayerButton anchor, DoubleSupplier availableWidth, BooleanSupplier blocked) {
        this.availableWidth = availableWidth;
        this.blocked = blocked;
        this.anchor = anchor;
        this.setClickable(false);
    }

    boolean engaged() { return engaged; }

    VolumeControl control() { return control; }

    void cancelPress() {
        this.engaged = false;
        this.control.hideVertical();
        this.lastHoverNanos = 0L;
        adjustment.reset();
        displayed = -1;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        double width = PANEL_WIDTH;
        double height = PANEL_HEIGHT;
        double localX = this.anchor.getRelativeX() + this.anchor.getWidth() * .5 - width * .5;
        localX = Math.max(SPlayerStyle.px(8), Math.min(availableWidth.getAsDouble() - width - SPlayerStyle.px(8), localX));
        // SPopover 的 sideOffset 是从<b>触发器自己的顶边</b>量起的，不是从播放栏顶边：
        // 音量键 40px 高、垂直居中在 80px 的播放栏里，键顶在 -20；从栏顶量会把浮层底边
        // 压到键的下半截上。浮层因此整体向上，正好悬在键的正上方。
        double localY = this.anchor.getRelativeY() - GAP - height;
        this.setBounds(localX, localY, width, height);
        boolean overAnchor = this.anchor.isHovering();
        boolean overPanel = this.reveal > .5f && this.isHovered(mouseX, mouseY, getX(), getY() - SPlayerStyle.px(4),
                getWidth(), getHeight() + SPlayerStyle.px(12));
        boolean modal = blocked.getAsBoolean();
        // 悬停展开、离开 100ms 后收起（SPopover 默认 closeDelay=100）：留一点空隙给「从键挪到滑杆」的路上。
        long now = SPlayerStyle.frameNanos();
        boolean hovering = !modal && (overAnchor || overPanel);
        if (hovering) this.lastHoverNanos = now;
        boolean open = !modal && (hovering || this.engaged
                || (this.lastHoverNanos != 0 && now - this.lastHoverNanos < CLOSE_DELAY_NANOS));
        double phase = opening.update(open, now, SheetClock.speed());
        this.reveal = PlaybackBarMotion.smooth(phase, 0, 1);
        if (this.reveal <= .01f) {
            if (!open) this.cancelPress();
            return;
        }
        float alpha = this.getAlpha() * this.reveal;
        double y = getY() + SPlayerStyle.px(6) * (1f - this.reveal);
        // shadow-lg：压在底板之前。浮层的底板是在本 onRender 里直画的（不是子组件），
        // 所以阴影也只能在这里直画——做成子组件会排到底板之后，把整块板压成灰的。
        // getX()/getY() 已是屏幕绝对坐标，与底板同一个矩形。
        Canvas canvas = SkijaGfx.canvas();
        if (canvas != null) {
            // SkijaGfx 的 Paint 是全局复用的单例（见 fillPaint），调用方不要 close。
            canvas.drawRRect(RRect.makeXYWH((float) getX(), (float) (y + SPlayerStyle.px(3)),
                            (float) width, (float) height, (float) SPlayerStyle.RADIUS_XL),
                    SkijaGfx.fillBlurred(SPlayerStyle.a(0x000000, .22, alpha),
                            (float) SPlayerStyle.px(8)));
        }
        SPlayerStyle.fill(getX(), y, width, height, SPlayerStyle.RADIUS_XL, SPlayerStyle.a(SPlayerStyle.bright(), 1.0, alpha));
        SPlayerStyle.stroke(getX(), y, width, height, SPlayerStyle.RADIUS_XL, SPlayerStyle.px(1),
                SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
        // 竖向 SSlider：轨道居中于这块板，值从下往上长。
        double trackCenterX = getX() + width * .5;
        double trackTop = y + SPlayerStyle.px(12);
        this.control.renderVertical(mouseX, mouseY, trackCenterX, trackTop, SLIDER_HEIGHT, alpha, modal);
        this.engaged = this.control.isVerticalDragging();
        // 百分比：text-xs tabular-nums，位置固定按「100%」的宽度居中，数字变化时不左右跳。
        CFontRenderer font = SPlayerStyle.textXs(false);
        int next = (int) Math.round(VolumeControl.gainToPosition(CloudMusic.displayVolume()) * 100.0);
        if (displayed != next) {
            if (displayed >= 0) adjustment.click();
            displayed = next;
            percent = next + "%";
        }
        adjustment.update(engaged, engaged, now);
        float caption = PlaybackBarMotion.smooth(phase, .18, 1);
        double size = .92 + .08 * caption + .07 * adjustment.press() + .04 * adjustment.rebound();
        int ink = SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), adjustment.press());
        SPlayerStyle.textScaled(font, percent, trackCenterX - font.getStringWidthD(percent) * size * .5,
                trackTop + SLIDER_HEIGHT + SPlayerStyle.px(16 + 3 * (1 - caption)), width,
                SPlayerStyle.a(ink, caption, alpha), size);
    }

}

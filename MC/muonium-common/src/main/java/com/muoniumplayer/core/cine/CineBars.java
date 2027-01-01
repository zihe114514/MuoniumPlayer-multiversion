package com.muoniumplayer.core.cine;

import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaShapes;
import io.github.humbleui.skija.Canvas;

/**
 * 卡点运镜的电影黑边：运镜激活时在画面上下各画一条黑带（宽高比造型）。
 *
 * <p>每侧高度 = 屏高 × {@code CineSettings.cinematicBarPercent()}；13% ≈ 2.39:1 @ 16:9。
 * 与转场遮罩同一条帧末 Skija 合成链（见 {@link CineTransition} 的渲染路径注释）。</p>
 *
 * <p><b>坐标系</b>：这里画在 Skija 画布上，而画布的单位是 <b>GUI 逻辑单位</b>
 * （{@code SkijaHost.beginFrame()} 已按 {@code 帧缓冲/GUI} 压过一层 scale），所以宽高必须取
 * {@link SkijaHost#guiWidth()} / {@link SkijaHost#guiHeight()}。<b>不能</b>用
 * {@code RenderSystem.getLayoutWidth()}（那是「物理宽归一到 ≤1920 再对折」的布局轴）——
 * 灵动岛与频谱在同一个合成链里都额外压了 {@code WindowAdaptiveScale.correction} 才把布局轴
 * 换回画布单位，本类没有那一层，直接用布局轴会按 GUI 缩放档位放大：1080p + GUI 缩放 4 时
 * 黑边会占掉一半屏高、下黑边整条落在画布之外。</p>
 */
public final class CineBars {

    private CineBars() {
    }

    /** 树侧 HUD 回调每帧调。 */
    public static void render() {
        float fraction = CineDirector.cinematicBarFraction();
        if (fraction <= 0f) return;
        Canvas canvas = SkijaGfx.canvas();
        if (!SkijaGfx.active() || canvas == null) return;
        double width = SkijaHost.guiWidth();
        double height = SkijaHost.guiHeight();
        if (width <= 0d || height <= 0d) return;
        double barHeight = height * Math.min(1d, fraction);
        if (barHeight <= 0.5d) return;
        SkijaShapes.rect(0d, 0d, width, barHeight, 0xFF000000);
        SkijaShapes.rect(0d, height - barHeight, width, height, 0xFF000000);
    }
}

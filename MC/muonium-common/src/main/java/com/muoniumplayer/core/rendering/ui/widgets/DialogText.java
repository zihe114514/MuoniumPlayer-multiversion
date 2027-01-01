package com.muoniumplayer.core.rendering.ui.widgets;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.GlyphInkMetrics;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** 弹层图标按字体方格对齐，正文按实际墨迹居中。 */
public final class DialogText {
    private DialogText() {
    }

    public static CFontRenderer iconFont(double box) {
        if (box <= 14) return FontManager.partyIcon24;
        if (box <= 18) return FontManager.partyIcon32;
        if (box <= 24) return FontManager.partyIcon40;
        return FontManager.partyIcon56;
    }

    private record Square(long revision, char glyph, GlyphInkMetrics metrics) {}

    // 只缓存度量值。字体替换后旧键可回收，同一字体的度量版本变化时重新测量。
    private static final Map<CFontRenderer, Square> SQUARES = new WeakHashMap<>();

    private static synchronized GlyphInkMetrics square(CFontRenderer font, char glyph) {
        if (font == null) return null;
        Square cached = SQUARES.get(font);
        long revision = font.metricsRevision();
        if (cached == null || cached.revision != revision || cached.glyph != glyph) {
            cached = new Square(revision, glyph, GlyphInkMetrics.of(font, glyph));
            SQUARES.put(font, cached);
        }
        return cached.metrics;
    }

    public static LabelWidget icon(AbstractWidget<?> host, Supplier<String> glyph, double box,
                                   DoubleSupplier cx, DoubleSupplier cy, IntSupplier color, char frame) {
        CFontRenderer font = iconFont(box);
        LabelWidget label = new LabelWidget(glyph, font);
        host.addChild(label);
        label.setClickable(false).setBeforeRenderCallback(() -> {
            label.setColor(color.getAsInt());
            placeIcon(label, font, cx.getAsDouble(), cy.getAsDouble(), frame);
        });
        return label;
    }

    public static void placeIcon(LabelWidget widget, CFontRenderer font, double cx, double cy, char frame) {
        GlyphInkMetrics square = square(font, frame);
        if (square == null) {
            widget.setPosition(cx - widget.getWidth() * .5, cy - widget.getHeight() * .5);
            return;
        }
        widget.setPosition(square.alignCenterX(cx), square.alignCenterY(cy));
    }

    /**
     * 让一行文字的<b>墨迹</b>中心落在 {@code centerY} 上，返回该传给 {@code setPosition} 的 y。
     *
     * <p>「文字看着没居中」的根因：数字只有大写高度，中文占满字身，两者共享基线，所以按行盒
     * （{@code getHeight()}）摆出来的同一行里，"1.4.1" 会明显比旁边的"已登录"高几像素。</p>
     */
    public static double inkTop(final LabelWidget label, final double centerY) {
        GlyphInkMetrics ink = GlyphInkMetrics.of(label.getFont(), inkProbe(label.getLabel()));
        if (ink == null) return centerY - label.getHeight() * .5;
        return ink.alignCenterY(centerY);
    }

    /**
     * 一行文字的<b>墨迹</b>高度（逻辑像素），量不出来退回行盒高度。
     *
     * <p>给同一行里的图形记号定尺寸用：字号档位、中日韩与拉丁的字身差别都很大，写死一个
     * "图标多大"迟早和某一行的文字对不上。按旁边那行文字自己的墨迹量，换字体换字号都跟着走。</p>
     */
    public static double labelInkHeight(final LabelWidget label) {
        GlyphInkMetrics ink = GlyphInkMetrics.of(label.getFont(), inkProbe(label.getLabel()));
        if (ink == null || ink.height <= 0) return label.getHeight();
        return ink.height;
    }

    /** 优先拿中日韩字符量墨迹带：它们占满字身，按它居中之后夹在中间的数字与拉丁字母也在带内。 */
    private static char inkProbe(final String text) {
        char latin = 0;
        if (text != null) {
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c <= ' ') continue;
                if (c >= 0x2E80) return c;
                if (latin == 0) latin = c;
            }
        }
        return latin == 0 ? '\u4e2d' : latin;
    }
}

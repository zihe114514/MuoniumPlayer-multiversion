package com.muoniumplayer.core.screens.hudstudio;

import java.util.ArrayList;
import java.util.List;

/**
 * 工作室界面层的文字折行，口径同设置弹层的 {@code SPlayerSettingsSheet.wrap}。
 * 宽度走 {@link StudioPanel#width}（生产量真实字体，单测换估算度量），所以量高与绘制折出同样的行。
 */
final class StudioText {

    private StudioText() {
    }

    /**
     * 按宽度折行：逐码点累加宽度，放不下就另起一行。
     *
     * <p>不能用 {@code CFontRenderer.trim} 来切：它是「截断 + 省略号」，切出来的每一行末尾都会带三个点。
     * 说明文案以中文为主，没有空格可断，所以按码点逐个累加。</p>
     *
     * @param designWidth 布局轴宽（已乘缩放）
     */
    static List<String> wrap(String text, double designWidth, double size, boolean bold) {
        double unit = StudioSkin.unit();
        return wrap(text, designWidth, glyph -> StudioPanel.width(glyph, size, bold) * unit);
    }

    /** 同上，宽度由调用方给：每段文字换到布局轴之后的宽度。 */
    static List<String> wrap(String text, double maxWidth, java.util.function.ToDoubleFunction<String> measure) {
        List<String> lines = new ArrayList<String>();
        if (text == null || text.isBlank() || maxWidth <= 0) return lines;
        StringBuilder line = new StringBuilder();
        double lineWidth = 0;
        for (int i = 0; i < text.length(); ) {
            int next = i + Character.charCount(text.codePointAt(i));
            String glyph = text.substring(i, next);
            double glyphWidth = measure.applyAsDouble(glyph);
            if (lineWidth + glyphWidth > maxWidth && line.length() > 0) {
                lines.add(line.toString().trim());
                line.setLength(0);
                lineWidth = 0;
                if (glyph.isBlank()) {
                    i = next;
                    continue;
                }
            }
            line.append(glyph);
            lineWidth += glyphWidth;
            i = next;
        }
        if (line.length() > 0 && !line.toString().isBlank()) lines.add(line.toString().trim());
        return lines;
    }
}

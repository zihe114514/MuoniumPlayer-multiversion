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
            // 能放下的英文词、数字和标点与前一字保持在一起，避免在窄栏里切断 Blossom 等名称。
            if (isWord(text.charAt(i))) {
                int end = next;
                while (end < text.length() && isWord(text.charAt(end))) end++;
                if (measure.applyAsDouble(text.substring(i, end)) <= maxWidth) next = end;
            }
            while (next < text.length() && "，。、：；！？」）".indexOf(text.charAt(next)) >= 0
                    && measure.applyAsDouble(text.substring(i, next + 1)) <= maxWidth) next++;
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
        if (lines.size() > 1) {
            int last = lines.size() - 1;
            String tail = lines.get(last), prior = lines.get(last - 1);
            if (tail.length() == 1 && prior.length() >= 4) {
                int split = prior.offsetByCodePoints(prior.length(), -1);
                String joined = prior.substring(split) + tail;
                if (!isWord(prior.charAt(split)) && measure.applyAsDouble(joined) <= maxWidth) {
                    lines.set(last - 1, prior.substring(0, split));
                    lines.set(last, joined);
                }
            }
        }
        return lines;
    }

    private static boolean isWord(char ch) {
        return ch < 128 && (Character.isLetterOrDigit(ch) || ch == '-' || ch == '%');
    }
}

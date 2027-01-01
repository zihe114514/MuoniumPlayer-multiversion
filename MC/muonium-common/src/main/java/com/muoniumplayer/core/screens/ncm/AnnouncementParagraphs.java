package com.muoniumplayer.core.screens.ncm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 段距不占正文行数。长文用行首坐标定位可见行，收起后仍然能显示三行文字。 */
final class AnnouncementParagraphs {
    static final double LINE_HEIGHT = 25;
    private final String[] lines;
    private final double[] tops;
    private final boolean[] headings;

    @FunctionalInterface
    interface Wrap {
        String[] lines(String paragraph, boolean heading);
    }

    AnnouncementParagraphs(String[] lines) {
        this.lines = lines;
        this.tops = new double[lines.length];
        this.headings = new boolean[lines.length];
        for (int i = 0; i < lines.length; i++) tops[i] = i * LINE_HEIGHT;
    }

    static AnnouncementParagraphs layout(String text, Wrap wrap) {
        String[] paragraphs = text.split("\\r?\\n");
        List<String> lines = new ArrayList<>();
        List<Integer> breaks = new ArrayList<>();
        List<Integer> headings = new ArrayList<>();
        boolean gap = false;
        for (int i = 0; i < paragraphs.length; i++) {
            String paragraph = paragraphs[i];
            if (paragraph.isBlank()) {
                gap = true;
                continue;
            }
            // 更新日志里的独立短标题后跟项目列表。仅改变字重，不改清单内容。
            boolean heading = (i == 0 || gap) && i + 2 < paragraphs.length
                    && paragraphs[i + 1].isBlank() && paragraphs[i + 2].startsWith("- ")
                    && paragraph.length() <= 36 && !paragraph.startsWith("- ");
            if (gap && !lines.isEmpty()) breaks.add(lines.size());
            gap = false;
            for (String line : wrap.lines(paragraph, heading)) {
                if (heading) headings.add(lines.size());
                lines.add(line);
            }
        }
        var layout = new AnnouncementParagraphs(lines.toArray(String[]::new));
        for (int index : headings) layout.headings[index] = true;
        int at = 0;
        double extra = 0;
        for (int i = 0; i < layout.lines.length; i++) {
            if (at < breaks.size() && breaks.get(at) == i) {
                extra += layout.headings[i] ? 18 : 10;
                at++;
            }
            layout.tops[i] += extra;
        }
        return layout;
    }

    String[] lines() { return lines; }
    boolean heading(int index) { return headings[index]; }
    double top(int index) { return tops[index]; }
    double height(int count) { return count == 0 ? 0 : tops[count - 1] + LINE_HEIGHT; }

    int firstLine(double offset) {
        int result = Arrays.binarySearch(tops, offset);
        return result >= 0 ? result : Math.max(0, -result - 2);
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import java.util.ArrayList;
import java.util.List;

/** 更新说明按段落换行，短提示最多展示两行。 */
final class UpdateNoticeText {
    private UpdateNoticeText() {}

    static String[] caption(String[] lines, double width, CFontRenderer font) {
        if (lines.length <= 2) return lines;
        return new String[]{lines[0], font == null ? lines[1] : font.trim(lines[1] + "…", width)};
    }

    static String[] wrap(String[] paragraphs, double contentWidth, CFontRenderer font) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : paragraphs) {
            String text = paragraph.trim();
            if (text.isEmpty()) continue;
            String[] wrapped = NcmExpressive.wrap(font, text, Math.max(1, contentWidth));
            if (wrapped.length == 0) lines.add(text);
            else for (String line : wrapped) lines.add(line);
        }
        return lines.toArray(new String[0]);
    }
}

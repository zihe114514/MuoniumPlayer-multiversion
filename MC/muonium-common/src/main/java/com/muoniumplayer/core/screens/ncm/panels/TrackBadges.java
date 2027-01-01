package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/** 一行共用一次排版。标题预留宽度和实际绘制使用同一组可见标签。 */
final class TrackBadges extends Panel {
    private static final double HEIGHT = 7, RADIUS = 1.75, MIN_WIDTH = 14, PAD_X = 2.5;
    private static final double TITLE_GAP = 2, GAP = 1.5;
    private final java.util.List<Badge> items = new java.util.ArrayList<>();
    private final java.util.List<Badge> visible = new java.util.ArrayList<>();
    private final Badge explicit;
    private Badge status;
    private CFontRenderer measuredFont, measuredReference;
    private long revision, referenceRevision;
    private String lastTitle;
    private CFontRenderer titleFont, titleReference;
    private long titleRevision, titleReferenceRevision;
    private double titleCenter;

    enum Tone { ACCENT, MUTED, SOURCE, ATMOS, EXPLICIT, UNBLOCKED, GREY }

    TrackBadges(boolean dirty) {
        explicit = dirty ? new Badge("E", Tone.EXPLICIT, false) : null;
        setClickable(false);
    }

    void add(String label, Tone tone, boolean trialOnly) {
        items.add(new Badge(label, tone, trialOnly));
    }

    // 翻译名带颜色码。只在换歌时去掉格式，再用当前字体的墨迹中心对齐整行。
    double titleInkCenter(CFontRenderer font, String title, double lineHeight) {
        if (font == null) return lineHeight * .5;
        CFontRenderer reference = FontManager.pf50bold;
        long refRevision = reference == null ? 0 : reference.metricsRevision();
        if (!title.equals(lastTitle) || titleFont != font || titleRevision != font.metricsRevision()
                || titleReference != reference || titleReferenceRevision != refRevision) {
            String plain = title.indexOf('\u00a7') < 0 ? title : CFontRenderer.stripControlCodes(title);
            titleCenter = inkCenter(font, plain, lineHeight);
            lastTitle = title;
            titleFont = font;
            titleRevision = font.metricsRevision();
            titleReference = reference;
            titleReferenceRevision = refRevision;
        }
        return titleCenter;
    }

    // 小字号的墨迹盒会取整。用同一粗体栈的大字号测量相对基线的距离，再换回实际字号。
    // drawGlyphsOn 的基线位于 y - 2 + baselineOffset，各字号的行盒不能直接按比例缩放。
    static double inkCenter(CFontRenderer font, String text, double lineHeight) {
        CFontRenderer reference = FontManager.pf50bold;
        if (reference != null && reference.sizePx > font.sizePx) {
            var bounds = reference.getGlyphBounds(text);
            if (bounds != null) {
                double middle = bounds.getTop() + bounds.getHeight() * .5;
                double offset = opticalCenter(reference, text, middle) - (reference.getBaselineOffset() - 2);
                // 小字栅格化后重心略偏上，按字号补偿，不随标签文案分别挪动。
                double lift = font == FontManager.pf10bold ? .08 : 0;
                return font.getBaselineOffset() - 2 + offset * font.sizePx / reference.sizePx - lift;
            }
        }
        var ink = font.getGlyphBounds(text);
        return ink == null ? lineHeight * .5 : ink.getTop() + ink.getHeight() * .5;
    }

    // 只看整串最高和最低的像素会让个别下伸字母、括号拉偏整行。
    // 按各字形面积估算正文重心，保留两成外框权重，避免标点和上下伸部贴边。
    private static double opticalCenter(CFontRenderer reference, String text, double middle) {
        double weighted = 0, total = 0;
        for (int i = 0; i < text.length(); ) {
            int point = text.codePointAt(i);
            int next = i + Character.charCount(point);
            if (Character.isLetterOrDigit(point)) {
                var glyph = reference.getGlyphBounds(text.substring(i, next));
                if (glyph != null) {
                    double weight = glyph.getWidth() * glyph.getHeight();
                    weighted += weight * (glyph.getTop() + glyph.getHeight() * .5);
                    total += weight;
                }
            }
            i = next;
        }
        return total == 0 ? middle : middle + (weighted / total - middle) * .8;
    }

    double layout(double available, boolean trial, String statusLabel, boolean unblocked) {
        visible.clear();
        CFontRenderer font = FontManager.pf10bold;
        if (font == null || available <= 0) {
            setBounds(0, HEIGHT);
            return 0;
        }
        CFontRenderer reference = FontManager.pf50bold;
        long currentRevision = reference == null ? 0 : reference.metricsRevision();
        boolean remeasure = font != measuredFont || revision != font.metricsRevision()
                || reference != measuredReference || currentRevision != referenceRevision;
        if (remeasure) {
            for (int i = 0; i < items.size(); i++) items.get(i).measure(font);
            if (explicit != null) explicit.measure(font);
            measuredFont = font;
            revision = font.metricsRevision();
            measuredReference = reference;
            referenceRevision = currentRevision;
        }
        Tone tone = unblocked ? Tone.UNBLOCKED : Tone.GREY;
        if (statusLabel.isEmpty()) {
            status = null;
        } else if (status == null || !status.label.equals(statusLabel) || status.tone != tone) {
            status = new Badge(statusLabel, tone, false);
            status.measure(font);
        } else if (remeasure) {
            status.measure(font);
        }

        // 行尾状态优先留位，所有可见标签从歌名末端起紧排，不为缺失的标签占位。
        double used = TITLE_GAP - GAP;
        boolean showStatus = status != null && used + GAP + status.width <= available;
        if (showStatus) used += GAP + status.width;
        boolean showExplicit = explicit != null && used + GAP + explicit.width <= available;
        if (showExplicit) used += GAP + explicit.width;
        for (int i = 0; i < items.size(); i++) {
            Badge item = items.get(i);
            if (item.trialOnly && !trial) continue;
            if (used + GAP + item.width > available) break;
            used += GAP + item.width;
            visible.add(item);
        }
        if (showExplicit) visible.add(explicit);
        if (showStatus) visible.add(status);
        if (visible.isEmpty()) used = 0;
        setBounds(used, HEIGHT);
        return used;
    }

    @Override public void onRender(double mouseX, double mouseY) {
        double x = getX() + TITLE_GAP;
        for (int i = 0; i < visible.size(); i++) {
            Badge item = visible.get(i);
            item.draw(measuredFont, x, getY(), getAlpha());
            x += item.width + GAP;
        }
    }

    private static final class Badge {
        final String label;
        final Tone tone;
        final boolean trialOnly;
        double width, dx, dy;

        Badge(String label, Tone tone, boolean trialOnly) {
            this.label = label;
            this.tone = tone;
            this.trialOnly = trialOnly;
        }

        void measure(CFontRenderer font) {
            var ink = font.getGlyphBounds(label);
            double w = ink == null ? font.getStringWidthD(label) : ink.getWidth();
            width = tone == Tone.EXPLICIT ? HEIGHT : Math.max(MIN_WIDTH, Math.ceil(w + 2 * PAD_X));
            dx = (width - w) * .5 - (ink == null ? 0 : ink.getLeft());
            dy = HEIGHT * .5 - inkCenter(font, label, font.getFontHeight());
        }

        void draw(CFontRenderer font, double x, double y, float alpha) {
            int fill = switch (tone) {
                case ACCENT -> NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
                case MUTED, GREY -> NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER);
                case EXPLICIT -> NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
                case UNBLOCKED -> 0x2E9E5B;
                case SOURCE -> 0x3D5AFE;
                case ATMOS -> 0x7B4DFF;
            };
            int foreground = switch (tone) {
                case MUTED -> SPlayerStyle.onSurface();
                case GREY -> NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
                case EXPLICIT -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT);
                case ACCENT -> SPlayerStyle.onPrimary();
                default -> 0xFFFFFF;
            };
            SPlayerStyle.fill(x, y, width, HEIGHT, RADIUS, SPlayerStyle.a(fill, .92, alpha));
            font.drawString(label, x + dx, y + dy, SPlayerStyle.a(foreground, 1, alpha));
        }
    }
}

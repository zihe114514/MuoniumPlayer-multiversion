package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;

/**
 * 设置栏正文的画法：分节标题 + 一列条目卡，每张卡左「标签 + 说明」、右一枚控件。
 *
 * <p>规格是 SPlayer 的 {@code SettingsContent.vue}：卡片 {@code rounded-xl bg-surface-panel px-4 py-3.5}，
 * 描边 {@code border-outline-variant/15}（zinc 灰，不是主题色），悬停时描边提到 /40 并叠一层
 * {@code bg-primary/3}；标签 {@code text-base}，说明 {@code text-sm text-on-surface-variant/70}。
 * 分区标题是 {@code h3 text-lg} 前面一根 {@code 3×16} 的主色竖条。</p>
 *
 * <p>只画不判定：行与控件的矩形全部来自 {@link StudioPanel.Layout}。</p>
 */
final class StudioRowPainter {

    private StudioRowPainter() {
    }

    /** 画整个正文（不含浮层）。行要裁在正文区里，滚出去的不画。 */
    static void paint(StudioPanel.Layout layout, StudioEdit edit, StudioTweens tweens,
                      double mouseX, double mouseY, float pageAlpha, long now) {
        CFontRenderer titleFont = StudioSkin.font(SettingsMetrics.BODY, false);
        CFontRenderer descFont = StudioSkin.font(SettingsMetrics.SMALL, false);
        int index = 0;
        boolean pointer = layout.body.contains(mouseX, mouseY)
                && edit.openChoice() == null && edit.openColor() == null && !edit.dragging();
        for (StudioPanel.Row row : layout.rows) {
            if (!intersects(row.box, layout.body)) continue;
            float alpha = pageAlpha * tweens.reveal(index++, now);
            if (row.sectionTitle != null) {
                section(row, alpha);
                continue;
            }
            card(row, edit, tweens, alpha, now, pointer && row.box.contains(mouseX, mouseY));
            double dim = tweens.lock(row.entry, !row.interactive, now);
            label(row, titleFont, alpha * (float) (1 - .48 * dim));
            description(row, descFont, alpha * (float) (1 - .40 * dim));
            StudioControls.paint(row, tweens, edit, mouseX, pointer && row.interactive && row.hitBox().contains(mouseX, mouseY), alpha, now);
        }
    }

    private static boolean intersects(HudItem.Rect a, HudItem.Rect b) {
        return a.x < b.right() && a.right() > b.x && a.y < b.bottom() && a.bottom() > b.y;
    }

    /** 卡片底、描边与悬停高亮。 */
    private static void card(StudioPanel.Row row, StudioEdit edit, StudioTweens tweens,
                             float alpha, long now, boolean inside) {
        double hovered = tweens.card(row.entry).update(
                edit.active(row.entry) ? 1 : row.interactive && inside ? .65 : 0, now);
        StudioDraw.fill(row.box, SettingsMetrics.ROW_RADIUS, StudioSkin.a(StudioSkin.colors().panel(), 1, alpha));
        StudioDraw.stroke(row.box, SettingsMetrics.ROW_RADIUS, 1,
                StudioSkin.a(StudioSkin.mix(StudioSkin.colors().outlineVariant(), StudioSkin.colors().primary(), hovered),
                        .15 + .55 * hovered, alpha));
        double touch = tweens.pulse(row.entry, now);
        if (hovered > .001 || touch > .001) {
            StudioDraw.fill(row.box, SettingsMetrics.ROW_RADIUS,
                    StudioSkin.a(StudioSkin.colors().primary(), .085 * hovered + .08 * touch, alpha));
        }
    }

    /** 标签：在自己的 CSS 行盒（24 高）里按墨迹居中。 */
    private static void label(StudioPanel.Row row, CFontRenderer font, float alpha) {
        double lineHeight = StudioSkin.u(SettingsMetrics.BODY_LINE);
        double indent = row.interactive ? 0 : StudioSkin.u(16);
        if (indent > 0) com.muoniumplayer.core.rendering.SPlayerIcons.draw(
                com.muoniumplayer.core.rendering.SPlayerIcons.LOCK, row.label.x + StudioSkin.u(6),
                row.label.y + lineHeight * .5, StudioSkin.u(12), StudioSkin.a(StudioSkin.colors().onSurface(), .82, alpha));
        StudioDraw.text(font, row.entry.getLabel(), row.label.x + indent, row.label.y + lineHeight * .5,
                row.label.width - indent, StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
    }

    /** 说明：折行后逐行画，行盒 20 高，与标签隔 2px。折行走与量高同一个度量，画出来的行数才对得上。 */
    private static void description(StudioPanel.Row row, CFontRenderer font, float alpha) {
        if (row.descriptionLines <= 0) return;
        double lineHeight = StudioSkin.u(SettingsMetrics.BODY_LINE);
        double lineHeightSmall = StudioSkin.u(SettingsMetrics.SMALL_LINE);
        double y = row.label.y + lineHeight + StudioSkin.u(2);
        for (String line : row.lines) {
            StudioDraw.text(font, line, row.label.x, y + lineHeightSmall * .5, row.label.width,
                    StudioSkin.a(StudioSkin.muted(), .98, alpha));
            y += lineHeightSmall;
        }
    }

    /** 分节标题：{@code 3×16} 主色竖条 + 18px 粗体，两者同一条中线。 */
    private static void section(StudioPanel.Row row, float alpha) {
        double tickW = StudioSkin.u(3), tickH = StudioSkin.u(16);
        double center = row.box.y + StudioSkin.u(SettingsMetrics.SECTION_TITLE_LINE) * .5;
        StudioDraw.fill(new HudItem.Rect(row.box.x + StudioSkin.u(4), center - tickH * .5, tickW, tickH),
                1.5, StudioSkin.a(StudioSkin.colors().primary(), 1, alpha));
        StudioDraw.text(StudioSkin.font(SettingsMetrics.SECTION, true), row.sectionTitle,
                row.box.x + StudioSkin.u(4) + tickW + StudioSkin.u(8), center,
                Math.max(1, row.box.width - StudioSkin.u(20)),
                StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
    }
}

package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * HUD 工作室的<b>舞台</b>画法：遮罩、每块组件的边框与把手、拖动时的参考线与读数。
 *
 * <p>真实 HUD 已经画在下面（各树的 HUD 回调放行）；这里只加编辑框。观感与界面层同一套：
 * SPlayer 的语义色、按设计字号派生的字体、{@code StudioSkin} 的尺寸。</p>
 */
final class StudioPainter {

    private final double mouseX, mouseY;

    StudioPainter(double mouseX, double mouseY) {
        this.mouseX = mouseX;
        this.mouseY = mouseY;
    }

    // ──────────────────────────── 遮罩 ────────────────────────────

    /** 把游戏画面压暗，让 HUD 与界面层浮出来。 */
    void backdrop(double width, double height, double alpha) {
        SPlayerStyle.fill(0, 0, width, height, 0, SPlayerStyle.a(0x000000, alpha, 1f));
    }

    // ──────────────────────────── 舞台 ────────────────────────────

    /**
     * 每块组件的边框、选中块的把手、拖动时的参考线与读数。
     *
     * <p>关着的组件也画一个淡框，让人知道它在这儿、可以从顶栏把眼睛打开。</p>
     */
    void stage(StudioDrag drag, StudioDrag.Bounds bounds, double layoutWidth, double layoutHeight,
               double shown, StudioTweens tweens, long now, boolean pointer, String feedback, long feedbackUntil) {
        HudItem selected = drag.selected();
        double line = Math.max(1, StudioSkin.u(.75));
        double aligned = tweens.snapEmphasis(!drag.guides().isEmpty(), now);
        int guide = SPlayerStyle.a(StudioSkin.colors().primary(), (.42 + .36 * aligned) * shown, 1f);
        for (double[] g : drag.guides()) {
            if (g[2] >= g[3]) {
                SPlayerStyle.line(g[0], g[1], g[0] + g[2], g[1], line, guide);
            } else {
                SPlayerStyle.line(g[0], g[1], g[0], g[1] + g[3], line, guide);
            }
        }

        for (HudItem item : HudItem.values()) {
            if (!item.onScreen()) continue;
            HudItem.Rect r = bounds.of(item);
            if (r == null) continue;
            boolean on = item.visible();
            boolean isSelected = item == selected;
            double hover = tweens.stageHover(item, pointer && !isSelected && r.contains(mouseX, mouseY), now);
            if (isSelected) {
                // 选中：主色描边 + 四角白底主色边的把手。
                SPlayerStyle.stroke(r.x, r.y, r.width, r.height, u(6), Math.max(1, u(1.25 + .55 * aligned)),
                        SPlayerStyle.a(StudioSkin.colors().primary(), .95 * shown, 1f));
                for (double[] handle : StudioGeometry.handleRects(r, StudioGeometry.handleSize(StudioSkin.unit()), item)) {
                    double radius = handle[2] * .5;
                    SPlayerStyle.fill(handle[0], handle[1], handle[2], handle[3], radius,
                            SPlayerStyle.a(0xFFFFFF, .96 * shown, 1f));
                    SPlayerStyle.stroke(handle[0], handle[1], handle[2], handle[3], radius,
                            Math.max(1, u(1)), SPlayerStyle.a(StudioSkin.colors().primary(), .9 * shown, 1f));
                }
            } else {
                // 未选中：白色细框；开着的比关着的清楚，悬停再亮一档。
                double a = on ? (.34 + .36 * hover) : .18;
                SPlayerStyle.stroke(r.x, r.y, r.width, r.height, u(6), Math.max(1, u(1)),
                        SPlayerStyle.a(StudioSkin.mix(0xFFFFFF, StudioSkin.colors().primary(), .55 * hover), a * shown, 1f));
            }
            if (isSelected && drag.bubble() == null) nameTag(item, r, shown);
        }

        // 没有任何选中时在底部给一句操作提示：工作室没有文档，第一次进来的人不知道能拖、能滚。
        if (!drag.isDragging() && drag.bubble() == null) {
            boolean active = feedback != null && now < feedbackUntil;
            String hint = active ? feedback : selected == null ? "拖动组件调整位置 · 滚轮调大小 · 点眼睛显示或隐藏"
                    : "Ctrl+Z 撤销布局调整 · Ctrl+Y 重做";
            double fade = active ? Math.min(1, (feedbackUntil - now) / 220_000_000.0) : .78;
            CFontRenderer font = StudioSkin.font(SettingsMetrics.SMALL, false);
            double w = Math.min(layoutWidth, StudioSkin.width(font, hint) + u(28));
            double y = layoutHeight - u(26) + u(4) * (1 - fade);
            SPlayerStyle.fill((layoutWidth - w) * .5, y - u(14), w, u(28), u(14),
                    StudioSkin.a(StudioSkin.colors().bright(), .92 * shown * fade, 1f));
            SPlayerStyle.textCentered(font, hint, 0, y, layoutWidth,
                    StudioSkin.a(StudioSkin.colors().onSurface(), shown * fade, 1f));
        }

        String bubble = drag.bubble();
        if (bubble != null && selected != null) {
            HudItem.Rect r = bounds.of(selected);
            if (r != null) readout(selected.title + "  " + bubble, r, shown, layoutWidth, layoutHeight);
        }
    }

    /** 选中块左上角的组件名：小字标签，告诉人现在选中的是哪一块。 */
    private void nameTag(HudItem item, HudItem.Rect r, double shown) {
        CFontRenderer font = StudioSkin.font(SettingsMetrics.TINY, true);
        double padX = u(8), h = u(22);
        double w = StudioSkin.width(font, item.title) + padX * 2;
        double x = r.x, y = r.y - h - u(6);
        if (y < u(4)) y = r.bottom() + u(6);
        HudItem.Rect tag = new HudItem.Rect(x, y, w, h);
        StudioDraw.fill(tag, SettingsMetrics.RADIUS_MD, StudioSkin.a(StudioSkin.colors().primary(), .92 * shown, 1f));
        StudioDraw.text(font, item.title, tag.x + padX, tag.y + tag.height * .5, w - padX * 2,
                StudioSkin.a(0xFFFFFF, .96 * shown, 1f));
    }

    /** 缩放 / 拉伸时跟着指针的读数气泡（如 {@code 1.20×}、{@code 320 × 90}）。 */
    private void readout(String text, HudItem.Rect r, double shown, double width, double height) {
        CFontRenderer font = StudioSkin.font(SettingsMetrics.TINY, false);
        double padX = u(10), h = u(24);
        double w = StudioSkin.width(font, text) + padX * 2;
        double x = Math.max(0, Math.min(width - w, r.x + r.width * .5 - w * .5));
        double y = r.y - h - u(8);
        if (y < u(4)) y = r.bottom() + u(8);
        y = Math.max(0, Math.min(height - h, y));
        HudItem.Rect box = new HudItem.Rect(x, y, w, h);
        StudioDraw.shadow(box, SettingsMetrics.RADIUS_LG, (float) (.9 * shown));
        StudioDraw.fill(box, SettingsMetrics.RADIUS_LG, StudioSkin.a(StudioSkin.colors().bright(), .96 * shown, 1f));
        StudioDraw.stroke(box, SettingsMetrics.RADIUS_LG, 1, StudioSkin.a(StudioSkin.colors().outlineVariant(), .5 * shown, 1f));
        StudioDraw.text(font, text, box.x + padX, box.y + box.height * .5, w - padX * 2,
                StudioSkin.a(StudioSkin.colors().onSurface(), .96 * shown, 1f));
    }

    private double u(double css) {
        return StudioSkin.u(css);
    }
}

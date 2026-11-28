package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.settings.HudSetting;

/**
 * HUD 工作室的画法：遮罩、舞台的边框与把手、顶栏与设置栏的底板。全部用 {@link SPlayerStyle} 的公共原语，
 * 与设置页是同一套观感（同一组字体、同一组主题色、同样的 1px 内描边卡片）。
 *
 * <p>只读 {@link StudioChrome.Frame} 里算好的矩形，自己不算布局；透明度由调用方通过 {@code alpha} 给，
 * 进出动画只改透明度与偏移（偏移已经折进矩形里），不改命中。</p>
 */
final class StudioPainter {

    /** 设置栏的设计宽度（设计像素）。 */
    static final double PANEL_WIDTH = 320;

    private final double u;
    private final double mouseX, mouseY;

    StudioPainter(double unit, double mouseX, double mouseY) {
        this.u = unit;
        this.mouseX = mouseX;
        this.mouseY = mouseY;
    }

    private double u(double css) {
        return css * u;
    }

    // ──────────────────────────── 遮罩 ────────────────────────────

    /** 压暗游戏画面，让 HUD 和编辑框浮出来。 */
    void backdrop(double width, double height, double alpha) {
        SPlayerStyle.fill(0, 0, width, height, 0, SPlayerStyle.a(0x000000, alpha, 1f));
    }

    // ──────────────────────────── 舞台 ────────────────────────────

    /**
     * 画每块组件的边框、选中块的把手、拖动时的参考线与读数。
     *
     * <p>真实 HUD 已经画在下面了（由各树的 HUD 回调放行）；这里只加编辑框。关着的组件也画一个淡框，
     * 让人知道它在这儿、可以从顶栏把眼睛打开。</p>
     */
    void stage(StudioDrag drag, StudioDrag.Bounds bounds, double layoutWidth, double layoutHeight, double shown) {
        HudItem selected = drag.selected();
        // 参考线在边框下面。
        int guide = SPlayerStyle.a(SPlayerStyle.primary(), .55 * shown, 1f);
        for (double[] line : drag.guides()) {
            if (line[2] >= line[3]) SPlayerStyle.line(line[0], line[1], line[0] + line[2], line[1], Math.max(1, u(.75)), guide);
            else SPlayerStyle.line(line[0], line[1], line[0], line[1] + line[3], Math.max(1, u(.75)), guide);
        }

        for (HudItem item : HudItem.values()) {
            if (!item.onScreen()) continue;
            HudItem.Rect r = bounds.of(item);
            if (r == null) continue;
            boolean on = item.visible();
            boolean isSelected = item == selected;
            boolean hovered = !isSelected && r.contains(mouseX, mouseY);
            if (isSelected) {
                SPlayerStyle.stroke(r.x, r.y, r.width, r.height, u(6), Math.max(1, u(1.25)),
                        SPlayerStyle.a(SPlayerStyle.primary(), .95 * shown, 1f));
                for (double[] handle : StudioGeometry.handleRects(r, StudioGeometry.handleSize(u), item)) {
                    // 把手：白底加一圈主色描边，压在任何画面上都看得见。{@code [x, y, w, h]}。
                    double radius = handle[2] * .5;
                    SPlayerStyle.fill(handle[0], handle[1], handle[2], handle[3], radius,
                            SPlayerStyle.a(0xFFFFFF, .96 * shown, 1f));
                    SPlayerStyle.stroke(handle[0], handle[1], handle[2], handle[3], radius,
                            Math.max(1, u(1)), SPlayerStyle.a(SPlayerStyle.primary(), .9 * shown, 1f));
                }
            } else {
                // 未选中：开着的是细白线，关着的是更淡的虚线感（用低透明度表达）。
                SPlayerStyle.stroke(r.x, r.y, r.width, r.height, u(6), Math.max(1, u(1)),
                        SPlayerStyle.a(0xFFFFFF, (on ? hovered ? .70 : .38 : .20) * shown, 1f));
            }
        }

        // 没有任何选中时在底部给一句操作提示：工作室没有文档，第一次进来的人不知道能拖、能滚。
        // 一旦选中就收掉 —— 那时用户已经在操作了，提示只会碍眼。
        if (selected == null) {
            String hint = "拖动组件调整位置 · 滚轮调大小 · 点眼睛显示或隐藏";
            SPlayerStyle.textCentered(FontManager.pf12, hint, 0, layoutHeight - u(18), layoutWidth,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .55 * shown, 1f));
        }

        String bubble = drag.bubble();
        if (bubble != null && selected != null) {
            HudItem.Rect r = bounds.of(selected);
            if (r != null) {
                String text = selected.title + "  " + bubble;
                double padX = u(10), h = u(26);
                double w = StudioChrome.textWidth(text, u) + padX * 2;
                double x = r.x + r.width * .5 - w * .5;
                double y = r.y - h - u(8);
                if (y < u(4)) y = r.bottom() + u(8);
                SPlayerStyle.fill(x, y, w, h, h * .5, SPlayerStyle.a(0x101014, .88 * shown, 1f));
                SPlayerStyle.textCentered(FontManager.pf14, text, x, y + h * .5, w,
                        SPlayerStyle.a(0xFFFFFF, .96 * shown, 1f));
            }
        }
    }

    // ──────────────────────────── 顶栏与设置栏 ────────────────────────────

    /** 画顶栏（组件名 + 眼睛、恢复默认、完成）与设置栏的底板。 */
    void chrome(StudioChrome.Frame frame, HudItem selected, boolean closing) {
        if (frame.barAlpha > .003) {
            float alpha = (float) frame.barAlpha;
            HudItem.Rect bar = frame.bar;
            // 悬停提亮在退场时收掉，免得最后一帧还亮着。
            SPlayerStyle.shadowLg(bar.x, bar.y, bar.width, bar.height, u(14), .35f * alpha);
            SPlayerStyle.fill(bar.x, bar.y, bar.width, bar.height, u(14),
                    SPlayerStyle.a(SPlayerStyle.panel(), .96, alpha));
            SPlayerStyle.stroke(bar.x, bar.y, bar.width, bar.height, u(14), SPlayerStyle.px(1),
                    SPlayerStyle.a(SPlayerStyle.primary(), .18, alpha));

            for (StudioChrome.Slot slot : frame.slots) {
                boolean on = slot.item.visible();
                boolean isSelected = slot.item == selected;
                boolean hover = !closing && slot.box.contains(mouseX, mouseY);
                // 选中的那一格垫一层主色：SPlayer 菜单的 active（bg-primary/10）。
                if (isSelected || hover) {
                    SPlayerStyle.fill(slot.box.x, slot.box.y, slot.box.width, slot.box.height, u(8),
                            SPlayerStyle.a(SPlayerStyle.primary(), isSelected ? .12 : .06, alpha));
                }
                int textColor = !on
                        ? SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .62, alpha)
                        : SPlayerStyle.a(isSelected ? SPlayerStyle.primary() : SPlayerStyle.onSurface(), 1, alpha);
                SPlayerStyle.text(FontManager.pf14, slot.item.title, slot.label.x,
                        slot.label.y + slot.label.height * .5, slot.label.width, textColor);
                eye(slot.eye, on, hover, alpha);
            }

            // 组件格与按钮之间的竖线。
            if (!frame.buttons.isEmpty()) {
                HudItem.Rect first = frame.buttons.get(0).box;
                double lineX = first.x - u(5);
                SPlayerStyle.line(lineX, bar.y + u(12), lineX, bar.y + bar.height - u(12),
                        Math.max(1, SPlayerStyle.px(1)), SPlayerStyle.a(SPlayerStyle.primary(), .14, alpha));
            }

            for (StudioChrome.Button button : frame.buttons) {
                boolean primary = "done".equals(button.id);
                boolean hover = !closing && button.box.contains(mouseX, mouseY);
                SPlayerStyle.fill(button.box.x, button.box.y, button.box.width, button.box.height, u(8),
                        primary
                                ? SPlayerStyle.a(SPlayerStyle.primary(), hover ? 1 : .92, alpha)
                                : SPlayerStyle.a(SPlayerStyle.onSurface(), hover ? .08 : .045, alpha));
                SPlayerStyle.textCentered(FontManager.pf14, button.text, button.box.x,
                        button.box.y + button.box.height * .5, button.box.width,
                        primary
                                ? SPlayerStyle.a(SPlayerStyle.onPrimary(), 1, alpha)
                                : SPlayerStyle.a(SPlayerStyle.onSurface(), .88, alpha));
            }
        }

        if (frame.panel != null && frame.panelAlpha > .003) {
            float alpha = (float) frame.panelAlpha;
            HudItem.Rect panel = frame.panel;
            SPlayerStyle.shadowLg(panel.x, panel.y, panel.width, panel.height, u(16), .4f * alpha);
            SPlayerStyle.fill(panel.x, panel.y, panel.width, panel.height, u(16),
                    SPlayerStyle.a(SPlayerStyle.panel(), .97, alpha));
            SPlayerStyle.stroke(panel.x, panel.y, panel.width, panel.height, u(16), SPlayerStyle.px(1),
                    SPlayerStyle.a(SPlayerStyle.primary(), .16, alpha));

            HudItem.Rect grip = frame.panelGrip;
            SPlayerStyle.text(FontManager.pf16bold, selected == null ? "HUD 设置" : selected.title,
                    grip.x + u(16), grip.y + grip.height * .5, grip.width - u(56),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1, alpha));
            if (frame.panelBody.height > 0) {
                SPlayerStyle.line(grip.x + u(12), grip.bottom(), grip.right() - u(12), grip.bottom(),
                        Math.max(1, SPlayerStyle.px(1)), SPlayerStyle.a(SPlayerStyle.primary(), .12, alpha));
            }
            // 折叠按钮：折着的是「展开」箭头，开着的是「收起」箭头。
            boolean collapsed = frame.panelBody.height <= 0;
            drawIcon(collapsed ? SPlayerIcons.CHEVRON_DOWN : SPlayerIcons.CHEVRON_UP, frame.panelToggle, alpha);
        }
    }

    /**
     * 3D 歌词的控制卡：世界歌词没有屏幕矩形，这张卡就是它在舞台上的把手 —— 上下拖动改距离、滚轮改缩放。
     * 卡片自己把两个当前值和操作提示写清楚，不做成「看起来能拖的歌词框」以免误解。
     */
    void worldLyricsCard(HudItem.Rect r, boolean selected, double unit, double shown) {
        if (r == null) return;
        float alpha = (float) shown;
        SPlayerStyle.fill(r.x, r.y, r.width, r.height, u(12),
                SPlayerStyle.a(SPlayerStyle.panel(), .88, alpha));
        SPlayerStyle.stroke(r.x, r.y, r.width, r.height, u(12), Math.max(1, u(1)),
                SPlayerStyle.a(selected ? SPlayerStyle.primary() : SPlayerStyle.onSurface(),
                        selected ? .9 : .30, alpha));
        SPlayerStyle.text(FontManager.pf14, "3D 歌词", r.x + u(12), r.y + u(20), r.width - u(24),
                SPlayerStyle.a(SPlayerStyle.onSurface(), 1, alpha));
        float distance = HudSetting.WORLD_LYRICS_DISTANCE.getValue();
        float scale = HudSetting.WORLD_LYRICS_SCALE.getValue();
        // 卡片窄，两个值分两行写，不拼成一句长句（会被截断成省略号）。
        SPlayerStyle.text(FontManager.pf12,
                String.format(java.util.Locale.ROOT, "距离 %.1f 格", distance),
                r.x + u(12), r.y + u(40), r.width - u(24),
                SPlayerStyle.a(SPlayerStyle.primary(), .95, alpha));
        SPlayerStyle.text(FontManager.pf12,
                String.format(java.util.Locale.ROOT, "缩放 %.2f×", scale),
                r.x + u(12), r.y + u(56), r.width - u(24),
                SPlayerStyle.a(SPlayerStyle.primary(), .95, alpha));
        SPlayerStyle.text(FontManager.pf11, "上下拖 · 滚轮缩",
                r.x + u(12), r.y + u(74), r.width - u(24),
                SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .70, alpha));
        if (selected) {
            SPlayerStyle.fill(r.x + u(12), r.bottom() - u(18), u(20), Math.max(1, u(2)), u(1),
                    SPlayerStyle.a(SPlayerStyle.primary(), .8, alpha));
        }
    }

    /** 设置栏正文：转给行画法（同一份 {@link StudioPanel.Layout}）。 */
    void settingsPanel(StudioPanel.Layout layout, HudItem focus, float alpha) {
        StudioRowPainter.paint(layout, u, mouseX, mouseY, alpha);
    }

    /**
     * 眼睛开关。图标表里只有闭眼没有睁眼，两种状态都用几何画：
     * 睁眼 = 眼眶（上下两段圆弧近似为一个扁圆角框）加实心瞳孔；闭眼 = 同一个眼眶加一条斜杠，瞳孔挖空。
     */
    private void eye(HudItem.Rect r, boolean on, boolean hover, float alpha) {
        double w = r.width, h = r.height;
        double cx = r.x + w * .5, cy = r.y + h * .5;
        int ink = SPlayerStyle.a(on ? SPlayerStyle.primary() : SPlayerStyle.onSurfaceVariant(),
                on ? 1 : hover ? .9 : .62, alpha);
        // 眼眶：一个横向扁圆。
        SPlayerStyle.stroke(r.x, r.y + h * .18, w, h * .64, h * .32, Math.max(1, u(1.4)), ink);
        if (on) {
            SPlayerStyle.circle(cx, cy, h * .2, ink);
        } else {
            SPlayerStyle.line(r.x - u(1), r.y + h - u(1), r.x + w + u(1), r.y + u(1), Math.max(1, u(1.4)), ink);
        }
    }

    private void drawIcon(String name, HudItem.Rect r, float alpha) {
        if (!SPlayerIcons.has(name)) return;
        SPlayerIcons.draw(name, r.x + r.width * .5, r.y + r.height * .5, r.width * .55,
                SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), 1, alpha));
    }
}

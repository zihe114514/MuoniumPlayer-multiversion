package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.FoliaLucideIcons;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

import java.util.Map;

/**
 * 工作室界面层的<b>顶栏与设置栏底板</b>画法。观感是 SPlayer 设置弹层那一套：
 *
 * <ul>
 *   <li>底板：{@code bg-surface} 实底、{@code rounded-xl}、{@code shadow-lg}、zinc 灰描边
 *       （{@code border-outline-variant}，不是主题色）；</li>
 *   <li>组件格选中 / 按钮：设置弹层「编辑 HUD」按钮同款 —— {@code bg-primary/10} +
 *       {@code border-primary/35}，悬停各提一档；</li>
 *   <li>眼睛：lucide 的 {@code eye} / {@code eye-off}；</li>
 *   <li>设置栏标题 {@code text-lg} 粗体，副标题 {@code text-sm} 次要色 80%。</li>
 * </ul>
 *
 * <p>只画不判定：矩形全部来自 {@link StudioChrome.Frame}。悬停与选中的过渡存在这里（按组件身份分通道）。</p>
 */
final class StudioChromePainter {

    private final Map<Object, Tween> tweens = new java.util.HashMap<>();

    /**
     * 顶栏排版用的真实字宽：一段文字在<b>设计像素</b>下的宽度（顶栏组件名是 13 号字）。
     * 返回的是设计像素，调用方自己乘缩放 —— 这样测试可以换成估算度量，不必起字体。
     */
    static double designWidth(String text) {
        return StudioPanel.width(text, StudioSkin.BAR_FONT, false);
    }

    /** 画顶栏与设置栏底板（不含设置栏正文）。 */
    void paint(StudioChrome.Frame frame, HudItem selected, double mouseX, double mouseY,
               boolean closing, long now) {
        if (frame.barAlpha > .003) bar(frame, selected, mouseX, mouseY, closing, now);
        if (frame.panel != null && frame.panelAlpha > .003) panel(frame, selected, mouseX, mouseY, closing, now);
    }

    /**
     * 一条补间通道，按 {@code key} 分（组件格用组件本身，按钮用 id）。
     *
     * <p>通道按 key 累积，不会变多：组件只有五个、按钮两枚，所以不用清理。</p>
     */
    private Tween tween(Object key, String channel, double millis) {
        Object id = key + "|" + channel;
        return tweens.computeIfAbsent(id, k -> new Tween(0, millis, SettingsMotion.EASE_OUT));
    }

    // ──────────────────────────── 通用底板 ────────────────────────────

    /** SPlayer 的面板：实底 + shadow-lg + zinc 灰描边。 */
    private static void plate(HudItem.Rect r, double radiusCss, float alpha) {
        StudioDraw.shadow(r, radiusCss, alpha);
        StudioDraw.fill(r, radiusCss, StudioSkin.a(StudioSkin.colors().surface(), .97, alpha));
        StudioDraw.stroke(r, radiusCss, 1, StudioSkin.a(StudioSkin.colors().outlineVariant(), 1, alpha));
    }

    // ──────────────────────────── 顶栏 ────────────────────────────

    private void bar(StudioChrome.Frame frame, HudItem selected, double mouseX, double mouseY,
                     boolean closing, long now) {
        float alpha = (float) frame.barAlpha;
        plate(frame.bar, StudioSkin.BAR_RADIUS, alpha);
        CFontRenderer font = StudioSkin.font(StudioSkin.BAR_FONT, false);

        for (StudioChrome.Slot slot : frame.slots) {
            boolean on = slot.item.visible();
            boolean isSelected = slot.item == selected;
            boolean hover = !closing && slot.box.contains(mouseX, mouseY);
            double hovered = tween(slot.item, "hover", SettingsMotion.HOVER_MS).update(hover ? 1 : 0, now);
            double lit = tween(slot.item, "selected", SettingsMotion.CARD_MS).update(isSelected ? 1 : 0, now);
            if (hovered > .001) {
                StudioDraw.fill(slot.box, SettingsMetrics.RADIUS_MD,
                        StudioSkin.a(StudioSkin.colors().onSurface(), .05 * hovered, alpha));
            }
            if (lit > .001) {
                // 选中态与「编辑 HUD」按钮同款：主色淡底 + 主色描边。
                StudioDraw.fill(slot.box, SettingsMetrics.RADIUS_MD, StudioSkin.a(StudioSkin.colors().primary(), .10 * lit, alpha));
                StudioDraw.stroke(slot.box, SettingsMetrics.RADIUS_MD, 1,
                        StudioSkin.a(StudioSkin.colors().primary(), .35 * lit, alpha));
            }
            int text = !on
                    ? StudioSkin.a(StudioSkin.colors().onSurfaceVariant(), .55, alpha)
                    : StudioSkin.a(StudioSkin.mix(StudioSkin.colors().onSurface(), StudioSkin.colors().primary(), lit), 1, alpha);
            // 组件图标。窗口太窄时几何给它 0 宽，那就不画（名字和眼睛照常）。
            if (slot.icon.width > 0 && SPlayerIcons.has(slot.item.icon)) {
                SPlayerIcons.draw(slot.item.icon, slot.icon.x + slot.icon.width * .5,
                        slot.icon.y + slot.icon.height * .5, slot.icon.width,
                        StudioSkin.a(StudioSkin.mix(StudioSkin.colors().onSurfaceVariant(), StudioSkin.colors().primary(), lit),
                                on ? .9 : .45, alpha));
            }
            StudioDraw.text(font, slot.item.title, slot.label.x,
                    slot.label.y + slot.label.height * .5, slot.label.width, text);
            eye(slot.eye, on, isSelected, hover, alpha);
        }

        if (frame.barDivider != null) {
            SPlayerStyle.line(frame.barDivider.x, frame.barDivider.y, frame.barDivider.x,
                    frame.barDivider.bottom(), Math.max(1, StudioSkin.u(1)),
                    StudioSkin.a(StudioSkin.colors().outlineVariant(), 1, alpha));
        }

        for (StudioChrome.Button button : frame.buttons) {
            boolean hover = !closing && button.box.contains(mouseX, mouseY);
            double hovered = tween(button.id, "hover", SettingsMotion.CARD_MS).update(hover ? 1 : 0, now);
            int ink = StudioSkin.a(StudioSkin.colors().primary(), .95, alpha);
            StudioDraw.fill(button.box, StudioSkin.BAR_RADIUS, StudioSkin.a(StudioSkin.colors().primary(), .10 + .10 * hovered, alpha));
            StudioDraw.stroke(button.box, StudioSkin.BAR_RADIUS, 1,
                    StudioSkin.a(StudioSkin.colors().primary(), .35 + .25 * hovered, alpha));
            String icon = "done".equals(button.id) ? SPlayerIcons.CHECK : SPlayerIcons.REFRESH;
            if (button.icon.width > 0 && SPlayerIcons.has(icon)) {
                SPlayerIcons.draw(icon, button.icon.x + button.icon.width * .5,
                        button.icon.y + button.icon.height * .5, button.icon.width, ink);
            }
            StudioDraw.text(StudioSkin.font(StudioSkin.BAR_FONT, true), button.text, button.label.x,
                    button.label.y + button.label.height * .5, button.label.width, ink);
        }
    }

    /** 眼睛开关：显示中是睁眼，隐藏是闭眼；隐藏的那一格整格压暗。 */
    private static void eye(HudItem.Rect r, boolean on, boolean selected, boolean hover, float alpha) {
        String icon = on ? FoliaLucideIcons.VISIBILITY : "eye-off";
        double a = on ? (selected ? 1 : hover ? .95 : .75) : hover ? .85 : .5;
        int ink = StudioSkin.a(on && selected ? StudioSkin.colors().primary() : StudioSkin.colors().onSurfaceVariant(), a, alpha);
        double size = StudioSkin.u(StudioSkin.SLOT_ICON);
        boolean drawn = on
                ? FoliaLucideIcons.draw(icon, r.x + r.width * .5, r.y + r.height * .5, size, ink)
                : SPlayerIcons.has(icon) && SPlayerIcons.draw(icon, r.x + r.width * .5, r.y + r.height * .5, size, ink);
        if (!drawn) {
            // 图标表不可用（极端降级）：画一个实心 / 空心圆点顶上，开关仍然看得出来。
            if (on) StudioDraw.circle(r.x + r.width * .5, r.y + r.height * .5, size * .28, ink);
            else StudioDraw.stroke(new HudItem.Rect(r.x + r.width * .5 - size * .28, r.y + r.height * .5 - size * .28,
                    size * .56, size * .56), size * .28, 1.5, ink);
        }
    }

    // ──────────────────────────── 设置栏底板 ────────────────────────────

    private void panel(StudioChrome.Frame frame, HudItem selected, double mouseX, double mouseY,
                       boolean closing, long now) {
        float alpha = (float) frame.panelAlpha;
        plate(frame.panel, StudioSkin.PANEL_RADIUS, alpha);
        HudItem.Rect grip = frame.panelGrip;
        double padX = StudioSkin.u(StudioSkin.PANEL_PAD);
        double textX = grip.x + padX;
        // 标题行右侧要给折叠箭头让位。
        double textW = Math.max(1, frame.panelToggle.x - StudioSkin.u(8) - textX);

        // 标题：当前选中的组件；什么都没选中时是「HUD 设置」。
        boolean focused = selected != null;
        double titleLine = StudioSkin.u(28);
        double subtitleLine = StudioSkin.u(20);
        double block = titleLine + subtitleLine;
        double top = grip.y + (grip.height - block) * .5;
        StudioDraw.text(StudioSkin.font(StudioSkin.PANEL_TITLE, true),
                focused ? selected.title : "HUD 设置", textX, top + titleLine * .5, textW,
                StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
        StudioDraw.text(StudioSkin.font(StudioSkin.PANEL_SUBTITLE, false),
                focused ? "选一块组件调它的设置" : "选一块组件，这里出现它的设置",
                textX, top + titleLine + subtitleLine * .5, textW,
                StudioSkin.a(StudioSkin.colors().onSurfaceVariant(), .80, alpha));

        if (frame.panelDivider != null) {
            HudItem.Rect line = frame.panelDivider;
            SPlayerStyle.line(line.x, line.y, line.x + line.width, line.y, line.height,
                    StudioSkin.a(StudioSkin.colors().outlineVariant(), 1, alpha));
        }

        // 折叠箭头：一枚描边圆钮，展开时朝上（点了收起），折叠时朝下。
        HudItem.Rect toggle = frame.panelToggle;
        boolean hover = !closing && toggle.contains(mouseX, mouseY);
        double hovered = tween("toggle", "hover", SettingsMotion.HOVER_MS).update(hover ? 1 : 0, now);
        StudioDraw.fill(toggle, SettingsMetrics.RADIUS_MD,
                StudioSkin.a(StudioSkin.colors().onSurface(), .05 + .05 * hovered, alpha));
        double collapsed = frame.panelBody.height <= 0 ? 1 : 0;
        double turned = tween("toggle", "chevron", SettingsMotion.CHEVRON_MS).update(collapsed, now);
        int ink = StudioSkin.a(StudioSkin.colors().onSurfaceVariant(), 1, alpha);
        String icon = SPlayerIcons.CHEVRON_UP;
        double cx = toggle.x + toggle.width * .5, cy = toggle.y + toggle.height * .5;
        if (SPlayerIcons.has(icon)) {
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.translate(cx, cy);
                SkijaGfx.rotateZ((float) (180 * turned));
                SPlayerIcons.draw(icon, 0, 0, StudioSkin.u(16), ink);
            } finally {
                SkijaGfx.popMatrix();
            }
        } else {
            StudioDraw.chevron(cx, cy, StudioSkin.u(7), Math.toRadians(180 * turned), ink);
        }
    }
}

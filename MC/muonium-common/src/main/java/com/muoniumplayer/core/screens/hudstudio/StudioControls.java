package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.rendering.ui.control.SettingsControlPaint;
import com.muoniumplayer.core.rendering.ui.control.ToggleMotion;
import com.muoniumplayer.core.screens.hud.SettingSlider;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.Entry;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * 设置栏行上的<b>控件画法</b>：开关、滑条 + 数值框、下拉触发器、色块、按钮。规格逐项取自 SPlayer：
 * {@code SSwitch} / {@code SSlider} + {@code SNumberInput} / {@code SSelect} / {@code SColor} / {@code SButton}。
 *
 * <p>只画不判定：矩形全部来自 {@link StudioPanel.Row}，值全部现读条目；「哪个下拉开着、哪个框在编辑」
 * 现问 {@link StudioEdit}。动画状态存在 {@link StudioTweens} 里，所以这个类本身无状态。</p>
 */
final class StudioControls {

    private StudioControls() {
    }

    /** 画一行右侧的控件。 */
    static void paint(StudioPanel.Row row, StudioTweens tweens, StudioEdit edit,
                      double mouseX, boolean hovered, float alpha, long now) {
        Entry entry = row.entry;
        float a = row.interactive ? alpha : alpha * .5f;
        switch (entry.kind) {
            case TOGGLE -> toggle(entry, row.control, tweens, hovered, a, now);
            case SLIDER -> slider(row, tweens, edit, mouseX, hovered, a, now);
            case COLOR -> color(entry, row.control, edit, a);
            case CHOICE -> {
                if (entry.getChoices().length > 0) dropdown(entry, row.control, tweens, edit, hovered, a, now);
                else button(row, tweens, hovered, a, now);
            }
            case ACTION -> button(row, tweens, hovered, a, now);
            default -> {
            }
        }
    }

    // ──────────────── 开关：40×22 胶囊 ────────────────

    /** {@code SSwitch}：关态 on-surface/20，开态 primary/80；滑块位移 cubic-bezier(0.4,0,0.2,1) 210ms。 */
    private static void toggle(Entry entry, Rect area, StudioTweens tweens, boolean over, float alpha, long now) {
        ToggleMotion motion = tweens.toggle(entry);
        motion.update(entry.isOn(), now);
        double w = StudioSkin.u(SettingsMetrics.SWITCH_W);
        double hover = tweens.hover(entry).update(over ? 1 : 0, now);
        tweens.workbench().toggle(area.right() - w / 2, area.y + area.height / 2, StudioSkin.unit(), alpha,
                false, motion.tint(), motion.position(), hover, tweens.pulse(entry, now));
    }

    // ──────────────── 滑条 + 数值框 ────────────────

    /** {@code SSlider}：轨道 on-surface/12、填充 primary、4px 粗、滑块 14px；右侧常驻 {@code SNumberInput}。 */
    private static void slider(StudioPanel.Row row, StudioTweens tweens, StudioEdit edit,
                               double mouseX, boolean hovered, float alpha, long now) {
        Entry entry = row.entry;
        if (entry.setting == null) return;
        Rect track = row.track;
        double ratio = tweens.ratio(entry, SettingSlider.ratio(entry.setting), edit.draggingSlider(entry), now);
        double midY = track.y + track.height * .5;

        boolean overThumb = hovered && Math.abs(mouseX - (track.x + track.width * ratio)) <= StudioSkin.u(10);
        boolean aiming = hovered && mouseX >= track.x && mouseX <= track.right()
                && !edit.draggingSlider(entry) && !overThumb;
        double hover = tweens.sliderHover(entry).update(edit.draggingSlider(entry) || overThumb || aiming ? 1 : 0, now);

        SettingsControlPaint.track(StudioSkin.colors(), StudioSkin.unit(), alpha,
                track.x, midY, track.width, ratio, hover);
        // 悬停滑块时在上方弹出的读数气泡。
        if (hover > .003) {
            double position = aiming ? mouseX : track.x + track.width * ratio;
            if (aiming) StudioDraw.circle(position, midY, StudioSkin.u(4),
                    StudioSkin.a(StudioSkin.colors().primary(), hover, alpha));
            String text = HudSettingsModel.formatValue(entry.setting, aiming ?
                    SettingSlider.valueAt(entry.setting, mouseX, track.x, track.width) : entry.setting.getValue());
            CFontRenderer font = StudioSkin.font(SettingsMetrics.TINY, false);
            double w = StudioSkin.width(font, text) + StudioSkin.u(16), h = StudioSkin.u(22);
            double bx = position - w * .5;
            bx = Math.max(track.x, Math.min(bx, track.right() - w));
            double by = track.y - StudioSkin.u(8) - h + StudioSkin.u(4) * (1 - hover);
            SettingsControlPaint.bubble(StudioSkin.colors(), StudioSkin.unit(), alpha, bx, by, w, h, hover);
            StudioDraw.text(font, text, bx + StudioSkin.u(8), by + h * .5, w - StudioSkin.u(16),
                    StudioSkin.a(StudioSkin.colors().onSurface(), hover, alpha));
        }
        numberField(row, edit, tweens, alpha, now);
    }

    /**
     * 滑条右侧的数值框（{@code SNumberInput}）：{@code h-8.5 rounded-lg text-sm}，常态灰描边，
     * 编辑中主色描边 + 外圈光环。编辑中显示草稿与光标，平时显示带后缀的格式化值。
     */
    private static void numberField(StudioPanel.Row row, StudioEdit edit, StudioTweens tweens,
                                    float alpha, long now) {
        Rect box = row.field;
        StudioField field = edit.field();
        boolean editing = field != null && field.kind() == StudioField.Kind.NUMBER && field.entry() == row.entry;
        double focus = tweens.field(row.entry).update(editing ? 1 : 0, now);
        SettingsControlPaint.numberField(StudioSkin.colors(), StudioSkin.unit(), alpha,
                box.x, box.y, box.width, box.height, focus);
        CFontRenderer font = StudioSkin.font(SettingsMetrics.SMALL, false);
        double centerY = box.y + box.height * .5;
        double textX = box.x + StudioSkin.u(6);
        double maxWidth = box.width - StudioSkin.u(12);
        if (!editing) {
            String value = HudSettingsModel.formatValue(row.entry.setting, row.entry.setting.getValue());
            StudioDraw.text(font, value, textX, centerY, maxWidth, StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
            return;
        }
        // 编辑中：草稿分光标左右两截画，中间一条竖线。
        String before = field.beforeCursor();
        double beforeWidth = StudioSkin.width(font, before);
        StudioDraw.text(font, before, textX, centerY, maxWidth, StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
        StudioDraw.text(font, field.afterCursor(), textX + beforeWidth, centerY,
                Math.max(1, maxWidth - beforeWidth), StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
        // 光标每 530ms 闪一下（CSS caret 的默认节奏）。
        if ((now / 530_000_000L) % 2 == 0) {
            double inkHeight = StudioSkin.u(SettingsMetrics.SMALL);
            SPlayerStyle.line(textX + beforeWidth, centerY - inkHeight * .55, textX + beforeWidth,
                    centerY + inkHeight * .55, Math.max(1, StudioSkin.u(1)),
                    StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
        }
    }

    // ──────────────── 下拉触发器：34px 高 ────────────────

    /** {@code SSelect}：bg-field、on-surface/20 描边、右侧下箭头；打开时 primary 描边 + ring-2。 */
    private static void dropdown(Entry entry, Rect area, StudioTweens tweens, StudioEdit edit,
                                 boolean hovered, float alpha, long now) {
        boolean open = edit.openChoice() == entry;
        double hov = tweens.hover(entry).update(hovered ? 1 : 0, now);
        double ring = tweens.chevron(entry).update(open ? 1 : 0, now);
        SettingsControlPaint.dropdown(StudioSkin.colors(), StudioSkin.unit(), alpha,
                area.x, area.y, area.width, area.height, hov, ring);
        CFontRenderer font = StudioSkin.font(SettingsMetrics.SMALL, false);
        var caption = tweens.caption(entry, now);
        StudioDraw.text(font, caption.text(), area.x + StudioSkin.u(12),
                area.y + area.height * .5 + StudioSkin.u(caption.offset()), area.width - StudioSkin.u(36),
                StudioSkin.a(StudioSkin.colors().onSurface(), caption.opacity(), alpha));
        // 箭头：跟着同一个补间转 180°（打开时朝上）。
        double cx = area.right() - StudioSkin.u(14), cy = area.y + area.height * .5;
        StudioDraw.chevron(cx, cy, StudioSkin.u(7), Math.toRadians(180 * ring),
                StudioSkin.a(StudioSkin.colors().onSurfaceVariant(), .50, alpha));
    }

    // ──────────────── 色块：色块 + HEX 文本 ────────────────

    /** {@code SColor}：bg-field 外框，左边 20px 色块，右边 HEX 文本；取色器开着时描边换主色。 */
    private static void color(Entry entry, Rect area, StudioEdit edit, float alpha) {
        boolean editing = edit.openColor() == entry;
        // 取色器开着时显示它当前的编辑态，拖着色板时色块与 HEX 跟着手走。
        int rgb = editing ? edit.color().rgb() : entry.getColor().getRGB();
        SettingsControlPaint.swatch(StudioSkin.colors(), StudioSkin.unit(), alpha,
                area.x, area.y, area.width, area.height, rgb, editing);
        String hex = String.format(java.util.Locale.ROOT, "#%06X", rgb & 0xFFFFFF);
        StudioDraw.text(StudioSkin.font(SettingsMetrics.SMALL, false), hex, area.x + StudioSkin.u(36),
                area.y + area.height * .5, area.width - StudioSkin.u(46),
                StudioSkin.a(StudioSkin.colors().onSurface(), 1, alpha));
    }

    // ──────────────── 按钮：SButton secondary small ────────────────

    /** {@code h-8 px-2.5 rounded-lg}，{@code bg-primary/16}，悬停 /22。 */
    private static void button(StudioPanel.Row row, StudioTweens tweens, boolean hovered, float alpha, long now) {
        double hov = tweens.hover(row.entry).update(hovered ? 1 : 0, now);
        double pad = StudioSkin.u(1.6) * tweens.pulse(row.entry, now);
        Rect box = new Rect(row.button.x + pad, row.button.y + pad, row.button.width - 2 * pad, row.button.height - 2 * pad);
        SettingsControlPaint.button(StudioSkin.colors(), StudioSkin.unit(), alpha,
                box.x, box.y, box.width, box.height, hov);
        StudioDraw.centered(StudioSkin.font(SettingsMetrics.SMALL, false), StudioPanel.buttonText(row.entry),
                box.x, box.y + box.height * .5, box.width, StudioSkin.a(StudioSkin.colors().primary(), 1, alpha));
    }
}

package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.Entry;
import com.muoniumplayer.core.screens.hudstudio.StudioPanel.Layout;
import com.muoniumplayer.core.screens.hudstudio.StudioPanel.Row;

import java.awt.Color;

/**
 * 设置栏的<b>交互状态机</b>：按下、拖动、松开时分发给滑条 / 开关 / 下拉 / 色块 / 按钮，并维护浮层的开关。
 *
 * <p>不读鼠标键盘 —— 界面层每帧把「左键是否按下、指针在哪」喂给 {@link #step}。
 * 于是整套交互能在没有窗口的单测里逐帧驱动。</p>
 *
 * <h2>改值与落盘</h2>
 * 拖滑条、拖色板只改内存（实时预览）；松手、提交输入、关浮层时返回 {@code true}，界面层据此落一次盘。
 * 开关、按钮、下拉选档是瞬时的：写值后当帧就返回 {@code true}。</p>
 */
public final class StudioEdit {

    /** 按住的东西。 */
    private enum Hold { NONE, TRACK, SV, HUE, BLANK }

    /** 滑条写值后的派生同步，与设置页同一条路径。 */
    public static void writeSlider(Entry entry, float value) {
        entry.setting.setValue(value);
        HudSettingsModel.syncWorldLyricsQuality();
        HudSettingsModel.syncAnimatedCoverModuleValue();
        HudSettingsModel.syncLyricViewportModuleValues();
    }


    private Hold hold = Hold.NONE;
    private Entry held;
    private Entry openChoice;
    private Entry openColor;
    private final StudioColor color = new StudioColor();
    private StudioField field;

    // ──────────────── 状态 ────────────────

    boolean draggingSlider(Entry entry) {
        return hold == Hold.TRACK && held == entry;
    }

    boolean active(Entry entry) {
        return draggingSlider(entry) || openChoice == entry || openColor == entry
                || (field != null && field.entry() == entry);
    }

    public Entry openChoice() {
        return openChoice;
    }

    public Entry openColor() {
        return openColor;
    }

    public StudioColor color() {
        return color;
    }

    /** 开着的输入框（数值框或 HEX 框）；没有返回 {@code null}。 */
    public StudioField field() {
        return field;
    }

    /** 有浮层或输入框开着：界面层据此让 ESC 先关它们，而不是退出工作室。 */
    public boolean hasOverlay() {
        return openChoice != null || openColor != null || field != null;
    }

    /** 正在拖滑条或色板：此时滚轮与舞台操作都要让位。 */
    public boolean dragging() {
        return hold == Hold.TRACK || hold == Hold.SV || hold == Hold.HUE;
    }

    /** 整个设置栏这一按归不归它管（按住了行、浮层，或正拖着）。 */
    public boolean engaged() {
        return hold != Hold.NONE;
    }

    /** 关掉所有浮层并提交输入；返回是否要落盘。 */
    public boolean closeOverlays(Layout layout) {
        boolean save = false;
        if (field != null) save = commitField();
        openChoice = null;
        if (openColor != null) {
            openColor = null;
            save = true;
        }
        hold = Hold.NONE;
        held = null;
        return save;
    }

    /** 换了选中的组件：上一页的浮层与输入框不再有意义。返回是否要落盘。 */
    public boolean reset(Layout layout) {
        return closeOverlays(layout);
    }

    // ──────────────── 每帧推进 ────────────────

    /**
     * 每帧推进一次。
     *
     * @param pressed 左键是否按下，且这一按归设置栏
     * @return 本帧是否要落盘
     */
    public boolean step(Layout layout, boolean pressed, double x, double y) {
        if (hold != Hold.NONE) {
            if (pressed) {
                drag(layout, x, y);
                return false;
            }
            return release();
        }
        if (!pressed) return false;
        return press(layout, x, y);
    }

    // ──────────────── 按下：浮层 → 输入框 → 行 → 空白 ────────────────

    /** 新的一按。返回是否要落盘。 */
    private boolean press(Layout layout, double x, double y) {
        // 浮层是模态：开着时先吃掉点击，不让它落到后面的行上。
        if (openChoice != null) return pressMenu(layout, x, y);
        if (openColor != null) return pressPicker(layout, x, y);
        if (field != null) return pressField(layout, x, y);
        Row row = StudioPanel.rowAt(layout, x, y);
        if (row == null) {
            // 点在设置栏的空白处：吃掉这一按，不让它穿到底下的舞台。
            hold = Hold.BLANK;
            return false;
        }
        return pressRow(layout, row, x, y);
    }

    /** 点在行上：按条目类型分发。 */
    private boolean pressRow(Layout layout, Row row, double x, double y) {
        Entry entry = row.entry;
        hold = Hold.BLANK;
        held = entry;
        switch (entry.kind) {
            case TOGGLE, ACTION -> {
                // 瞬时动作：写值后当帧落盘。
                entry.activate();
                return releaseNow(true);
            }
            case CHOICE -> {
                if (entry.getChoices().length > 0) {
                    // 有可选档位：打开真正的下拉菜单，不在这里循环换档。
                    openChoice = entry;
                    return releaseNow(false);
                }
                entry.activate();
                return releaseNow(true);
            }
            case COLOR -> {
                openColor = entry;
                color.load(entry.getColor());
                return releaseNow(false);
            }
            case SLIDER -> {
                if (row.field.contains(x, y)) {
                    field = StudioField.number(entry);
                    return releaseNow();
                }
                hold = Hold.TRACK;
                sliderTo(row, x);
                return false;
            }
            default -> {
                return releaseNow();
            }
        }
    }

    /** 瞬时动作收尾：不保持按住状态。{@code save} 为真表示写了值，要落盘。 */
    private boolean releaseNow(boolean save) {
        hold = Hold.NONE;
        held = null;
        return save;
    }

    private boolean releaseNow() {
        return releaseNow(false);
    }

    private void drag(Layout layout, double x, double y) {
        if (hold == Hold.TRACK) {
            Row row = layout.of(held);
            if (row != null && row.track != null) sliderTo(row, x);
        } else if (hold == Hold.SV || hold == Hold.HUE) {
            Rect area = hold == Hold.SV ? picker(layout).sv : picker(layout).hue;
            if (hold == Hold.SV) color.pickSaturationValue(area, x, y);
            else color.pickHue(area, x);
            writeColor();
        }
    }

    private boolean release() {
        boolean wasDrag = dragging();
        hold = Hold.NONE;
        held = null;
        return wasDrag;
    }

    // ──────────────── 滑条 ────────────────

    /** 把指针位置换算成滑条值并写入；值没变就不写。 */
    private void sliderTo(Row row, double x) {
        Entry entry = row.entry;
        if (entry.setting == null || !StudioPanel.usable(entry)) return;
        float min = entry.setting.getMin(), max = entry.setting.getMax();
        double t = (x - row.track.x) / Math.max(1, row.track.width);
        float value = min + (max - min) * (float) (t < 0 ? 0 : t > 1 ? 1 : t);
        if (Math.abs(value - entry.setting.getValue()) < 1e-4f) return;
        writeSlider(entry, value);
    }

    // ──────────────── 取色器 ────────────────

    /** 某个条目的控件此刻在哪；被滚出视野时返回 {@code null}。 */
    private static Rect anchorOf(Layout layout, Entry entry) {
        Row row = layout.of(entry);
        return row == null ? null : row.control;
    }

    /** 当前取色器的矩形。锚它的行被滚出视野时，退到正文右上角（仍可操作，不会画到屏外）。 */
    private StudioPopup.ColorPicker picker(Layout layout) {
        Rect anchor = anchorOf(layout, openColor);
        Rect body = layout.body;
        if (anchor == null) {
            double w = StudioSkin.u(StudioSkin.CONTROL_WIDTH);
            double h = StudioSkin.u(SettingsMetrics.CONTROL_H);
            anchor = new Rect(body.right() - StudioSkin.u(SettingsMetrics.ROW_PAD_X) - w, body.y, w, h);
        }
        return StudioPopup.picker(openColor, anchor, body);
    }

    /** 把取色器当前的颜色写回条目。 */
    private void writeColor() {
        if (openColor == null || !StudioPanel.usable(openColor)) return;
        openColor.setColor(new Color(color.rgb()));
    }

    // ──────────────── 浮层内部的点击 ────────────────

    /** 下拉菜单开着时点一下：点到某一档就选它；点到哪里菜单都关。返回是否写了值。 */
    private boolean pressMenu(Layout layout, double x, double y) {
        Entry entry = openChoice;
        Rect anchor = anchorOf(layout, entry);
        openChoice = null;
        if (anchor == null) return false;
        String[] choices = entry.getChoices();
        int index = StudioPopup.menu(entry, anchor, layout.body).itemAt(x, y);
        if (index < 0 || index >= choices.length || !StudioPanel.usable(entry)) return false;
        entry.setChoice(choices[index]);
        return true;
    }

    /** 取色器开着时点一下。返回是否要落盘。 */
    private boolean pressPicker(Layout layout, double x, double y) {
        boolean save = commitField();
        StudioPopup.ColorPicker picker = picker(layout);
        hold = Hold.BLANK;
        if (picker.hex.contains(x, y)) {
            // 点 HEX 框：开始编辑，草稿是当前色。
            field = StudioField.hex(color.rgb());
        } else if (picker.sv.contains(x, y)) {
            hold = Hold.SV;
            color.pickSaturationValue(picker.sv, x, y);
            writeColor();
        } else if (picker.hue.contains(x, y)) {
            hold = Hold.HUE;
            color.pickHue(picker.hue, x);
            writeColor();
        } else if (!picker.box.contains(x, y)) {
            // 点在浮层外 = 关掉取色器。拖动途中改的颜色就此落盘。
            openColor = null;
            save = true;
        }
        // 浮层内的空白：吞掉这一按，不落到后面的行上。
        return save;
    }

    /** 输入框开着时点一下：点到哪里都先提交（update-on="blur"）。返回是否写了值。 */
    private boolean pressField(Layout layout, double x, double y) {
        boolean save = commitField();
        hold = Hold.BLANK;
        return save;
    }

    /** 提交开着的输入框并关掉它。解析不了就保持原值。返回是否写了值。 */
    private boolean commitField() {
        StudioField current = field;
        field = null;
        if (current == null) return false;
        if (current.kind() == StudioField.Kind.NUMBER) {
            Entry entry = current.entry();
            if (entry == null || entry.setting == null || !StudioPanel.usable(entry)) return false;
            Float value = current.commitNumber();
            if (value == null || Math.abs(value - entry.setting.getValue()) < 1e-6f) return false;
            writeSlider(entry, value);
            return true;
        }
        if (openColor == null || !StudioPanel.usable(openColor)) return false;
        Integer rgb = current.commitHex();
        if (rgb == null) return false;
        color.setRgb(rgb);
        writeColor();
        return true;
    }

    // ──────────────── 键盘 ────────────────

    /** 一键之后的结果：要不要落盘、要不要重画、这一键有没有被吃掉。 */
    public record KeyResult(boolean consumed, boolean save, boolean redraw) {
        static final KeyResult NOTHING = new KeyResult(false, false, false);
    }

    /**
     * 把一键喂给开着的输入框 / 浮层。没开浮层时返回「没吃掉」，界面层据此走自己的 ESC 规则。
     *
     * @param control 左 Ctrl 是否按着（全选 / 复制 / 粘贴）
     */
    public KeyResult key(int keyCode, char typed, boolean control, String clipboard) {
        if (field == null) {
            // 没有输入框：ESC 只关下拉。
            if (openChoice != null && keyCode == Keyboard.KEY_ESCAPE) {
                openChoice = null;
                return new KeyResult(true, false, true);
            }
            if (openColor != null && keyCode == Keyboard.KEY_ESCAPE) {
                openColor = null;
                return new KeyResult(true, true, true);
            }
            return KeyResult.NOTHING;
        }
        boolean redraw = false;
        if (keyCode == Keyboard.KEY_ESCAPE) {
            // Esc 回滚：丢掉草稿，值不动。
            field = null;
            return new KeyResult(true, false, true);
        }
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            boolean save = commitField();
            return new KeyResult(true, save, true);
        }
        if (control && clipboard != null) {
            if (keyCode == Keyboard.KEY_A) {
                field.selectAll();
                return new KeyResult(true, false, true);
            }
            if (keyCode == Keyboard.KEY_V) {
                // 逐字符过输入框自己的白名单：放不进去的字符直接丢掉，不截断成半个字符。
                for (int i = 0; i < clipboard.length(); i++) {
                    if (field.type(clipboard.charAt(i))) redraw = true;
                }
                return new KeyResult(true, false, redraw);
            }
            return new KeyResult(true, false, false);
        }
        if (keyCode == Keyboard.KEY_BACK || keyCode == Keyboard.KEY_DELETE) {
            redraw = field.delete(keyCode == Keyboard.KEY_DELETE);
        } else if (keyCode == Keyboard.KEY_LEFT) {
            field.move(-1);
            redraw = true;
        } else if (keyCode == Keyboard.KEY_RIGHT) {
            field.move(1);
            redraw = true;
        } else if (keyCode == Keyboard.KEY_HOME) {
            field.home();
            redraw = true;
        } else if (keyCode == Keyboard.KEY_END) {
            field.end();
            redraw = true;
        } else if (typed >= 32 && typed != 127) {
            redraw = field.type(typed);
        }
        return new KeyResult(true, false, redraw);
    }
}

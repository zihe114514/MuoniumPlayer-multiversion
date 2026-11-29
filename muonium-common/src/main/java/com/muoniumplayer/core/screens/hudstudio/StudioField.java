package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.hud.HudSettingsModel.Entry;

import java.util.Locale;

/**
 * 工作室里的行内输入框：滑条右侧的<b>数值框</b>与取色器里的 <b>HEX 框</b>。
 *
 * <p>纯文本状态机：持有草稿与光标，把按键变成草稿的变化，提交时交回一个值。不读键盘、不画。</p>
 *
 * <h2>行为（SPlayer 的 {@code SNumberInput} / {@code SInput}）</h2>
 * 聚焦即全选，直接打字替换旧值；回车或失焦提交（{@code update-on="blur"}），Esc 回滚；
 * 解析不了的输入保持原值 —— 草稿是四舍五入后的显示值，硬写回去会把 1.0115 变成 1.01。</p>
 */
public final class StudioField {

    /** 输入框在编辑什么。 */
    public enum Kind { NUMBER, HEX }

    private final Kind kind;
    private final Entry entry;
    private final StringBuilder draft = new StringBuilder();
    private int cursor;
    private boolean selected;

    private StudioField(Kind kind, Entry entry, String text) {
        this.kind = kind;
        this.entry = entry;
        draft.append(text);
        cursor = text.length();
        selected = true;
    }

    /** 打开某个滑条的数值框：草稿是当前值去掉单位后缀。 */
    public static StudioField number(Entry entry) {
        String shown = HudSettingsModel.formatValue(entry.setting, entry.setting.getValue());
        return new StudioField(Kind.NUMBER, entry, trimSuffix(shown));
    }

    /** 打开取色器的 HEX 框：草稿是当前色的六位十六进制（不带 {@code #}）。 */
    public static StudioField hex(int rgb) {
        return new StudioField(Kind.HEX, null, String.format(Locale.ROOT, "%06X", rgb & 0xFFFFFF));
    }

    public Kind kind() {
        return kind;
    }

    public Entry entry() {
        return entry;
    }

    public String draft() {
        return draft.toString();
    }

    public String beforeCursor() {
        return draft.substring(0, cursor);
    }

    public String afterCursor() {
        return draft.substring(cursor);
    }

    /** 草稿是否整段选中（聚焦即全选；一有操作就取消）。 */
    public boolean allSelected() {
        return selected;
    }

    /** 把光标放到离 {@code x} 最近的一刀上。{@code prefixWidths[i]} 是前 {@code i} 个字符的宽度（相对框内文字起点）。 */
    public void click(double[] prefixWidths, double x) {
        selected = false;
        cursor = draft.length();
        for (int i = 0; i <= draft.length() && i < prefixWidths.length; i++) {
            // 第 i 刀在 prefixWidths[i]；字符中线在它右侧半个字宽处，过了就落在下一刀。
            double next = i + 1 <= draft.length() && i + 1 < prefixWidths.length
                    ? (prefixWidths[i] + prefixWidths[i + 1]) * .5 : Double.POSITIVE_INFINITY;
            if (x < next) {
                cursor = i;
                break;
            }
        }
    }

    // ──────────────── 按键 ────────────────

    /** 结果：草稿有没有变（变了就要重画）。 */
    public boolean type(char c) {
        if (!allowed(c)) return false;
        if (selected) draft.setLength(0);
        if (cursor > draft.length()) cursor = draft.length();
        draft.insert(cursor, c);
        cursor++;
        selected = false;
        return true;
    }

    /** 退格 / 删除；没有可删的字符时返回 false。 */
    public boolean delete(boolean forward) {
        if (selected) {
            draft.setLength(0);
            cursor = 0;
            selected = false;
            return true;
        }
        if (!forward && cursor > 0) {
            cursor -= Character.charCount(draft.charAt(cursor - 1));
            draft.delete(cursor, cursor + 1);
            return true;
        }
        if (forward && cursor < draft.length()) {
            draft.deleteCharAt(cursor);
            return true;
        }
        return false;
        // 代理对在这里不会出现：草稿只收数字、小数点、正负号与十六进制字母。
    }

    private boolean allowed(char c) {
        if (kind == Kind.HEX) return c == '#' || Character.digit(c, 16) >= 0;
        return c >= '0' && c <= '9' || c == '.' || c == '-' || c == '+';
    }

    /** 左右移动光标。 */
    public void move(int delta) {
        selected = false;
        cursor = Math.max(0, Math.min(draft.length(), cursor + delta));
    }

    /** 全选。 */
    public void selectAll() {
        selected = true;
        cursor = draft.length();
    }

    /** 光标移到开头 / 末尾。 */
    public void home() {
        selected = false;
        cursor = 0;
    }

    public void end() {
        selected = false;
        cursor = draft.length();
    }

    // ──────────────── 提交 ────────────────

    /**
     * 数值框提交：交回<b>存储值</b>（显示值换算回去）。解析不了返回 {@code null}，调用方保持原值。
     *
     * <p>不在这里夹区间：{@code HudSetting.setValue} 自己会夹到滑条的 min..max。</p>
     */
    public Float commitNumber() {
        if (kind != Kind.NUMBER || entry == null || entry.setting == null) return null;
        Float display = parseNumber(draft.toString());
        if (display == null) return null;
        // 编辑框里填的是用户看到的那个数（{@code 101%} 的 {@code 101}），提交时换回存储值。
        boolean percent = HudSettingsModel.formatValue(entry.setting, entry.setting.getValue()).endsWith("%");
        return percent ? display / 100f : display;
    }

    /** HEX 框提交：交回 0xRRGGBB。接受 {@code #RRGGBB} 与 {@code RRGGBB}；解析不了返回 {@code null}。 */
    public Integer commitHex() {
        if (kind != Kind.HEX) return null;
        String text = draft.toString().trim();
        if (text.startsWith("#")) text = text.substring(1);
        if (text.length() != 6 || !text.matches("[0-9a-fA-F]{6}")) return null;
        return Integer.parseInt(text, 16);
    }

    /** 解析用户输入的数字；允许末尾带单位或百分号，允许前后空白。 */
    public static Float parseNumber(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        int end = 0;
        boolean digit = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isDigit(c)) {
                digit = true;
                end = i + 1;
            } else if (c == '.' || c == '-' || c == '+') {
                end = i + 1;
            } else if (c == '%' && i == text.length() - 1) {
                end = i;
            } else if (Character.isWhitespace(c) && end == 0) {
                continue;
            } else {
                break;
            }
        }
        if (!digit || end == 0) return null;
        try {
            return Float.parseFloat(text.substring(0, end));
        } catch (NumberFormatException failure) {
            return null;
        }
    }

    /** 去掉格式化值末尾的非数字后缀（%、×、px 等），只留给输入框可编辑的数字部分。 */
    static String trimSuffix(String formatted) {
        int end = formatted.length();
        while (end > 0) {
            char c = formatted.charAt(end - 1);
            if (Character.isDigit(c) || c == '.' || c == '-') break;
            end--;
        }
        return formatted.substring(0, end).trim();
    }
}

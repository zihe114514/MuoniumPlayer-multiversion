package com.muoniumplayer.core.rendering.ui.control;

/** 两种输入宿主共享草稿转换。无效输入不产生提交值。 */
public final class SettingInput {
    private SettingInput() {
    }

    public static Integer hex(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.startsWith("#")) text = text.substring(1);
        if (text.length() != 6 || !text.matches("[0-9a-fA-F]{6}")) return null;
        return Integer.parseInt(text, 16);
    }

    /** 保留数值前缀和可选的显示单位，非法数字和溢出均不写回。 */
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
            float value = Float.parseFloat(text.substring(0, end));
            return Float.isFinite(value) ? value : null;
        } catch (NumberFormatException failure) {
            return null;
        }
    }

    public static String trimSuffix(String formatted) {
        int end = formatted.length();
        while (end > 0) {
            char c = formatted.charAt(end - 1);
            if (Character.isDigit(c) || c == '.' || c == '-') break;
            end--;
        }
        return formatted.substring(0, end).trim();
    }
}

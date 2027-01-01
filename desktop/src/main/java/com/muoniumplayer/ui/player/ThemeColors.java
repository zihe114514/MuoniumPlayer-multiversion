package com.muoniumplayer.ui.player;

import com.google.gson.JsonObject;

import java.util.EnumMap;
import java.util.Map;

/** 本地配置和预设共用同一种 RGB 格式。单项损坏不影响其余颜色。 */
final class ThemeColors {
    private ThemeColors() {}

    static EnumMap<PlayerScreen.ColorType, Integer> read(JsonObject colors) {
        EnumMap<PlayerScreen.ColorType, Integer> map = new EnumMap<>(PlayerScreen.ColorType.class);
        for (Map.Entry<String, com.google.gson.JsonElement> entry : colors.entrySet()) {
            PlayerScreen.ColorType type = parseColorType(entry.getKey());
            if (type == null) continue;
            try {
                String raw = entry.getValue().getAsString().trim();
                if (raw.startsWith("#")) raw = raw.substring(1);
                map.put(type, (int) (Long.parseLong(raw, 16) & 0xFFFFFFL));
            } catch (NumberFormatException | IllegalStateException | UnsupportedOperationException malformed) {
                // 旧存档可能含无效十六进制或非标量，缺项按主题色回退。
            }
        }
        return map;
    }

    static JsonObject write(EnumMap<PlayerScreen.ColorType, Integer> map) {
        JsonObject colors = new JsonObject();
        if (map != null) for (Map.Entry<PlayerScreen.ColorType, Integer> entry : map.entrySet())
            colors.addProperty(entry.getKey().name(), String.format("#%06X", entry.getValue() & 0xFFFFFF));
        return colors;
    }

    private static PlayerScreen.ColorType parseColorType(String name) {
        if (name == null) {
            return null;
        }
        for (PlayerScreen.ColorType type : PlayerScreen.ColorType.values()) {
            if (type.name().equalsIgnoreCase(name.trim())) {
                return type;
            }
        }
        return null;
    }

    static void readThemes(JsonObject root, Map<String, EnumMap<PlayerScreen.ColorType, Integer>> colors) {
        colors.clear();
        for (Map.Entry<String, com.google.gson.JsonElement> entry : root.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            EnumMap<PlayerScreen.ColorType, Integer> map = read(entry.getValue().getAsJsonObject());
            if (!map.isEmpty()) colors.put(entry.getKey(), map);
        }
    }

    static JsonObject writeThemes(Map<String, EnumMap<PlayerScreen.ColorType, Integer>> colors) {
        JsonObject root = new JsonObject();
        for (Map.Entry<String, EnumMap<PlayerScreen.ColorType, Integer>> themeEntry : colors.entrySet()) {
            if (themeEntry.getValue() == null || themeEntry.getValue().isEmpty()) {
                continue;
            }
            root.add(themeEntry.getKey(), write(themeEntry.getValue()));
        }
        return root;
    }
}

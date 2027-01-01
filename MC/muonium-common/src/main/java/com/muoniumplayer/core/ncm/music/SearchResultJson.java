package com.muoniumplayer.core.ncm.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** 解析搜索结果的可选字段和多种歌手表示，保持缺失字段的原有回退值。 */
final class SearchResultJson {
    private SearchResultJson() {}

    static JsonObject object(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonObject()) return null;
        return parent.getAsJsonObject(key);
    }

    static JsonArray array(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonArray()) return null;
        return parent.getAsJsonArray(key);
    }

    static String text(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return "";
        try { return parent.get(key).getAsString(); } catch (RuntimeException ignored) { return ""; }
    }

    static String artistName(JsonObject album, JsonObject artist) {
        String value = text(artist, "name");
        if (!value.isEmpty()) return value;
        JsonArray artists = array(album, "artists");
        if (artists != null) {
            for (JsonElement element : artists) {
                if (element != null && element.isJsonObject()) {
                    value = text(element.getAsJsonObject(), "name");
                    if (!value.isEmpty()) return value;
                }
            }
        }
        return "";
    }

    static String firstText(JsonObject parent, String... keys) {
        for (String key : keys) {
            String value = text(parent, key).trim();
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    static int integer(JsonObject parent, String key, int fallback) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return fallback;
        try { return Math.max(0, parent.get(key).getAsInt()); } catch (RuntimeException ignored) { return fallback; }
    }

    static long longValue(JsonObject parent, String key, long fallback) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) return fallback;
        try { return Math.max(0L, parent.get(key).getAsLong()); } catch (RuntimeException ignored) { return fallback; }
    }
}

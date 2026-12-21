package com.muoniumplayer.core.utils.logging;

import com.google.gson.*;
import java.util.Locale;
import java.util.regex.Pattern;

/** Sanitizes text only at output boundaries. Original credentials and live settings are never edited. */
public final class PrivateData {
    private PrivateData() {}
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(?:cookie[s]?|authorization|password|passwd|(?:access|refresh|user|media|auth|client|api|music|session)[-_ ]?(?:key|token|secret)|token|secret|sapisid|music_u|sessdata|signature|w_rid|vkey|authkey)");
    private static final Pattern AUTH_LINE = Pattern.compile("(?i)(?:cookie[s]?|authorization|set-cookie)[\"']?\\s*[:=][^\\r\\n]*");
    private static final Pattern PARAM = Pattern.compile("(?i)(?:[a-z0-9_-]{0,32}" + SECRET.pattern() + ")[\"']?\\s*[:=]\\s*(?:\"[^\"\\r\\n]*\"|'[^'\\r\\n]*'|[^\\s,;&}]+)");
    private static final Pattern URL = Pattern.compile("(?i)(?:https?|socks[45]?)://[^\\s<>\\\"]+");
    private static final Pattern BEARER = Pattern.compile("(?i)\\b(?:bearer|basic)\\s+[a-z0-9+/._=-]+");

    public static String redact(String text) {
        if (text == null || text.isEmpty()) return text;
        String scrubbed = URL.matcher(text).replaceAll("[url]");
        scrubbed = AUTH_LINE.matcher(scrubbed).replaceAll("[private]");
        scrubbed = BEARER.matcher(scrubbed).replaceAll("[private]");
        return PARAM.matcher(scrubbed).replaceAll("[private]");
    }

    public static JsonElement backup(JsonElement source) {
        if (source instanceof JsonObject object) {
            JsonObject safe = new JsonObject();
            for (var entry : object.entrySet()) {
                String key = entry.getKey().toLowerCase(Locale.ROOT);
                if (SECRET.matcher(key).find() || key.equals("proxy") || key.equals("script")) continue;
                safe.add(entry.getKey(), backup(entry.getValue()));
            }
            return safe;
        }
        if (source instanceof JsonArray array) {
            JsonArray safe = new JsonArray();
            for (JsonElement value : array) safe.add(backup(value));
            return safe;
        }
        if (source instanceof JsonPrimitive value && value.isString()) {
            String text = value.getAsString();
            if (AUTH_LINE.matcher(text).find() || PARAM.matcher(text).find() || BEARER.matcher(text).find()
                    || URL.matcher(text).find() && (text.contains("@") || text.contains("?")))
                return new JsonPrimitive("");
        }
        return source;
    }
}

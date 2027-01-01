package com.muoniumplayer.core.ncm.music;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Persists the most recent search terms independently from player settings. */
public final class MusicSearchHistoryStore {
    public static final int MAX_ENTRIES = 20;

    private static final File FILE = ConfigPaths.SEARCH_HISTORY;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final List<String> ENTRIES = new ArrayList<>();
    private static boolean loaded;

    private MusicSearchHistoryStore() {
    }

    public static synchronized List<String> getEntries() {
        load();
        return Collections.unmodifiableList(new ArrayList<>(ENTRIES));
    }

    public static synchronized void add(String query) {
        load();
        String value = normalize(query);
        if (value.isEmpty()) return;
        ENTRIES.remove(value);
        ENTRIES.add(0, value);
        while (ENTRIES.size() > MAX_ENTRIES) ENTRIES.remove(ENTRIES.size() - 1);
        save();
    }

    public static synchronized void remove(String query) {
        load();
        String value = normalize(query);
        if (!value.isEmpty() && ENTRIES.remove(value)) save();
    }

    public static synchronized void clear() {
        load();
        if (ENTRIES.isEmpty()) return;
        ENTRIES.clear();
        save();
    }

    static List<String> normalizeEntries(List<String> values) {
        List<String> normalized = new ArrayList<>();
        if (values == null) return normalized;
        for (String value : values) {
            String query = normalize(value);
            if (query.isEmpty() || normalized.contains(query)) continue;
            normalized.add(query);
            if (normalized.size() >= MAX_ENTRIES) break;
        }
        return normalized;
    }

    private static String normalize(String query) {
        return query == null ? "" : query.trim();
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        if (!FILE.isFile()) return;
        try {
            JsonObject root = JsonConfigStorage.readObject(FILE, GSON);
            JsonArray values = root == null || !root.has("items") || !root.get("items").isJsonArray()
                    ? null : root.getAsJsonArray("items");
            if (values == null) return;
            List<String> raw = new ArrayList<>();
            for (JsonElement value : values) {
                if (value != null && value.isJsonPrimitive()) raw.add(value.getAsString());
            }
            ENTRIES.addAll(normalizeEntries(raw));
        } catch (Throwable failure) {
            System.err.println("[Music/Search] search history could not be loaded: " + failure.getMessage());
        }
    }

    private static void save() {
        JsonObject root = new JsonObject();
        JsonArray values = new JsonArray();
        for (String query : ENTRIES) values.add(query);
        root.add("items", values);
        try {
            JsonConfigStorage.writeObject(FILE, GSON, root);
        } catch (Throwable failure) {
            System.err.println("[Music/Search] search history could not be saved: " + failure.getMessage());
        }
    }

    static synchronized void reloadShared() {
        if (!loaded) return;
        ENTRIES.clear();
        loaded = false;
        load();
    }
}

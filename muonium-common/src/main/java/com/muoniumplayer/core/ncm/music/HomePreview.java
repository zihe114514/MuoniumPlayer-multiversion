package com.muoniumplayer.core.ncm.music;

import com.google.gson.*;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.settings.*;
import java.io.*;
import java.util.*;

/** A small public chart preview only. Never persist recommendations, account IDs or signed URLs. */
final class HomePreview {
    private static final Gson JSON = new Gson();
    private static final int LIMIT = 24;
    private static final long TTL = 24 * 60 * 60 * 1000L;

    private HomePreview() {}

    static List<PlayList> read() {
        return MediaStorage.memoryOnly() ? List.of() : read(ConfigPaths.HOME_PUBLIC_CACHE, System.currentTimeMillis());
    }

    static List<PlayList> read(File file, long now) {
        try {
            if (!file.isFile() || file.length() > 128 * 1024) return List.of();
            JsonObject root = JsonConfigStorage.readObject(file, JSON);
            long age = now - root.get("saved").getAsLong();
            if (age < 0 || age > TTL) return List.of();
            List<PlayList> result = new ArrayList<>();
            for (JsonElement item : root.getAsJsonArray("cards")) {
                PlayList card = JSON.fromJson(item, PlayList.class);
                if (valid(card)) result.add(card);
                if (result.size() == LIMIT) break;
            }
            return result;
        } catch (IOException | RuntimeException invalid) {
            return List.of();
        }
    }

    static void save(Collection<PlayList> charts) {
        if (!MediaStorage.memoryOnly()) save(ConfigPaths.HOME_PUBLIC_CACHE, charts, System.currentTimeMillis());
    }

    static void save(File file, Collection<PlayList> charts, long now) {
        JsonArray cards = new JsonArray();
        for (PlayList card : charts) {
            if (!valid(card)) continue;
            JsonObject item = new JsonObject();
            item.addProperty("id", card.getId());
            item.addProperty("name", card.getName());
            item.addProperty("coverImgUrl", card.getCoverUrl());
            item.addProperty("trackCount", card.getCount());
            item.addProperty("playCount", card.getPlayCount());
            cards.add(item);
            if (cards.size() == LIMIT) break;
        }
        if (cards.size() == 0) return;
        JsonObject root = new JsonObject();
        root.addProperty("saved", now);
        root.add("cards", cards);
        try { JsonConfigStorage.writeObject(file, JSON, root); }
        catch (IOException | RuntimeException ignored) { /* Optional, never suppress the live result. */ }
    }

    private static boolean valid(PlayList card) {
        return card != null && card.getId() > 0 && card.getName() != null && !card.getName().isBlank()
                && card.getName().length() <= 256 && card.getCoverUrl() != null && card.getCoverUrl().length() <= 1024
                && card.getCoverUrl().matches("https?://[a-zA-Z0-9.-]+[.]music[.]126[.]net/[^?# ]+");
    }
}

package com.muoniumplayer.core.ncm.music.acoustics;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 客户端持有的音箱布局。文件只保存世界摘要，未知来源的旧锚点等待玩家认领。 */
public final class SpeakerStore {
    private static final Gson GSON = new Gson();
    private static final int VERSION = 2;
    private final Map<String, Map<UUID, SpeakerState>> worlds = new LinkedHashMap<>();
    private final Set<String> portable = new HashSet<>();
    private SpeakerState legacy;
    private boolean readOnly;

    public static String worldKey(String identity) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static SpeakerStore load() {
        SpeakerStore store = new SpeakerStore();
        if (!ConfigPaths.SPEAKER.isFile()) return store;
        try {
            JsonObject root = JsonConfigStorage.readObject(ConfigPaths.SPEAKER, GSON);
            if (root == null) return store;
            if (!root.has("version")) {
                store.legacy = decode(root);
            } else if (root.get("version").getAsInt() == VERSION) {
                store.legacy = decode(root.get("legacy"));
                for (JsonElement item : root.getAsJsonArray("speakers")) {
                    SpeakerState speaker = decode(item);
                    if (speaker == null) continue;
                    JsonElement key = item.getAsJsonObject().get("world");
                    if (key == null || !key.isJsonPrimitive() || !key.getAsString().matches("[0-9a-f]{64}"))
                        continue;
                    store.put(key.getAsString(), speaker);
                }
                if (root.has("portable") && root.get("portable").isJsonArray()) {
                    for (JsonElement key : root.getAsJsonArray("portable")) {
                        if (key.isJsonPrimitive() && store.hasLayout(key.getAsString())) {
                            store.portable.add(key.getAsString());
                        }
                    }
                }
            } else {
                store.readOnly = true;
            }
        } catch (IOException | RuntimeException failure) {
            store.readOnly = true;
            System.err.println("[MuoniumPlayer/Acoustics] 无法读取音箱布局，保留原文件: " + failure);
        }
        return store;
    }

    private static SpeakerState decode(JsonElement value) {
        if (value == null || !value.isJsonObject()) return null;
        JsonObject item = value.getAsJsonObject();
        try {
            if (!item.has("x") || !item.has("y") || !item.has("z") || !item.has("dimension")) return null;
            SpeakerState s = SpeakerState.sanitize(item.get("x").getAsDouble(), item.get("y").getAsDouble(),
                    item.get("z").getAsDouble(), item.get("dimension").getAsString());
            if (s == null) return null;
            if (item.has("id")) s = s.withId(UUID.fromString(item.get("id").getAsString()));
            if (item.has("front")) {
                try {
                    JsonArray front = item.getAsJsonArray("front");
                    if (front.size() == 3) s = s.facing(front.get(0).getAsDouble(),
                            front.get(1).getAsDouble(), front.get(2).getAsDouble());
                } catch (RuntimeException malformedDirection) {
                    // 可选的朝向损坏时只退回全向，不丢失位置和声道。
                }
            }
            return s;
        } catch (RuntimeException malformedEntry) {
            return null;
        }
    }

    private static JsonObject encode(SpeakerState s) {
        JsonObject item = new JsonObject();
        item.addProperty("id", s.id().toString());
        item.addProperty("dimension", s.dimension());
        item.addProperty("x", s.x());
        item.addProperty("y", s.y());
        item.addProperty("z", s.z());
        if (s.directional()) {
            JsonArray front = new JsonArray();
            front.add(s.frontX());
            front.add(s.frontY());
            front.add(s.frontZ());
            item.add("front", front);
        }
        return item;
    }

    /** 只在显式放置、移除或认领时写入，临时文件由 JsonConfigStorage 原子替换。 */
    public static boolean save(SpeakerStore store) {
        if (store.readOnly) return false;
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        if (store.legacy != null) root.add("legacy", encode(store.legacy));
        JsonArray speakers = new JsonArray();
        store.worlds.forEach((key, layout) -> layout.values().forEach(s -> {
            JsonObject item = encode(s);
            item.addProperty("world", key);
            speakers.add(item);
        }));
        root.add("speakers", speakers);
        JsonArray portable = new JsonArray();
        store.portable.forEach(portable::add);
        root.add("portable", portable);
        try {
            JsonConfigStorage.writeObject(ConfigPaths.SPEAKER, GSON, root);
            return true;
        } catch (IOException | RuntimeException failure) {
            System.err.println("[MuoniumPlayer/Acoustics] 音箱布局保存失败: " + failure);
            return false;
        }
    }

    private void put(String key, SpeakerState speaker) {
        worlds.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).put(speaker.id(), speaker);
    }

    public boolean hasLayout(String key) {
        return worlds.containsKey(key);
    }

    boolean worldOutput(String key) {
        return hasLayout(key) && !portable.contains(key);
    }

    void toggleOutput(String key) {
        if (hasLayout(key) && !portable.remove(key)) portable.add(key);
    }

    /** 同维度按 JSON 数组顺序保存。单箱播放完整音乐，双箱依次为 L、R。 */
    SpeakerLayout layout(String key, String dimension) {
        Map<UUID, SpeakerState> layout = worlds.get(key);
        if (layout == null) return SpeakerLayout.EMPTY;
        SpeakerState first = null;
        for (SpeakerState speaker : layout.values()) {
            if (!speaker.dimension().equals(dimension)) continue;
            if (first != null) return new SpeakerLayout(first, speaker);
            first = speaker;
        }
        return first == null ? SpeakerLayout.EMPTY : new SpeakerLayout(first, null);
    }

    public SpeakerState legacy(String dimension) {
        return legacy != null && legacy.dimension().equals(dimension) ? legacy : null;
    }

    void replace(String key, String dimension, SpeakerLayout next, boolean worldOutput) {
        Map<UUID, SpeakerState> layout = worlds.get(key);
        if (layout != null) {
            layout.values().removeIf(s -> s.dimension().equals(dimension));
            if (layout.isEmpty()) worlds.remove(key);
        }
        if (next.first() != null) {
            if (next.first() == legacy) legacy = null;
            put(key, next.first());
        }
        if (next.second() != null) put(key, next.second());
        if (!hasLayout(key) || worldOutput) portable.remove(key);
        else portable.add(key);
    }
}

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
import java.util.concurrent.CompletableFuture;

/** 客户端持有的音箱布局。文件只保存世界摘要，未知来源的旧锚点等待玩家认领。 */
public final class SpeakerStore {
    private static final Gson GSON = new Gson();
    private static final int VERSION = 2;
    private final Map<String, Map<UUID, SpeakerState>> worlds = new LinkedHashMap<>();
    private final Set<String> portable = new HashSet<>();
    private final Set<String> hidden = new HashSet<>();
    private record Zone(String world, String dimension) { }
    private final Map<Zone, SpeakerSeat> seats = new LinkedHashMap<>();
    private CompletableFuture<Boolean> pending = CompletableFuture.completedFuture(true);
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
            store.restore(root);
        } catch (IOException | RuntimeException failure) {
            store.readOnly = true;
            System.err.println("[MuoniumPlayer/Acoustics] 无法读取音箱布局，保留原文件: " + failure);
        }
        return store;
    }

    void restore(JsonObject root) {
        if (!root.has("version")) {
            legacy = decode(root);
            return;
        }
        if (root.get("version").getAsInt() != VERSION) {
            readOnly = true;
            return;
        }
        legacy = decode(root.get("legacy"));
        for (JsonElement item : root.getAsJsonArray("speakers")) {
            SpeakerState speaker = decode(item);
            if (speaker == null) continue;
            JsonElement key = item.getAsJsonObject().get("world");
            if (key == null || !key.isJsonPrimitive() || !key.getAsString().matches("[0-9a-f]{64}")) continue;
            put(key.getAsString(), speaker);
        }
        readWorlds(root, "portable", portable);
        readWorlds(root, "hidden", hidden);
        if (root.has("seats") && root.get("seats").isJsonArray()) {
            for (JsonElement item : root.getAsJsonArray("seats")) restoreSeat(item);
        }
    }

    private void readWorlds(JsonObject root, String field, Set<String> target) {
        if (!root.has(field) || !root.get(field).isJsonArray()) return;
        for (JsonElement key : root.getAsJsonArray(field)) {
            if (key.isJsonPrimitive() && hasLayout(key.getAsString())) target.add(key.getAsString());
        }
    }

    private void restoreSeat(JsonElement value) {
        if (!value.isJsonObject()) return;
        JsonObject item = value.getAsJsonObject();
        try {
            Zone zone = new Zone(item.get("world").getAsString(), item.get("dimension").getAsString());
            SpeakerLayout pair = layout(zone.world, zone.dimension);
            if (!pair.paired() || !pair.first().id().toString().equals(item.get("left").getAsString())
                    || !pair.second().id().toString().equals(item.get("right").getAsString())) return;
            SpeakerSeat seat = SpeakerSeat.at(pair, item.get("x").getAsDouble(), item.get("y").getAsDouble(),
                    item.get("z").getAsDouble(), item.get("enabled").getAsBoolean());
            if (seat != null) seats.put(zone, seat);
        } catch (RuntimeException malformedSeat) {
            // 可选听音位损坏时保留音箱，继续使用物理模式。
        }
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

    JsonObject snapshot() {
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        if (legacy != null) root.add("legacy", encode(legacy));
        JsonArray speakers = new JsonArray();
        worlds.forEach((key, layout) -> layout.values().forEach(s -> {
            JsonObject item = encode(s);
            item.addProperty("world", key);
            speakers.add(item);
        }));
        root.add("speakers", speakers);
        JsonArray portableKeys = new JsonArray(), hiddenKeys = new JsonArray();
        portable.forEach(portableKeys::add);
        hidden.forEach(hiddenKeys::add);
        root.add("portable", portableKeys);
        root.add("hidden", hiddenKeys);
        JsonArray savedSeats = new JsonArray();
        seats.forEach((zone, seat) -> {
            SpeakerLayout pair = layout(zone.world, zone.dimension);
            JsonObject item = new JsonObject();
            item.addProperty("world", zone.world);
            item.addProperty("dimension", zone.dimension);
            item.addProperty("left", pair.first().id().toString());
            item.addProperty("right", pair.second().id().toString());
            item.addProperty("x", seat.x());
            item.addProperty("y", seat.y());
            item.addProperty("z", seat.z());
            item.addProperty("enabled", seat.enabled());
            savedSeats.add(item);
        });
        root.add("seats", savedSeats);
        return root;
    }

    /** 客户端捕获独立快照，按编辑顺序串行替换文件。按键与工作台共用这条写入队列。 */
    public static void save(SpeakerStore store) {
        if (store.readOnly) {
            store.pending = CompletableFuture.completedFuture(false);
            return;
        }
        JsonObject root = store.snapshot();
        store.pending = store.pending.handleAsync((previous, failure) -> write(root));
    }

    public boolean consumeSaveFailure() {
        if (!pending.isDone() || (!pending.isCompletedExceptionally() && pending.getNow(true))) return false;
        pending = CompletableFuture.completedFuture(true);
        return true;
    }

    private static boolean write(JsonObject root) {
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

    boolean hidden(String key) {
        return hidden.contains(key);
    }

    void toggleHidden(String key) {
        if (hasLayout(key) && !hidden.remove(key)) hidden.add(key);
    }

    /** 同维度按 JSON 数组顺序保存。单箱播放完整音乐，双箱依次为 L、R。 */
    SpeakerLayout layout(String key, String dimension) {
        Map<UUID, SpeakerState> layout = worlds.get(key);
        if (layout == null) return SpeakerLayout.EMPTY;
        SpeakerState first = null;
        for (SpeakerState speaker : layout.values()) {
            if (!speaker.dimension().equals(dimension)) continue;
            if (first != null) return new SpeakerLayout(first, speaker, seats.get(new Zone(key, dimension)));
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
        Zone zone = new Zone(key, dimension);
        if (next.seat() == null) seats.remove(zone);
        else seats.put(zone, next.seat());
        if (!hasLayout(key)) hidden.remove(key);
        if (!hasLayout(key) || worldOutput) portable.remove(key);
        else portable.add(key);
    }
}

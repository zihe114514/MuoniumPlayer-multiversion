package com.muoniumplayer.core.ncm.music;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;

import java.io.File;

/**
 * 中继一起听（{@code /party}）的少量本地状态。
 *
 * <p>只存两样：</p>
 * <ol>
 *   <li>{@code lastServer} —— 上一次成功连接的服务器地址（{@code wss://host/party}）。
 *       邀请串里只有房间号时用它，玩家不必每次都重新填地址；</li>
 *   <li>{@code lastRoom} —— 上一次进过的房间号。进页面时预填，方便断线重进。</li>
 * </ol>
 *
 * <p>不放账号票据：那个来自聊天后端，属于 {@code ListenTogetherSettings} 的职责。</p>
 */
public final class RelayRoomSettings {

    private static final Object LOCK = new Object();
    private static final Gson GSON = new Gson();

    private static final String KEY_LAST_SERVER = "lastServer";
    private static final String KEY_LAST_ROOM = "lastRoom";

    private static volatile boolean loaded;
    private static String lastServer = "";
    private static String lastRoom = "";

    private RelayRoomSettings() {
    }

    public static void load() {
        synchronized (LOCK) {
            if (loaded) return;
            loaded = true;
            JsonObject root = readRootLocked();
            lastServer = strOf(root, KEY_LAST_SERVER, "");
            lastRoom = strOf(root, KEY_LAST_ROOM, "");
        }
    }

    /** 上一次成功连接的服务器地址；空串 = 没连过。 */
    public static String lastServer() {
        load();
        synchronized (LOCK) {
            return lastServer;
        }
    }

    public static void setLastServer(String value) {
        load();
        synchronized (LOCK) {
            String next = value == null ? "" : value.trim();
            if (lastServer.equals(next)) return;
            lastServer = next;
            saveLocked();
        }
    }

    /** 上一次进过的房间号；空串 = 没进过。 */
    public static String lastRoom() {
        load();
        synchronized (LOCK) {
            return lastRoom;
        }
    }

    public static void setLastRoom(String value) {
        load();
        synchronized (LOCK) {
            String next = value == null ? "" : value.trim().toUpperCase(java.util.Locale.ROOT);
            if (lastRoom.equals(next)) return;
            lastRoom = next;
            saveLocked();
        }
    }

    private static JsonObject readRootLocked() {
        try {
            File file = ConfigPaths.RELAY_ROOM;
            if (!file.isFile()) return null;
            return JsonConfigStorage.readObject(file, GSON);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String strOf(JsonObject root, String key, String def) {
        try {
            if (root == null || !root.has(key) || root.get(key).isJsonNull()) return def;
            String v = root.get(key).getAsString();
            return v == null ? def : v;
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static void saveLocked() {
        try {
            File parent = ConfigPaths.RELAY_ROOM.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) return;
            JsonObject root = new JsonObject();
            root.addProperty(KEY_LAST_SERVER, lastServer);
            root.addProperty(KEY_LAST_ROOM, lastRoom);
            JsonConfigStorage.writeObject(ConfigPaths.RELAY_ROOM, GSON, root);
        } catch (Throwable ignored) {
        }
    }
}

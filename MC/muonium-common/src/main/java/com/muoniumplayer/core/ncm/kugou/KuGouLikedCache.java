package com.muoniumplayer.core.ncm.kugou;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.muoniumplayer.core.ncm.kugou.KuGouDevice;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.settings.ConfigPaths;

import java.io.File;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 酷狗「我喜欢」的本地索引。
 *
 * <h3>为什么需要一份本地索引</h3>
 * <p>网易云有一个全量 id 表（{@code CloudMusic.likeList}），画收藏图标时直接查。
 * 酷狗没有对应的轻量接口：判断一首歌是否已在「我喜欢」里<b>只能</b>把整张歌单拉下来比对，
 * 而收藏图标是每一行都要画的，为它逐行触发网络请求显然不行。</p>
 *
 * <h3>冷启动问题的来龙去脉</h3>
 * <p>本类最初只有会话内的乐观状态：点了就记，取消就删。代价是<b>重启后所有已收藏的歌都显示成
 * 未收藏</b>，用户再点一次就是重复收藏。现在启动时先 {@link #restoreFromDisk()} 读上一次落盘的
 * 索引（不发请求，离线也对），登录或需要刷新时由 {@link #replaceWithServerIndex} 用服务端全量
 * 结果覆盖。落盘文件是<b>可再生缓存</b>：删掉只会退化成「图标初始不准」，不丢用户数据，
 * 所以放 {@link ConfigPaths#KUGOU_LIKED}（cache 目录）而不是配置目录。</p>
 *
 * <h3>按账号分键</h3>
 * <p>索引里记的是 {@code Music.getStableKey()}，而它不含账号信息。换账号时如果继续用旧文件，
 * 新账号会看到上一个账号的红心，所以文件里带 {@code account} 字段，读的时候对不上就当没有。</p>
 *
 * <h3>键为什么是稳定键而不是 hash</h3>
 * <p>UI 那侧的判定（{@code MusicWidget}）用的是 {@code contains(music.getStableKey())}，
 * 这个签名从建立起就没变过、也不能变。服务端全量索引只有 hash，
 * 所以 {@link #replaceWithServerIndex} 用 {@link Music#kuGouStableKey(String)} 换算一次。</p>
 */
public final class KuGouLikedCache {

    /**
     * 索引容量上限。
     *
     * <p>重到 {@code replaceWithServerIndex} 之后它不再只是「最近使用集合」，而是真·全量收藏，
     * 所以上限要能装下一个重度用户的收藏夹（五千首是常见量级）。超限时<b>只拒绝新增</b>，
     * 不再像早期版本那样整体清空——整体清空会把刚从服务端拉到的全量索引一起丢掉。</p>
     */
    private static final int MAX_ENTRIES = 20000;

    private static final Object LOCK = new Object();

    private static volatile Set<String> LIKED =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    /** 是否已经拿到过一份可信的全量索引（服务端或磁盘）。没有它时 {@link #contains} 只做乐观判定。 */
    private static volatile boolean indexed;
    /** 上一次读/写文件时对应的账号，用于换账号时自动失配。 */
    private static volatile String account = "";
    private static volatile boolean loadedFromDisk;

    private static final ScheduledThreadPoolExecutor IO = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "Muonium-KuGou-Likes");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile MusicSourceIdentity owner = MusicSourceIdentity.capture(MusicPlatform.KUGOU);
    private static long revision;
    private static boolean writing;
    private static boolean restoring;

    private KuGouLikedCache() {}

    public static boolean contains(String stableKey) {
        if (stableKey == null) return false;
        if (!loadedFromDisk || owner.invalidated()) {
            synchronized (LOCK) {
                checkAccount();
                if (!loadedFromDisk && !restoring) {
                    restoring = true;
                    IO.execute(() -> {
                        try { restoreFromDisk(); }
                        finally { synchronized (LOCK) { restoring = false; } }
                    });
                }
            }
        }
        return LIKED.contains(stableKey);
    }

    private static void checkAccount() {
        if (!owner.invalidated()) return;
        LIKED = ConcurrentHashMap.newKeySet();
        indexed = loadedFromDisk = false;
        account = "";
        revision++;
        owner = MusicSourceIdentity.capture(MusicPlatform.KUGOU);
    }

    static long revision() {
        synchronized (LOCK) {
            checkAccount();
            return revision;
        }
    }

    public static void add(String key) { change(MusicSourceIdentity.capture(MusicPlatform.KUGOU), key, true); }
    public static void remove(String key) { change(MusicSourceIdentity.capture(MusicPlatform.KUGOU), key, false); }

    static void change(MusicSourceIdentity request, String key, boolean add) {
        if (key == null || request.invalidated()) return;
        String user = KuGouDevice.userId();
        synchronized (LOCK) {
            checkAccount();
            if (!owner.equals(request) || user.isEmpty()) return;
            if (add ? LIKED.size() >= MAX_ENTRIES || !LIKED.add(key) : !LIKED.remove(key)) return;
            account = user;
            loadedFromDisk = true;
            revision++;
            scheduleWrite();
        }
    }

    public static boolean hasPersistedIndex() { return !owner.invalidated() && indexed; }

    public static void replace(Collection<String> keys) {
        replace(keys, revision());
    }

    private static boolean replace(Collection<String> keys, long expected) {
        String user = KuGouDevice.userId();
        Set<String> next = ConcurrentHashMap.newKeySet();
        if (keys != null) for (String key : keys) {
            if (key != null && !key.isBlank()) next.add(key);
            if (next.size() >= MAX_ENTRIES) break;
        }
        synchronized (LOCK) {
            checkAccount();
            if (expected != revision || user.isEmpty()) return false;
            account = user;
            LIKED = next;
            indexed = loadedFromDisk = true;
            revision++;
            scheduleWrite();
            return true;
        }
    }

    public static void replaceWithServerIndex(Collection<String> hashes) {
        replaceWithServerIndex(hashes, revision());
    }

    static boolean replaceWithServerIndex(Collection<String> hashes, long expected) {
        Set<String> keys = new LinkedHashSet<>();
        if (hashes != null) for (String hash : hashes) {
            String key = Music.kuGouStableKey(hash);
            if (!key.isEmpty()) keys.add(key);
            if (keys.size() >= MAX_ENTRIES) break;
        }
        return replace(keys, expected);
    }

    public static void clear() {
        synchronized (LOCK) {
            owner = MusicSourceIdentity.capture(MusicPlatform.KUGOU);
            LIKED = ConcurrentHashMap.newKeySet();
            indexed = false;
            account = "";
            loadedFromDisk = true;
            long expected = ++revision;
            IO.execute(() -> {
                synchronized (LOCK) {
                    if (revision != expected) return;
                }
                try { Files.deleteIfExists(ConfigPaths.KUGOU_LIKED.toPath()); }
                catch (java.io.IOException failure) { System.err.println("[Music/KuGou] 收藏缓存清理失败"); }
            });
        }
    }

    public static synchronized void restoreFromDisk() {
        long expected = revision();
        String currentAccount = KuGouDevice.userId();
        if (indexed && currentAccount.equals(account)) return;
        try {
            File file = ConfigPaths.KUGOU_LIKED;
            if (!file.isFile() || currentAccount.isEmpty()) return;
            JsonElement parsed = new JsonParser().parse(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            if (parsed == null || !parsed.isJsonObject()) return;
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("account") || !currentAccount.equals(root.get("account").getAsString())) return;
            JsonArray keys = root.getAsJsonArray("keys");
            if (keys == null) return;
            Set<String> restored = ConcurrentHashMap.newKeySet();
            for (JsonElement element : keys) {
                if (element == null || !element.isJsonPrimitive()) continue;
                String key = element.getAsString().trim();
                if (!key.isEmpty()) restored.add(key);
                if (restored.size() >= MAX_ENTRIES) break;
            }
            synchronized (LOCK) {
                if (revision != expected || owner.invalidated()) return;
                account = currentAccount;
                LIKED = restored;
                indexed = root.has("indexed") && root.get("indexed").getAsBoolean();
            }
        } catch (Exception failure) {
            System.err.println("[Music/KuGou] 收藏索引读取失败");
        } finally {
            synchronized (LOCK) {
                if (revision == expected) loadedFromDisk = true;
            }
        }
    }

    private static void scheduleWrite() {
        if (writing) return;
        writing = true;
        IO.schedule(KuGouLikedCache::persist, 300, TimeUnit.MILLISECONDS);
    }

    private static void persist() {
        Set<String> source;
        String user;
        long expected;
        boolean complete;
        synchronized (LOCK) {
            writing = false;
            if (owner.invalidated() || account.isEmpty()) return;
            source = LIKED;
            user = account;
            expected = revision;
            complete = indexed;
        }
        try {
            JsonObject root = new JsonObject();
            root.addProperty("account", user);
            root.addProperty("indexed", complete);
            JsonArray keys = new JsonArray();
            for (String key : source) keys.add(key);
            root.add("keys", keys);
            synchronized (LOCK) {
                if (owner.invalidated() || expected != revision) return;
            }
            com.muoniumplayer.core.settings.JsonConfigStorage.writeObject(
                    ConfigPaths.KUGOU_LIKED, new com.google.gson.Gson(), root);
        } catch (Exception failure) {
            System.err.println("[Music/KuGou] 收藏索引保存失败");
        }
    }
}

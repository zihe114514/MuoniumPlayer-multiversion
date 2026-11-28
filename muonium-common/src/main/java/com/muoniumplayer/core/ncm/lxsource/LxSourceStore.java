package com.muoniumplayer.core.ncm.lxsource;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 已导入的自定义源脚本，以及当前启用的是哪一个。
 *
 * <p>脚本正文按上游的格式存：{@code "gz_" + base64(deflate(utf8))}
 * （见 lx-music-desktop 的 {@code userApi/utils.ts}）。照抄这个格式不是为了省空间，
 * 是为了让两边的存档可以互相搬 —— 用户从 LX 的配置里拷一段过来，这边能直接读。</p>
 */
public final class LxSourceStore {

    private static final Object LOCK = new Object();
    private static final Gson GSON = new Gson();

    private static boolean loaded;
    private static String activeId = "";
    /**
     * 宿主扩展：要不要放开上游动作白名单之外的 {@code lyric} / {@code pic} / {@code search}。
     *
     * <p>放在这份存档里而不是 {@code player.json}：它是自定义源自己的口径，跟着脚本走；
     * 而且 {@code player.json} 每改一次设置都要整份重写，这个开关不该被卷进去。</p>
     */
    private static boolean extraActions;
    private static final List<Entry> ENTRIES = new ArrayList<>();
    /** 玩家主动删除过的内置链接。下次启动仍会刷新其它内置源，但不会把这个条目复活。 */
    private static final Set<String> DISMISSED_BUNDLED = new LinkedHashSet<>();

    private LxSourceStore() {
    }

    /** 一条已导入的脚本记录。{@code script} 是压缩后的正文，不直接给外部用。 */
    public static final class Entry {
        public final String id;
        public final LxScriptInfo info;
        public final boolean allowUpdateAlert;
        private final String storedScript;

        Entry(String id, LxScriptInfo info, boolean allowUpdateAlert, String storedScript) {
            this.id = id;
            this.info = info;
            this.allowUpdateAlert = allowUpdateAlert;
            this.storedScript = storedScript;
        }

        public String getSource() {
            return inflateScript(storedScript);
        }
    }

    public static List<Entry> list() {
        load();
        synchronized (LOCK) {
            return Collections.unmodifiableList(new ArrayList<>(ENTRIES));
        }
    }

    public static String getActiveId() {
        load();
        synchronized (LOCK) {
            return activeId;
        }
    }

    public static Entry find(String id) {
        load();
        synchronized (LOCK) {
            for (Entry entry : ENTRIES) {
                if (entry.id.equals(id)) return entry;
            }
            return null;
        }
    }

    public static Entry getActive() {
        String id = getActiveId();
        return id.isEmpty() ? null : find(id);
    }

    /** 空字符串表示关闭自定义源。 */
    public static void setActiveId(String id) {
        load();
        synchronized (LOCK) {
            activeId = LxBundledSources.canonicalId(id);
            save();
        }
    }

    public static boolean isExtraActionsEnabled() {
        load();
        synchronized (LOCK) {
            return extraActions;
        }
    }

    public static void setExtraActions(boolean enabled) {
        load();
        synchronized (LOCK) {
            if (extraActions == enabled) return;
            extraActions = enabled;
            save();
        }
    }

    /**
     * @throws IllegalArgumentException 头注释缺失，或正文与已导入的某个脚本完全相同
     */
    public static Entry importScript(String rawSource) {
        LxScriptInfo info = LxScriptInfo.parse(rawSource);
        String stored = deflateScript(rawSource);
        load();
        synchronized (LOCK) {
            for (Entry entry : ENTRIES) {
                if (entry.storedScript.equals(stored)) {
                    throw new IllegalArgumentException("导入失败：内容与已有的源「" + entry.info.getName() + "」相同");
                }
            }
            String id = "user_api_" + Integer.toString((int) (Math.random() * 900 + 100)) + "_" + System.currentTimeMillis();
            Entry entry = new Entry(id, info, true, stored);
            ENTRIES.add(entry);
            save();
            return entry;
        }
    }

    public static void remove(String id) {
        load();
        synchronized (LOCK) {
            String canonical = LxBundledSources.canonicalId(id);
            for (int i = ENTRIES.size() - 1; i >= 0; i--) {
                if (ENTRIES.get(i).id.equals(canonical)) ENTRIES.remove(i);
            }
            if (LxBundledSources.isBundledId(canonical)) DISMISSED_BUNDLED.add(canonical);
            if (activeId.equals(canonical)) activeId = "";
            save();
        }
    }

    public static void setAllowUpdateAlert(String id, boolean allow) {
        load();
        synchronized (LOCK) {
            for (int i = 0; i < ENTRIES.size(); i++) {
                Entry entry = ENTRIES.get(i);
                if (!entry.id.equals(id)) continue;
                ENTRIES.set(i, new Entry(entry.id, entry.info, allow, entry.storedScript));
            }
            save();
        }
    }

    // ════════════════════════════ 内置链接装配 ════════════════════════════

    public static final class BundledUpdate {
        public final Entry entry;
        public final boolean changed;
        public final boolean added;

        BundledUpdate(Entry entry, boolean changed, boolean added) {
            this.entry = entry;
            this.changed = changed;
            this.added = added;
        }
    }

    /** 玩家没有删过这个内置条目。删过返回 false，后台刷新就不该把它塞回来。 */
    public static boolean shouldProvisionBundled(String id) {
        load();
        synchronized (LOCK) {
            return !DISMISSED_BUNDLED.contains(LxBundledSources.canonicalId(id));
        }
    }

    /**
     * 把链接下载来的正文写入固定内置 ID。
     *
     * <p>正文没变时返回 {@code changed=false}，避免每次启动都重写大文件。版本更新时保留玩家
     * 对这个条目的更新提示偏好，也保留启用权；只有真正的首次安装才在没有活动脚本且列表为空时
     * 自动启用第一个内置源。</p>
     */
    public static BundledUpdate upsertBundledSource(String id, String rawSource,
                                                     boolean activateOnFirstUse) {
        String canonical = LxBundledSources.canonicalId(id);
        if (!LxBundledSources.isBundledId(canonical)) {
            throw new IllegalArgumentException("不是内置音源 ID：" + id);
        }
        LxScriptInfo info = LxScriptInfo.parse(rawSource);
        String stored = deflateScript(rawSource);
        load();
        synchronized (LOCK) {
            if (DISMISSED_BUNDLED.contains(canonical)) return null;
            for (int i = 0; i < ENTRIES.size(); i++) {
                Entry existing = ENTRIES.get(i);
                if (!existing.id.equals(canonical)) continue;
                if (existing.storedScript.equals(stored)) {
                    return new BundledUpdate(existing, false, false);
                }
                Entry replacement = new Entry(canonical, info, existing.allowUpdateAlert, stored);
                ENTRIES.set(i, replacement);
                save();
                return new BundledUpdate(replacement, true, false);
            }
            boolean activate = activateOnFirstUse && activeId.isEmpty() && ENTRIES.isEmpty();
            Entry added = new Entry(canonical, info, true, stored);
            ENTRIES.add(added);
            if (activate) activeId = canonical;
            save();
            return new BundledUpdate(added, true, true);
        }
    }

    // ════════════════════════════ 持久化 ════════════════════════════

    private static void load() {
        synchronized (LOCK) {
            if (loaded) return;
            loaded = true;
            try {
                File file = ConfigPaths.LX_SOURCES;
                if (!file.isFile()) return;
                JsonObject root = JsonConfigStorage.readObject(file, GSON);
                if (root == null) return;
                if (root.has("activeId") && !root.get("activeId").isJsonNull()) {
                    activeId = LxBundledSources.canonicalId(root.get("activeId").getAsString());
                }
                // 缺这一项时保持默认（关）：老存档不该因为升级就悄悄放宽白名单。
                if (root.has("extraActions") && !root.get("extraActions").isJsonNull()) {
                    extraActions = root.get("extraActions").getAsBoolean();
                }
                JsonArray dismissed = root.getAsJsonArray("dismissedBundledSources");
                if (dismissed != null) {
                    for (JsonElement element : dismissed) {
                        String id = element.getAsString();
                        String canonical = LxBundledSources.canonicalId(id);
                        if (LxBundledSources.isBundledId(canonical)) DISMISSED_BUNDLED.add(canonical);
                    }
                }
                JsonArray scripts = root.getAsJsonArray("scripts");
                if (scripts == null) scripts = new JsonArray();
                for (JsonElement element : scripts) {
                    JsonObject item = element.getAsJsonObject();
                    String stored = string(item, "script");
                    if (stored.isEmpty()) continue;
                    String id = LxBundledSources.canonicalId(string(item, "id"));
                    if (id.isEmpty()) continue;
                    // 名字等元信息重新从正文解析：脚本更新后头注释可能变了，
                    // 而落盘的那份是旧的，以正文为准才不会在列表里显示成过期的版本号。
                    LxScriptInfo info;
                    try {
                        info = LxScriptInfo.parse(inflateScript(stored));
                    } catch (RuntimeException broken) {
                        continue;
                    }
                    boolean allow = !item.has("allowUpdateAlert") || item.get("allowUpdateAlert").getAsBoolean();
                    ENTRIES.add(new Entry(id, info, allow, stored));
                }
            } catch (Throwable ignored) {
                // 配置读坏了就当没有导入过任何源；内置链接仍会在启动线程里尝试恢复。
                ENTRIES.clear();
                activeId = "";
            }
        }
    }

    private static void save() {
        try {
            File parent = ConfigPaths.LX_SOURCES.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) return;
            JsonObject root = new JsonObject();
            root.addProperty("activeId", activeId);
            root.addProperty("extraActions", extraActions);
            JsonArray dismissed = new JsonArray();
            for (String id : DISMISSED_BUNDLED) dismissed.add(id);
            root.add("dismissedBundledSources", dismissed);
            JsonArray scripts = new JsonArray();
            for (Entry entry : ENTRIES) {
                JsonObject item = new JsonObject();
                item.addProperty("id", entry.id);
                item.addProperty("name", entry.info.getName());
                item.addProperty("description", entry.info.getDescription());
                item.addProperty("version", entry.info.getVersion());
                item.addProperty("author", entry.info.getAuthor());
                item.addProperty("homepage", entry.info.getHomepage());
                item.addProperty("allowUpdateAlert", entry.allowUpdateAlert);
                item.addProperty("script", entry.storedScript);
                scripts.add(item);
            }
            root.add("scripts", scripts);
            JsonConfigStorage.writeObject(ConfigPaths.LX_SOURCES, GSON, root);
        } catch (Throwable ignored) {
            // 写失败只影响下次启动能不能记住，不该把当前操作也一起失败掉。
        }
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : "";
    }

    private static String deflateScript(String raw) {
        return "gz_" + Base64.getEncoder().encodeToString(
                LxUtils.deflate(raw == null ? "" : raw).getBytes());
    }

    private static String inflateScript(String stored) {
        if (stored == null) return "";
        if (!stored.startsWith("gz_")) return stored;
        try {
            byte[] compressed = Base64.getDecoder().decode(stored.substring(3));
            return new String(LxUtils.inflate(LxBuffer.of(compressed)).getBytes(), StandardCharsets.UTF_8);
        } catch (Exception broken) {
            return "";
        }
    }
}

package com.muoniumplayer.core.ncm.music.library;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.settings.JsonConfigStorage;
import com.muoniumplayer.core.settings.UserStorage;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ExecutorService;

import static com.muoniumplayer.core.ncm.music.library.SmartPlaylist.Listen;

/** Shares the library edit queue. Counts for indexed recordings survive statistics top-N pruning. */
public final class LibraryRules {
    private final ExecutorService writer;
    private final Gson gson = new Gson();
    private File rules, history;
    private volatile List<SmartPlaylist> custom = List.of();
    private volatile Map<String, Listen> plays = Map.of();
    private volatile String error = "";
    private boolean loaded;

    LibraryRules(ExecutorService writer) {
        this.writer = writer;
        writer.execute(this::load);
    }

    private void load() {
        try {
            rules = UserStorage.file("userdata", "library_rules.json");
            history = UserStorage.file("userdata", "library_listens.json");
            if (rules.isFile()) {
                JsonObject data = JsonConfigStorage.readObject(rules, gson);
                List<SmartPlaylist> lists = new ArrayList<>();
                for (var entry : data.entrySet()) lists.add(gson.fromJson(entry.getValue(), SmartPlaylist.class));
                custom = List.copyOf(lists);
            }
            if (history.isFile()) {
                JsonObject data = JsonConfigStorage.readObject(history, gson);
                Map<String, Listen> records = new HashMap<>();
                for (var entry : data.entrySet()) records.put(entry.getKey(), gson.fromJson(entry.getValue(), Listen.class));
                plays = Map.copyOf(records);
            }
            loaded = true;
        } catch (IOException | RuntimeException failure) {
            error = "智能歌单读取失败 · " + failure.getMessage();
        }
    }

    public List<SmartPlaylist> custom() { return custom; }
    public Map<String, Listen> plays() { return plays; }
    public String error() { return error; }

    public void save(SmartPlaylist rule, boolean delete) {
        if (rule.builtin()) throw new IllegalArgumentException("系统歌单只读");
        writer.execute(() -> {
            if (!loaded) return;
            var next = new LinkedHashMap<String, SmartPlaylist>();
            for (var list : custom) next.put(list.id(), list);
            if (delete) next.remove(rule.id());
            else next.put(rule.id(), rule);
            JsonObject data = new JsonObject();
            next.forEach((key, value) -> data.add(key, gson.toJsonTree(value)));
            try {
                JsonConfigStorage.writeObject(rules, gson, data);
                custom = List.copyOf(next.values());
                error = "";
            } catch (IOException | RuntimeException failure) {
                error = "智能歌单保存失败 · " + failure.getMessage();
            }
        });
    }

    public void listened(String key, int count, long ended) {
        if (writer.isShutdown()) return;
        writer.execute(() -> {
            if (!loaded) return;
            var next = new HashMap<>(plays);
            Listen old = next.get(key);
            if (old != null && old.last() >= ended) return;
            next.put(key, new Listen(old == null ? count : Math.max(count, old.count() + 1), ended));
            JsonObject data = new JsonObject();
            next.forEach((id, record) -> data.add(id, gson.toJsonTree(record)));
            try {
                JsonConfigStorage.writeObject(history, gson, data);
                plays = Map.copyOf(next);
            } catch (IOException | RuntimeException failure) {
                error = "资料库播放记录保存失败 · " + failure.getMessage();
            }
        });
    }
}

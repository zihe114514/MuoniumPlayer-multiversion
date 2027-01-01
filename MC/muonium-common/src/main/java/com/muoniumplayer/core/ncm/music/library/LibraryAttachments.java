package com.muoniumplayer.core.ncm.music.library;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.settings.JsonConfigStorage;
import com.muoniumplayer.core.settings.UserStorage;

import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ExecutorService;

/** Explicit per-recording file selections. Paths are never sent to a music service. */
public final class LibraryAttachments {
    record Choice(String cover, String lyrics) {}
    private static volatile Map<String, Choice> choices = Map.of();
    private final Gson gson = new Gson();
    private final ExecutorService writer;
    private File file;
    private volatile String error = "";

    LibraryAttachments(ExecutorService writer) {
        this.writer = writer;
        writer.execute(this::read);
    }

    private void read() {
        try {
            File target = UserStorage.file("userdata", "library_attachments.json");
            Map<String, Choice> data = new HashMap<>();
            if (target.isFile()) {
                for (var entry : JsonConfigStorage.readObject(target, gson).entrySet()) {
                    Choice value = gson.fromJson(entry.getValue(), Choice.class);
                    if (value.cover != null) Path.of(value.cover);
                    if (value.lyrics != null) Path.of(value.lyrics);
                    data.put(entry.getKey(), value);
                }
            }
            choices = Map.copyOf(data);
            file = target;
        } catch (IOException | RuntimeException failure) {
            error = "指定文件记录读取失败 · " + failure.getMessage();
        }
    }

    public static Object revision() { return choices; }
    String error() { return error; }

    public static String selected(String key, boolean cover) {
        Choice item = choices.get(key);
        return item == null ? null : cover ? item.cover : item.lyrics;
    }

    public void select(String key, boolean cover, Path path) {
        writer.execute(() -> {
            if (file == null) return;
            try {
                if (path != null && !LibraryAssets.usable(path, cover))
                    throw new IOException(cover ? "图片无效、不可读或过大" : "请选择支持的非空歌词文件");
                Map<String, Choice> next = new HashMap<>(choices);
                String value = path == null ? null : path.toAbsolutePath().normalize().toString();
                Choice changed = cover ? new Choice(value, selected(key, false)) : new Choice(selected(key, true), value);
                if (changed.cover == null && changed.lyrics == null) next.remove(key);
                else next.put(key, changed);
                JsonObject payload = new JsonObject();
                next.forEach((id, choice) -> payload.add(id, gson.toJsonTree(choice)));
                JsonConfigStorage.writeObject(file, gson, payload);
                choices = Map.copyOf(next);
                error = "";
            } catch (IOException | RuntimeException failure) {
                error = "指定文件失败 · " + failure.getMessage();
            }
        });
    }
}

package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 供持久化播放器设置使用的共享 UTF-8 JSON 对象读写。 */
public final class JsonConfigStorage {

    private JsonConfigStorage() {
    }

    /** The first edit must not overwrite another process's change with an untouched default. */
    public static void rememberDefaults(File file, JsonObject defaults) {
        UserStorage.remember(file.toPath(), defaults);
    }

    public static JsonObject readObject(File file, Gson gson) throws IOException {
        if (AccountStorage.protectedFile(file.toPath()))
            return gson.fromJson(AccountStorage.text(file.toPath()), JsonObject.class);
        try (Reader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            return UserStorage.remember(file.toPath(), gson.fromJson(reader, JsonObject.class));
        }
    }

    public static void writeObject(File file, Gson gson, JsonObject object) throws IOException {
        File parent = file.getParentFile();
        if (parent != null) {
            Files.createDirectories(parent.toPath());
        }
        // 先写同目录临时文件再原子替换：进程在中途被杀（GameRestart 的自动重启就是主动杀进程）
        // 时，直接覆盖写会留下截断的 JSON，下次读取按空状态处理，用户丢设置。
        Path target = file.toPath();
        if (AccountStorage.protectedFile(target)) AccountStorage.save(target, gson.toJson(object));
        else if (UserStorage.managed(target)) UserStorage.write(target, gson, object);
        else UserStorage.publish(target.toAbsolutePath(), gson.toJson(object).getBytes(StandardCharsets.UTF_8));
    }
}

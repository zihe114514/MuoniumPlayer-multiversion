package com.muoniumplayer.core.ncm.music.acoustics;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;

/** 仅客户端 tick 和面板操作提交快照。后台按提交顺序落盘，避免快速切换时旧值覆盖新值。 */
final class PortableTrackSettings {
    record Options(boolean enabled, boolean automatic, boolean prefetch, Profile profile) {}

    private CompletableFuture<Void> writes = CompletableFuture.completedFuture(null);
    private boolean started;
    private volatile Options loaded;
    private volatile String error;

    Options poll() {
        if (!started) {
            started = true;
            BackgroundWork.submit(() -> {
                Profile fallback = FoliaModelManager.stemKind() == FoliaModelManager.Kind.HTDEMUCS
                        ? Profile.FOUR : Profile.SIX;
                try {
                    loaded = read(ConfigPaths.PORTABLE_TRACKS, fallback);
                } catch (IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            }).exceptionally(failure -> {
                error = "多音轨设置读取失败 · 已恢复默认";
                loaded = new Options(false, true, false, Profile.SIX);
                return null;
            });
        }
        return loaded;
    }

    String error() { return error; }

    static Options read(File file, Profile fallback) throws IOException {
        JsonObject root = file.isFile() ? JsonConfigStorage.readObject(file, new Gson()) : null;
        if (root == null) return new Options(false, true, false, fallback);
        return new Options(flag(root, "enabled", false), flag(root, "automatic", true),
                flag(root, "prefetch", false), flag(root, "six", fallback == Profile.SIX) ? Profile.SIX : Profile.FOUR);
    }

    private static boolean flag(JsonObject root, String key, boolean fallback) {
        var value = root.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                ? value.getAsBoolean() : fallback;
    }

    CompletableFuture<Void> save(File file, Options options) {
        writes = writes.thenCompose(ignored -> BackgroundWork.submit(() -> {
            JsonObject root = new JsonObject();
            root.addProperty("enabled", options.enabled());
            root.addProperty("automatic", options.automatic());
            root.addProperty("prefetch", options.prefetch());
            root.addProperty("six", options.profile() == Profile.SIX);
            try {
                JsonConfigStorage.writeObject(file, new Gson(), root);
            } catch (IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        })).handle((ignored, failure) -> {
            error = failure == null ? null : "多音轨设置未保存 · 请检查配置目录";
            return null;
        });
        return writes;
    }
}

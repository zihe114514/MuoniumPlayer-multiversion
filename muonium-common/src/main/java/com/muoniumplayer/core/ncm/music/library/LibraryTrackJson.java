package com.muoniumplayer.core.ncm.music.library;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.Music;

import java.util.Locale;

/** 本地歌单、播放记忆和收听统计共用的曲目存档格式。读取保留输入，便于同一条记录多次恢复。 */
public final class LibraryTrackJson {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private LibraryTrackJson() {}

    /**
     * 一首歌 = Gson 眼里的普通字段 + 一小包 {@code _x}。
     *
     * <p>必须分开写：{@code source}/{@code sourceId}/{@code sourceMid} 以及各源那些私有键
     * （酷狗三个 hash、GD 三个 id）在 {@link Music} 上全是 {@code transient}，而 Gson 默认
     * <b>跳过 transient 字段</b>。直接 {@code toJsonTree(music)} 会得到一份看着完整、实际没有任何
     * 平台信息的 JSON，重启之后这些歌全都退化成「按网易云去取」。</p>
     *
     * <p>反过来，那些<b>不该</b>落盘的运行时状态也一律不写：一起听下发的临时链接、封面代表色、
     * 解灰结果、本次点播解析到的实际音质、一次性 play_auth。它们描述的是「上一次点播发生了什么」。</p>
     */
    public static JsonObject serializeTrack(Music music) {
        JsonObject track = GSON.toJsonTree(music).getAsJsonObject();
        JsonObject x = new JsonObject();
        MusicPlatform source = music.getSource();
        x.addProperty("source", source == null ? "" : source.name().toLowerCase(Locale.ROOT));
        // getSourceId() 在源没给 sourceId 时会退化成 String.valueOf(id)。那不是一个真键：
        // 把它当 sourceId 存下来，读回来就成了「这首歌有 sourceId」的假事实，而下游那些
        // 「先按 sourceId 问」的链路（歌词、封面）会拿着网易云的编号去问别的平台。
        String sourceId = music.getSourceId();
        if (sourceId != null && !sourceId.equals(String.valueOf(music.getId()))) {
            addIfPresent(x, "sourceId", sourceId);
        }
        addIfPresent(x, "sourceMid", music.getSourceMid());
        addIfPresent(x, "cover", music.getExternalCoverUrl());
        addIfPresent(x, "gdPlatform", music.getGdPlatform());
        addIfPresent(x, "gdPicId", music.getGdPicId());
        addIfPresent(x, "gdLyricId", music.getGdLyricId());
        addIfPresent(x, "kugouHash", music.getKugouHash());
        addIfPresent(x, "kugouHash320", music.getKugouHash320());
        addIfPresent(x, "kugouHashLossless", music.getKugouHashLossless());
        addIfPresent(x, "kugouAlbumId", music.getKugouAlbumId());
        addIfPresent(x, "kugouAlbumAudioId", music.getKugouAlbumAudioId());
        addIfPresent(x, "kugouCoverTemplate", music.getKugouCoverTemplate());
        if (music.isCloudSong()) x.addProperty("cloudSong", true);
        // 电台节目标记：transient 被 Gson 跳过，不落盘的话重载后 djProgram=false，
        // 该行播放失败时自动换源闸失效，节目名会被拿去全平台搜同名歌。
        if (music.isDjProgram()) x.addProperty("djProgram", true);
        track.add("_x", x);
        return track;
    }

    public static Music deserializeTrack(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        JsonObject track = element.getAsJsonObject();
        JsonObject x = track.has("_x") && track.get("_x").isJsonObject()
                ? track.getAsJsonObject("_x") : new JsonObject();
        Music music;
        try {
            music = GSON.fromJson(track, Music.class);
        } catch (Throwable malformed) {
            return null;
        }
        if (music == null) return null;
        music.setSource(resolvePlatform(string(x, "source")));
        music.setSourceId(string(x, "sourceId"));
        music.setSourceMid(string(x, "sourceMid"));
        music.setExternalCoverUrl(string(x, "cover"));
        music.setGdPlatform(string(x, "gdPlatform"));
        music.setGdPicId(string(x, "gdPicId"));
        music.setGdLyricId(string(x, "gdLyricId"));
        music.setKugouHash(string(x, "kugouHash"));
        music.setKugouHash320(string(x, "kugouHash320"));
        music.setKugouHashLossless(string(x, "kugouHashLossless"));
        music.setKugouAlbumId(string(x, "kugouAlbumId"));
        music.setKugouAlbumAudioId(string(x, "kugouAlbumAudioId"));
        music.setKugouCoverTemplate(string(x, "kugouCoverTemplate"));
        music.setCloudSong(x.has("cloudSong") && truthy(x, "cloudSong"));
        music.setDjProgram(x.has("djProgram") && truthy(x, "djProgram"));
        return music;
    }

    private static void addIfPresent(JsonObject target, String key, String value) {
        if (value != null && !value.isEmpty()) target.addProperty(key, value);
    }

    private static MusicPlatform resolvePlatform(String raw) {
        String key = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) return MusicPlatform.NETEASE;
        for (MusicPlatform platform : MusicPlatform.values()) {
            if (platform.name().toLowerCase(Locale.ROOT).equals(key)) return platform;
        }
        return MusicPlatform.NETEASE;
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : "";
    }

    private static boolean truthy(JsonObject object, String key) {
        try {
            return !object.get(key).isJsonNull() && object.get(key).getAsBoolean();
        } catch (Throwable ignored) {
            return false;
        }
    }
}

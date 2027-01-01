package com.muoniumplayer.core.ncm.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.ncm.netease.NeteaseLibrary;
import com.muoniumplayer.core.utils.json.JsonUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 心动模式（SPlayer 的 {@code useHeartMode}）：以种子歌曲加「我喜欢的音乐」歌单调用网易云
 * 智能播放接口，拿到一批推荐后进入心动模式会话。
 *
 * <p>与 {@link PersonalFmManager} 分开：FM 有自己的批次历史、去重与预备队列，那些状态对一次性
 * 推荐队列没有意义，混在一起只会让两边的失效条件互相牵连。</p>
 */
public final class HeartModeManager {

    private HeartModeManager() {
    }

    /** 一次进入的结果：失败时带一句给用户看的原因。 */
    public static final class Result {
        public final boolean success;
        public final String message;

        private Result(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
    }

    private static volatile boolean requesting;

    /** 是否已有一场进入请求在途（按钮据此防连点）。 */
    public static boolean isRequesting() {
        return requesting;
    }

    /**
     * 进入心动模式。{@code seed} 为空时用当前正在播的网易云歌曲，再不行就从红心里随机挑一首。
     * 结果在客户端线程回调。
     */
    public static void enterAsync(Music seed, Consumer<Result> onDone) {
        if (requesting) {
            onDone.accept(new Result(false, "正在准备心动模式"));
            return;
        }
        if (CloudMusic.likeList == null) {
            onDone.accept(new Result(false, "登录网易云音乐后才能使用心动模式"));
            return;
        }
        long playlistId = NeteaseLibrary.likedNeteasePlaylistId();
        if (playlistId <= 0L) {
            onDone.accept(new Result(false, "没有找到「我喜欢的音乐」歌单"));
            return;
        }
        long seedId = seedId(seed);
        if (seedId <= 0L) {
            onDone.accept(new Result(false, "先收藏几首喜欢的歌曲，才有种子可推荐"));
            return;
        }
        MusicSourceIdentity owner = MusicSourceIdentity.current();
        long account = com.muoniumplayer.core.ncm.netease.NeteaseAccountSession.currentGeneration();
        long intent = RecommendationIntent.invalidate();
        requesting = true;
        MultiThreadingUtil.runAsync(() -> {
            List<Music> tracks = new ArrayList<>();
            Result result;
            try {
                result = fetch(playlistId, seedId, tracks);
            } catch (Throwable failure) {
                MultiThreadingUtil.LOGGER.catching(failure);
                result = new Result(false, "心动模式进入失败：" + failure.getMessage());
            }
            final Result done = result;
            MultiThreadingUtil.runOnMainThread(() -> {
                requesting = false;
                if (!RecommendationIntent.matches(intent, owner)
                        || account != com.muoniumplayer.core.ncm.netease.NeteaseAccountSession.currentGeneration()) {
                    PlaybackPerformance.Count.FM_STALE.mark();
                    return;
                }
                if (done.success) CloudMusic.playHeartMode(tracks);
                onDone.accept(done);
            });
        }).whenComplete((unused, failure) -> {
            if (failure != null) MultiThreadingUtil.LOGGER.catching(failure);
        });
    }

    private static Result fetch(long playlistId, long seedId, List<Music> tracks) {
        CloudMusicApi.HeartModeResult parsed = CloudMusicApi
                .parseHeartModeResponse(CloudMusicApi.playmodeIntelligence(seedId, playlistId));
        if (!parsed.isSuccess()) return new Result(false, parsed.getMessage());
        List<Long> ids = parsed.getTrackIds();
        if (ids.isEmpty()) return new Result(false, "网易云没有返回推荐曲目");

        // 智能播放只给 id；歌名、歌手、封面要再取一次详情，与云盘/歌单补尾用的是同一个接口。
        JsonObject details = CloudMusicApi.songDetail(ids).toJsonObject();
        JsonArray songs = array(details, "songs", "data");
        if (songs != null) {
            for (JsonElement element : songs) {
                if (element == null || !element.isJsonObject()) continue;
                JsonObject song = element.getAsJsonObject();
                try {
                    Music music = JsonUtils.parse(song, Music.class);
                    if (music == null || music.getId() <= 0L) continue;
                    music.applyNeteaseMetadata(song, null);
                    tracks.add(music);
                } catch (Throwable ignored) {
                    // 一首详情坏了不该拖垮整批推荐。
                }
            }
        }
        if (tracks.isEmpty()) return new Result(false, "推荐曲目的详情读取失败");

        return new Result(true, "已进入心动模式");
    }

    private static long seedId(Music seed) {
        if (seed != null && seed.isNetease() && seed.getId() > 0L) return seed.getId();
        Music playing = CloudMusic.playbackPresentation().displayTrack;
        if (playing != null && playing.isNetease() && playing.getId() > 0L) return playing.getId();
        List<Long> liked = CloudMusic.likeList;
        if (liked == null || liked.isEmpty()) return 0L;
        return liked.get((int) (Math.random() * liked.size()));
    }

    /** 依次下钻这些键，遇到数组就返回；用于兼容 {@code songs} 与 {@code data.songs} 两种形态。 */
    private static JsonArray array(JsonObject root, String... keys) {
        JsonObject cursor = root;
        for (String key : keys) {
            if (cursor == null || !cursor.has(key) || cursor.get(key).isJsonNull()) return null;
            JsonElement value = cursor.get(key);
            if (value.isJsonArray()) return value.getAsJsonArray();
            if (!value.isJsonObject()) return null;
            cursor = value.getAsJsonObject();
        }
        return null;
    }
}

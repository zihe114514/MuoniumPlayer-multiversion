package com.muoniumplayer.core.ncm.music.search;

import com.muoniumplayer.core.ncm.apple.AppleMusicService;
import com.muoniumplayer.core.ncm.bilibili.BilibiliMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.spotify.SpotifyMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Provider results become player rows here. Search results do not imply playback rights. */
public final class ProviderTracks {
    private ProviderTracks() {}

    public static List<Music> spotify(String keyword, int limit) {
        return adapt(SpotifyMusicService.search(keyword, limit), Music::fromSpotifyTrack);
    }

    public static List<Music> apple(String keyword, int limit) {
        return adapt(AppleMusicService.search(keyword, limit), Music::fromAppleTrack);
    }

    public static List<Music> youtube(String keyword, int limit) {
        return adapt(YouTubeMusicService.search(keyword, limit), Music::fromYouTubeMusicTrack);
    }

    public static List<Music> bilibili(String keyword, int limit) {
        return adapt(BilibiliMusicService.search(keyword, limit), Music::fromBilibiliTrack);
    }

    public static List<Music> qishui(String keyword, int limit) {
        return adapt(QishuiMusicService.search(keyword, limit), Music::fromQishuiTrack);
    }

    static <T> List<Music> adapt(List<T> tracks, Function<T, Music> convert) {
        List<Music> result = new ArrayList<>();
        for (T track : tracks) {
            Music music = convert.apply(track);
            if (music != null) result.add(music);
        }
        return result;
    }
}

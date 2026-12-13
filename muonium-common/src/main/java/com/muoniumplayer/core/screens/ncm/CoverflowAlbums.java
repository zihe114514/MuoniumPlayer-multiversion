package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 在后台按首次出现的顺序分组，交给客户端后只读。 */
final class CoverflowAlbums {
    private final Map<Album, List<Music>> tracks = new LinkedHashMap<>();

    void addTracks(List<Music> songs) {
        if (songs == null) return;
        for (Music song : songs) {
            if (song == null || song.getAlbum() == null) continue;
            tracks.computeIfAbsent(song.getAlbum(), ignored -> new ArrayList<>()).add(song);
        }
    }

    boolean isEmpty() {
        return tracks.isEmpty();
    }

    List<Music> songs(Album album) {
        return tracks.get(album);
    }

    /** 专辑名命中优先，每张专辑最多出现一次，保留专辑内的重复点歌。 */
    List<Album> search(String text) {
        if (text.isEmpty()) return new ArrayList<>(tracks.keySet());
        String query = text.toLowerCase(Locale.ROOT);
        List<Album> result = new ArrayList<>();
        List<Album> songMatches = new ArrayList<>();
        for (Map.Entry<Album, List<Music>> entry : tracks.entrySet()) {
            Album album = entry.getKey();
            if (matches(album.getName(), query)) {
                result.add(album);
                continue;
            }
            for (Music song : entry.getValue()) {
                if (matches(song.getName(), query) || matches(song.getTranslatedNames(), query)) {
                    songMatches.add(album);
                    break;
                }
            }
        }
        result.addAll(songMatches);
        return result;
    }

    private static boolean matches(String name, String query) {
        return name != null && name.toLowerCase(Locale.ROOT).contains(query);
    }
}

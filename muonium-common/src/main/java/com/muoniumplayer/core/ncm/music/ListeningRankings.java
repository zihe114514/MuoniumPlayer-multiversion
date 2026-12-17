package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.ListeningStats.RankedItem;
import com.muoniumplayer.core.ncm.music.ListeningStats.TrackRecord;
import com.muoniumplayer.core.ncm.music.dto.Music;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 按来源聚合收听记录。只读取调用方提供的记录副本，不持有历史表或持久化锁。 */
final class ListeningRankings {
    private ListeningRankings() {}

    record Result(int albumCount, int artistCount, long plays, List<RankedItem> tracks,
                  List<RankedItem> albums, List<RankedItem> artists) {}

    static Result summarize(List<TrackRecord> records) {
        records.sort(Comparator.comparingInt((TrackRecord record) -> record.getCount()).reversed()
                .thenComparing(Comparator.comparingLong((TrackRecord record) -> record.getLastPlayed()).reversed()));

        Map<String, RankAggregate> albums = new HashMap<>();
        Map<String, RankAggregate> artists = new HashMap<>();
        long retainedPlays = 0L;
        for (TrackRecord record : records) {
            Music music = record.getMusic();
            retainedPlays += Math.max(0, record.getCount());
            if (music == null) continue;
            if (music.getAlbum() != null && music.getAlbum().getName() != null
                    && !music.getAlbum().getName().trim().isEmpty()) {
                String artistName = music.getArtistsName();
                String albumName = music.getAlbum().getName().trim();
                String key = sourceKey(music) + ":album:" + normalize(albumName) + ":" + normalize(artistName);
                addRank(albums, key, music, albumName, artistName, record);
            }
            if (music.getArtists() != null) {
                for (com.muoniumplayer.core.ncm.music.dto.Artist artist : music.getArtists()) {
                    if (artist == null || artist.getName() == null || artist.getName().trim().isEmpty()) continue;
                    String name = artist.getName().trim();
                    String key = sourceKey(music) + ":artist:" + normalize(name);
                    addRank(artists, key, music, name, "", record);
                }
            }
        }

        return new Result(albums.size(), artists.size(), retainedPlays,
                trackRankings(records, 10), rankList(albums, 10), rankList(artists, 10));
    }

    private static String sourceKey(Music music) {
        return music.getSource() == null ? "unknown" : music.getSource().name();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static void addRank(Map<String, RankAggregate> target, String key, Music music,
                                String title, String subtitle, TrackRecord record) {
        RankAggregate aggregate = target.get(key);
        if (aggregate == null) {
            target.put(key, new RankAggregate(music, title, subtitle, record.getCount(), record.getLastPlayed()));
            return;
        }
        aggregate.playCount += Math.max(0, record.getCount());
        if (record.getLastPlayed() >= aggregate.lastPlayed) {
            aggregate.music = music;
            aggregate.lastPlayed = record.getLastPlayed();
        }
    }

    private static List<RankedItem> trackRankings(List<TrackRecord> records, int limit) {
        List<RankedItem> result = new ArrayList<>();
        for (TrackRecord record : records) {
            Music music = record.getMusic();
            if (music == null) continue;
            result.add(new RankedItem(music, music.getName(), music.getArtistsName(),
                    Math.max(0, record.getCount()), record.getLastPlayed()));
            if (result.size() >= limit) break;
        }
        return result;
    }

    private static List<RankedItem> rankList(Map<String, RankAggregate> source, int limit) {
        List<RankAggregate> sorted = new ArrayList<>(source.values());
        sorted.sort(Comparator.comparingLong((RankAggregate item) -> item.playCount).reversed()
                .thenComparing(Comparator.comparingLong((RankAggregate item) -> item.lastPlayed).reversed()));
        List<RankedItem> result = new ArrayList<>(Math.min(limit, sorted.size()));
        for (int index = 0; index < Math.min(limit, sorted.size()); index++) {
            RankAggregate item = sorted.get(index);
            result.add(new RankedItem(item.music, item.title, item.subtitle, item.playCount, item.lastPlayed));
        }
        return result;
    }

    private static final class RankAggregate {
        private Music music;
        private final String title;
        private final String subtitle;
        private long playCount;
        private long lastPlayed;

        private RankAggregate(Music music, String title, String subtitle, long playCount, long lastPlayed) {
            this.music = music;
            this.title = title;
            this.subtitle = subtitle;
            this.playCount = Math.max(0, playCount);
            this.lastPlayed = lastPlayed;
        }
    }
}

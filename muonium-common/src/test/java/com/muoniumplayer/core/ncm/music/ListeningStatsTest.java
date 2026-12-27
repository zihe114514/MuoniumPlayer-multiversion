package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.utils.json.JsonUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 主页收听统计的读数口径：连续收听怎么数、反复聆听怎么排。
 *
 * <p>只测内存里的记账与读数（{@code recordForTest} 绕过播放器与写盘），不碰配置目录。</p>
 */
class ListeningStatsTest {

    @BeforeEach
    void reset() {
        ListeningStats.resetForTest();
    }

    @AfterEach
    void cleanup() {
        ListeningStats.resetForTest();
    }

    private static Music song(long id, String name) {
        Music music = JsonUtils.parse("{\"id\":" + id + ",\"name\":\"" + name + "\"}", Music.class);
        music.setSource(MusicPlatform.NETEASE);
        return music;
    }

    private static Music song(long id, String name, long artistId, String artist, long albumId, String album) {
        String json = "{\"id\":" + id + ",\"name\":\"" + name + "\","
                + "\"ar\":[{\"id\":" + artistId + ",\"name\":\"" + artist + "\"}],"
                + "\"al\":{\"id\":" + albumId + ",\"name\":\"" + album + "\"}}";
        Music music = JsonUtils.parse(json, Music.class);
        music.setSource(MusicPlatform.NETEASE);
        return music;
    }

    @Test
    @DisplayName("连续收听：今天没听从昨天数起，断一天就停")
    void streakCountsBackFromYesterdayWhenTodayIsEmpty() {
        Music music = song(1L, "a");
        LocalDate today = LocalDate.now();
        ListeningStats.recordForTest(music, 120_000L, today.minusDays(1).toString());
        ListeningStats.recordForTest(music, 120_000L, today.minusDays(2).toString());
        ListeningStats.recordForTest(music, 120_000L, today.minusDays(4).toString());
        assertEquals(2, ListeningStats.streakDays());
        ListeningStats.recordForTest(music, 120_000L, today.toString());
        assertEquals(3, ListeningStats.streakDays());
    }

    @Test
    @DisplayName("一天不满 60 秒不算这一天听过")
    void shortDaysDoNotCount() {
        ListeningStats.recordForTest(song(1L, "a"), 30_000L, LocalDate.now().toString());
        assertEquals(0, ListeningStats.streakDays());
    }

    @Test
    @DisplayName("最近播放按最后一次有效收听倒序，来自同一份本地记录")
    void recentTracksAreOrderedByLastPlayed() throws Exception {
        Music first = song(1L, "first");
        Music second = song(2L, "second");
        ListeningStats.recordForTest(first, 40_000L, LocalDate.now().toString());
        Thread.sleep(3L);
        ListeningStats.recordForTest(second, 40_000L, LocalDate.now().toString());
        List<ListeningStats.TrackRecord> recent = ListeningStats.recentTracks(MusicPlatform.NETEASE, 2);
        assertEquals(2, recent.size());
        assertEquals("second", recent.get(0).getMusic().getName());
        assertEquals("first", recent.get(1).getMusic().getName());
    }

    @Test
    @DisplayName("统计快照按留存曲目聚合专辑、歌手和播放次数，并补齐 90 天热力图日期")
    void snapshotAggregatesRetainedRecordsAndZeroFillsDays() {
        String today = LocalDate.now().toString();
        ListeningStats.recordForTest(song(1L, "first", 11L, "artist", 21L, "album"), 40_000L, today);
        ListeningStats.recordForTest(song(1L, "first", 11L, "artist", 21L, "album"), 40_000L, today);
        ListeningStats.recordForTest(song(2L, "second", 11L, "artist", 21L, "album"), 50_000L, today);

        ListeningStats.StatisticsSnapshot snapshot = ListeningStats.snapshot(90);
        assertNotNull(snapshot);
        assertEquals(2, snapshot.retainedTrackCount);
        assertEquals(1, snapshot.retainedAlbumCount);
        assertEquals(1, snapshot.retainedArtistCount);
        assertEquals(3L, snapshot.retainedPlayCount);
        assertEquals(90, snapshot.daily.size());
        assertEquals(today, snapshot.daily.get(89).day);
        assertEquals(130L, snapshot.daily.get(89).listenedSeconds);
        assertEquals("first", snapshot.topSongs.get(0).title);
        assertEquals(3L, snapshot.topAlbums.get(0).playCount);
        assertEquals(3L, snapshot.topArtists.get(0).playCount);

        int hourlyTotal = 0;
        for (int count : snapshot.hourlyPlayCounts) hourlyTotal += count;
        assertEquals(3, hourlyTotal);
    }

    @Test
    @DisplayName("保存接口会结束当前会话并写出最后一份快照")
    void flushFinishesActiveSessionBeforeWriting() throws Exception {
        String source = java.nio.file.Files.readString(
                com.muoniumplayer.testsupport.ProjectPaths.sharedJava().resolve(
                        java.nio.file.Paths.get("com", "muoniumplayer", "core", "ncm", "music", "ListeningStats.java")));
        assertTrue(source.contains("Runtime.getRuntime().addShutdownHook"));
        assertTrue(source.contains("finishLocked(null, false)"));
        int finish = source.indexOf("finishLocked(null, false)");
        int write = source.indexOf("writeSnapshot(snapshotLocked(), ++saveRevision)", finish);
        assertTrue(write > finish, "退出时先结束当前会话，再用最新修订同步保存");
        assertTrue(source.contains("if (revision != saveRevision) return;"),
                "后台旧快照不能覆盖退出时的最终快照");
    }

    @Test
    @DisplayName("反复聆听按播放次数降序")
    void topTracksAreOrderedByCount() {
        String today = LocalDate.now().toString();
        Music once = song(1L, "once");
        Music thrice = song(2L, "thrice");
        Music twice = song(3L, "twice");
        ListeningStats.recordForTest(once, 40_000L, today);
        for (int i = 0; i < 3; i++) ListeningStats.recordForTest(thrice, 40_000L, today);
        for (int i = 0; i < 2; i++) ListeningStats.recordForTest(twice, 40_000L, today);
        List<ListeningStats.TrackRecord> top = ListeningStats.topTracks(6);
        assertEquals(3, top.size());
        assertEquals("thrice", top.get(0).getMusic().getName());
        assertEquals(3, top.get(0).getCount());
        assertEquals("twice", top.get(1).getMusic().getName());
        assertEquals(1, ListeningStats.topTracks(1).size());
        assertTrue(ListeningStats.weekListenHours() > 0.0);
    }
}

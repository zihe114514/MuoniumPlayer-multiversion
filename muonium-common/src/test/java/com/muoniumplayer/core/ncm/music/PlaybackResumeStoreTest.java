package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.library.LibraryTrackJson;
import com.muoniumplayer.core.ncm.music.queue.PlaybackQueue;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.JsonConfigStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * 「上次播放到哪」快照的行为测试：round-trip、损坏容错、边界 clamp。
 *
 * <p>这里的铁律是「文件是不可信输入」：任何一种坏法都只能换来 null 或逐条丢弃，
 * 绝不能抛出。恢复语义（往 CloudMusic 摆状态）不在这里测——那属于 CloudMusic
 * 的线程纪律，静态接线测试管「接没接」，这里管「存取对不对」。</p>
 */
class PlaybackResumeStoreTest {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    @TempDir
    Path temp;

    @AfterEach
    void resetCaches() throws Exception {
        PlaybackResumeStore.flushPending();
        // 本类与 ConfigPaths 都按真实文件路径工作；测试用反射把 PLAYBACK_RESUME 指到临时目录，
        // 用完复位，别把临时路径漏进同 JVM 里后跑的其它测试。
        setFinalFile(ConfigPaths.class, "PLAYBACK_RESUME",
                new java.io.File(System.getProperty("java.io.tmpdir"), "playback_resume_absent.json"));
    }

    private static void setFinalFile(Class<?> owner, String name, java.io.File value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        // final static File 常量：Field.set 对 record/隐藏类之外的 static final 可通过 modifiers
        // 层直接写（JDK17+ 需要先把 modifiers 清掉）。
        sun.misc.Unsafe unsafe;
        try {
            Field theUnsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            unsafe = (sun.misc.Unsafe) theUnsafe.get(null);
        } catch (Throwable unavailable) {
            throw new IllegalStateException("测试需要 sun.misc.Unsafe 来替换 ConfigPaths 常量", unavailable);
        }
        Object base = unsafe.staticFieldBase(field);
        long offset = unsafe.staticFieldOffset(field);
        unsafe.putObject(base, offset, value);
    }

    private void pointStoreAt(java.io.File file) throws Exception {
        setFinalFile(ConfigPaths.class, "PLAYBACK_RESUME", file);
    }

    // ─────────────────────────── round-trip ───────────────────────────

    @Test
    @DisplayName("写入后读回：队列、index、position、playMode 全部一致")
    void roundTrip() throws Exception {
        java.io.File file = temp.resolve("resume.json").toFile();
        pointStoreAt(file);

        List<Music> queue = new ArrayList<>();
        queue.add(makeMusic("NETEASE", 111L, "歌一"));
        queue.add(makeMusic("KUGOU", 222L, "歌二"));
        PlaybackResumeStore.noteTrackEvent(queue, 1, 83_000L, CloudMusic.PlayMode.Random, null);

        PlaybackResumeStore.Snapshot snapshot = PlaybackResumeStore.read();
        assertNotNull(snapshot, "刚写完必须读得回来");
        assertEquals(2, snapshot.queue.size());
        assertEquals("kugou_222", snapshot.queue.get(1).getStableKey());
        assertEquals(1, snapshot.index);
        assertEquals(83_000L, snapshot.positionMillis);
        assertEquals(CloudMusic.PlayMode.Random, snapshot.playMode);
        assertNull(snapshot.context);
    }

    @Test
    void resumeMetadataIncludesDecodedDurationAndForeignCoverWithoutPersistingRuntimeState() throws Exception {
        pointStoreAt(temp.resolve("metadata.json").toFile());
        Music track = new Music("完整歌名", "完整歌名", "", 123L,
                List.of(new com.muoniumplayer.core.ncm.music.dto.Artist(7L, "歌手", List.of(), List.of())),
                List.of(), new com.muoniumplayer.core.ncm.music.dto.Album(8L, "专辑", "", List.of()),
                0L, 0L, 0L, List.of());
        track.setSource(MusicPlatform.GD);
        track.setSourceId("original-id");
        track.setGdPlatform("netease");
        track.setExternalCoverUrl("https://example.invalid/cover.jpg?token=cover");
        track.setForeignCover(true);
        track.applyDecodedDuration(234_567L);
        track.setPartyStreamUrl("https://example.invalid/temporary-audio");
        PlaybackResumeStore.noteTrackEvent(List.of(track), 0, 83_000L, CloudMusic.PlayMode.Sequential, null);

        Music restored = PlaybackResumeStore.read().queue.get(0);
        assertEquals(track.getStableKey(), restored.getStableKey());
        assertEquals("完整歌名", restored.getName());
        assertEquals("歌手", restored.getArtistsName());
        assertEquals("专辑", restored.getAlbum().getName());
        assertEquals(234_567L, restored.getDuration());
        assertTrue(restored.durationCameFromDecoder(), "不能把解码时长冒充成源声明时长");
        assertEquals(track.getCoverUrl(256), restored.getCoverUrl(256));
        assertTrue(restored.isForeignCover());
        assertNull(restored.getPartyStreamUrl(), "临时音频链接不属于恢复元数据");
        Music playlistCopy = LibraryTrackJson.deserializeTrack(LibraryTrackJson.serializeTrack(track));
        assertEquals(0L, playlistCopy.getDuration(), "会话元数据不能改变普通歌单存档的契约");
    }

    @Test
    void legacySnapshotAndMalformedOptionalMetadataStillRestore() throws Exception {
        java.io.File file = temp.resolve("legacy.json").toFile();
        pointStoreAt(file);
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        root.addProperty("index", 0);
        root.addProperty("positionMillis", 12_000L);
        com.google.gson.JsonArray tracks = new com.google.gson.JsonArray();
        JsonObject track = LibraryTrackJson.serializeTrack(makeMusic("NETEASE", 7L, "legacy"));
        tracks.add(track);
        root.add("queue", tracks);
        JsonConfigStorage.writeObject(file, GSON, root);
        assertEquals(12_000L, PlaybackResumeStore.read().positionMillis);
        assertEquals(200_000L, PlaybackResumeStore.read().queue.get(0).getDuration());
        JsonObject metadata = new JsonObject();
        metadata.addProperty("durationMillis", "bad-duration");
        metadata.add("foreignCover", new com.google.gson.JsonArray());
        track.add("_resume", metadata);
        JsonConfigStorage.writeObject(file, GSON, root);
        assertEquals(200_000L, PlaybackResumeStore.read().queue.get(0).getDuration());
    }

    @Test
    @DisplayName("FM/房间期间拒写：文件保持原样（没有 FM 可造，用房间外的空场景验证写入路径本身通）")
    void writeCreatesFile() throws Exception {
        java.io.File file = temp.resolve("resume.json").toFile();
        pointStoreAt(file);
        assertFalse(file.isFile(), "测试前提：文件还不存在");

        PlaybackResumeStore.noteTrackEvent(
                List.of(makeMusic("NETEASE", 1L, "x")), 0, 0L, CloudMusic.PlayMode.Sequential, null);
        // 注：本机没进一起听房间、也没开 FM，save 的两道闸放行，文件应当出现。
        assertTrue(file.isFile(), "普通场景写入必须落盘");
    }

    @Test
    @DisplayName("clear 删除快照文件；再读返回 null")
    void clearDeletes() throws Exception {
        java.io.File file = temp.resolve("resume.json").toFile();
        pointStoreAt(file);
        PlaybackResumeStore.noteTrackEvent(
                List.of(makeMusic("NETEASE", 1L, "x")), 0, 5_000L, CloudMusic.PlayMode.Sequential, null);
        assertTrue(file.isFile());

        PlaybackResumeStore.clear();
        assertFalse(file.exists(), "clear 必须真删文件");
        assertNull(PlaybackResumeStore.read());
    }

    // ─────────────────────────── 坏文件容错 ───────────────────────────

    @Test
    @DisplayName("JSON 损坏 / 版本不认识 / 空队列 → 一律 null，绝不抛出")
    void corruptInputsReturnNull() throws Exception {
        String[] broken = {
                "这不是 JSON{{{",
                "{}",
                "{\"version\":999,\"queue\":[]}",
                "{\"version\":1}",
                "{\"version\":1,\"queue\":[]}",
                "",
        };
        for (String content : broken) {
            java.io.File file = temp.resolve("broken.json").toFile();
            Files.writeString(file.toPath(), content);
            pointStoreAt(file);
            assertNull(PlaybackResumeStore.read(), "坏输入必须安静地当 null：\n" + content);
            Files.deleteIfExists(file.toPath());
        }
    }

    @Test
    @DisplayName("index 越界/负值 clamp 回有效区间；position 负值按 0")
    void outOfRangeClamped() throws Exception {
        java.io.File file = temp.resolve("clamp.json").toFile();
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        com.google.gson.JsonArray tracks = new com.google.gson.JsonArray();
        tracks.add(LibraryTrackJson.serializeTrack(makeMusic("NETEASE", 7L, "唯一的歌")));
        tracks.add(LibraryTrackJson.serializeTrack(makeMusic("NETEASE", 8L, "第二首")));
        root.add("queue", tracks);
        root.addProperty("index", 99);
        root.addProperty("positionMillis", -50);
        root.addProperty("playMode", "Sequential");
        JsonConfigStorage.writeObject(file, GSON, root);
        pointStoreAt(file);

        PlaybackResumeStore.Snapshot snapshot = PlaybackResumeStore.read();
        assertNotNull(snapshot);
        assertEquals(1, snapshot.index, "index 99 必须被夹回最后一格");
        assertEquals(0L, snapshot.positionMillis);
    }

    @Test
    @DisplayName("队列逐条容错：中间坏一条，其余照常恢复")
    void perTrackTolerance() throws Exception {
        java.io.File file = temp.resolve("tolerant.json").toFile();
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        com.google.gson.JsonArray tracks = new com.google.gson.JsonArray();
        tracks.add(LibraryTrackJson.serializeTrack(makeMusic("NETEASE", 1L, "好歌")));
        tracks.add(GSON.toJsonTree("一个字符串，不是歌"));
        tracks.add(LibraryTrackJson.serializeTrack(makeMusic("NETEASE", 2L, "另一首好歌")));
        root.add("queue", tracks);
        root.addProperty("index", 1);
        JsonConfigStorage.writeObject(file, GSON, root);
        pointStoreAt(file);

        PlaybackResumeStore.Snapshot snapshot = PlaybackResumeStore.read();
        assertNotNull(snapshot, "坏一条不能否掉整份快照");
        assertEquals(2, snapshot.queue.size(), "坏条目被丢掉，好的两条留下");
        assertEquals(1, snapshot.index, "index 1 在 clamp 后仍指向第二条好歌");
        assertEquals("netease_2", snapshot.queue.get(1).getStableKey());
    }

    @Test
    @DisplayName("队列超上限截断到 MAX_QUEUE")
    void queueCapped() throws Exception {
        java.io.File file = temp.resolve("capped.json").toFile();
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        com.google.gson.JsonArray tracks = new com.google.gson.JsonArray();
        List<Music> big = new ArrayList<>();
        for (long id = 1; id <= PlaybackResumeStore.MAX_QUEUE + 50; id++) {
            Music music = makeMusic("NETEASE", id, "歌" + id);
            big.add(music);
            tracks.add(LibraryTrackJson.serializeTrack(music));
        }
        root.add("queue", tracks);
        root.addProperty("index", 0);
        JsonConfigStorage.writeObject(file, GSON, root);
        pointStoreAt(file);

        PlaybackResumeStore.Snapshot snapshot = PlaybackResumeStore.read();
        assertNotNull(snapshot);
        assertEquals(PlaybackResumeStore.MAX_QUEUE, snapshot.queue.size(), "读回侧按上限截断");
    }

    @Test
    void randomOrderRoundTripKeepsOriginalRanksBeyondTheWindow() throws Exception {
        pointStoreAt(temp.resolve("random.json").toFile());
        List<Music> songs = new ArrayList<>();
        for (int id = 1; id <= 100; id++) songs.add(makeMusic("NETEASE", id, "track " + id));
        var shuffled = new com.muoniumplayer.core.ncm.music.queue.PlaybackQueue(songs);
        shuffled.shuffle(39, 0, null);
        PlaybackResumeStore.requestSave(shuffled, 0, 85_000L, CloudMusic.PlayMode.Random, null, 0L);
        PlaybackResumeStore.flushPending();
        var window = PlaybackResumeStore.readWindow();
        var full = PlaybackResumeStore.complete(window);
        assertNotNull(full);
        assertEquals(85_000L, full.positionMillis);
        var restored = new com.muoniumplayer.core.ncm.music.queue.PlaybackQueue(full.queue);
        restored.restoreOrder(full.order);
        assertEquals(39, restored.sequential(0, 0));
        assertEquals(songs, restored);
    }

    @Test
    void queuedWritesKeepTheLatestIntentAndClearWinsOverEarlierSaves() throws Exception {
        java.io.File file = temp.resolve("queued.json").toFile();
        pointStoreAt(file);
        List<Music> queue = new ArrayList<>();
        queue.add(makeMusic("NETEASE", 42L, "latest"));
        PlaybackResumeStore.requestSave(queue, 0, 1_000L, CloudMusic.PlayMode.Sequential, null, 0L);
        PlaybackResumeStore.requestSave(queue, 0, 9_000L, CloudMusic.PlayMode.Random, null, 0L);
        queue.clear();
        PlaybackResumeStore.flushPending();
        PlaybackResumeStore.Snapshot snapshot = PlaybackResumeStore.read();
        assertNotNull(snapshot);
        assertEquals(1, snapshot.queue.size(), "提交后修改源列表不能改变已捕获队列");
        assertEquals(9_000L, snapshot.positionMillis);
        assertEquals(CloudMusic.PlayMode.Random, snapshot.playMode);

        PlaybackResumeStore.requestSave(snapshot.queue, 0, 12_000L, snapshot.playMode, null, 0L);
        PlaybackResumeStore.requestClear();
        PlaybackResumeStore.flushPending();
        assertFalse(file.exists(), "清空不能被更早的排队保存复活");

        PlaybackResumeStore.requestSave(snapshot.queue, 0, 25_000L, snapshot.playMode, null, 0L);
        PlaybackResumeStore.flushPending();
        assertEquals(25_000L, PlaybackResumeStore.read().positionMillis,
                "清空之后的新播放必须能重新保存");
    }

    @Test
    void throttledQueuedSaveDoesNotOverwriteTheLatestTrackEvent() throws Exception {
        pointStoreAt(temp.resolve("throttled.json").toFile());
        List<Music> queue = List.of(makeMusic("NETEASE", 7L, "track"));
        PlaybackResumeStore.requestSave(queue, 0, 3_000L, CloudMusic.PlayMode.Sequential, null, 0L);
        PlaybackResumeStore.requestSave(queue, 0, 1_000L, CloudMusic.PlayMode.Sequential,
                null, PlaybackResumeStore.MIN_INTERVAL_MILLIS);
        PlaybackResumeStore.flushPending();
        assertEquals(3_000L, PlaybackResumeStore.read().positionMillis);
    }

    @Test
    void resumeWindowKeepsCurrentSongNeighboursAndPositionAcrossQueueChanges() throws Exception {
        pointStoreAt(temp.resolve("large.json").toFile());
        List<Music> tracks = new ArrayList<>();
        for (int i = 0; i < 5000; i++) tracks.add(makeMusic("NETEASE", i + 1, "song" + i));
        PlaybackQueue queue = new PlaybackQueue(tracks);
        for (int index : new int[]{0, 999, 1000, 3456, 4999}) {
            PlaybackResumeStore.Snapshot saved = PlaybackResumeStore.capture(queue, index, 123L, null, null);
            assertEquals(PlaybackResumeStore.MAX_QUEUE, saved.queue.size());
            assertSame(queue.get(index), saved.queue.get(saved.index));
            if (index > 0) assertSame(queue.get(index - 1), saved.queue.get(saved.index - 1));
            if (index < 4999) assertSame(queue.get(index + 1), saved.queue.get(saved.index + 1));
        }
        queue.set(3455, null);
        PlaybackResumeStore.requestSave(queue, 3456, 17777, CloudMusic.PlayMode.Sequential, null, 0);
        queue.clear();
        PlaybackResumeStore.flushPending();
        PlaybackResumeStore.Snapshot restored = PlaybackResumeStore.read();
        assertNotNull(restored);
        assertEquals(3457, restored.queue.get(restored.index).getId());
        assertEquals(17777, restored.positionMillis);
    }

    // ─────────────────────────── 工具 ───────────────────────────

    @Test
    void tenThousandTracksKeepOrderAndOnlyProgressChanges() throws Exception {
        var file = temp.resolve("playback_resume.json");
        pointStoreAt(file.toFile());
        List<Music> songs = new ArrayList<>();
        for (int i = 1; i <= 10000; i++) songs.add(makeMusic("NETEASE", i, "song " + i));
        var queue = new PlaybackQueue(songs);
        var archives = PlaybackPerformance.Count.QUEUE_WRITES;
        long before = archives.total();
        PlaybackResumeStore.noteTrackEvent(queue, 6223, 83000, CloudMusic.PlayMode.Random, null);
        var preview = PlaybackResumeStore.readWindow();
        assertNotNull(preview);
        assertTrue(preview.queue.size() <= 9);
        var full = PlaybackResumeStore.complete(preview);
        assertNotNull(full);
        assertSame(preview.queue.get(preview.index), full.queue.get(full.index));
        assertEquals(6223, full.index);
        assertEquals(10000, full.queue.size());
        assertEquals(CloudMusic.PlayMode.Random, full.playMode);
        for (int i = 0; i < full.queue.size(); i++) assertEquals(i + 1, full.queue.get(i).getId());
        long previous = PlaybackPerformance.Count.RESUME_BYTES.total();
        PlaybackResumeStore.noteTrackEvent(queue, 6223, 88000, CloudMusic.PlayMode.Random, null);
        assertTrue(PlaybackPerformance.Count.RESUME_BYTES.total() - previous < 10000);
        assertEquals(before + 1, archives.total());
        assertEquals(88000, PlaybackResumeStore.read().positionMillis);
        byte[] stable = Files.readAllBytes(file);
        PlaybackResumeStore.noteTrackEvent(queue, 6223, 88000, CloudMusic.PlayMode.Random, null);
        org.junit.jupiter.api.Assertions.assertArrayEquals(stable, Files.readAllBytes(file));
        java.util.Collections.swap(queue, 0, 1);
        PlaybackResumeStore.noteTrackEvent(queue, 6223, 89000, CloudMusic.PlayMode.Random, null);
        assertEquals(before + 2, archives.total());
        assertEquals(2L, PlaybackResumeStore.read().queue.get(0).getId());
        PlaybackResumeStore.clear();
        assertFalse(Files.exists(file));
        assertFalse(Files.exists(temp.resolve("playback_resume.json.queue0")));
        assertFalse(Files.exists(temp.resolve("playback_resume.json.queue1")));
    }

    @Test
    void invalidRowsDoNotTransferAnOffsetToTheNextSong() throws Exception {
        var file = temp.resolve("playback_resume.json");
        pointStoreAt(file.toFile());
        var queue = List.of(makeMusic("NETEASE", 1, "A"), makeMusic("NETEASE", 2, "B"), makeMusic("NETEASE", 3, "C"));
        PlaybackResumeStore.noteTrackEvent(queue, 1, 75000, CloudMusic.PlayMode.Sequential, null);
        JsonObject head = GSON.fromJson(Files.readString(file), JsonObject.class);
        var tracks = head.getAsJsonArray("queue");
        tracks.set(0, com.google.gson.JsonNull.INSTANCE);
        Files.writeString(file, GSON.toJson(head));
        var intact = PlaybackResumeStore.read();
        assertEquals(2L, intact.queue.get(intact.index).getId());
        assertEquals(75000, intact.positionMillis);
        tracks.set(1, com.google.gson.JsonNull.INSTANCE);
        Files.writeString(file, GSON.toJson(head));
        var damaged = PlaybackResumeStore.read();
        assertEquals(3L, damaged.queue.get(damaged.index).getId());
        assertEquals(0, damaged.positionMillis);
        head.remove("active");
        Files.writeString(file, GSON.toJson(head));
        assertEquals(0, PlaybackResumeStore.read().positionMillis);
    }

    @Test
    void emptyExitAndFmDoNotReplaceAnExistingQueue() throws Exception {
        var file = temp.resolve("playback_resume.json");
        pointStoreAt(file.toFile());
        var queue = List.of(makeMusic("NETEASE", 1, "A"));
        PlaybackResumeStore.noteTrackEvent(queue, 0, 23000, CloudMusic.PlayMode.Sequential, null);
        PlaybackResumeStore.noteTrackEvent(List.of(), 0, 0, CloudMusic.PlayMode.Sequential, null);
        assertEquals(23000, PlaybackResumeStore.read().positionMillis);
        CloudMusic.enterPersonalFmSession();
        try {
            PlaybackResumeStore.noteTrackEvent(queue, 0, 0, CloudMusic.PlayMode.Sequential, null);
        } finally {
            CloudMusic.exitPersonalFmSession();
        }
        assertEquals(23000, PlaybackResumeStore.read().positionMillis);
    }

    @Test
    void anotherInstancesArchiveAndMismatchedSongCannotInheritPosition() throws Exception {
        var file = temp.resolve("playback_resume.json");
        pointStoreAt(file.toFile());
        var songs = new ArrayList<Music>();
        for (int i = 1; i <= 50; i++) songs.add(makeMusic("NETEASE", i, "Song"));
        PlaybackResumeStore.noteTrackEvent(songs, 29, 47000, CloudMusic.PlayMode.Sequential, null);
        var json = GSON.fromJson(Files.readString(file), JsonObject.class);
        json.addProperty("queueId", "different");
        Files.writeString(file, GSON.toJson(json));
        var preview = PlaybackResumeStore.read();
        assertEquals(9, preview.queue.size());
        assertEquals(30, preview.queue.get(preview.index).getId());
        PlaybackResumeStore.noteTrackEvent(songs, 29, 55555, CloudMusic.PlayMode.Sequential, null);
        assertEquals(47000, PlaybackResumeStore.read().positionMillis);
        json.addProperty("active", "QQ/30/30");
        Files.writeString(file, GSON.toJson(json));
        assertEquals(0, PlaybackResumeStore.read().positionMillis);
    }

    @Test
    void repeatedTracksAndQueuedSubstitutionsRestoreAsSeparateEntries() throws Exception {
        var file = temp.resolve("playback_resume.json");
        pointStoreAt(file.toFile());
        var song = makeMusic("NETEASE", 55, "A");
        var replacement = makeMusic("KUGOU", 78, "B");
        com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.propagateUnblockLabel(song, replacement);
        var queue = new PlaybackQueue(List.of(song, replacement, replacement.queueIdentityCopy(), song));
        var old = CloudMusic.playList;
        int current = CloudMusic.curIdx;
        var playing = CloudMusic.currentlyPlaying;
        var ledger = CloudMusic.playNextLedger;
        var previous = ledger.pending(old, current);
        try {
            CloudMusic.playList = queue;
            CloudMusic.curIdx = 0;
            CloudMusic.currentlyPlaying = song;
            ledger.restore(queue, 0, 2);
            PlaybackResumeStore.noteTrackEvent(queue, 0, 14000, CloudMusic.PlayMode.Sequential, null);
            var back = PlaybackResumeStore.read();
            assertEquals(2, back.pendingCount);
            ledger.restore(back.queue, back.index, back.pendingCount);
            assertEquals(2, ledger.pendingRun(back.queue, back.index));
            assertTrue(back.queue.get(1).isCrossSourcePeerOf(back.queue.get(0)));
            assertTrue(back.queue.get(1) != back.queue.get(2));
            assertTrue(ledger.remove(back.queue, 0, 1));
            assertEquals(1, ledger.pendingRun(back.queue, 0));
        } finally {
            CloudMusic.playList = old;
            CloudMusic.curIdx = current;
            CloudMusic.currentlyPlaying = playing;
            ledger.clear();
            for (Music track : previous) ledger.remember(track);
        }
    }

    private static Music makeMusic(String source, long id, String name) {
        Music music = new Music(name, name, "", id, java.util.Collections.emptyList(),
                java.util.Collections.emptyList(), null, 200_000L, 0L, 0L, java.util.Collections.emptyList());
        music.setSource(MusicPlatform.valueOf(source));
        return music;
    }
}

package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.dto.Music;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;
import static org.junit.jupiter.api.Assertions.*;

class PlaylistFilesTest {
    @TempDir Path dir;

    @Test void allFormatsRoundTripAndSkipUnavailableWithoutOverwriting() throws IOException {
        Path folder = Files.createDirectory(dir.resolve("曲库"));
        Path first = Files.writeString(folder.resolve("A #1.flac"), "fixture");
        Path second = Files.writeString(dir.resolve("中文.mp3"), "more");
        Path absent = folder.resolve("missing.wav");
        List<Music> songs = List.of(LocalMusicLibrary.fromLocalFile(second.toFile()),
                LocalMusicLibrary.fromLocalFile(first.toFile()), LocalMusicLibrary.fromLocalFile(absent.toFile()));
        for (var format : PlaylistFiles.Format.values()) {
            Path target = dir.resolve("新歌单" + format.suffix());
            var result = PlaylistFiles.write(target, songs, () -> {});
            assertEquals(2, result.written());
            assertEquals(1, result.skipped());
            assertFalse(Files.readString(target).contains(dir.toString()));
            var input = PlaylistFiles.read(target, () -> {});
            assertEquals("新歌单", input.name());
            assertEquals(List.of(second, first), input.files());
            byte[] saved = Files.readAllBytes(target);
            assertThrows(IOException.class, () -> PlaylistFiles.write(target, List.of(), () -> {}));
            assertArrayEquals(saved, Files.readAllBytes(target));
        }
        assertEquals("fixture", Files.readString(first));
    }

    @Test void manifestCannotFetchRemoteEntriesOrFollowNestedLists() throws IOException {
        Path file = Files.createFile(dir.resolve("音频 #a.mp3"));
        Path list = Files.writeString(dir.resolve("sample.M3U8"), "\uFEFF#EXTM3U\r\n"
                + file.toUri() + "\r\n#EXTINF:30,ignored\n音频 #a.mp3\nhttps://invalid.invalid/song.mp3\n"
                + "\\\\server\\share\\song.ogg\nfile://host/file.wav\nfile:////host/share/song.mp3\n"
                + "sample.M3U8\nmissing.mp3\n");
        var parsed = PlaylistFiles.read(list, () -> {});
        assertEquals(List.of(file), parsed.files());
        assertEquals(7, parsed.skipped());
        assertThrows(CancellationException.class, () -> PlaylistFiles.read(list, () -> { throw new CancellationException(); }));
        Path canceled = dir.resolve("cancel.pls");
        assertThrows(CancellationException.class, () -> PlaylistFiles.write(canceled,
                List.of(LocalMusicLibrary.fromLocalFile(file.toFile())), () -> { throw new CancellationException(); }));
        assertFalse(Files.exists(canceled));
    }

    @Test void plsUsesNumberOrderAndLegacyPlaylistSupportsChineseEncoding() throws IOException {
        Path a = Files.createFile(dir.resolve("甲.flac"));
        Path b = Files.createFile(dir.resolve("乙.mp3"));
        Path pls = Files.writeString(dir.resolve("old.pls"),
                "[playlist]\nFile9=乙.mp3\nTitle1=test\nfile1=甲.flac\nFile9=甲.flac\nNumberOfEntries=2\nVersion=2\n",
                Charset.forName("GB18030"));
        assertEquals(List.of(a, b), PlaylistFiles.read(pls, () -> {}).files());
        Path strict = Files.copy(pls, dir.resolve("bad.m3u8"));
        assertThrows(IOException.class, () -> PlaylistFiles.read(strict, () -> {}));
    }

    @Test void mixedDropKeepsDirectoryScopeAndPlaylistOrder() throws IOException {
        Path music = Files.createDirectory(dir.resolve("Songs"));
        Path a = Files.createFile(music.resolve("a.mp3"));
        Path b = Files.createFile(music.resolve("b.wav"));
        Path loose = Files.createFile(dir.resolve("loose.flac"));
        Path list = Files.writeString(dir.resolve("mix.m3u"), "Songs/b.wav\nSongs/a.mp3\nloose.flac\n");
        var empty = new Snapshot(List.of(), List.of());
        var plan = LibraryImport.plan(empty, List.of(a, music, loose, list, list), () -> {});
        assertEquals(2, plan.additions().size());
        assertEquals(1, plan.lists().size());
        Snapshot scanned = LibraryIndex.scan(empty, plan.additions(), () -> {}, p -> {});
        assertEquals(3, scanned.tracks().size());
        var songs = plan.resolve(scanned, () -> {}).get(0).songs();
        assertEquals(List.of(b, a, loose), songs.stream().map(song -> song.localFile().toPath()).toList());
        var again = LibraryImport.plan(scanned, List.of(list), () -> {});
        assertFalse(again.additions().stream().anyMatch(source -> music.equals(source.path())));
    }
}

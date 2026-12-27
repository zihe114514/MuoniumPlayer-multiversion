package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.ncm.music.library.LibraryAssets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;

import static org.junit.jupiter.api.Assertions.*;

class LocalSidecarTest {
    @TempDir Path temp;

    @Test void siblingTextAndAuxiliaryTracksAreReadAgainAfterEditing() throws IOException {
        Path audio = Files.createFile(temp.resolve("track.01.flac"));
        Path words = Files.writeString(temp.resolve("track.01.lrc"), "\uFEFF[00:01.00]alpha\n[00:02.00]beta");
        Files.writeString(temp.resolve("track.01.trans.lrc"), "[00:01.00]译文");
        Files.writeString(temp.resolve("track.01.roma.lrc"), "[00:01.00]roma");
        var result = LyricLoadService.localLyrics(audio.toFile(), "test", "fixture");
        assertNotNull(result);
        assertEquals("alpha", result.lines.get(0).lyric);
        assertEquals("译文", result.lines.get(0).translationText);
        assertEquals("roma", result.lines.get(0).romanizationText);
        Files.writeString(words, "[00:01.00]changed");
        assertEquals("changed", LyricLoadService.localLyrics(audio.toFile(), "test", "fixture").lines.get(0).lyric);
        Files.delete(words);
        assertNull(LyricLoadService.localLyrics(audio.toFile(), "test", "fixture"));
    }

    @Test void oversizedFileIsIgnoredAndTtmlUsesTimedParser() throws IOException {
        Path audio = Files.createFile(temp.resolve("example.mp3"));
        Path big = Files.write(temp.resolve("example.yrc"), new byte[2 * 1024 * 1024 + 1]);
        assertEquals("", LibraryAssets.text(big));
        Files.writeString(temp.resolve("example.ttml"),
                "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div><p begin=\"1s\" end=\"2s\">example</p></div></body></tt>");
        var result = LyricLoadService.localLyrics(audio.toFile(), "test", "fixture");
        assertNotNull(result);
        assertEquals("example", result.lines.get(0).lyric);
    }
}

package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import static org.junit.jupiter.api.Assertions.*;

class MediaCacheTest {
    @TempDir Path temp;
    private Path file(String name, int size) throws IOException {
        Path path = temp.resolve(name);
        Files.createDirectories(path.getParent());
        return Files.write(path, new byte[size]);
    }

    @Test void aggregateQualitiesAndClearOnlyTheSelectedTrack() throws IOException {
        Path a = file("music/netease_12_standard.flac", 60);
        Path b = file("music/netease_12_standard.flac.native-f32.decoded.wav", 125);
        Path c = file("music/netease_12_high.mp3", 10);
        Path keep = file("music/qq_12_standard.mp3", 5);
        Path local = file("music/my music.flac", 99);
        Path auth = file("auth/credential.json", 34);
        Path user = file("downloads/netease_12_standard.flac", 1);
        var snapshot = MediaCache.scan(temp, null, null, p -> false, 0);
        assertEquals(200, snapshot.total());
        assertEquals(2, snapshot.tracks().size());
        assertEquals(195, snapshot.tracks().get(0).bytes());
        assertEquals("netease_12", snapshot.tracks().get(0).key());
        var result = MediaCache.scan(temp, MediaCache.Kind.AUDIO, "netease_12", p -> false, 0);
        assertEquals(195, result.freed());
        assertEquals(5, result.total());
        for (Path path : new Path[]{a, b, c}) assertFalse(Files.exists(path));
        for (Path path : new Path[]{keep, auth, user, local}) assertTrue(Files.exists(path));
    }

    @Test void preserveInUseAndFreshTemporaryFiles() throws IOException {
        Path playing = file("music/qq_1_high.mp3", 45);
        Path fresh = file("music/qq_2_high.download", 2);
        Path busy = file("music/qq_2_high.wav", 4);
        Path old = file("music/mp-pcm-123.stream", 50);
        Files.setLastModifiedTime(old, FileTime.fromMillis(1));
        long now = System.currentTimeMillis();
        var first = MediaCache.scan(temp, MediaCache.Kind.AUDIO, null, playing::equals, now);
        assertEquals(0, first.freed());
        assertEquals(2, first.skipped());
        var second = MediaCache.scan(temp, MediaCache.Kind.TEMP, null, playing::equals, now);
        assertEquals(50, second.freed());
        assertFalse(Files.exists(old));
        for (Path path : new Path[]{playing, fresh, busy}) assertTrue(Files.exists(path));
    }

    @Test void independentCategoriesAndCoverBudget() throws IOException {
        Path art = file("covers/" + CoverCache.key("fixture") + ".img", 16);
        Path local = file("local_art/local_12/cover.png", 30);
        Path lyrics = file("lyrics/1234abcd.json", 32);
        Path profile = file("automix-profiles/abcd.voc.f32", 42);
        Path notes = file("covers/notes.txt", 88);
        var result = MediaCache.scan(temp, MediaCache.Kind.LYRICS, null, p -> false, 0);
        assertEquals(46, result.usage().get(MediaCache.Kind.ART).bytes());
        assertEquals(42, result.usage().get(MediaCache.Kind.ANALYSIS).bytes());
        assertFalse(Files.exists(lyrics));
        CoverCache.trim(temp.resolve("covers"), 1);
        assertFalse(Files.exists(art));
        assertEquals(30, MediaCache.scan(temp, MediaCache.Kind.ART, null, p -> false, 0).freed());
        assertFalse(Files.exists(local));
        assertTrue(Files.exists(profile));
        assertTrue(Files.exists(notes));
    }
}

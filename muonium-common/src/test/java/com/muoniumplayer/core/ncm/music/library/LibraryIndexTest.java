package com.muoniumplayer.core.ncm.music.library;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;
import static org.junit.jupiter.api.Assertions.*;

class LibraryIndexTest {
    @TempDir Path temp;
    private Progress progress;

    private Snapshot scan(Snapshot old, Source... roots) {
        return LibraryIndex.scan(old, List.of(roots), () -> {}, value -> progress = value);
    }

    @Test void overlapIncrementalOfflineAndRecovery() throws IOException {
        Path root = Files.createDirectory(temp.resolve("Music"));
        Path sub = Files.createDirectory(root.resolve("专辑"));
        Path first = Files.writeString(root.resolve("ONE.FLAC"), "bad tags");
        Path second = Files.createFile(sub.resolve("曲目.mp3"));
        Files.createFile(sub.resolve("ignore.txt"));
        Files.createFile(Files.createDirectory(sub.resolve(".hidden")).resolve("skip.wav"));
        var index = new LibraryIndex(temp.resolve("test.idx"));
        var parent = new Source(root, true, false);
        var child = new Source(sub, false, false);
        var single = new Source(second, false, true);
        Snapshot baseline = scan(index.read(), new Source(root, false, false));
        assertEquals(1, baseline.tracks().size());
        Snapshot full = scan(baseline, parent, child, single);
        assertEquals(2, full.tracks().size());
        assertEquals(1, progress.changed());
        index.write(full);
        assertEquals(full, index.read());
        assertEquals(full, scan(index.read(), parent, child, single));
        assertEquals(0, progress.changed());
        Files.writeString(first, "changed file size");
        Snapshot changed = scan(full, parent, child, single);
        assertEquals(1, progress.changed());
        assertEquals(full.tracks().get(0).added(), changed.tracks().get(0).added());
        Files.delete(second);
        Snapshot offline = scan(changed, parent, child, single);
        assertEquals(2, offline.tracks().size());
        assertEquals(1, offline.tracks().stream().filter(t -> !t.available()).count());
        Files.createFile(second);
        Snapshot restored = scan(offline, single);
        assertEquals(1, restored.tracks().size());
        assertTrue(restored.tracks().get(0).available());
        assertEquals("曲目", restored.tracks().get(0).music().getName());
        assertEquals(second.toFile(), LocalMusicLibrary.fileOf(restored.tracks().get(0).music()));
        assertTrue(scan(restored).tracks().isEmpty());
        assertTrue(Files.exists(first) && Files.exists(second));
    }

    @Test void cancellationCannotPublishPartialState() throws IOException {
        var index = new LibraryIndex(temp.resolve("cancel.idx"));
        var source = new Source(temp, true, false);
        Snapshot old = scan(index.read(), source);
        index.write(old);
        Files.createFile(temp.resolve("new.flac"));
        assertThrows(CancellationException.class, () -> LibraryIndex.scan(old, List.of(source),
                () -> { throw new CancellationException(); }, ignored -> fail()));
        assertEquals(old, index.read());
        Files.writeString(temp.resolve("cancel.idx"), "corrupt");
        assertThrows(IOException.class, index::read);
    }

    @Test void repeatedScansDoNotParseUnchangedFiles() throws IOException {
        var root = Files.createDirectory(temp.resolve("large"));
        for (int i = 0; i < 1000; i++) Files.createFile(root.resolve(i + ".mp3"));
        var source = new Source(root, false, false);
        var first = scan(new Snapshot(List.of(), List.of()), source);
        assertEquals(1000, progress.changed());
        assertEquals(first, scan(first, source));
        assertEquals(1000, progress.found());
        assertEquals(0, progress.changed());
    }
}

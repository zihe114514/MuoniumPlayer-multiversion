package com.muoniumplayer.core.ncm.music.library;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;
import static org.junit.jupiter.api.Assertions.*;

class LibraryMaintenanceTest {
    @TempDir Path temp;
    private static final Snapshot EMPTY = new Snapshot(List.of(), List.of());

    private Snapshot scan(Snapshot old) {
        return LibraryIndex.scan(old, List.of(new Source(temp, true, false)), () -> {}, ignored -> {});
    }

    @Test void movedTrackKeepsIdentityPlaylistsAndFavoriteAcrossRestart() throws IOException {
        Path from = Files.writeString(temp.resolve("旧名.mp3"), "same recording");
        Snapshot first = scan(EMPTY);
        Track old = first.tracks().get(0);
        var saved = LibraryTrackJson.serializeTrack(old.music());
        Path to = Files.move(from, temp.resolve("新名.mp3"));
        var index = new LibraryIndex(temp.resolve("test.idx"));
        index.write(scan(first));
        Snapshot restored = index.read();
        assertEquals(1, restored.tracks().size());
        Track current = restored.tracks().get(0);
        assertEquals(old.key(), current.key());
        assertEquals(old.added(), current.added());
        assertEquals(to, current.path());
        assertEquals("新名", current.title());
        assertEquals(old.music().getStableKey(), current.music().getStableKey());
        var entry = LibraryTrackJson.deserializeTrack(saved);
        assertEquals(LocalPlaylistStore.identityOf(current.music()), LocalPlaylistStore.identityOf(entry));
        Files.writeString(from, "unrelated recording");
        var both = scan(restored);
        assertEquals(2, both.tracks().stream().map(Track::key).distinct().count());
        try {
            LibraryLocations.publish(both);
            assertEquals(to, entry.localFile().toPath());
            assertEquals(from, both.tracks().stream().filter(t -> !old.key().equals(t.key())).findFirst()
                    .orElseThrow().music().localFile().toPath());
        } finally {
            LibraryLocations.publish(EMPTY);
        }
    }

    @Test void largeRenamePreservesIdentityWhenFilesystemProvidesFileKey() throws IOException {
        Path file = Files.write(temp.resolve("first.flac"), new byte[128 * 1024]);
        Snapshot first = scan(EMPTY);
        Track old = first.tracks().get(0);
        Files.move(file, temp.resolve("second.flac"));
        Snapshot next = scan(first);
        assertEquals(old.fileKey().isEmpty() ? 2 : 1, next.tracks().size());
        assertTrue(next.tracks().stream().anyMatch(t -> old.key().equals(t.key())));
    }

    @Test void ambiguousMovesNeedExplicitChoiceAndMismatchesAreRejected() throws IOException {
        Path from = Files.writeString(temp.resolve("old.wav"), "source");
        Snapshot first = scan(EMPTY);
        Path a = Files.move(from, temp.resolve("a.wav"));
        Files.copy(a, temp.resolve("b.wav"));
        Path other = Files.writeString(temp.resolve("c.wav"), "differ");
        Snapshot next = scan(first);
        Track missing = next.tracks().stream().filter(t -> !t.available()).findFirst().orElseThrow();
        assertThrows(IOException.class, () -> MusicLibrary.relink(next, missing,
                next.tracks().stream().filter(t -> other.equals(t.path())).findFirst().orElseThrow()));
        Snapshot fixed = MusicLibrary.relink(next, missing,
                next.tracks().stream().filter(t -> a.equals(t.path())).findFirst().orElseThrow());
        assertEquals(3, fixed.tracks().size());
        assertEquals(a, fixed.tracks().stream().filter(t -> t.key().equals(missing.key())).findFirst().orElseThrow().path());
        assertEquals(3, scan(fixed).tracks().size());
    }

    @Test void exactCheckReadsUnsampledBytesAndNeverDeletesAnything() throws IOException {
        byte[] data = new byte[160000];
        Path a = Files.write(temp.resolve("match.flac"), data);
        Files.copy(a, temp.resolve("copy.ape"));
        data[32000] = 11;
        Path variant = Files.write(temp.resolve("match.mp3"), data);
        Snapshot snapshot = scan(EMPTY);
        var report = LibraryFiles.duplicates(snapshot, () -> {}, ignored -> {});
        assertEquals(2, report.exact().size());
        assertEquals(2, report.similar().size());
        assertFalse(report.exact().containsKey(LibraryLocations.key(variant)));
        assertEquals(0, report.errors());
        assertThrows(CancellationException.class, () -> LibraryFiles.duplicates(snapshot,
                () -> { throw new CancellationException(); }, ignored -> {}));
        assertEquals(3, scan(snapshot).tracks().size());
        assertArrayEquals(data, Files.readAllBytes(variant));
    }

    @Test void folderCoverSameNameAndIndependentAssetChanges() throws IOException {
        Path file = Files.createFile(temp.resolve("one.flac"));
        Snapshot initial = scan(EMPTY);
        assertFalse(initial.tracks().get(0).hasCover());
        assertFalse(initial.tracks().get(0).hasLyrics());
        var image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        Path folder = temp.resolve("folder.png");
        ImageIO.write(image, "png", folder.toFile());
        Files.writeString(temp.resolve("one.lrc"), "[00:01.00]line");
        Snapshot changed = scan(initial);
        assertTrue(changed.tracks().get(0).hasCover());
        assertTrue(changed.tracks().get(0).hasLyrics());
        assertArrayEquals(Files.readAllBytes(folder), LibraryAssets.artwork(file));
        image.setRGB(0, 0, 0xff00ff);
        Path song = temp.resolve("one.png");
        ImageIO.write(image, "png", song.toFile());
        assertArrayEquals(Files.readAllBytes(song), LocalMusicLibrary.coverBytes(changed.tracks().get(0).music()));
        Files.writeString(song, "not an image");
        assertArrayEquals(Files.readAllBytes(folder), LibraryAssets.artwork(file));
        Files.delete(temp.resolve("one.lrc"));
        assertFalse(scan(changed).tracks().get(0).hasLyrics());
    }
}

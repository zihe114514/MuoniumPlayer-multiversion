package com.muoniumplayer.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class LibraryMigrationTest {
    @TempDir Path work;

    @Test void upgradePreservesOriginalAndHonorsLaterRemoval() throws Exception {
        Path old = work.resolve("old.idx").toAbsolutePath();
        Path shared = work.resolve("shared.idx");
        var data = new LibraryIndex.Snapshot(List.of(new LibraryIndex.Source(work, true, false)), List.of());
        new LibraryIndex(old).write(data);
        var target = new LibraryIndex(shared);
        target.importPrevious(old);
        assertEquals(data, target.read());
        assertArrayEquals(Files.readAllBytes(old), Files.readAllBytes(shared));
        Files.delete(shared);
        target.importPrevious(old);
        assertFalse(Files.exists(shared));
    }

    @Test void damagedOrSupersededIndexCannotReplaceAnExistingLibrary() throws Exception {
        Path old = Files.writeString(work.resolve("old.idx"), "invalid").toRealPath();
        Path shared = work.resolve("shared.idx");
        var target = new LibraryIndex(shared);
        assertThrows(IOException.class, () -> target.importPrevious(old));
        assertFalse(Files.exists(shared));
        var data = new LibraryIndex.Snapshot(List.of(), List.of());
        target.write(data);
        target.importPrevious(old);
        assertEquals(data, target.read());
    }
}

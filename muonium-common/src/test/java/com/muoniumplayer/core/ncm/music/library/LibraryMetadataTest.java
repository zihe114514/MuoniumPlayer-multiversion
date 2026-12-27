package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.*;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LibraryMetadataTest {
    @Test void suggestionsNeverReceiveAPathOrChangePlaybackIdentity() {
        Path path = Path.of("private", "folder", "note.flac").toAbsolutePath();
        var track = new LibraryIndex.Track(path, 100, 200, 300, "note", "", "", 0, true);
        assertEquals("note", LibraryMetadata.keyword(track));
        for (String unsafe : List.of("D:\\Private\\song", "/private/song", "file:///song", "https://example.org", "x\ny"))
            assertFalse(LibraryMetadata.safeKeyword(unsafe));
        var details = new LibraryMetadata.Details("Note", "Artist", "Album", 123000);
        var filled = details.apply(track);
        assertEquals("Note", filled.title());
        assertEquals("Artist", filled.artist());
        assertEquals("Album", filled.album());
        assertEquals(123000, filled.duration());
        assertEquals(track.key(), filled.key());
        assertEquals(track.path(), filled.path());
        assertEquals(track.music().getStableKey(), filled.music().getStableKey());
        assertTrue(filled.music().isLocal());
    }

    @Test void labelsOnlyFillGapsAndNeverCarryAnOnlineId() {
        var track = new LibraryIndex.Track(Path.of("abc.flac"), 1, 2, 3, "Tagged", "Existing", "", 90000, true);
        Music remote = new Music("Other title", "", "", 399L,
                List.of(new Artist(2L, "Other", List.of(), List.of())), List.of(),
                new Album(8L, "New album", "", List.of()), 180000L, 0L, 0L, List.of());
        remote.setSource(MusicPlatform.QQ);
        remote.setSourceId("remote-id");
        var preview = LibraryMetadata.candidates(track, List.of(remote, remote, track.music()));
        assertEquals(1, preview.size());
        var filled = preview.get(0).apply(track);
        assertEquals("Tagged", filled.title());
        assertEquals("Existing", filled.artist());
        assertEquals("New album", filled.album());
        assertEquals(90000, filled.duration());
        assertTrue(LibraryMetadata.candidates(filled, List.of(remote)).isEmpty());
        assertEquals(track.key(), filled.music().getSourceId());
    }
}

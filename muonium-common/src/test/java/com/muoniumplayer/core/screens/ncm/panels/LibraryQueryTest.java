package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.*;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;
import static com.muoniumplayer.core.screens.ncm.panels.LibraryQuery.*;
import static org.junit.jupiter.api.Assertions.*;

class LibraryQueryTest {
    private Track track(int n) {
        return new Track(Path.of("Music", n + ".flac").toAbsolutePath(), n, n, n,
                "Title " + n, "Singer " + n % 20 + "、Guest", "Album " + n % 50, n * 1000L, n % 5 != 0);
    }

    @Test void categoriesSearchAndFavorites() {
        Track a = track(0), b = track(1), c = track(50);
        Snapshot data = new Snapshot(List.of(), List.of(a, b, c));
        Set<String> favorites = Set.of(b.key());
        var albums = new LibraryQuery(Tab.ALBUMS, null, "", Order.NEW, Filter.ALL, 0).select(data, favorites);
        assertEquals(3, albums.total(), "同名不同艺术家的专辑应独立");
        var artists = new LibraryQuery(Tab.ARTISTS, null, "guest", Order.NEW, Filter.ALL, 0).select(data, favorites);
        assertEquals(3, artists.rows().get(0).count());
        var group = artists.rows().get(0).group();
        var missing = new LibraryQuery(Tab.ARTISTS, group, "", Order.LENGTH, Filter.MISSING, 0).select(data, favorites);
        assertEquals(2, missing.missing());
        assertEquals(c.title(), missing.songs().get(0).getName());
        var stars = new LibraryQuery(Tab.STARS, null, "title", Order.NEW, Filter.ALL, 0).select(data, favorites);
        assertEquals(1, stars.total());
        assertEquals(b.key(), stars.songs().get(0).getSourceId());
    }

    @Test void exportUsesEveryPageWithTheActiveFilterAndOrder() {
        List<Track> data = new ArrayList<>();
        for (int i = 0; i < 2500; ++i) data.add(track(i));
        var snapshot = new Snapshot(List.of(), data);
        var query = new LibraryQuery(Tab.SONGS, null, "album", Order.NEW, Filter.AVAILABLE, 1);
        var context = new com.muoniumplayer.core.ncm.music.library.SmartPlaylist.Context(Set.of(), Map.of(), 0L);
        var shown = query.select(snapshot, Set.of());
        var exported = query.exportSongs(snapshot, context);
        assertEquals(1000, shown.songs().size());
        assertEquals(2000, exported.size());
        assertEquals("Title 2499", exported.get(0).getName());
        assertEquals(shown.songs().get(0).getSourceId(), exported.get(1000).getSourceId());
        assertEquals("Title 1", exported.get(1999).getName());
    }

    @Test void largeSnapshotsOnlyMaterializeCurrentPage() {
        List<Track> tracks = new ArrayList<>();
        for (int n : new int[]{1000, 10000, 100000}) {
            while (tracks.size() < n) tracks.add(track(tracks.size()));
            Snapshot snapshot = new Snapshot(List.of(), tracks);
            long start = System.nanoTime();
            Result sorted = new LibraryQuery(Tab.SONGS, null, "", Order.NEW, Filter.ALL, 999).select(snapshot, Set.of());
            long middle = System.nanoTime();
            Result hits = new LibraryQuery(Tab.SONGS, null, "title 999", Order.TITLE, Filter.ALL, 0).select(snapshot, Set.of());
            long finish = System.nanoTime();
            System.out.printf(Locale.ROOT, "library n=%d sort+page=%.2fms search+page=%.2fms%n",
                    n, (middle-start)/1e6, (finish-middle)/1e6);
            assertEquals(n, sorted.total());
            assertEquals(PAGE, sorted.songs().size());
            assertEquals(n / PAGE - 1, sorted.page());
            assertEquals("Title 0", sorted.songs().get(PAGE - 1).getName());
            assertTrue(hits.total() > 0 && hits.songs().stream().allMatch(m -> m.getName().startsWith("Title 999")));
        }
    }
}

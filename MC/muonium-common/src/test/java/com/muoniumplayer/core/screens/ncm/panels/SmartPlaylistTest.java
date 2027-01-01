package com.muoniumplayer.core.screens.ncm.panels;

import com.google.gson.Gson;
import com.muoniumplayer.core.ncm.music.library.*;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.*;

import static com.muoniumplayer.core.ncm.music.library.LibraryIndex.*;
import static com.muoniumplayer.core.ncm.music.library.SmartPlaylist.*;
import static com.muoniumplayer.core.screens.ncm.panels.LibraryQuery.*;
import static org.junit.jupiter.api.Assertions.*;

class SmartPlaylistTest {
    private final Track one = new Track(Path.of("music", "one.mp3"), 5, 1, 100, "One", "artist", "Album", 250000, true);
    private final Track two = new Track(Path.of("music", "two.flac"), 4, 2, 200, "Two", "artist", "Album", 180000, true);
    private final Snapshot data = new Snapshot(List.of(), List.of(one, two));
    private final Context context = new Context(Set.of(two.key()), Map.of(one.key(), new Listen(7, 500)), 4000000000L);

    @Test void persistedRuleReevaluatesAllAnyKeywordAndPlayCount() {
        var criteria = Set.of(Condition.STAR, Condition.ONLINE);
        var all = new SmartPlaylist("test", "收藏", "ARTIST", criteria, false, Sort.LAST, 0);
        var gson = new Gson();
        assertEquals(all, gson.fromJson(gson.toJsonTree(all), SmartPlaylist.class));
        assertFalse(all.matches(one, context));
        assertTrue(all.matches(two, context));
        assertFalse(all.matches(two, new Context(Set.of(), context.plays(), context.now())));
        var any = new SmartPlaylist("test", "常听", "", Set.of(Condition.STAR, Condition.OFTEN), true, Sort.COUNT, 1);
        assertTrue(any.matches(one, context));
        assertTrue(any.matches(two, context));
        var group = new Group(Tab.SMART, "常听", "", any, null, null);
        var result = new LibraryQuery(Tab.SMART, group, "", Order.NEW, Filter.ALL, 0).select(data, context.stars(), context);
        assertEquals(1, result.total());
        assertEquals("One", result.songs().get(0).getName());
        assertThrows(IllegalArgumentException.class, () -> new SmartPlaylist("invalid", " ", "", criteria, false, Sort.LAST, 0));
    }

    @Test void presetsAndDuplicateDetailsUseOnlyMatchingMembers() {
        var rows = new ArrayList<Row>();
        LibraryCatalog.smart(rows, data, context, List.of(), "");
        assertEquals(8, rows.size());
        assertEquals(1, rows.stream().filter(row -> row.group().title().equals("很久没听")).findFirst().orElseThrow().count());
        var duplicates = new LibraryFiles.Duplicates(Map.of(one.key(), "group", two.key(), "group"), Map.of(), 0);
        var tools = LibraryCatalog.maintenance(data, duplicates, "内容相同");
        assertEquals(1, tools.rows().size());
        assertEquals(2, tools.rows().get(0).count());
        assertEquals(Set.of(one.key(), two.key()), tools.rows().get(0).group().members());
    }
}

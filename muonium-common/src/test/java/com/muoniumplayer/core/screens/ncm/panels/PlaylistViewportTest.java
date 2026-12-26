package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Artist;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PlaylistViewportTest {
    @Test void searchRowsKeepOriginalIndicesAcrossFilterAppendAndEndFooter() {
        var list = fixture(10_000);
        var built = new AtomicInteger();
        var panel = new SongResultsWindow();
        java.util.function.IntFunction<MusicWidget> create = index -> {
            built.incrementAndGet();
            return new MusicWidget(list.musics.get(index), list, index, MusicWidget.RowLayout.COMPACT);
        };
        panel.setSpacing(0);
        panel.setBounds(800, 480);
        panel.songs(list, create, "");
        panel.alignChildren();
        assertEquals(18, panel.getChildren().size());
        var second = panel.getChildren().get(1);
        panel.scrollToOffsetImmediately(60);
        panel.alignChildren();
        assertSame(second, panel.getChildren().get(0));
        for (int i = 0; i < 100; i++) {
            panel.scrollToOffsetImmediately(i * 2717);
            panel.alignChildren();
            assertTrue(panel.getChildren().size() <= 21);
            for (var child : panel.getChildren()) {
                var row = (MusicWidget) child;
                assertSame(list.musics.get(row.sourceIndex()), row.music);
            }
        }
        assertTrue(built.get() <= 21, "same-style jumps reuse the whole previous window");
        list.musics.add(list.musics.get(4123));
        panel.songs(list, create, "song 4123");
        var footer = new com.muoniumplayer.core.rendering.ui.container.Panel();
        panel.footer(footer, 44, 72);
        panel.scrollToOffsetImmediately(0);
        panel.alignChildren();
        assertEquals(4123, ((MusicWidget) panel.getChildren().get(0)).sourceIndex());
        assertEquals(10000, ((MusicWidget) panel.getChildren().get(1)).sourceIndex());
        assertSame(footer, panel.getChildren().get(2));
    }

    @Test void backgroundIndexDoesNotMutateDisplayedOrder() {
        var list = fixture(5000);
        var prior = new PlaylistSearchIndex(list.musics);
        var reverse = prior.derive(PlaylistSearchIndex.Sort.ORIGINAL, PlaylistSearchIndex.Sort.REVERSE, "song 42");
        var narrowed = reverse.derive(PlaylistSearchIndex.Sort.REVERSE, PlaylistSearchIndex.Sort.REVERSE, "song 420");
        assertEquals(5000, prior.size());
        assertEquals(0, prior.original(0));
        assertEquals(4299, reverse.original(0));
        assertEquals(4209, narrowed.original(0));
        assertEquals(420, narrowed.original(narrowed.size()-1));
    }

    @Test
    void filteredBatchNeverIncludesHiddenTracks() {
        var list = fixture(100);
        var batch = new TrackBatch(list);
        var view = viewport(list, batch, new AtomicInteger());
        batch.enter();
        batch.toggleAll(list.musics);
        view.filter("song 42");
        batch.retainVisible(view.visibleSongs());
        assertEquals(List.of(list.musics.get(42)), batch.selectedIn(list.musics));
        batch.invert(view.visibleSongs());
        assertTrue(batch.isEmpty());
    }

    @Test
    void sortAndFilterPreserveSlotsAndRestoreBrowseOffset() {
        var list = fixture(500);
        var view = viewport(list, new TrackBatch(list), new AtomicInteger());
        view.sort(PlaylistSearchIndex.Sort.REVERSE, "");
        view.scrollToOffsetImmediately(900);
        view.filter("song 4");
        assertEquals(0, view.actualScrollOffset);
        assertEquals(0, view.rowOf(499));
        view.filter("song 49");
        assertEquals(9, view.rowOf(490));
        assertEquals(-1, view.rowOf(480));
        view.filter("");
        assertEquals(900, view.actualScrollOffset);
        assertEquals(499, view.rowOf(0));
        view.sort(PlaylistSearchIndex.Sort.NAME, "");
        assertEquals(2, view.rowOf(10));
        view.sort(PlaylistSearchIndex.Sort.DURATION, "");
        assertEquals(10, view.rowOf(10));
        assertEquals("Song 0", list.musics.get(0).getName());
    }

    @Test
    void deletingAboveViewportKeepsVisibleRowAndItsPixelOffset() {
        var list = fixture(500);
        var view = viewport(list, new TrackBatch(list), new AtomicInteger());
        view.scrollToOffsetImmediately(900.5);
        view.alignChildren();
        var row = (MusicWidget) view.getChildren().get(1);
        list.musics.remove(4);
        view.updateLocal(list.musics, PlaylistSearchIndex.Sort.ORIGINAL, "");
        view.alignChildren();
        assertSame(row, view.getChildren().get(1));
        assertEquals(-.5, row.getRelativeY(), .001);
        assertEquals(29, row.sourceIndex());
        assertSame(row.music, list.musics.get(29));
    }

    @Test
    void submenuAllowsDiagonalTravelButReleasesOnReversal() {
        assertTrue(DropdownMenu.aimsAtChild(60, 35, 50, 20, 20, 100, 10, 80));
        assertTrue(DropdownMenu.aimsAtChild(60, 35, 70, 100, 20, 20, 10, 80));
        assertFalse(DropdownMenu.aimsAtChild(60, 35, 70, 20, 20, 100, 10, 80));
        assertFalse(DropdownMenu.aimsAtChild(60, 85, 50, 20, 20, 100, 10, 80));
    }

    @Test
    void firstViewportStaggersOnceAndScrollingCompletesInFlightItems() {
        var queue = new PanelItemEntrance.RevealQueue();
        var item = new PanelItemEntrance();
        queue.beginFrame();
        for (int i = 0; i < 40; i++) assertEquals(Math.min(i * 15, 120), queue.nextDelayMillis());
        item.begin(queue, 120);
        assertEquals(0, item.tick());
        queue.beginFrame();
        assertFalse(queue.canArm());
        assertEquals(-1, queue.nextDelayMillis());
        queue.setAnimationsSuppressed(true);
        assertEquals(1, item.tick());
        assertTrue(item.isFinished());
        queue.setAnimationsSuppressed(false);
        assertFalse(queue.canArm());
        queue.restart();
        assertEquals(0, queue.nextDelayMillis());
    }

    @Test
    void durationsKeepTheExistingLocalePaddingAndHourBoundary() {
        for (long ms : new long[]{-1000L, 0L, 59999L, 60000L, 3599999L, 3600000L, 360001000L, Long.MAX_VALUE}) {
            long s = ms / 1000;
            String expected = (s / 3600 > 0 ? String.format("%02d:", s / 3600) : "")
                    + String.format("%02d:%02d", s % 3600 / 60, s % 60);
            assertEquals(expected, TrackRowText.formatDuration(ms));
        }
    }

    static Music song(int i, long flags) {
        var artist = new Artist(i, "Singer " + i % 11, List.of(), List.of());
        var album = new Album(i / 7, "专辑 " + i / 7, "", List.of());
        return new Music("Song " + i, "Song " + i, "", i + 1L, List.of(artist), List.of(),
                album, 60_000L + i * 1000L, flags, 0L, List.of("译名 " + i));
    }

    static PlayList fixture(int count) {
        PlayList list = new PlayList(1, "Test", "", count, 0, null, "", 0);
        list.musics = new ArrayList<>();
        for (int i = 0; i < count; i++) list.musics.add(song(i, 0));
        list.musicsLoaded = list.musicsQueried = true;
        list.setSearchMode(true);
        return list;
    }

    private static PlaylistViewport viewport(PlayList list, TrackBatch batch, AtomicInteger built) {
        var panel = new PlaylistViewport(new PanelItemEntrance.RevealQueue(), index -> {
            built.incrementAndGet();
            var row = new MusicWidget(list.musics.get(index), list, index, MusicWidget.RowLayout.COMPACT);
            row.setBatch(batch);
            return row;
        });
        panel.setSpacing(0).setUniformVerticalItemHeight(30);
        panel.setBounds(800, 480);
        panel.replace(list, list.musics);
        panel.reserveTail();
        return panel;
    }

    @Test
    void randomAccessStaysBoundedAndOverlappingRowsKeepTheirIdentity() {
        var list = fixture(10_000);
        var built = new AtomicInteger();
        var panel = viewport(list, new TrackBatch(list), built);
        panel.alignChildren();
        assertEquals(18, panel.getChildren().size());
        var second = panel.getChildren().get(1);
        panel.scrollToOffsetImmediately(60);
        panel.alignChildren();
        assertSame(second, panel.getChildren().get(0));
        var identities = new IdentityHashMap<AbstractWidget<?>, Boolean>();
        for (int k = 0; k < 300; k++) {
            panel.scrollToOffsetImmediately(k * 9737 % 300000 + .25);
            panel.alignChildren();
            identities.clear();
            assertTrue(panel.getChildren().size() <= 20);
            int expected = Math.max(0, (int) (panel.actualScrollOffset / 30) - 1);
            for (var node : panel.getChildren()) {
                MusicWidget row = (MusicWidget) node;
                assertNull(identities.put(node, true));
                assertSame(panel, row.getParent());
                assertEquals(expected, row.sourceIndex());
                assertSame(list.musics.get(expected), row.music);
                assertEquals(expected * 30 - panel.actualScrollOffset, row.getRelativeY(), .001);
                expected++;
            }
        }
        assertTrue(built.get() <= 20);
        panel.scrollToEndImmediately();
        panel.alignChildren();
        assertTrue(panel.isScrolledToEnd());
        assertEquals(299550, panel.actualScrollOffset);
        assertEquals(9999, ((MusicWidget) panel.getChildren().get(panel.getChildren().size() - 1)).sourceIndex());
        panel.setBounds(520, 240);
        panel.scrollToEndImmediately();
        panel.alignChildren();
        assertEquals(299790, panel.actualScrollOffset);
        assertTrue(panel.getChildren().size() <= 10);
    }

    @Test
    void filteringPreservesOriginalPositionsDuplicateEntriesAndBatchActions() {
        var list = fixture(500);
        list.musics.set(498, list.musics.get(412));
        var batch = new TrackBatch(list);
        var panel = viewport(list, batch, new AtomicInteger());
        panel.alignChildren();
        panel.prepareSearch();
        panel.filter("  SoNg 412 ");
        panel.alignChildren();
        assertEquals(2, panel.getChildren().size());
        assertEquals(0, panel.rowOf(412));
        assertEquals(1, panel.rowOf(498));
        assertEquals(-1, panel.rowOf(0));
        MusicWidget row = (MusicWidget) panel.getChildren().get(1);
        assertEquals(498, row.sourceIndex());
        assertSame(list.musics.get(498), row.music);
        List<String> labels = row.getChildren().stream().filter(LabelWidget.class::isInstance)
                .map(LabelWidget.class::cast).map(LabelWidget::getLabel).toList();
        assertTrue(labels.contains("499"));
        assertTrue(labels.stream().anyMatch(t -> t.contains("Song 412") && t.contains("译名 412")));
        assertTrue(labels.contains("Singer 5 - 专辑 58"));
        assertTrue(labels.contains("07:52"));
        var cover = row.getChildren().stream().filter(RoundedImageWidget.class::isInstance)
                .map(RoundedImageWidget.class::cast).findFirst().orElseThrow();
        assertEquals(row.music.getSmallCoverLocation(), cover.getLocImg().get());
        batch.enter();
        assertTrue(row.onMouseClicked(1, 1, 0));
        assertTrue(batch.isSelected(list.musics.get(412)));
        assertFalse(batch.isSelected(list.musics.get(1)));
        panel.filter("nothing here");
        panel.alignChildren();
        assertTrue(panel.getChildren().isEmpty());
        panel.filter("");
        panel.alignChildren();
        assertEquals(498, panel.rowOf(498));
        assertEquals(1, batch.size());
        panel.replace(list, List.of());
        panel.alignChildren();
        assertTrue(panel.getChildren().isEmpty());
        assertEquals(-1, panel.rowOf(0));
    }

    @Test
    void searchAgreesWithOriginalPredicateAcrossEditsAndFieldBoundaries() {
        var list = fixture(1000);
        list.musics.add(new Music("Abc", "", "", 2300, Arrays.asList(null,
                new Artist(8, "Ada", List.of(), List.of()), new Artist(9, "Kay", List.of(), List.of())),
                List.of(), null, 0, 0, 0, List.of()));
        var index = new PlaylistSearchIndex(list.musics);
        index.prepare(10);
        for (String q : List.of("S", "So", "Song 9", "ong 9", "  译名 2  ", "专辑 10", "Singer 1",
                "Singer 10", "Singer 1", "Ada", "AdaKay", "Kay", "abc", "abc", "")) {
            index.filter(q);
            int n = 0;
            for (int i = 0; i < list.musics.size(); i++) {
                if (PlaylistPanel.matchesMusicFilter(list.musics.get(i), q.trim().toLowerCase(Locale.getDefault()))) {
                    assertEquals(i, index.original(n));
                    assertEquals(n++, index.rowOf(i));
                } else assertEquals(-1, index.rowOf(i));
            }
            assertEquals(n, index.size());
        }
    }

    @Test
    void badgeShapesDoNotCrossAndCoverProgressBelongsToTheSourcePosition() {
        var list = fixture(100);
        list.musics.set(50, song(50, 1048576L));
        var panel = viewport(list, new TrackBatch(list), new AtomicInteger());
        panel.alignChildren();
        var first = (MusicWidget) panel.getChildren().get(0);
        first.restoreCoverOpacity(.75f);
        first.coverLoaded = true;
        panel.scrollToOffsetImmediately(1500);
        panel.alignChildren();
        MusicWidget dirty = (MusicWidget) panel.getChildren().get(1);
        assertNotSame(first, dirty);
        assertTrue(dirty.rowStyle().dirty());
        for (var node : panel.getChildren()) {
            MusicWidget row = (MusicWidget) node;
            assertEquals(0f, row.coverOpacity());
            assertFalse(row.coverLoaded);
        }
        panel.scrollToOffsetImmediately(0);
        panel.alignChildren();
        assertEquals(.75f, ((MusicWidget) panel.getChildren().get(0)).coverOpacity());
        assertFalse(((MusicWidget) panel.getChildren().get(0)).rowStyle().dirty());
    }
}

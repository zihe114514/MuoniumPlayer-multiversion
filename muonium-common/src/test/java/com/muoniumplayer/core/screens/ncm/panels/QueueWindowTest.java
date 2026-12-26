package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.Music;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class QueueWindowTest {
    @Test void longListsReuseOnlyVisibleRowsAndKeepAbsoluteOffsets() {
        List<Music> songs = new ArrayList<>();
        for (int i = 1; i <= 10000; i++)
            songs.add(new Music("song" + i, "title", "", i, List.of(), List.of(), null, 15000L, 0L, 0L, List.of()));
        PlayQueuePanel page = new PlayQueuePanel();
        double height = PlayQueuePanel.SLOT_HEIGHT * 6;
        for (int top : new int[]{0, 1, 3, 2500, 9994, 150, 0}) {
            page.present(songs, top == 0, PlayQueuePanel.SLOT_HEIGHT * top, height);
            assertEquals(10000, page.getItemCount());
            assertTrue(page.mountedCount() <= 11);
            for (int i = top; i < top + 6; i++) assertSame(songs.get(i), page.mountedTrack(i));
        }
        page.present(songs.subList(6, 8), true, 5000, height);
        assertEquals(2, page.mountedCount());
        assertSame(songs.get(6), page.mountedTrack(0));
        page.present(List.of(), true, 5000, height);
        assertEquals(0, page.getItemCount());
        assertEquals(0, page.mountedCount());
    }
}

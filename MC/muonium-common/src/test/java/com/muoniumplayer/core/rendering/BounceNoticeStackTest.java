package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.rendering.IslandNoticeBacklog.QueuedNotice;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.muoniumplayer.core.rendering.DownloadDynamicIsland.IslandNoticeType.*;
import static org.junit.jupiter.api.Assertions.*;

class BounceNoticeStackTest {
    @Test
    void promotionPreservesArrivalWhileExpiryAndChangedTextRemoveOldRows() {
        var stack = new BounceNoticeStack();
        var expired = new QueuedNotice(VOLUME, "volume", "1", false, false, 100);
        var waiting = new QueuedNotice(REFRESH_SUCCESS, "done", "2", false, false, 500);
        var rows = stack.collect(100, true, STYLE, "style", "3", false, 200, List.of(expired, waiting));
        assertEquals(2, rows.size());
        assertEquals(REFRESH_SUCCESS, rows.get(1).type);
        var next = stack.collect(200, true, REFRESH_SUCCESS, "done", "2", false, 400, List.of());
        assertEquals(100, next.get(0).arrivedAt);
        assertEquals(400, next.get(0).expiresAt);
        assertEquals(300, stack.collect(300, true, REFRESH_SUCCESS, "done", "4", false, 400, List.of()).get(0).arrivedAt);
        assertTrue(stack.collect(500, false, NONE, "", "", false, 0, List.of(waiting)).isEmpty());
    }
}

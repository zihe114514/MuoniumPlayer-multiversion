package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.HomeRecommendations;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicSourceIdentity;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlayerPageStateTest {
    @Test void newerQueryWinsEvenWhenTheOldHostReopens() {
        PageRequest old = new PageRequest(7, 2);
        assertEquals(PageRequest.Action.DROP, old.action(8, 2, true));
        assertEquals(PageRequest.Action.DROP, old.action(8, 3, false));
        assertEquals(PageRequest.Action.RELOAD, old.action(7, 2, false));
        assertEquals(PageRequest.Action.RELOAD, old.action(7, 3, true));
        assertEquals(PageRequest.Action.APPLY, old.action(7, 2, true));
    }

    @Test void invalidationWithoutAHomeSubscriberStillRetiresTheAccount() {
        MusicSourceIdentity qq = MusicSourceIdentity.capture(MusicPlatform.QQ);
        MusicSourceIdentity other = MusicSourceIdentity.capture(MusicPlatform.KUGOU);
        HomeRecommendations.invalidate(MusicPlatform.QQ);
        assertTrue(qq.invalidated());
        assertFalse(other.invalidated());
        assertNotEquals(qq, MusicSourceIdentity.capture(MusicPlatform.QQ));
        assertEquals(other, MusicSourceIdentity.capture(MusicPlatform.KUGOU));
        assertNotEquals(new MusicSourceIdentity(MusicPlatform.GD, "a", 1),
                new MusicSourceIdentity(MusicPlatform.GD, "b", 1));
    }

    @Test void refreshDoesNotLatchForAnExternalLoadOrReleaseAnotherRequest() {
        SidebarRefresh refresh = new SidebarRefresh();
        var qq = new MusicSourceIdentity(MusicPlatform.QQ, "", 1);
        var first = new SidebarRefresh.Request(qq, 2, null);
        var retry = new SidebarRefresh.Request(qq, 2, null);
        var other = new SidebarRefresh.Request(new MusicSourceIdentity(MusicPlatform.BODIAN, "", 1), 2, null);
        assertFalse(refresh.claim(first, true));
        assertFalse(refresh.release(first));
        assertTrue(refresh.claim(first, false));
        assertTrue(refresh.claim(other, false));
        assertTrue(refresh.release(first));
        assertTrue(refresh.claim(retry, false));
        assertFalse(refresh.release(first));
        assertTrue(refresh.release(retry));
        assertTrue(refresh.release(other));
    }

    @Test void suggestionDebounceDismissalAndWrappingAreScopedToTheQuery() {
        SuggestionSelection selection = new SuggestionSelection();
        assertTrue(selection.update(MusicPlatform.QISHUI, "a", true, 100));
        assertFalse(selection.ready(279));
        assertTrue(selection.ready(280));
        assertFalse(selection.move(1, 0));
        assertTrue(selection.move(-1, 3));
        assertEquals(2, selection.index());
        selection.move(1, 3);
        assertEquals(0, selection.index());
        selection.move(-1, 3);
        selection.clamp(2);
        assertEquals(-1, selection.index());
        selection.dismiss();
        SuggestionSelection rebuilt = new SuggestionSelection();
        rebuilt.restoreDismissal(selection);
        assertFalse(rebuilt.update(MusicPlatform.QISHUI, "a", true, 300));
        assertTrue(rebuilt.update(MusicPlatform.KUGOU, "a", true, 301));
        assertFalse(rebuilt.ready(302));
        assertFalse(rebuilt.update(MusicPlatform.KUGOU, "ab", false, 400));
        assertFalse(rebuilt.update(MusicPlatform.GD, "ab", true, 401));
    }

    @Test void onlyMissingKeysRetireAndSilentSwitchReplacesTheSnapshot() {
        var rows = new SidebarRows<Integer>();
        Map<String, Integer> initial = new LinkedHashMap<>();
        initial.put("keep", 1);
        initial.put("drop", 2);
        assertFalse(rows.initialized());
        assertTrue(rows.publish(initial, false).isEmpty());
        initial.clear();
        assertEquals(List.of(2), rows.publish(Map.of("keep", 3), false));
        assertTrue(rows.publish(Map.of("new", 4), true).isEmpty());
        assertEquals(List.of(4), rows.publish(Map.of(), false));
    }
}

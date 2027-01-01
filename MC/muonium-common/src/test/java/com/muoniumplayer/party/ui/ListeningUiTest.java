package com.muoniumplayer.party.ui;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.controls.SheetButton;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import java.util.List;

import static com.muoniumplayer.party.ui.RoomNavigation.Source.*;
import static com.muoniumplayer.party.ui.RoomNavigation.Tab.*;
import static org.junit.jupiter.api.Assertions.*;

class ListeningUiTest {
    @Test
    void navigationFollowsTheLiveRoomAndServerCapabilities() {
        assertEquals(List.of(ROOM, DISCOVER, ONLINE, INVITES), RoomNavigation.tabs(SERVER, false, true));
        assertEquals(List.of(ROOM), RoomNavigation.tabs(SERVER, false, false));
        assertEquals(List.of(ROOM, QUEUE, MEMBERS, ONLINE, DISCOVER, INVITES), RoomNavigation.tabs(SERVER, true, true));
        for (boolean v2 : new boolean[]{true, false}) {
            for (var source : List.of(DIRECT, RELAY)) {
                assertEquals(List.of(ROOM, QUEUE, MEMBERS), RoomNavigation.tabs(source, true, v2));
                assertEquals(List.of(ROOM), RoomNavigation.tabs(source, false, v2));
            }
        }
    }

    @Test
    void shareOnlyTheCodeAcceptedByThisConnection() {
        assertEquals("ABC234", RoomNavigation.invitation(RELAY, "ABC234", "internal", false));
        assertEquals("", RoomNavigation.invitation(RELAY, "", "internal", false));
        assertEquals("", RoomNavigation.invitation(DIRECT, "", "internal", false));
        assertEquals("", RoomNavigation.invitation(SERVER, "", "internal", true));
        assertEquals("public", RoomNavigation.invitation(SERVER, "", "public", false));
    }

    @Test
    void confirmationCannotCrossRoomOrTransportBoundaries() {
        assertTrue(RoomNavigation.sameSession(SERVER, "a", SERVER, "a"));
        assertFalse(RoomNavigation.sameSession(SERVER, "a", SERVER, "b"));
        assertFalse(RoomNavigation.sameSession(RELAY, "a", DIRECT, "a"));
        assertFalse(RoomNavigation.sameSession(RELAY, "", RELAY, ""));
    }

    @Test
    void everyDisplayGlyphHasAPlayerVector() {
        for (char ch = PartyIcons.GROUP.charAt(0); ch < PartyIcons.FRAME.charAt(0); ch++) {
            String name = ListeningGlyph.vector(String.valueOf(ch));
            assertTrue(SPlayerIcons.has(name), name);
        }
        assertEquals(SPlayerIcons.LISTEN_TOGETHER, ListeningGlyph.vector(PartyIcons.HEADPHONES));
        assertEquals(SPlayerIcons.PLAY, ListeningGlyph.vector(PartyIcons.PLAY));
        assertEquals(SPlayerIcons.PAUSE, ListeningGlyph.vector(PartyIcons.PAUSE));
        assertNotEquals(ListeningGlyph.vector(PartyIcons.MAIL), ListeningGlyph.vector(PartyIcons.MAIL_UNREAD));
        assertNotEquals(ListeningGlyph.vector(PartyIcons.LOGOUT), ListeningGlyph.vector(PartyIcons.CANCEL));
        assertEquals("", ListeningGlyph.vector(""));
    }

    @Test
    void roomButtonRechecksPermissionAndDispatchesOnlyOnceAfterReuse() {
        var allowed = new AtomicBoolean(true);
        var calls = new AtomicInteger();
        var host = new RoundedRectWidget();
        SheetButton button = new SheetButton(host, () -> "移除", null, 9, allowed::get, calls::incrementAndGet);
        button.tone(PartyStyle.tone(PartyStyle.STYLE_ROW_DANGER));
        button.useTonalStyle(() -> PartyIcons.CLOSE, 14);
        assertEquals(2, button.getChildren().size());
        allowed.set(false);
        assertTrue(button.onMouseClicked(1, 1, 0));
        assertEquals(0, calls.get());
        button.resetForReuse();
        allowed.set(true);
        assertFalse(button.onMouseClicked(1, 1, 1));
        assertTrue(button.onMouseClicked(1, 1, 0));
        assertEquals(1, calls.get());
        assertEquals(2, button.getChildren().size());
    }

    @Test
    void closingPartyCannotReenterOverviewOrSeekWithAnOldPress() {
        var overlay = new MpPartyOverlay();
        overlay.stepProgressBar(false, true, true, .2);
        overlay.stepProgressBar(true, true, true, .3);
        assertTrue(overlay.isBarDragging());
        overlay.dispose();
        overlay.handleEscape();
        assertTrue(overlay.shouldClose());
        assertFalse(overlay.isBarDragging());
        assertEquals(-1, overlay.stepProgressBar(false, true, true, .5));
    }
}

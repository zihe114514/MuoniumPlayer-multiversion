package com.muoniumplayer.party.ui;

import com.google.gson.JsonObject;
import com.muoniumplayer.party.MpTrack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PartyPresentationTest {
    @Test
    void playlistOriginWinsOverRequesterAndSlotsUseAbsoluteIndex() {
        JsonObject song = new JsonObject();
        song.addProperty("songId", "42");
        song.addProperty("name", "Moon");
        song.addProperty("artist", "A");
        song.addProperty("requesterName", "B");
        assertEquals("A  ·  点歌 B", PartyPresentation.queueSubtitle(MpTrack.fromJson(song)));
        song.addProperty("playlist", "C");
        var track = MpTrack.fromJson(song);
        assertEquals("A  ·  歌单 C", PartyPresentation.queueSubtitle(track));
        assertEquals("11.  Moon", PartyPresentation.queueTitle(track, 10));
    }

    @Test
    void staleSlotsClearOnDisconnectAndBannedHintTakesPrecedence() {
        assertEquals("", PartyPresentation.members(null));
        assertEquals("", PartyPresentation.inviteHint(null));
        assertEquals("", PartyPresentation.queueSubtitle(null));
        assertEquals("", PartyPresentation.memberName(null, null));
        assertFalse(PartyPresentation.isSelf(null, null));
        assertTrue(PartyPresentation.lobbyHint(true, false, true).contains("封禁"));
        assertTrue(PartyPresentation.lobbyHint(false, false, true).contains("旧版"));
        assertTrue(PartyPresentation.lobbyHint(false, true, true).contains("频道"));
    }

    @Test
    void memberToolsFollowRowWidthWithFixedGaps() {
        for (int width : new int[]{296, 392, 437, 518, 620}) {
            var tools = MemberTools.at(width);
            assertEquals(6, tools.secondLeft() - tools.left() - tools.firstWidth(), 1e-6);
            assertEquals(6, tools.lastLeft() - tools.secondLeft() - tools.firstWidth(), 1e-6);
            assertEquals(width - 10, tools.lastLeft() + tools.lastWidth(), 1e-6);
        }
        assertEquals(27, MemberTools.at(296).firstWidth());
        assertEquals(62, MemberTools.at(620).firstWidth());
    }
}

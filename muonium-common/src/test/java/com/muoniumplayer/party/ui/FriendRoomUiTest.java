package com.muoniumplayer.party.ui;

import org.junit.jupiter.api.Test;
import com.muoniumplayer.party.relay.RelayProtocol;
import com.muoniumplayer.party.relay.RelayAccess;
import com.muoniumplayer.party.relay.MpRelay;

import static org.junit.jupiter.api.Assertions.*;

class FriendRoomUiTest {
    private static final String MANAGED = "wss://example.test/party";

    @Test
    void roomUiCanOfferLoginBeforeRelayEndpointIsAvailable() {
        RelayAccess.registerRoomUi(host -> host ? "login" : "", action -> {}, (id, asset) -> null);
        try {
            assertFalse(RelayAccess.available());
            assertTrue(RelayAccess.hasUi());
            assertEquals("login", RelayAccess.roomIssue(true));
            assertEquals("", RelayAccess.roomIssue(false));
        } finally {
            RelayAccess.registerRoomUi(null, null, null);
        }
        assertFalse(RelayAccess.hasUi());
    }

    @Test
    void relayRosterKeepsAccountAndAvatarIdentityAcrossSerialization() {
        var row = new com.google.gson.JsonObject();
        row.addProperty("id","peer");
        row.addProperty("name","same display name");
        row.addProperty("accountId","account-1");
        row.addProperty("avatarAssetId","avatar-1");
        var member = RelayProtocol.memberOf(RelayProtocol.memberOf(row).toJson());
        assertEquals("account-1",member.accountId);
        assertEquals("avatar-1",member.avatarAssetId);
        row.remove("avatarAssetId");
        assertNull(RelayProtocol.memberOf(row).avatarAssetId);
    }

    @Test
    void relayUsesOnlyIrcAndNeverExportsItsUrl() {
        RelayAccess.register(() -> MANAGED, ignored -> java.util.concurrent.CompletableFuture.completedFuture(""));
        try {
            RelayAccess.registerLogin(() -> false);
            assertFalse(RelayAccess.loggedIn());
            RelayAccess.registerLogin(() -> true);
            assertTrue(RelayAccess.loggedIn());
            assertArrayEquals(new String[]{MANAGED, "ABC234"}, MpRelay.parseInvite(" abc234 "));
            assertEquals("ABC234", RelayProtocol.inviteUrl(MANAGED, "ABC234"));
            for (String invalid : new String[]{MANAGED + "#ABC234", "ws://127.0.0.1/party#ABC234", "ABC234.example", "127.0.0.1", "ABC2345", "https://abc234"})
                assertNull(MpRelay.parseInvite(invalid));
        } finally {
            RelayAccess.register(null, null);
        }
        assertNull(MpRelay.parseInvite("ABC234"));
    }

    @Test
    void onlySixCharacterInvitationsAreAccepted() {
        assertTrue(RelayInvite.valid("  abc234  "));
        assertEquals("ABC234", RelayInvite.code(" abc234 "));
        assertFalse(RelayInvite.valid(MANAGED + "#ABC234"));
        assertFalse(RelayInvite.partial("ABC2345"));
        assertFalse(RelayInvite.valid("127.0.0.1"));
        assertFalse(RelayInvite.valid("host.example"));
        assertFalse(RelayInvite.valid("abc23ß"));
        for (String code : new String[]{"", "ABC", "ABC012", "ABCIO2", "ABC1234", "ABC 34", "http://example.test/#ABC234"}) {
            assertFalse(RelayInvite.valid(code), code);
        }
    }

    @Test
    void bannerCopyHintAndExitControlsAreDisjointAtSmallGuiScales() {
        RelayLayout layout = new RelayLayout(286);
        for (int height = 160; height <= 286; height++) {
            double copy = layout.buttonTop(height, 146);
            double hint = layout.y(height, 201);
            double actions = layout.buttonTop(height, 54);
            double button = layout.length(height, 34);
            assertTrue(layout.top(height) + layout.length(height, 64) < copy);
            assertTrue(copy + button < hint - 7 && hint + 7 < actions);
            assertTrue(actions + button < height);
        }
    }

    @Test
    void joinInputNeverIntersectsPasteOrSubmit() {
        for (int design : new int[]{244, 294}) {
            var layout = new RelayLayout(design);
            int input = design == 244 ? 70 : 120;
            for (int height = 160; height <= design; height++) {
                double paste = layout.y(height, input + 43);
                double hint = layout.y(height, input + 94);
                assertTrue(layout.y(height, input) + layout.length(height, 36) < paste);
                assertTrue(paste + layout.length(height, 28) < hint - 7);
                assertTrue(hint + 7 < layout.buttonTop(height, 54));
            }
        }
    }
}

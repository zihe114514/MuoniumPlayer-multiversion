package com.muoniumplayer.party.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FriendRoomUiTest {
    private static final String MANAGED = "wss://example.test/party";

    @Test
    void shortCodeUsesTheVisibleServiceAndAUrlCannotSilentlySwitchHosts() {
        assertTrue(RelayInvite.valid("  abc234  "));
        assertEquals(MANAGED + "#abc234", RelayInvite.full(MANAGED, " abc234 "));
        assertNull(RelayInvite.problem(MANAGED, "wss://EXAMPLE.test:443#abc234", true));
        assertNotNull(RelayInvite.problem(MANAGED, "wss://elsewhere.test/party#ABC234", true));
        assertNotNull(RelayInvite.problem("", "ABC234", false));
        assertNull(RelayInvite.problem("", MANAGED + "#ABC234", false));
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

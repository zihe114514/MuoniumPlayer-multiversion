package com.muoniumplayer.core.screens.ncm.together;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlayerSocialTest {
    @AfterEach void clearBridge() { PlayerSocial.register(null, null); }

    @Test void onlyPublishDuringConsentingLogin() {
        String[] session = {"account-1"};
        var sent = new ArrayList<String>();
        PlayerSocial.register(() -> session[0], (action, text) -> {
            assertEquals("listening", action);
            sent.add(text);
            return CompletableFuture.completedFuture("{}");
        });
        PlayerSocial.update(System.nanoTime(), () -> fail("must not read playback without consent"));
        PlayerSocial.toggle();
        long start = System.nanoTime();
        PlayerSocial.update(start, () -> "A");
        PlayerSocial.update(start + 4_000_000_000L, () -> "A");
        PlayerSocial.update(start + 20_000_000_000L, () -> "A");
        PlayerSocial.update(start + 24_000_000_000L, () -> "");
        PlayerSocial.update(start + 28_000_000_000L, () -> "B");
        session[0] = "account-2";
        PlayerSocial.update(start + 32_000_000_000L, () -> fail("consent cannot transfer"));
        assertFalse(PlayerSocial.sharing());
        assertEquals(java.util.List.of("A","A","","B"), sent);
        PlayerSocial.toggle();
        PlayerSocial.toggle();
        assertEquals("", sent.get(sent.size()-1));
    }

    @Test void metadataIsBoundedAndSingleLine() {
        assertEquals("歌 名 · 歌手", PlayerSocial.label("歌\n名", "歌手"));
        assertEquals("", PlayerSocial.label(" ", "歌手"));
        String text = PlayerSocial.label("a".repeat(94) + "🎧🎧", "");
        assertEquals("a".repeat(94) + "…", text);
    }
}

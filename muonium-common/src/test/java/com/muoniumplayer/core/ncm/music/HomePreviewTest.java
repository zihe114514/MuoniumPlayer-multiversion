package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.dto.PlayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HomePreviewTest {
    @Test void publicPreviewIsBoundedExpiresAndExcludesPrivateMetadata(@TempDir Path dir) throws Exception {
        var file = dir.resolve("home.json").toFile();
        var card = new PlayList(7L, "title", "https://p1.music.126.net/cover.jpg", 5, 123L, null, "secret", 0L);
        var signed = new PlayList(8L, "private", "https://p1.music.126.net/a?token=secret", 1, 0L, null, null, 0L);
        HomePreview.save(file, List.of(card, signed), 100);
        assertFalse(Files.readString(file.toPath()).contains("secret"));
        var cards = HomePreview.read(file, 200);
        assertEquals(1, cards.size());
        assertEquals(7L, cards.get(0).getId());
        assertEquals(5, cards.get(0).getCount());
        assertTrue(HomePreview.read(file, 0).isEmpty());
        assertTrue(HomePreview.read(file, 90_000_000L).isEmpty());
        Files.writeString(file.toPath(), "{");
        assertTrue(HomePreview.read(file, 300).isEmpty());
    }
}

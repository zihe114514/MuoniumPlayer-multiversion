package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.PlayList;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HomeGridExtensionTest {
    private static PlayList card(long id) {
        return new PlayList(id, "card " + id, "", 0, 0L, null, null, 0L);
    }

    @Test
    void appendsOnlyWhenTheLaidOutCardsLeadTheNextBatchAsTheSameObjects() {
        PlayList a = card(1), b = card(2), c = card(3);
        assertTrue(HomePanel.extendsGrid(List.of(a, b), List.of(a, b, c)));
        assertTrue(HomePanel.extendsGrid(List.of(a), List.of(a)));
        assertFalse(HomePanel.extendsGrid(List.of(a, b), List.of(a, card(2))));
        assertFalse(HomePanel.extendsGrid(List.of(a, b), List.of(b, a)));
        assertFalse(HomePanel.extendsGrid(List.of(a, b), List.of(a)));
    }

    @Test
    void nothingLaidOutOrAnEmptyBatchNeverCountsAsAnExtension() {
        assertFalse(HomePanel.extendsGrid(null, List.of(card(1))));
        assertFalse(HomePanel.extendsGrid(List.of(), List.of(card(1))));
        assertFalse(HomePanel.extendsGrid(List.of(card(1)), new ArrayList<>()));
    }
}

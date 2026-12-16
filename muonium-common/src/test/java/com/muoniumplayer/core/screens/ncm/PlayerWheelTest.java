package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.screens.ncm.PlayerWheel.Target.*;
import static org.junit.jupiter.api.Assertions.*;

class PlayerWheelTest {
    @Test
    void overlappingSurfacesHaveExactlyOneWheelOwner() {
        for (int delta : new int[]{-120, 120}) {
            for (int mask = 0; mask < 32; mask++) {
                boolean modal = (mask & 1) != 0;
                boolean lyrics = (mask & 2) != 0;
                boolean menu = (mask & 4) != 0;
                boolean controls = (mask & 8) != 0;
                boolean queue = (mask & 16) != 0;
                PlayerWheel input = PlayerWheel.route(delta, modal, lyrics, menu, controls, queue)
                        .resolveBase(20, 20, 10, 10, 150, 100);
                int delivered = 0;
                for (PlayerWheel.Target target : PlayerWheel.Target.values()) {
                    delivered += input.forTarget(target);
                }
                assertEquals(!modal && !lyrics && menu ? 0 : delta, delivered);
                assertEquals(modal ? MODAL : lyrics ? LYRICS : menu ? NONE
                        : controls ? CONTROLS : queue ? QUEUE : PAGE, input.target());
            }
        }
    }

    @Test
    void headerAndSidebarDoNotAlsoScrollTheCurrentPage() {
        PlayerWheel wheel = PlayerWheel.route(120, false, false, false, false, false);
        assertEquals(SIDEBAR, wheel.resolveBase(19, 60, 20, 40, 120, 90).target());
        assertEquals(HEADER, wheel.resolveBase(20, 39, 20, 40, 120, 90).target());
        assertEquals(PAGE, wheel.resolveBase(20, 40, 20, 40, 120, 90).target());
        assertEquals(0, wheel.resolveBase(20, 130, 20, 40, 120, 90).forTarget(PAGE));
        assertEquals(NONE, PlayerWheel.route(0, true, false, false, false, false).target());
    }
}

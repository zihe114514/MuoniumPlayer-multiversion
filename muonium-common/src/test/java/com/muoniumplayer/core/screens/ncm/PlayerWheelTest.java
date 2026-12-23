package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.screens.ncm.PlayerPointer.Target.*;
import static org.junit.jupiter.api.Assertions.*;

class PlayerWheelTest {
    @Test
    void clicksAndWheelShareTheRenderedDividerAfterScalingAndResize() {
        var point = PlayerCoordinates.at(600, 180, 1.5, .75);
        double x = point.mouseX(), y = point.mouseY();
        assertEquals(PAGE, PlayerPointer.baseTarget(x, y, 400, 240, 360, 200));
        assertEquals(HEADER, PlayerPointer.baseTarget(x, y, 400, 241, 360, 200));
        assertEquals(SIDEBAR, PlayerPointer.baseTarget(x, y, 401, 240, 360, 200));
        assertEquals(CONTROLS, PlayerPointer.baseTarget(x, y, 200, 80, 360, 160));
        assertEquals(CONTROLS, PlayerPointer.baseTarget(199, y, 200, 80, 360, 160));
        assertEquals(NONE, PlayerPointer.baseTarget(560, y, 200, 80, 360, 160));
    }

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
                for (PlayerPointer.Target target : PlayerPointer.Target.values()) {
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

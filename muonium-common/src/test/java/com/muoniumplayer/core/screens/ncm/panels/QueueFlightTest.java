package com.muoniumplayer.core.screens.ncm.panels;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QueueFlightTest {
    @Test void pathStartsOnTheClickedRowAndEndsAtTheCurrentButton() {
        var flight = new QueueFlight.Flight(220, 104, 0, 3);
        assertEquals(220, flight.left(0, 390, 270));
        assertEquals(104, flight.top(0, 270));
        assertTrue(flight.left(.5, 220, 270) < 220);
        assertTrue(flight.top(.1, 270) < 104);
        assertEquals(390, flight.left(1, 390, 270));
        assertEquals(270, flight.top(1, 270));
        assertEquals(289, flight.left(1, 289, 330));
        assertEquals(330, flight.top(1, 330));
    }

    @Test void rapidTapsLandIndependentlyAndNeverTriggerTwice() {
        var flights = new QueueFlight();
        for (int i = 0; i < 12; i++) flights.launch(i, 0, i * 10_000_000L, 3);
        for (int i = 0; i < 12; i++) {
            long now = 510_000_000L + i * 10_000_000L;
            assertEquals(i >= 12 - QueueFlight.LIMIT, flights.draw(now, 0, 100, 0));
            assertFalse(flights.draw(now, 0, 100, 0));
        }
        assertFalse(flights.draw(1_000_000_000L, 0, 100, 0));
        assertFalse(flights.active());
    }

    @Test void closeAndLongPausesDiscardStaleLandings() {
        var flights = new QueueFlight();
        flights.launch(5, 8, -400_000_000L, 3);
        flights.clear();
        assertFalse(flights.draw(110_000_000L, 2, 4, 0));
        flights.launch(5, 8, 0, .3);
        assertFalse(flights.draw(8_000_000_000L, 2, 4, 0));
        assertFalse(flights.active());
    }
}

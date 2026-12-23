package com.muoniumplayer.core.screens.onboarding;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FirstLightMotionTest {
    @Test void entranceIsVisibleWithoutHudTicks() {
        var entrance = new FirstLightMotion.Entrance();
        float first = entrance.opacity(-120_000_000L);
        assertTrue(first > 0 && first < 1);
        assertEquals(first, entrance.opacity(-120_000_000L));
        float halfway = entrance.opacity(0);
        assertTrue(halfway > first && halfway < 1);
        assertEquals(1f, entrance.opacity(120_000_000L));
        assertEquals(1f, entrance.opacity(5_000_000_000L));
    }

    @Test void reversalKeepsTheSameFrameAndRepeatedClickCannotJumpPages() {
        FirstLightMotion m = new FirstLightMotion(false);
        m.advance(0, 1);
        m.forward();
        m.forward();
        assertEquals(1, m.target());
        m.advance(60_000_000, 1);
        double value = m.value();
        assertTrue(value > 0 && value < 1);
        m.back();
        assertEquals(value, m.value());
        m.advance(120_000_000, 1);
        assertEquals(0, m.value());
        assertTrue(m.settled());
    }

    @Test void largeFrameDoesNotSkipTheTransitionAndFinishIsTerminal() {
        FirstLightMotion m = new FirstLightMotion(true);
        m.advance(0, 1);
        long now = 5_000_000_000L;
        for (int page = 2; page <= 3; page++) {
            m.forward();
            m.advance(now, 1);
            assertTrue(m.value() < page);
            for (int frame = 0; frame < 50; frame++) {
                now += 16_000_000;
                m.advance(now, 1);
            }
            assertTrue(m.settled());
            assertEquals(page, m.value());
        }
        m.back();
        m.forward();
        assertEquals(3, m.target());
    }

    @Test void hitTestingInvertsTheLayoutAndKeepsSourceCardsSeparate() {
        for (int[] size : new int[][]{{320,180},{427,240},{960,540},{500,850}}) {
            var view = new FirstLightMotion.Layout(size[0], size[1]);
            for (int i = 0; i < 8; i++) {
                var b = FirstLightMotion.source(i);
                double x = size[0] * .5 + b.x() * view.scale();
                double y = size[1] * .5 + b.y() * view.scale();
                assertTrue(x > 0 && x < size[0] && y > 0 && y < size[1]);
                for (int j = 0; j < 8; j++) {
                    assertEquals(i == j, FirstLightMotion.source(j).hit(view.x(x), view.y(y)));
                }
            }
        }
        assertNotNull(FirstLightArt.class.getResource(FirstLightArt.ASSET));
    }
}

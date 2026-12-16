package com.muoniumplayer.core.rendering.ui;

import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScrollInputTest {
    @Test
    void fractionalAndBatchedWheelHaveSameTotalAcrossFrameRates() {
        for (int fps : new int[] {30, 60, 120, 240}) {
            double target = 0, actual = 0;
            for (int frame = 0; frame < fps; frame++) {
                target = ScrollInput.target(actual, target, -1440 / fps, 40, 300);
                actual = ScrollInput.advance(actual, target, 1000.0 / fps);
            }
            assertEquals(480, target, 1e-8);
        }
        assertEquals(120, ScrollInput.target(0, 0, -360, 40, 300));
        assertEquals(596, ScrollInput.target(600, 1000, 12, 40, 300));
        assertEquals(604, ScrollInput.target(600, 200, -12, 40, 300));
        assertEquals(255, ScrollInput.target(0, 0, Integer.MIN_VALUE, 40, 300));
    }

    private static final class Box extends AbstractWidget<Box> {
        int clicks;
        @Override public void onRender(double x, double y) {}
        @Override public boolean onMouseClicked(double x, double y, int button) {
            clicks++;
            return true;
        }
    }

    private static final class Viewport extends ScrollPanel {
        int calls;
        @Override protected int uniformRowCount() { return 50000; }
        @Override protected void beforeRenderChildren(double x, double y) {}
        @Override protected void afterRenderChildren(double x, double y) {}
        @Override public void onRender(double x, double y) {}
        @Override public boolean onDWheel(double x, double y, int wheel) {
            calls++;
            return true;
        }
    }

    @Test
    void oneDeliveryThroughNestedWidgetsAndNoLeakToAdjacentPanel() {
        Box root = new Box(), mid = new Box();
        Viewport a = new Viewport(), b = new Viewport();
        root.setBounds(300, 300);
        mid.setBounds(300, 300);
        a.setBounds(100, 300);
        b.setBounds(110, 0, 100, 300);
        root.addChild(mid);
        mid.addChild(a, b);
        root.renderWidget(140, 20, -12);
        assertEquals(1, b.calls);
        assertEquals(0, a.calls);
        b.setHidden(true);
        root.renderWidget(140, 20, -12);
        assertEquals(1, b.calls);
        assertEquals(0, a.calls);
    }

    @Test
    void trackConsumesClickAcrossTwoRootsAndCaptureScopeEndsOnException() {
        ScrollInput.Capture capture = new ScrollInput.Capture(() -> 0);
        ScrollInput.Bar bar = new ScrollInput.Bar();
        bar.layout(104, 10, 100, 900, 0, 104, 80);
        Box behind = new Box();
        behind.setBounds(200, 200);
        behind.renderWidget(104, 80, 0);
        double[] jump = {0};
        AbstractWidget<?> front = new AbstractWidget<Box>() {
            @Override public void onRender(double x, double y) {}
            @Override protected boolean pressScrollBar(double x, double y, ScrollInput.Capture input) {
                return bar.press(x, y, input, offset -> jump[0] = offset);
            }
        };
        assertThrows(IllegalStateException.class, () -> capture.dispatch(() -> {
            front.onMouseClickReceived(104, 80, 0);
            behind.onMouseClickReceived(104, 80, 0);
            throw new IllegalStateException();
        }));
        assertEquals(90, jump[0]);
        assertEquals(0, behind.clicks);
        behind.onMouseClickReceived(104, 80, 0);
        assertEquals(1, behind.clicks);
    }

    @Test
    void focusChangeDuringHeldPressReleasesCapture() {
        long[] stamp = {10};
        ScrollInput.Capture capture = new ScrollInput.Capture(() -> stamp[0]);
        ScrollInput.Bar bar = new ScrollInput.Bar();
        bar.layout(104, 10, 100, 900, 450, 104, 60);
        capture.dispatch(() -> assertTrue(bar.press(104, 58, capture, v -> {})));
        capture.beginFrame(true);
        assertTrue(bar.active());
        stamp[0]++;
        capture.beginFrame(true);
        assertFalse(bar.active());
        assertFalse(capture.active());
    }

    @Test
    void thumbKeepsGrabPointAcrossBoundsAndReleasesOnLostPressOrUnmount() {
        ScrollInput.Bar bar = new ScrollInput.Bar();
        ScrollInput.Capture capture = new ScrollInput.Capture(() -> 0);
        bar.layout(104, 10, 100, 900, 450, 104, 60);
        assertEquals(14, bar.length);
        assertTrue(bar.highlighted());
        double entering = bar.width();
        assertTrue(entering > 2.5 && entering < 4);
        assertEquals(104, bar.left() + entering * .5, 1e-8);
        double[] offset = {0};
        assertFalse(bar.press(90, 58, capture, v -> fail()));
        assertTrue(bar.press(108, 58, capture, v -> offset[0] = v));
        assertEquals(450, offset[0], 1e-8);
        assertEquals(450, bar.drag(58, 0), 1e-8);
        assertEquals(0, bar.drag(-500, 0));
        assertEquals(900, bar.drag(500, 0));
        capture.beginFrame(false);
        assertFalse(bar.active());
        assertEquals(11, bar.drag(100, 11));
        assertTrue(bar.press(104, 100, capture, v -> offset[0] = v));
        assertEquals(540, offset[0], 1e-8);
        assertFalse(bar.active());
        assertTrue(bar.press(104, 60, capture, v -> {}));
        capture.beginFrame(true);
        capture.endFrame();
        assertFalse(bar.active());
        bar.layout(104, 10, 100, 0, 0, 104, 60);
        assertFalse(bar.press(104, 60, capture, v -> fail()));
    }
}

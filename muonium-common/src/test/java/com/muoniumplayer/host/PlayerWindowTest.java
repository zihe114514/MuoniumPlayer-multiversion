package com.muoniumplayer.host;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlayerWindowTest {
    private record Window(int pixelWidth, int pixelHeight, Resolution resolution,
                          int mouseX, int mouseY) implements PlayerWindow {}

    @Test void physicalLayoutIgnoresGuiScaleAndRetainsAspectRatio() {
        var standard = new Window(1920, 1080, new PlayerWindow.Resolution(2, 960, 540), 50, 60);
        var dense = new Window(3840, 2160, new PlayerWindow.Resolution(3, 1280, 720), 150, 200);
        assertEquals(960, standard.layoutWidth());
        assertEquals(540, standard.layoutHeight());
        assertEquals(standard.layoutWidth(), dense.layoutWidth());
        assertEquals(standard.layoutHeight(), dense.layoutHeight());
        assertEquals(1280, dense.resolution().width());
        assertEquals(150, dense.mouseX());
        assertEquals(200, dense.mouseY());
    }

    @Test void resizeAndMinimizationDoNotProduceInvalidGeometry() {
        var size = new PlayerWindow.Resolution(1, 800, 600);
        var small = new Window(800, 600, size, 0, 0);
        assertEquals(400, small.layoutWidth());
        assertEquals(300, small.layoutHeight());
        var minimized = new Window(0, 0, size, 0, 0);
        assertEquals(0, minimized.layoutWidth());
        assertEquals(0, minimized.layoutHeight());
    }
}

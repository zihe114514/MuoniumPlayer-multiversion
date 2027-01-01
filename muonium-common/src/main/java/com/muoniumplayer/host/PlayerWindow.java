package com.muoniumplayer.host;

/** Host values are read on its UI thread. Pixel and logical extents can change independently. */
public interface PlayerWindow {
    record Resolution(int scale, int width, int height) {}

    /** A window which owns its entire client area, including the caption buttons. Pixel units. */
    interface Borderless extends PlayerWindow {
        double captionWidth();
        void titleBar(double gapLeft, double gapRight, double height);
    }

    Resolution resolution();
    int pixelWidth();
    int pixelHeight();
    int mouseX();
    int mouseY();

    default double fixedWidth() {
        return Math.min(pixelWidth(), 1920);
    }

    default double fixedHeight() {
        double pixels = pixelWidth();
        return pixels > 0 ? pixelHeight() / (pixels / Math.min(pixels, 1920)) : 0;
    }

    default double layoutWidth() { return fixedWidth() * .5; }
    default double layoutHeight() { return fixedHeight() * .5; }
}

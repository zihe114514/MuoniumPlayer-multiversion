package com.muoniumplayer.party.ui;

/** Keep the header readable, then scale every body rectangle and its hit area together. */
final class RelayLayout {
    private static final double HEADER = 66.0;
    private final double designHeight;

    RelayLayout(double designHeight) {
        this.designHeight = designHeight;
    }

    boolean compact(double height) { return height < 226; }

    double top(double height) {
        return compact(height) ? Math.min(40, height * .24) : HEADER;
    }

    double length(double height, double size) {
        return Math.max(1, size * (height - top(height)) / (designHeight - HEADER));
    }

    double y(double height, double designY) {
        return top(height) + (designY - HEADER) * (height - top(height)) / (designHeight - HEADER);
    }

    double buttonTop(double height, double bottom) { return y(height, designHeight - bottom); }
}

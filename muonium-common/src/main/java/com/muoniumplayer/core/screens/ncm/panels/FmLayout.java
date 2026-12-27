package com.muoniumplayer.core.screens.ncm.panels;

/** Logical units, relative to the inside of the FM card. */
record FmLayout(double height, double cover, double recordEdge, double gap) {
    static FmLayout measure(double width, double height) {
        double card = Math.max(112, Math.min(196, Math.min(height * .46, width * .31 + 29)));
        double space = width - 52; // two page margins and two card insets
        double gap = Math.min(26, Math.max(10, width * .036));
        double art = Math.max(0, Math.min(card - 28, space - gap - 168));
        double edge = Math.min(art * .38, Math.max(0, space - art - gap - 168));
        if (edge < 8) edge = 0;
        return new FmLayout(card, art, edge, gap);
    }

    double offset() {
        return cover + recordEdge + gap;
    }

    double titleY() {
        return height >= 148 ? height * .29 : 18 + (height - 112) * .32;
    }

    double dialY() {
        return height - 54;
    }

    double controlsY() {
        return height - 26;
    }
}

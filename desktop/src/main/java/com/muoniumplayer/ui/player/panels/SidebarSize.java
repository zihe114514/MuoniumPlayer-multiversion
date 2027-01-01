package com.muoniumplayer.ui.player.panels;

import com.muoniumplayer.settings.DesktopLayout;

/** A manual collapse survives a resize. An automatic collapse is reversible within the same size range. */
final class SidebarSize {
    static final double RAIL = 38;
    private boolean narrow;
    private boolean expandedHere;
    private double value;
    private long previous;

    double update(double width, double normal, long now) {
        if (width < 600) narrow = true;
        else if (width >= 628) {
            narrow = false;
            expandedHere = false;
        }
        double target = collapsed() ? RAIL : normal;
        if (value <= 0) value = target;
        double step = Math.max(0, Math.min(65, (now - previous) * 1e-6));
        previous = now;
        value += (target - value) * -Math.expm1(-step / 36.0);
        if (Math.abs(target - value) < .4) value = target;
        return Math.min(normal, value);
    }

    boolean collapsed() { return DesktopLayout.compact() || narrow && !expandedHere; }

    void toggle() {
        boolean open = collapsed();
        DesktopLayout.compact(!open && !narrow);
        expandedHere = open && narrow;
    }
}

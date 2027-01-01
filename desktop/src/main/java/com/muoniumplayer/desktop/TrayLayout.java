package com.muoniumplayer.desktop;

/** Logical pixels shared by drawing, mouse hit testing and keyboard navigation. */
final class TrayLayout {
    static final int WIDTH = 320, HEIGHT = 388;
    static final int SEEK_LEFT = 58, SEEK_RIGHT = 262, VOLUME_LEFT = 55, VOLUME_RIGHT = 256;
    enum Action {
        TRACK, SEEK, MODE, PREVIOUS, PLAY, NEXT, QUEUE, MUTE, VOLUME, SHOW, PIN, SETTINGS, EXIT
    }

    record Placement(int x, int y, int width, int height) {}

    static Placement place(int x, int y, int left, int top, int width, int height, float dpi) {
        float scale = Math.min(Math.max(1, dpi), Math.min((width - 12f) / WIDTH, (height - 12f) / HEIGHT));
        int w = Math.max(1, Math.round(WIDTH * scale)), h = Math.max(1, Math.round(HEIGHT * scale));
        int margin = Math.max(4, Math.round(8 * scale));
        int px = x - w + margin;
        int py = y - h - margin;
        if (py < top && y + h + margin <= top + height) py = y + margin;
        return new Placement(Math.max(left + 5, Math.min(px, left + width - w - 5)),
                Math.max(top + 5, Math.min(py, top + height - h - 5)), w, h);
    }

    static Action hit(float x, float y) {
        if (x < 8 || x >= WIDTH - 8 || y < 8 || y >= HEIGHT - 8) return null;
        if (y < 75) return Action.TRACK;
        if (y < 103) return x >= SEEK_LEFT - 6 && x <= SEEK_RIGHT + 6 ? Action.SEEK : null;
        if (y < 158) {
            if (Math.abs(x - 160) <= 25) return Action.PLAY;
            if (Math.abs(x - 96) <= 23) return Action.PREVIOUS;
            if (Math.abs(x - 224) <= 23) return Action.NEXT;
            if (Math.abs(x - 36) <= 20) return Action.MODE;
            if (Math.abs(x - 284) <= 20) return Action.QUEUE;
        }
        if (y >= 161 && y < 198) return x < 51 ? Action.MUTE : x <= VOLUME_RIGHT + 9 ? Action.VOLUME : null;
        if (y >= 211 && y < 251) return Action.SHOW;
        if (y >= 251 && y < 291) return Action.PIN;
        if (y >= 291 && y < 331) return Action.SETTINGS;
        if (y >= 342) return Action.EXIT;
        return null;
    }

    static float fraction(float x, boolean volume) {
        int start = volume ? VOLUME_LEFT : SEEK_LEFT;
        int end = volume ? VOLUME_RIGHT : SEEK_RIGHT;
        return Math.max(0, Math.min(1, (x - start) / (end - start)));
    }
}

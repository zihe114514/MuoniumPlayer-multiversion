package com.muoniumplayer.desktop;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.types.RRect;

import static org.lwjgl.sdl.SDLVideo.*;

/** Geometry in framebuffer pixels. The operating system owns moving, snapping and resizing. */
final class WindowControls {
    enum Button { MINIMIZE, MAXIMIZE, CLOSE }
    private static final Button[] BUTTONS = Button.values();

    private int width, height;
    private float scale = 1, barHeight = 32, dragLeft, dragRight;
    private boolean maximized;
    private Button pressed;
    private final float[] hover = new float[BUTTONS.length];

    void resize(int width, int height, float displayScale, boolean maximized) {
        this.width = width;
        this.height = height;
        this.maximized = maximized;
        scale = Math.min(Math.min(2, Math.max(1, displayScale)), Math.max(1, width / 1050f));
    }

    void titleBar(double left, double right, double height) {
        barHeight = Math.max(28, (float)height);
        dragLeft = (float) left + 3;
        dragRight = Math.min((float) right - 3, width - reserved());
    }

    void overlay() {
        dragLeft = dragRight = 0;
    }

    int radius() { return maximized ? 0 : Math.round(14 * scale); }
    float buttonWidth() { return 46 * scale; }
    float reserved() { return BUTTONS.length * buttonWidth() + 16 * scale; }
    float centerX(Button button) { return width - (BUTTONS.length - .5f - button.ordinal()) * buttonWidth() - 6 * scale; }
    float centerY() { return barHeight * .5f; }

    Button at(float x, float y) {
        if (x < 0 || y < 0 || x >= width || y >= barHeight) return null;
        if (y > centerY() + 22 * scale || (!maximized && y < centerY() - 22 * scale)) return null;
        int slot = (int) Math.floor((x - centerX(Button.MINIMIZE)) / buttonWidth() + .5f);
        if (slot < 0) return null;
        return slot < BUTTONS.length ? BUTTONS[slot] : Button.CLOSE;
    }

    int hit(float x, float y) {
        if (width <= 0 || height <= 0 || x < 0 || y < 0 || x >= width || y >= height)
            return SDL_HITTEST_NORMAL;
        if (!maximized) {
            float edge = 5 * scale;
            boolean left = x < edge, right = x >= width - edge;
            boolean top = y < edge, bottom = y >= height - edge;
            int corner = radius();
            if (y < corner && x < corner) return SDL_HITTEST_RESIZE_TOPLEFT;
            if (y < corner && x >= width - corner) return SDL_HITTEST_RESIZE_TOPRIGHT;
            if (y >= height - corner && x < corner) return SDL_HITTEST_RESIZE_BOTTOMLEFT;
            if (y >= height - corner && x >= width - corner) return SDL_HITTEST_RESIZE_BOTTOMRIGHT;
            if (left) return SDL_HITTEST_RESIZE_LEFT;
            if (right) return SDL_HITTEST_RESIZE_RIGHT;
            if (top) return SDL_HITTEST_RESIZE_TOP;
            if (bottom) return SDL_HITTEST_RESIZE_BOTTOM;
        }
        if (y >= barHeight || at(x, y) != null) return SDL_HITTEST_NORMAL;
        return (y < 10 * scale || x >= dragLeft && x < dragRight) ? SDL_HITTEST_DRAGGABLE : SDL_HITTEST_NORMAL;
    }

    boolean press(float x, float y) {
        pressed = at(x, y);
        return pressed != null;
    }

    void cancel() { pressed = null; }
    boolean captured() { return pressed != null; }
    Button release(float x, float y) {
        Button button = pressed;
        pressed = null;
        return button == at(x, y) ? button : null;
    }

    void paint(Canvas canvas, float mouseX, float mouseY, boolean focused, boolean light) {
        Button hot = at(mouseX, mouseY);
        float unit = Math.min(scale, barHeight / 27);
        float y = centerY();
        int ink = light ? 0x191c22 : 0xfaf9fd;
        try (var paint = new Paint().setAntiAlias(true)) {
            float divider = width - reserved();
            canvas.drawLine(divider, y - 9 * unit, divider, y + 9 * unit,
                    paint.setStrokeWidth(unit).setColor(0x36000000 | ink));
            for (Button button : BUTTONS) {
                int index = button.ordinal();
                hover[index] += ((button == hot ? 1 : 0) - hover[index]) * .4f;
                float h = hover[index], x = centerX(button);
                boolean held = button == pressed && button == hot;
                if (h > .005f) {
                    int fill = button == Button.CLOSE ? 0x00c42b1c | (int) (h * (held ? 192 : 250)) << 24
                            : ink | (int) (h * (held ? 25 : 42)) << 24;
                    float half = Math.min(19 * unit, y - 1);
                    canvas.drawRRect(RRect.makeXYWH(x - 20 * unit, y - half, 40 * unit, 2 * half, 7 * unit),
                            paint.setMode(PaintMode.FILL).setColor(fill));
                }
                int color = h > .3f && button == Button.CLOSE ? 0xffffffff
                        : ink | (focused || h > .1f ? 0xf0000000 : 0xd6000000);
                paint.setColor(color).setStrokeWidth(Math.max(1, 1.3f * unit)).setMode(PaintMode.STROKE);
                float s = (held ? 4.5f : 5.0f) * unit;
                switch (button) {
                    case MINIMIZE -> canvas.drawLine(x - s, y, x + s, y, paint);
                    case MAXIMIZE -> {
                        if (maximized) {
                            canvas.drawRRect(RRect.makeXYWH(x - s, y - s * .55f, 1.55f * s, 1.55f * s, unit), paint);
                            canvas.drawLine(x - s * .55f, y - s, x + s, y - s, paint);
                            canvas.drawLine(x + s, y - s, x + s, y + s * .55f, paint);
                        } else canvas.drawRRect(RRect.makeXYWH(x - s, y - s, 2 * s, 2 * s, unit), paint);
                    }
                    case CLOSE -> {
                        canvas.drawLine(x - s, y - s, x + s, y + s, paint);
                        canvas.drawLine(x - s, y + s, x + s, y - s, paint);
                    }
                }
            }
        }
    }
}

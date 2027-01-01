package com.muoniumplayer.platform.input;

import static org.lwjgl.sdl.SDLMouse.*;

/** The UI expects left/right/middle 0/1/2, wheel units of 120, and a bottom origin. */
public final class Mouse {
    private static int held;
    private static double wheel;
    private Mouse() {}

    public static int button(int nativeButton) {
        return switch (nativeButton) {
            case SDL_BUTTON_LEFT -> 0;
            case SDL_BUTTON_RIGHT -> 1;
            case SDL_BUTTON_MIDDLE -> 2;
            case SDL_BUTTON_X1 -> 3;
            case SDL_BUTTON_X2 -> 4;
            default -> -1;
        };
    }
    public static void setPressed(int index, boolean pressed) {
        if (index < 0 || index > 4) return;
        if (pressed) held |= 1 << index;
        else held &= ~(1 << index);
    }
    public static void reset() { held = 0; wheel = 0; }
    public static boolean isButtonDown(int index) {
        return index >= 0 && index <= 4 && (held & (1 << index)) != 0;
    }
    public static int getX() { return Display.window().mouseX(); }
    public static int getY() { return Display.window().mouseY(); }
    public static void scroll(double notches) { if (Double.isFinite(notches)) wheel += notches * 120; }
    public static int getDWheel() {
        int result = (int) wheel;
        wheel -= result;
        return result;
    }
}

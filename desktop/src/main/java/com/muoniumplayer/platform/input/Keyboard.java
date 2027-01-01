package com.muoniumplayer.platform.input;

import org.lwjgl.sdl.SDLScancode;
import java.util.Arrays;

/** Translate SDL physical keys to the player control protocol. Text comes from SDL_TEXT_INPUT. */
public final class Keyboard {
    private Keyboard() {}
    public static final int KEY_ESCAPE = 0x01;
    public static final int KEY_BACK = 0x0E;
    public static final int KEY_TAB = 0x0F;
    public static final int KEY_Y = 0x15;
    public static final int KEY_RETURN = 0x1C;
    public static final int KEY_LCONTROL = 0x1D;
    public static final int KEY_A = 0x1E;
    public static final int KEY_F = 0x21;
    public static final int KEY_G = 0x22;
    public static final int KEY_LSHIFT = 0x2A;
    public static final int KEY_Z = 0x2C;
    public static final int KEY_X = 0x2D;
    public static final int KEY_C = 0x2E;
    public static final int KEY_V = 0x2F;
    public static final int KEY_RSHIFT = 0x36;
    public static final int KEY_SPACE = 0x39;
    public static final int KEY_NUMPADENTER = 0x9C;
    public static final int KEY_RCONTROL = 0x9D;
    public static final int KEY_HOME = 0xC7;
    public static final int KEY_UP = 0xC8;
    public static final int KEY_PRIOR = 0xC9;
    public static final int KEY_LEFT = 0xCB;
    public static final int KEY_RIGHT = 0xCD;
    public static final int KEY_END = 0xCF;
    public static final int KEY_DOWN = 0xD0;
    public static final int KEY_NEXT = 0xD1;
    public static final int KEY_DELETE = 0xD3;
    public static final int KEY_LMENU = 0x38;
    public static final int KEY_RMENU = 0xB8;

    private static final boolean[] pressed = new boolean[256];
    private static boolean repeat;

    public static int keyCode(int scan) {
        return switch (scan) {
            case SDLScancode.SDL_SCANCODE_ESCAPE -> KEY_ESCAPE;
            case SDLScancode.SDL_SCANCODE_BACKSPACE -> KEY_BACK;
            case SDLScancode.SDL_SCANCODE_TAB -> KEY_TAB;
            case SDLScancode.SDL_SCANCODE_Y -> KEY_Y;
            case SDLScancode.SDL_SCANCODE_RETURN -> KEY_RETURN;
            case SDLScancode.SDL_SCANCODE_LCTRL -> KEY_LCONTROL;
            case SDLScancode.SDL_SCANCODE_A -> KEY_A;
            case SDLScancode.SDL_SCANCODE_F -> KEY_F;
            case SDLScancode.SDL_SCANCODE_G -> KEY_G;
            case SDLScancode.SDL_SCANCODE_LSHIFT -> KEY_LSHIFT;
            case SDLScancode.SDL_SCANCODE_Z -> KEY_Z;
            case SDLScancode.SDL_SCANCODE_X -> KEY_X;
            case SDLScancode.SDL_SCANCODE_C -> KEY_C;
            case SDLScancode.SDL_SCANCODE_V -> KEY_V;
            case SDLScancode.SDL_SCANCODE_RSHIFT -> KEY_RSHIFT;
            case SDLScancode.SDL_SCANCODE_SPACE -> KEY_SPACE;
            case SDLScancode.SDL_SCANCODE_KP_ENTER -> KEY_NUMPADENTER;
            case SDLScancode.SDL_SCANCODE_RCTRL -> KEY_RCONTROL;
            case SDLScancode.SDL_SCANCODE_HOME -> KEY_HOME;
            case SDLScancode.SDL_SCANCODE_UP -> KEY_UP;
            case SDLScancode.SDL_SCANCODE_PAGEUP -> KEY_PRIOR;
            case SDLScancode.SDL_SCANCODE_LEFT -> KEY_LEFT;
            case SDLScancode.SDL_SCANCODE_RIGHT -> KEY_RIGHT;
            case SDLScancode.SDL_SCANCODE_END -> KEY_END;
            case SDLScancode.SDL_SCANCODE_DOWN -> KEY_DOWN;
            case SDLScancode.SDL_SCANCODE_PAGEDOWN -> KEY_NEXT;
            case SDLScancode.SDL_SCANCODE_DELETE -> KEY_DELETE;
            case SDLScancode.SDL_SCANCODE_LALT -> KEY_LMENU;
            case SDLScancode.SDL_SCANCODE_RALT -> KEY_RMENU;
            default -> 0;
        };
    }

    public static void enableRepeatEvents(boolean enabled) { repeat = enabled; }
    public static boolean repeatEnabled() { return repeat; }
    public static void setPressed(int key, boolean value) {
        if (key > 0 && key < pressed.length) pressed[key] = value;
    }
    public static void releaseAll() { Arrays.fill(pressed, false); }
    public static boolean isKeyDown(int key) { return key > 0 && key < pressed.length && pressed[key]; }
}

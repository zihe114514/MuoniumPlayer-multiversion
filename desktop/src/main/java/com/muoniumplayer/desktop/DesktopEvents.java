package com.muoniumplayer.desktop;

import com.muoniumplayer.platform.input.Keyboard;
import com.muoniumplayer.platform.input.Mouse;
import com.muoniumplayer.platform.input.TextInputFocus;
import com.muoniumplayer.ui.player.PlayerScreen;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.system.MemoryStack;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeyboard.*;
import static org.lwjgl.sdl.SDLMouse.SDL_MOUSEWHEEL_FLIPPED;

/** SDL reports pointer coordinates in window units, while the shared player consumes framebuffer units. */
final class DesktopEvents implements AutoCloseable {
    private final DesktopWindow window;
    private final DesktopApplication app;
    private final List<Path> files = new ArrayList<>();
    private int textX, textY, textHeight;

    DesktopEvents(DesktopWindow window, DesktopApplication app) {
        this.window = window;
        this.app = app;
        DesktopWindow.require(SDL_StartTextInput(window.handle()));
    }

    void poll(SDL_Event event) throws IOException {
        while (app.running() && SDL_PollEvent(event)) dispatch(event);
        app.pumpDesktop();
    }

    void dispatch(SDL_Event event) throws IOException {
        if (app.popup() != null && app.popup().dispatch(event)) return;
        switch (event.type()) {
            case SDL_EVENT_QUIT -> app.requestClose();
            case SDL_EVENT_WINDOW_CLOSE_REQUESTED -> hidePlayer();
            case SDL_EVENT_WINDOW_RESIZED, SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED -> window.refresh();
            case SDL_EVENT_WINDOW_FOCUS_LOST -> clearInput();
            case SDL_EVENT_WINDOW_MOUSE_LEAVE -> window.motion(-1, -1);
            case SDL_EVENT_MOUSE_MOTION -> window.motion(event.motion().x(), event.motion().y());
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                var data = event.button();
                int button = Mouse.button(data.button());
                if (button < 0) return;
                window.motion(data.x(), data.y());
                boolean down = event.type() == SDL_EVENT_MOUSE_BUTTON_DOWN;
                var controls = window.controls();
                if (button == 0 && down && controls.press(window.mouseX(), window.topY())) return;
                if (button == 0 && !down && controls.captured()) {
                    var command = controls.release(window.mouseX(), window.topY());
                    if (command != null) switch (command) {
                        case MINIMIZE -> window.minimize();
                        case MAXIMIZE -> window.toggleMaximize();
                        case CLOSE -> hidePlayer();
                    }
                    return;
                }
                if (button != 0 && controls.at(window.mouseX(), window.topY()) != null
                        && (down || !Mouse.isButtonDown(button))) return;
                Mouse.setPressed(button, down);
                app.screen().button(window.mouseX(), window.topY(), button, down);
            }
            case SDL_EVENT_MOUSE_WHEEL -> {
                var wheel = event.wheel();
                Mouse.scroll(wheel.direction() == SDL_MOUSEWHEEL_FLIPPED ? -wheel.y() : wheel.y());
            }
            case SDL_EVENT_KEY_DOWN, SDL_EVENT_KEY_UP -> {
                var key = event.key();
                if (key.scancode() == org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_Q
                        && (key.mod() & org.lwjgl.sdl.SDLKeycode.SDL_KMOD_CTRL) != 0) {
                    if (event.type() == SDL_EVENT_KEY_DOWN && !key.repeat()) app.requestClose();
                    return;
                }
                if (key.scancode() == org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_B
                        && (key.mod() & org.lwjgl.sdl.SDLKeycode.SDL_KMOD_CTRL) != 0
                        && app.screen() instanceof PlayerScreen player && !player.isModalOverlayActive()
                        && player.musicLyricsPanel == null && player.getPlaylistsPanel() != null) {
                    if (event.type() == SDL_EVENT_KEY_DOWN && !key.repeat()) player.getPlaylistsPanel().toggleCompact();
                    return;
                }
                int code = Keyboard.keyCode(key.scancode());
                boolean down = event.type() == SDL_EVENT_KEY_DOWN;
                Keyboard.setPressed(code, down);
                if (down && code != 0 && (!key.repeat() || Keyboard.repeatEnabled()))
                    app.screen().key('\0', code);
            }
            case SDL_EVENT_TEXT_INPUT -> {
                String text = event.text().textString();
                var source = app.screen();
                for (int i = 0; i < text.length() && app.screen() == source; i++) {
                    char ch = text.charAt(i);
                    if (!Character.isISOControl(ch)) source.key(ch, 0);
                }
            }
            case SDL_EVENT_DROP_BEGIN -> files.clear();
            case SDL_EVENT_DROP_FILE -> {
                String name = event.drop().dataString();
                if (name != null && !name.isBlank()) files.add(Path.of(name));
            }
            case SDL_EVENT_DROP_COMPLETE -> {
                if (!files.isEmpty() && app.screen() instanceof PlayerScreen player)
                    player.onFilesDrop(List.copyOf(files));
                files.clear();
            }
        }
    }

    void caret(TextInputFocus.Caret caret) {
        if (caret == null) {
            textHeight = 0;
            return;
        }
        int x = window.logicalX(caret.x());
        int y = window.logicalY(caret.top());
        int height = Math.max(1, window.logicalY(caret.bottom()) - y);
        if (x == textX && y == textY && height == textHeight) return;
        try (var stack = MemoryStack.stackPush()) {
            var bounds = SDL_Rect.malloc(1, stack).x(x).y(y).w(1).h(height);
            DesktopWindow.require(SDL_SetTextInputArea(window.handle(), bounds, 0));
            textX = x;
            textY = y;
            textHeight = height;
        }
    }

    private void hidePlayer() throws IOException {
        clearInput();
        if (com.muoniumplayer.settings.DesktopLayout.closeToTray()) app.minimizeToTray();
        else app.requestClose();
    }

    private void clearInput() throws IOException {
        com.muoniumplayer.ui.ScreenInput.focusLost();
        window.controls().cancel();
        Keyboard.releaseAll();
        for (int i = 0; i <= 4 && app.running(); ++i) {
            if (!Mouse.isButtonDown(i)) continue;
            Mouse.setPressed(i, false);
            app.screen().button(window.mouseX(), window.topY(), i, false);
        }
        Mouse.reset();
        TextInputFocus.noteReleased();
        textHeight = 0;
    }

    @Override public void close() {
        DesktopWindow.require(SDL_StopTextInput(window.handle()));
    }
}

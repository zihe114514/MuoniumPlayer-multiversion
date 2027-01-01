package com.muoniumplayer.desktop;

import com.muoniumplayer.app.DesktopVersion;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.impl.*;
import com.muoniumplayer.api.interfaces.render.*;
import com.muoniumplayer.automix.ui.AutomixTransitionAnimation;
import com.muoniumplayer.platform.input.Display;
import com.muoniumplayer.platform.input.Keyboard;
import com.muoniumplayer.platform.input.Mouse;
import com.muoniumplayer.platform.window.GuiScreen;
import com.muoniumplayer.app.PlayerServices;
import com.muoniumplayer.app.DesktopTasks;
import com.muoniumplayer.platform.input.TextInputFocus;
import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.player.ExternalPlayback;
import com.muoniumplayer.render.animation.Interpolations;
import com.muoniumplayer.render.rendersystem.RenderSystem;
import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.settings.PlayerPreferences;
import com.muoniumplayer.util.KeyboardUtils;
import com.muoniumplayer.host.PlayerControls;
import com.muoniumplayer.host.PlayerWindow;
import com.muoniumplayer.host.WindowDiagnostics;

import java.util.ArrayDeque;
import java.util.Objects;

/** Owns a single player session. The window thread owns the screen stack and the render loop. */
public final class DesktopApplication extends OpenAPI implements
        PlayerControls<ExtensionScreen>, WindowDiagnostics, AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private final DesktopWindow window;
    private final ArrayDeque<GuiScreen> screens = new ArrayDeque<>();
    private final GLStateManager paint = new DesktopPaint();
    private final FontUtil fonts = new FontUtilImpl();
    private final RenderUtil shapes = new RenderUtilImpl();
    private final ShaderUtil shaders = new ShaderUtilImpl();
    private long sampleTime = System.nanoTime();
    private int samples, fps = -1;
    private WindowsTray tray;
    private TrayPopup popup;
    private long nextTooltip;
    private boolean closing;
    private boolean started;

    DesktopApplication(DesktopWindow window) {
        this.window = Objects.requireNonNull(window);
    }

    void start(boolean useTray) {
        if (OpenAPI.getInstance() != null) throw new IllegalStateException("Host already installed");
        Display.attach(window, window.hwnd());
        OpenAPI.setInstance(this);
        started = true;
        if (useTray) {
            try {
                tray = new WindowsTray(window.hwnd(), java.nio.file.Path.of("").toAbsolutePath());
            } catch (RuntimeException | LinkageError unavailable) {
                System.err.println("[Desktop] Tray unavailable, using the taskbar: " + unavailable);
            }
        }
        PlayerServices.start();
        openPlayerEntry();
    }

    public static DesktopApplication instance() {
        if (getInstance() instanceof DesktopApplication app) return app;
        throw new IllegalStateException("Desktop player has no active session");
    }

    @Override public void openPlayerEntry() { push(PlayerScreen.getInstance()); }

    public GuiScreen screen() { return screens.peek(); }
    public int frameRate() { return fps; }
    boolean running() { return !closing && !screens.isEmpty(); }

    public void push(GuiScreen next) {
        Objects.requireNonNull(next);
        if (!isClientThread()) throw new IllegalStateException("Screen change off the window thread");
        if (closing || next == screen()) return;
        if (screen() != null) screen().leave();
        if (screens.contains(next)) {
            while (screen() != next) screens.pop();
        } else {
            screens.push(next);
        }
        next.enter();
    }

    public void back(GuiScreen source) {
        if (source == screen()) pop();
    }

    public void pop() {
        if (!isClientThread()) throw new IllegalStateException("Screen change off the window thread");
        if (closing || screens.isEmpty()) return;
        screens.pop().leave();
        if (screens.isEmpty()) closing = true;
        else screen().enter();
    }


    @Override public void displayScreen(ExtensionScreen screen) {
        if (screen == null) pop();
        else push(screen);
    }

    WindowsTray tray() { return tray; }
    TrayPopup popup() { return popup; }

    void minimizeToTray() {
        if (popup != null) popup.hide();
        if (tray != null && tray.install() && window.hideToTray()) return;
        window.minimize();
    }

    void pumpDesktop() {
        if (tray == null || !running()) return;
        var request = tray.take();
        long now = System.nanoTime();
        try {
            if (request != null) switch (request.signal()) {
                case SHOW -> {
                    if (popup != null) popup.hide();
                    window.activate();
                }
                case MENU -> {
                    if (popup == null) popup = new TrayPopup(this, window);
                    popup.show(request.x(), request.y());
                }
                case PLAY_PAUSE -> CloudMusic.togglePlayPause();
                case EXIT -> requestClose();
                case TASKBAR_RESTART -> tray.reattach();
            }
            if (now >= nextTooltip) {
                nextTooltip = now + 2_000_000_000L;
                if (!tray.installed() && !tray.install() && window.inTray()) window.activate();
                var song = CloudMusic.currentlyPlaying;
                tray.update(song == null ? "MuoniumPlayer" : song.getName() + " · " + song.getArtistsName());
            }
            if (popup != null && popup.visible()) popup.paint(now);
        } catch (java.io.IOException | RuntimeException | LinkageError failure) {
            System.err.println("[Desktop] Tray control failed: " + failure);
            if (popup != null) { popup.close(); popup = null; }
            window.activate();
        }
    }

    void tick() {
        DesktopTasks.tick();
        ExternalPlayback.onClientTick();
        if (running() && !window.suspended()) screen().updateScreen();
    }

    TextInputFocus.Caret draw(float fraction) {
        window.zoom(PlayerPreferences.getPlayerScale());
        RenderSystem.refreshResolution();
        Interpolations.calcFrameDelta();
        TextInputFocus.beginFrame();
        TextInputFocus.Caret caret;
        try {
            screen().drawScreen(window.mouseX(), window.pixelHeight() - 1 - window.mouseY(), fraction);
            if (!(screen() instanceof PlayerScreen player) || player.musicLyricsPanel != null
                    || player.isModalOverlayActive()) window.controls().overlay();
            if (screen() instanceof PlayerScreen && AutomixTransitionAnimation.hasStandaloneOverlay())
                AutomixTransitionAnimation.render();
        } finally {
            caret = TextInputFocus.endFrame();
        }
        ++samples;
        long now = System.nanoTime();
        if (now - sampleTime >= 1_000_000_000L) {
            fps = Math.round(samples * 1_000_000_000f / (now - sampleTime));
            sampleTime = now;
            samples = 0;
        }
        return caret;
    }

    @Override public void close() {
        closing = true;
        if (!started) return;
        started = false;
        try {
            try {
                if (popup != null) popup.close();
            } finally {
                if (tray != null) tray.close();
            }
            if (screen() != null) screen().leave();
            screens.clear();
        } finally {
            try {
                CloudMusic.shutdownPlayback();
            } finally {
                Keyboard.releaseAll();
                Mouse.reset();
                Display.detach();
                OpenAPI.setInstance(null);
            }
        }
    }

    @Override public String clientVersion() { return DesktopVersion.VERSION + " / Desktop"; }
    @Override public boolean isClientThread() { return Thread.currentThread() == owner; }
    @Override public PlayerWindow.Borderless playerWindow() { return window; }
    @Override public PlayerControls<ExtensionScreen> playerControls() { return this; }
    @Override public void resizeProbeWindow(int width, int height) { window.resize(width, height); }
    void requestClose() { closing = true; }
    @Override public void closeProbeWindow() { requestClose(); }
    @Override public void printMessage(String message) { System.out.println(message); }
    @Override public GLStateManager getGLStateManager() { return paint; }
    @Override public ShaderUtil getShaderUtil() { return shaders; }
    @Override public FontUtil getFontUtil() { return fonts; }
    @Override public RenderUtil getRenderUtil() { return shapes; }
    @Override public boolean buttonDown(int button) { return Mouse.isButtonDown(button); }
    @Override public int consumeWheel() { return Mouse.getDWheel(); }
    @Override public void repeatEvents(boolean enabled) { Keyboard.enableRepeatEvents(enabled); }
    @Override public int escapeKey() { return Keyboard.KEY_ESCAPE; }
    @Override public int spaceKey() { return Keyboard.KEY_SPACE; }
    @Override public boolean isFindShortcut(int key) { return KeyboardUtils.isKeyComboCtrl(key, Keyboard.KEY_F); }
}

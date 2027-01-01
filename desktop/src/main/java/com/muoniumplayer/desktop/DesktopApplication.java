package com.muoniumplayer.desktop;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.features.ExtensionModule;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.features.ExtensionWidget;
import com.muoniumplayer.api.impl.*;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.*;
import com.muoniumplayer.automix.ui.AutomixTransitionAnimation;
import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.input.TextInputFocus;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.ncm.music.FocusVolumeDucker;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
import com.muoniumplayer.core.update.GameRestart;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.host.PlayerControls;
import com.muoniumplayer.host.PlayerWindow;
import com.muoniumplayer.host.WindowDiagnostics;
import com.muoniumplayer.render.skija.HudRenderDemand;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/** Owns a single player session. The screen tree and audio services live in the shared extension. */
public final class DesktopApplication extends OpenAPI implements HudRenderDemand.Hooks,
        PlayerControls<ExtensionScreen>, WindowDiagnostics, AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private final DesktopWindow window;
    private final ArrayDeque<GuiScreen> screens = new ArrayDeque<>();
    private final CopyOnWriteArrayList<EventHandler> handlers = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<ExtensionModule> modules = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<ExtensionWidget> widgets = new CopyOnWriteArrayList<>();
    private final List<EventHandler> handlerView = Collections.unmodifiableList(handlers);
    private final List<ExtensionModule> moduleView = Collections.unmodifiableList(modules);
    private final List<ExtensionWidget> widgetView = Collections.unmodifiableList(widgets);
    private final GLStateManager paint = new DesktopPaint();
    private final ValueManager values = new ValueManagerImpl();
    private final FontUtil fonts = new FontUtilImpl();
    private final RenderUtil shapes = new RenderUtilImpl();
    private final ShaderUtil shaders = new ShaderUtilImpl();
    private long sampleTime = System.nanoTime();
    private int samples, fps = -1;
    private boolean closing;
    private boolean started;

    DesktopApplication(DesktopWindow window) {
        this.window = Objects.requireNonNull(window);
    }

    void start() {
        if (OpenAPI.getInstance() != null) throw new IllegalStateException("Host already installed");
        Display.attach(window, window.hwnd());
        OpenAPI.setInstance(this);
        GameRestart.disableForLiveSession();
        started = true;
        MuoniumPlayerExtension.getInstance().init(this);
        openPlayerEntry();
    }

    public static DesktopApplication instance() {
        if (getInstance() instanceof DesktopApplication app) return app;
        throw new IllegalStateException("Desktop player has no active session");
    }

    @Override public void openPlayerEntry() { push(NCMScreen.getInstance()); }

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

    public void announcements() { push(new DesktopNotices()); }

    @Override public void displayScreen(ExtensionScreen screen) {
        if (screen == null) pop();
        else push(screen);
    }

    void tick() {
        for (var handler : handlers) handler.onLoop();
        for (var module : modules) {
            var handler = module.getEventHandler();
            if (handler != null) handler.onLoop();
            if (module.isEnabled()) module.onTick();
        }
        ExternalPlayback.onClientTick();
        FocusVolumeDucker.onClientTick(window.focused());
        if (running()) screen().updateScreen();
    }

    TextInputFocus.Caret draw(float fraction) {
        window.zoom(NCMPlayerConfig.getPlayerScale());
        RenderSystem.refreshResolution();
        Interpolations.calcFrameDelta();
        TextInputFocus.beginFrame();
        TextInputFocus.Caret caret;
        try {
            screen().drawScreen(window.mouseX(), window.pixelHeight() - 1 - window.mouseY(), fraction);
            if (!(screen() instanceof NCMScreen player) || player.musicLyricsPanel != null
                    || player.isModalOverlayActive()) window.controls().overlay();
            if (running() && (DownloadDynamicIsland.isDownloadActive()
                    || screen() instanceof NCMScreen && DownloadDynamicIsland.needsScreenOverlay())) {
                DownloadDynamicIsland.render();
            }
            if (screen() instanceof NCMScreen && AutomixTransitionAnimation.hasStandaloneOverlay())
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
            if (screen() != null) screen().leave();
            screens.clear();
        } finally {
            try {
                CloudMusic.shutdownPlayback();
                MuoniumPlayerExtension.getInstance().unload();
            } finally {
                Keyboard.releaseAll();
                Mouse.reset();
                Display.detach();
                OpenAPI.setInstance(null);
            }
        }
    }

    @Override public String clientVersion() { return MuoniumPlayerExtension.VERSION + " / Desktop"; }
    @Override public boolean isClientThread() { return Thread.currentThread() == owner; }
    @Override public PlayerWindow playerWindow() { return window; }
    @Override public PlayerControls<ExtensionScreen> playerControls() { return this; }
    @Override public void resizeProbeWindow(int width, int height) { window.resize(width, height); }
    void requestClose() { closing = true; }
    @Override public void closeProbeWindow() { requestClose(); }
    @Override public void printMessage(String message) { System.out.println(message); }
    @Override public void registerEvent(EventHandler handler) { handlers.addIfAbsent(handler); }
    @Override public void unregisterEvent(EventHandler handler) { handlers.remove(handler); }
    @Override public void registerFeature(Object feature) {
        if (feature instanceof ExtensionModule module) modules.addIfAbsent(module);
        else if (feature instanceof ExtensionWidget widget) widgets.addIfAbsent(widget);
    }
    @Override public List<EventHandler> getEventHandlers() { return handlerView; }
    @Override public List<ExtensionModule> getModules() { return moduleView; }
    @Override public List<ExtensionWidget> getWidgets() { return widgetView; }
    @Override public ValueManager getValueManager() { return values; }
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
    @Override public void openAnnouncements(ExtensionScreen parent) {
        if (parent == screen()) announcements();
    }
}

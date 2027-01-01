package com.muoniumplayer.api.impl;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.render.skija.HudRenderDemand;
import com.muoniumplayer.api.features.ExtensionModule;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.features.ExtensionWidget;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.compat.mc.HostGuiScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class OpenAPIImpl extends OpenAPI implements HudRenderDemand.Hooks {

    @Override public com.muoniumplayer.host.PlayerWindow playerWindow() {
        return com.muoniumplayer.compat.mc.GameWindow.INSTANCE;
    }
    @Override public com.muoniumplayer.host.PlayerControls<ExtensionScreen> playerControls() {
        return com.muoniumplayer.compat.mc.GamePlayerControls.INSTANCE;
    }
    @Override public String clientVersion() {
        return com.muoniumplayer.MuoniumPlayerClient.MOD_VERSION + " / MC "
                + com.muoniumplayer.MuoniumPlayerClient.MC_VERSION;
    }

    @Override public boolean isClientThread() {
        return com.muoniumplayer.core.MuoniumPlayerExtension.isCallingFromMainThread();
    }

    private final List<EventHandler> eventHandlers = new CopyOnWriteArrayList<>();
    private final List<ExtensionModule> modules = new CopyOnWriteArrayList<>();
    private final List<ExtensionWidget> widgets = new CopyOnWriteArrayList<>();

    private final List<EventHandler> handlerView = Collections.unmodifiableList(eventHandlers);
    private final List<ExtensionModule> moduleView = Collections.unmodifiableList(modules);
    private final List<ExtensionWidget> widgetView = Collections.unmodifiableList(widgets);

    private final GLStateManager glStateManager = new GLStateManagerImpl();
    private final ValueManager valueManager = new ValueManagerImpl();
    private final FontUtil fontUtil = new FontUtilImpl();
    private final ShaderUtil shaderUtil = new ShaderUtilImpl();
    private final RenderUtil renderUtil = new RenderUtilImpl();

    @Override
    public void registerEvent(EventHandler handler) {
        if (!eventHandlers.contains(handler)) {
            eventHandlers.add(handler);
        }
    }

    @Override
    public void unregisterEvent(EventHandler handler) {
        eventHandlers.remove(handler);
    }

    @Override
    public void registerFeature(Object feature) {
        if (feature instanceof ExtensionModule) {
            modules.add((ExtensionModule) feature);
        } else if (feature instanceof ExtensionWidget) {
            widgets.add((ExtensionWidget) feature);
        }
    }

    @Override
    public void displayScreen(ExtensionScreen screen) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null) return;
        GuiScreen current = HostGuiScreen.unwrap(mc.currentScreen);
        boolean leavingMusicUi = screen == null
                && (current instanceof com.muoniumplayer.core.screens.ncm.NCMScreen
                || current instanceof com.muoniumplayer.core.screens.ncm.IslandSearchOverlay
                || current instanceof com.muoniumplayer.core.screens.ncm.MusicCardOverlay);
        mc.displayGuiScreen(HostGuiScreen.wrap(screen));
        if (leavingMusicUi && mc.currentScreen == null) {
            com.muoniumplayer.core.utils.IMBlockerCompat.restoreGameIMEState();
        }
    }

    @Override
    public void printMessage(String message) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.ingameGUI != null && mc.ingameGUI.getChatGUI() != null && message != null) {
            mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(message));
        }
    }

    @Override
    public ValueManager getValueManager() {
        return valueManager;
    }

    @Override
    public GLStateManager getGLStateManager() {
        return glStateManager;
    }

    @Override
    public ShaderUtil getShaderUtil() {
        return shaderUtil;
    }

    @Override
    public FontUtil getFontUtil() {
        return fontUtil;
    }

    @Override
    public RenderUtil getRenderUtil() {
        return renderUtil;
    }

    @Override
    public List<EventHandler> getEventHandlers() {
        return handlerView;
    }

    @Override
    public List<ExtensionModule> getModules() {
        return moduleView;
    }

    @Override
    public List<ExtensionWidget> getWidgets() {
        return widgetView;
    }
}

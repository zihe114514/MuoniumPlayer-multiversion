package com.muoniumplayer.api.impl;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import com.muoniumplayer.compat.mc.GameOpenAPI;
import com.muoniumplayer.render.skija.HudRenderDemand;
import com.muoniumplayer.api.features.ExtensionModule;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.features.ExtensionWidget;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;

import java.util.Collections;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

public class OpenAPIImpl extends GameOpenAPI implements HudRenderDemand.Hooks {

    // 用 CopyOnWriteArrayList 而不是 ArrayList：
    // 实测 1.20.1 上首次 tick 会在遍历 eventHandlers 的过程中触发 RenderSystem 等类的静态初始化，
    // 而那些静态块里会调用 registerEvent()，于是在 Collections.unmodifiableList 视图上迭代时抛
    // ConcurrentModificationException（crash-2026-08-26_01.23.02，MuoniumPlayerMod:141）。
    // 1.8.9 只是碰巧类加载顺序不同没踩到，属同一个潜在缺陷。
    // COW 的迭代器是快照语义：本 tick 新注册的 handler 从下一 tick 开始参与，不改变任何既有行为。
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
        Minecraft mc = Minecraft.getInstance();
        Screen current = mc.screen;
        boolean leavingMusicUi = screen == null
                && (current instanceof com.muoniumplayer.core.screens.ncm.NCMScreen
                || current instanceof com.muoniumplayer.core.screens.ncm.IslandSearchOverlay
                || current instanceof com.muoniumplayer.core.screens.ncm.MusicCardOverlay);
        if (screen == null && current instanceof GuiScreen) {
            Screen returnScreen = ((GuiScreen) current).getReturnScreen();
            if (returnScreen != null) {
                ((GuiScreen) current).setReturnScreen(null);
                mc.setScreen(returnScreen);
                if (leavingMusicUi && mc.screen == null) {
                    com.muoniumplayer.core.utils.IMBlockerCompat.restoreGameIMEState();
                }
                return;
            }
        } else if (screen != null) {
            Screen returnScreen = current;
            if (current instanceof GuiScreen
                    && ((GuiScreen) current).getReturnScreen() != null) {
                returnScreen = ((GuiScreen) current).getReturnScreen();
            }
            if (returnScreen instanceof TitleScreen) {
                screen.setReturnScreen(returnScreen);
            }
        }
        mc.setScreen(screen);
        if (leavingMusicUi && mc.screen == null) {
            com.muoniumplayer.core.utils.IMBlockerCompat.restoreGameIMEState();
        }
    }

    @Override
    public void printMessage(String message) {
        // 1.8.9: mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(message))
        Minecraft.getInstance().gui.getChat().addMessage(Component.literal(message));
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

    // ---- Forge 事件处理器在 S4/S5 会使用以下访问器 ----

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

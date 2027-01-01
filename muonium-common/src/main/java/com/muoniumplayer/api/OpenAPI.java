package com.muoniumplayer.api;

import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.host.PlayerControls;
import com.muoniumplayer.core.rendering.ui.WidgetStyle;
import com.muoniumplayer.core.screens.ncm.PlayerWidgetStyle;
import com.muoniumplayer.host.PlayerWindow;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;

/** The active window installs its controls and shared drawing services before loading the player. */
public abstract class OpenAPI {

    private static OpenAPI instance;

    public static OpenAPI getInstance() {
        return instance;
    }

    public static void setInstance(OpenAPI api) {
        instance = api;
    }

    /** Keep the complete game model for offline tools that inspect it before a host is installed. */
    public static boolean hasGameUi() { return instance == null || gameControls() != null; }

    public static PlayerControls.Game<?> gameControls() {
        return instance != null && instance.playerControls() instanceof PlayerControls.Game<?> game ? game : null;
    }

    public abstract void registerEvent(EventHandler handler);

    public abstract PlayerWindow playerWindow();
    public abstract PlayerControls<ExtensionScreen> playerControls();
    public abstract boolean isClientThread();

    /** Human-readable, non-secret client identity for the room heartbeat. */
    public abstract String clientVersion();

    public WidgetStyle widgetStyle() { return PlayerWidgetStyle.INSTANCE; }

    /** 注销一个事件处理器。 */
    public abstract void unregisterEvent(EventHandler handler);

    /** 注册一个 feature（ExtensionModule 或 ExtensionWidget）。 */
    public abstract void registerFeature(Object feature);

    /** 打开/关闭一个 ExtensionScreen（null 表示关闭当前屏幕）。 */
    public abstract void displayScreen(ExtensionScreen screen);

    /** 向聊天栏打印一条带格式的消息。 */
    public abstract void printMessage(String message);

    public abstract ValueManager getValueManager();

    public abstract GLStateManager getGLStateManager();

    public abstract ShaderUtil getShaderUtil();

    public abstract FontUtil getFontUtil();

    public abstract RenderUtil getRenderUtil();
}

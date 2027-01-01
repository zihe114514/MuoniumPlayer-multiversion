package com.muoniumplayer.core.rendering;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.ApiHost;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 各组离屏测试独立接管宿主，避免先运行的无界面播放测试影响渲染初始化。 */
abstract class MusicCardRenderFixture {
    private static OpenAPI previous;

    @BeforeAll
    static void fonts() {
        assertTrue(SkijaNatives.ensureLoaded());
        previous = ApiHost.install(new com.muoniumplayer.compat.mc.GameOpenAPI() {
            public void registerEvent(EventHandler handler) { }
            public void unregisterEvent(EventHandler handler) { }
            public void registerFeature(Object feature) { }
            public void displayScreen(ExtensionScreen screen) { }
            public void printMessage(String message) { }
            public ValueManager getValueManager() { return new com.muoniumplayer.api.impl.ValueManagerImpl(); }
            public GLStateManager getGLStateManager() { return new com.muoniumplayer.api.impl.GLStateManagerImpl(); }
            public ShaderUtil getShaderUtil() { return null; }
            public FontUtil getFontUtil() { return null; }
            public RenderUtil getRenderUtil() { return null; }
        });
        FontManager.loadFonts();
    }

    @AfterAll
    static void restoreHost() {
        ApiHost.restore(previous);
        previous = null;
    }
}

package com.muoniumplayer.render.skija;

import com.muoniumplayer.api.impl.OpenAPIImpl;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.testsupport.ProjectPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HudRenderDemandTest {
    @Test void registrationViewsAreStableReadOnlyAndIterateTheOriginalSnapshot() {
        var api = new OpenAPIImpl();
        HudRenderDemand.Hooks hooks = api;
        var handlers = hooks.getEventHandlers();
        var first = new EventHandler() {};
        var second = new EventHandler() {};
        api.registerEvent(first);
        var pending = handlers.iterator();
        api.registerEvent(second);
        api.unregisterEvent(first);
        assertSame(handlers, hooks.getEventHandlers());
        assertSame(hooks.getModules(), hooks.getModules());
        assertSame(hooks.getWidgets(), hooks.getWidgets());
        assertSame(first, pending.next());
        assertFalse(pending.hasNext());
        assertEquals(List.of(second), handlers);
        assertThrows(UnsupportedOperationException.class, () -> handlers.add(first));
        api.unregisterEvent(second);
        assertTrue(handlers.isEmpty());
    }

    @Test void allHostsCheckVisibilityBeforeOpeningACachedHudAndRestoreTheDeferFlag() throws IOException {
        for (var lane : List.of("1.7.10-lwjgl3ify/client", "1.20.1 recode", "1.21.1", "1.21.10",
                "1.21.11 recode", "26.1.2", "26.2", "26.3", "26.4", "26.4.1")) {
            var root = ProjectPaths.repoRoot().resolve(lane).resolve("src/main/java/com/muoniumplayer");
            var client = Files.readString(root.resolve("MuoniumPlayerClient.java"));
            int start = client.indexOf("public void onHudRender()");
            int rejected = client.indexOf("hudDemand.suppress()", start);
            int decision = client.indexOf("hudDemand.prepare(api,", rejected);
            int draw = client.indexOf("SkijaHost.renderCachedHud(!noScreen, hudDemand.idle()", decision);
            int cleanup = client.indexOf("finally", draw);
            int release = client.indexOf("DownloadDynamicIsland.setHudOverlayDeferred(false)", cleanup);
            assertTrue(start > 0 && rejected > start && decision > rejected && draw > decision
                    && cleanup > draw && release > cleanup, lane);
            var registrations = Files.readString(root.resolve("api/impl/OpenAPIImpl.java"));
            assertTrue(registrations.contains("implements HudRenderDemand.Hooks"), lane);
            var bridge = Files.readString(root.resolve("compat/mc/WorldLyricsBridge.java"));
            assertTrue(bridge.contains("WorldLyricsRenderer.releaseWhenIdle()") ||
                    lane.equals("26.3") && bridge.contains("releaseIfActive()"), lane);
        }
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.panels.ControlsBar;
import com.muoniumplayer.core.screens.ncm.panels.DeferredPanel;
import com.muoniumplayer.core.screens.ncm.panels.HomePanel;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises production widget containment without starting Minecraft or native rendering. */
class PlayerUiRegressionTest {
    @Test
    void loadingPageCarriesItsOwnSelectionThroughHistoryReplacement() {
        var loading = new DeferredPanel("榜单", () -> null);
        NCMPanel result = new NCMPanel() { @Override public void onInit() {} };
        var gate = new NavigationRequestGate();
        var history = new PanelHistory<NCMPanel>(3);
        gate.runSidebarAction("nav:charts", () -> {
            loading.setNavigationKey(gate.beginMount());
            history.push(loading);
        });
        assertEquals("nav:charts", loading.getNavigationKey());
        loading.transferNavigationKey(result);
        history.replace(result);
        assertFalse(history.canBack());
        assertEquals("nav:charts", result.getNavigationKey());
        assertNull(gate.beginMount());
        new DeferredPanel("直达", () -> null).transferNavigationKey(result);
        assertEquals("nav:charts", result.getNavigationKey());
    }

    @Test
    void primaryActionChecksButtonAndAvailabilityAtClickTime() {
        AtomicInteger clicks = new AtomicInteger();
        boolean[] busy = {false}, disabled = {false};
        SPlayerButton button = SPlayerButton.icon("action", SPlayerButton.Variant.GHOST)
                .disabled(() -> disabled[0]).loading(() -> busy[0])
                .onPrimaryClick(clicks::incrementAndGet);
        assertFalse(button.onMouseClicked(1, 1, 1));
        busy[0] = true;
        assertFalse(button.onMouseClicked(1, 1, 0));
        busy[0] = false;
        disabled[0] = true;
        assertFalse(button.onMouseClicked(1, 1, 0));
        disabled[0] = false;
        assertTrue(button.onMouseClicked(1, 1, 0));
        assertEquals(1, clicks.get());
    }

    @Test
    void controlsStayAScreenSpaceRoot() {
        ControlsBar root = new ControlsBar();

        root.setBounds(310, 420, 740, 48);
        root.setAlpha(.5f);
        assertEquals(310, root.getX(), 1e-9, "host rect must reach the controls root unchanged");
        assertEquals(420, root.getY(), 1e-9);
        assertEquals(740, root.getWidth(), 1e-9);
        assertEquals(48, root.getHeight(), 1e-9);
        assertEquals(.5f, root.getAlpha(), 1e-6f);

        // A control centred inside the bar lands relative to the host rect, not rect + rect.
        Panel inner = new Panel();
        root.addChild(inner);
        inner.setBounds(20, 10, 100, 20);
        assertEquals(330, inner.getX(), 1e-9);
        assertEquals(430, inner.getY(), 1e-9);
    }

    @Test
    void controlsReceiveHostInputAndResize() throws Exception {
        ControlsBar root = new ControlsBar();
        Panel button = new Panel();
        AtomicInteger clicks = new AtomicInteger();
        AtomicInteger keys = new AtomicInteger();
        button.setOnClickCallback((x, y, mouse) -> { clicks.incrementAndGet(); return true; });
        button.setOnKeyTypedCallback((value, code) -> { keys.incrementAndGet(); return true; });
        root.addChild(button);
        field(AbstractWidget.class, "hovering").setBoolean(button, true);
        root.onMouseClickReceived(10, 10, 0);
        assertEquals(1, clicks.get(), "clicks must be forwarded to the controls root");
        assertTrue(root.onKeyTypedReceived('a', 30));
        assertEquals(1, keys.get());

        root.setBounds(70, 45, 510, 32);
        assertEquals(510, root.getWidth(), 1e-9, "resize must follow the host rect");
        assertEquals(32, root.getHeight(), 1e-9);
        assertEquals(70, root.getX(), 1e-9);
        assertEquals(45, root.getY(), 1e-9);
    }

    @Test
    void homeOwnsItsViewportAndStopsWhenClosed() throws Exception {
        HomePanel home = new HomePanel(Collections.emptyList(), "fixture");
        home.setBounds(210, 60, 650, 420);
        assertTrue(home.getChildren().isEmpty());
        assertEquals(650, home.getWidth());
        assertEquals(420, home.getHeight());
        assertEquals(210, home.getX());
        assertEquals(60, home.getY());
        home.onHostClosed();
        assertTrue(field(HomePanel.class, "hostClosed").getBoolean(home));
    }

    @Test
    void playerDoesNotMountDelegates() {
        assertTrue(new ControlsBar().getChildren().isEmpty());
        assertTrue(new HomePanel(Collections.emptyList(), "fixture").getChildren().isEmpty());
    }

    @Test
    void avatarInitialPreservesSupplementaryCharactersAndRejectsBrokenUnits() {
        assertEquals("\uD83D\uDE00", NcmSheet.initial(" \uD83D\uDE00 music"));
        assertEquals("\uD840\uDC00", NcmSheet.initial("\uD840\uDC00name"));
        assertEquals("中", NcmSheet.initial(" 中文"));
        assertEquals("A", NcmSheet.initial("alice"));
        assertEquals("?", NcmSheet.initial("\uD83Dbroken"));
        assertEquals("?", NcmSheet.initial("\uDE00broken"));
        assertEquals("?", NcmSheet.initial(null));
        assertEquals("?", NcmSheet.initial("  "));
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field result = type.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }
}

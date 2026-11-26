package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.panels.ClassicControlsBar;
import com.muoniumplayer.core.screens.ncm.panels.ClassicHomePanel;
import com.muoniumplayer.core.screens.ncm.panels.ControlsBar;
import com.muoniumplayer.core.screens.ncm.panels.HomePanel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises production widget containment without starting Minecraft or native rendering. */
class PlayerUiRegressionTest {
    private Object oldStyle;
    private Object oldLoaded;

    @BeforeEach
    void selectClassicInMemory() throws Exception {
        oldStyle = field(NCMPlayerConfig.class, "uiStyle").get(null);
        oldLoaded = field(NCMPlayerConfig.class, "loaded").get(null);
        field(NCMPlayerConfig.class, "loaded").set(null, true);
        field(NCMPlayerConfig.class, "uiStyle").set(null, NCMPlayerConfig.UiStyle.CLASSIC);
    }

    @AfterEach
    void restorePreferencesWithoutWritingUserFiles() throws Exception {
        field(NCMPlayerConfig.class, "uiStyle").set(null, oldStyle);
        field(NCMPlayerConfig.class, "loaded").set(null, oldLoaded);
    }

    @Test
    void classicControlsStayAScreenSpaceRootSoThePanelOriginIsNotAddedTwice() throws Exception {
        // In dev the controls bar is rendered outside basePanel in screen coordinates. Nesting it
        // would make getX() add its parent's origin again and shift every centered control.
        ControlsBar shell = new ControlsBar();
        assertTrue(shell.getChildren().isEmpty(), "the Classic bar must not be nested as a child");
        ClassicControlsBar root = shell.classicControls();
        assertNotNull(root);

        shell.setBounds(310, 420, 740, 48);
        shell.setAlpha(.5f);
        assertEquals(310, root.getX(), 1e-9, "host rect must reach the Classic root unchanged");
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
    void classicControlsForwardHostInputAndResize() throws Exception {
        ControlsBar shell = new ControlsBar();
        ClassicControlsBar root = shell.classicControls();
        Panel button = new Panel();
        AtomicInteger clicks = new AtomicInteger();
        AtomicInteger keys = new AtomicInteger();
        button.setOnClickCallback((x, y, mouse) -> { clicks.incrementAndGet(); return true; });
        button.setOnKeyTypedCallback((value, code) -> { keys.incrementAndGet(); return true; });
        root.addChild(button);
        field(AbstractWidget.class, "hovering").setBoolean(button, true);
        shell.onMouseClickReceived(10, 10, 0);
        assertEquals(1, clicks.get(), "clicks must be forwarded to the Classic root");
        assertTrue(shell.onKeyTypedReceived('a', 30));
        assertEquals(1, keys.get());

        shell.setBounds(70, 45, 510, 32);
        assertEquals(510, root.getWidth(), 1e-9, "resize must follow the host rect");
        assertEquals(32, root.getHeight(), 1e-9);
        assertEquals(70, root.getX(), 1e-9);
        assertEquals(45, root.getY(), 1e-9);
    }

    @Test
    void classicHomeHasItsActiveShellAsOwnerAndReceivesViewport() throws Exception {
        HomePanel home = new HomePanel(Collections.emptyList(), "fixture");
        home.setBounds(210, 60, 650, 420);
        assertEquals(1, home.getChildren().size());
        AbstractWidget<?> delegate = home.getChildren().get(0);
        assertInstanceOf(ClassicHomePanel.class, delegate);
        assertSame(home, delegate.getParent());
        layout(delegate);
        assertEquals(650, delegate.getWidth());
        assertEquals(420, delegate.getHeight());
        assertEquals(210, delegate.getX());
        assertEquals(60, delegate.getY());
        home.onHostClosed();
        assertTrue(field(ClassicHomePanel.class, "hostClosed").getBoolean(delegate));
    }

    @Test
    void splayerCreatesItsOwnShellInsteadOfRetainingClassicChildren() throws Exception {
        field(NCMPlayerConfig.class, "uiStyle").set(null, NCMPlayerConfig.UiStyle.SPLAYER);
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

    private static void layout(AbstractWidget<?> widget) throws Exception {
        ((AbstractWidget.RenderCallback) field(AbstractWidget.class, "beforeRenderCallback").get(widget)).onRender();
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field result = type.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }
}

package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static com.muoniumplayer.core.screens.ncm.ModalRouter.Id.*;
import static com.muoniumplayer.core.screens.ncm.ModalRouter.Keys.*;
import static org.junit.jupiter.api.Assertions.*;

class ModalRouterTest {
    private final ModalRouter router = new ModalRouter();
    private final List<String> events = new ArrayList<>();

    private final class Probe extends NCMPanel {
        boolean mounted = true, consumed, dismissing, gone;
        final ModalRouter.Slot<Probe> slot;

        Probe(ModalRouter.Id id, ModalRouter.Keys keys) {
            slot = router.bind(id, () -> mounted ? this : null, () -> mounted = false,
                    p -> p.gone, keys, p -> events.add("back " + id))
                    .release(p -> {
                        assertTrue(p.mounted);
                        events.add("release " + id);
                    });
        }

        @Override public void onInit() {}
        @Override protected boolean isDismissing() { return dismissing; }
        @Override public void onMouseClickReceived(double x, double y, int button) {
            events.add("click " + x + " " + y);
        }
        @Override public boolean onKeyTypedReceived(char c, int code) {
            events.add("key " + code);
            return consumed;
        }
    }

    @Test
    void screenUsesOneRouterAcrossAllEntryPoints() throws IOException {
        String screen = Files.readString(ProjectPaths.sharedJava().resolve(
                "com/muoniumplayer/core/screens/ncm/NCMScreen.java"));
        for (String call : List.of("PlayerLayers.create(this)", "touchInputRoot = layers.beginFrame()",
                "ScrollPanel.restrictTouchInputTo(touchInputRoot)", "layers.draw(input.forTarget(Target.MODAL),", "layers.endFrame()",
                "if (layers.click(mouseX, mouseY, mouseButton)) return;",
                "if (layers.key(typedChar, keyCode, keyCode == controls().escapeKey())) return;",
                "return layers.owner() != null;", "layers.closeHost()", "panel.renderWidget(mouseX, mouseY, dWheel)")) {
            assertTrue(screen.contains(call), call);
        }
        assertEquals(screen.indexOf("controls().consumeWheel()"), screen.lastIndexOf("controls().consumeWheel()"));
        assertTrue(screen.indexOf("controls().consumeWheel()") > 0);
        assertTrue(screen.indexOf("layers.click(") < screen.indexOf("this.basePanel.onMouseClickReceived("));
    }

    @Test
    void drawOrderAndPriorityMatchTheTwoIndependentLegacyOrders() {
        var layers = PlayerLayers.create(null);
        assertEquals(List.of(ADD, SPOTIFY, EFFECTS, LISTEN, PARTY, THEME, FONT, SETTINGS, IMPORT,
                CREATE, CLOUD, LYRICS, SEARCH, ACCOUNT, CONFIRM, SPEED, OUTPUT, MODEL, SPONSOR, DOWNLOAD, FILE_PICKER),
                layers.paintOrder());
        assertEquals(List.of(FILE_PICKER, DOWNLOAD, SPONSOR, MODEL, CONFIRM, SPEED, OUTPUT, THEME, FONT, ACCOUNT, SETTINGS,
                IMPORT, CREATE, CLOUD, SEARCH, LYRICS, SPOTIFY, EFFECTS, LISTEN, PARTY, ADD),
                List.of(ModalRouter.Id.values()));
    }

    @Test
    void oneRegistrationCoversWheelTouchClickKeysEscapeAndRelease() {
        Probe form = new Probe(CLOUD, TEXT);
        Probe confirm = new Probe(CONFIRM, ESCAPE_ONLY);
        assertSame(confirm, router.beginFrame());
        confirm.gone = true;
        router.draw(120, (p, unit, wheel) -> events.add((p == form ? "form " : "confirm ") + wheel));
        assertSame(confirm, router.owner());
        assertTrue(router.click(3, 4, 0));
        assertTrue(router.key('x', 1, false));
        router.endFrame();
        assertSame(form, router.owner());
        assertTrue(router.click(3, 4, 0));
        assertTrue(router.key('x', 2, false));
        assertTrue(router.key('\0', 3, true));
        router.closeHost();
        router.closeHost();
        assertFalse(router.click(0, 0, 0));
        assertEquals(List.of("form 0", "confirm 120", "release CONFIRM", "click 3.0 4.0",
                "key 2", "back CLOUD", "release CLOUD"), events);
    }

    @Test
    void desktopPickerKeepsTheUnderlyingImportSheetUntilCancelFinishes() {
        Probe form = new Probe(IMPORT, TEXT);
        Probe picker = new Probe(FILE_PICKER, ESCAPE_ONLY);
        assertSame(picker, router.beginFrame());
        assertTrue(router.key('x', 1, false));
        assertTrue(router.key('\0', 2, true));
        picker.dismissing = true;
        assertTrue(router.click(12, 13, 0));
        router.draw(120, (panel, unit, wheel) -> assertEquals(0, wheel));
        router.endFrame();
        assertEquals(List.of("back FILE_PICKER"), events);
        assertSame(picker, router.owner());
        router.closeHost();
        assertEquals(List.of("back FILE_PICKER", "release FILE_PICKER", "release IMPORT"), events);
        assertFalse(form.mounted);
    }

    @Test
    void downloadCapturesAboveSponsorEvenDuringDismissalAndClosesFirst() {
        new Probe(SPONSOR, ESCAPE_ONLY);
        Probe download = new Probe(DOWNLOAD, ESCAPE_ONLY);
        assertSame(download, router.beginFrame());
        assertTrue(router.key('x', 1, false));
        assertTrue(router.key('\0', 2, true));
        download.dismissing = true;
        router.draw(120, (p, unit, wheel) -> assertEquals(0, wheel));
        assertTrue(router.key('\0', 3, true));
        assertTrue(router.click(1, 1, 0));
        router.endFrame();
        router.closeHost();
        assertEquals(List.of("back DOWNLOAD", "release DOWNLOAD", "release SPONSOR"), events);
    }

    @Test
    void loginFormKeepsInputUntilItLeavesSettings() {
        Probe settings = new Probe(SETTINGS, TEXT);
        Probe account = new Probe(ACCOUNT, PANEL_FIRST);
        assertSame(account, router.beginFrame());
        router.draw(-120, (panel, unit, wheel) -> assertEquals(panel == account ? -120 : 0, wheel));
        router.key('x', 24, false);
        router.key('\0', 1, true);
        account.dismissing = true;
        router.click(30, 40, 0);
        router.key('\0', 1, true);
        router.endFrame();
        assertEquals(List.of("key 24", "key 1", "back ACCOUNT"), events);
        account.mounted = false;
        assertSame(settings, router.owner());
    }

    @Test
    void panelFirstAndDesignScaleApplyToTheSameSnapshot() {
        Probe lyrics = new Probe(LYRICS, PANEL_FIRST);
        lyrics.consumed = true;
        double[] scale = {2};
        Probe replaced = new Probe(SEARCH, PANEL_FIRST);
        replaced.mounted = false;
        router.beginFrame();
        replaced.mounted = true;
        router.draw(-120, (p, unit, wheel) -> {
            assertSame(lyrics, p);
            assertEquals(-120, wheel);
        });
        router.key('\0', 1, true);
        lyrics.consumed = false;
        router.key('\0', 2, true);
        router.endFrame();
        assertSame(replaced, router.owner());
        replaced.slot.units(() -> scale[0]);
        router.beginFrame();
        scale[0] = 4;
        router.click(1, 3, 0);
        router.endFrame();
        assertEquals(List.of("key 1", "key 2", "back LYRICS", "click 2.0 6.0"), events);
    }

    @Test
    void coveredWorkbenchYieldsRawPollingAndEventsToAccount() {
        Probe effects = new Probe(EFFECTS, PANEL_FIRST);
        effects.slot.enabledWhen(() -> !router.hasOtherThan(EFFECTS))
                .interaction((panel, active) -> assertFalse(active));
        Probe account = new Probe(ACCOUNT, PANEL_FIRST);
        assertSame(account, router.beginFrame());
        router.draw(120, (panel, unit, wheel) -> assertEquals(panel == account ? 120 : 0, wheel));
        assertTrue(router.key('x', 1, false));
        assertTrue(router.click(1, 1, 0));
        router.endFrame();
        assertEquals(List.of("key 1", "click 1.0 1.0"), events);
    }

    @Test
    void hostCloseDoesNotRunExitNavigationOrReleaseTwice() {
        Probe search = new Probe(SEARCH, TEXT);
        search.slot.onHostClose(p -> events.add("cancel")).afterExit(p -> fail("unexpected navigation"));
        Probe settings = new Probe(SETTINGS, TEXT);
        settings.slot.onHostClose(p -> events.add("flush"));
        Probe effects = new Probe(EFFECTS, PANEL_FIRST);
        effects.slot.interaction((p, active) -> assertFalse(active));
        router.beginFrame();
        router.draw(120, (panel, unit, wheel) -> assertEquals(panel == settings ? 120 : 0, wheel));
        router.closeHost();
        router.endFrame();
        router.closeHost();
        assertEquals(List.of("flush", "cancel", "release EFFECTS"), events);
    }

    @Test
    void exitNavigationRunsOnceAfterDetachingEvenWhenHostClosesNext() {
        Probe search = new Probe(SEARCH, TEXT);
        search.slot.afterExit(p -> {
            assertFalse(p.mounted);
            events.add("navigate");
        });
        search.gone = true;
        router.beginFrame();
        router.draw(0, (panel, unit, wheel) -> {});
        router.endFrame();
        router.closeHost();
        assertEquals(List.of("release SEARCH", "navigate"), events);
    }

    @Test
    void pointerCannotCrossPagesLayersOrFocusEpochs() {
        PlayerPointer pointer = new PlayerPointer();
        Probe form = new Probe(CLOUD, TEXT);
        pointer.press(form, 1);
        assertTrue(pointer.release(form, 1));
        assertFalse(pointer.release(form, 1));
        pointer.press(form, 1);
        assertFalse(pointer.release(new Probe(CONFIRM, ESCAPE_ONLY), 1));
        pointer.press(form, 1);
        assertFalse(pointer.release(form, 2));
        pointer.press(form, 2);
        assertTrue(pointer.changed(null, 2));
        pointer.cancel();
        assertFalse(pointer.release(form, 2));
    }

    @Test
    void drawingAndHitTestingRoundTripIndependentAxes() {
        for (int scale = 1; scale <= 4; scale++) {
            PlayerCoordinates point = PlayerCoordinates.at(237, 179, 2.0 / scale, 2.001 / scale);
            assertEquals(237, point.mouseX() * point.xScale(), 1e-8);
            assertEquals(179, point.mouseY() * point.yScale(), 1e-8);
        }
    }
}

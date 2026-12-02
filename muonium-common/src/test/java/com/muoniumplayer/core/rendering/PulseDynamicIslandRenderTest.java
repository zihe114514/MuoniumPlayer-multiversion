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
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.ncm.panels.LikeButton;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Music;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.EncoderPNG;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class PulseDynamicIslandRenderTest {
    @BeforeAll
    static void fonts() {
        assertTrue(SkijaNatives.ensureLoaded());
        if (OpenAPI.getInstance() == null) OpenAPI.setInstance(new OpenAPI() {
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

    @Test
    void downloadActivityShowsOneProgressRingAndRetractsOnCompletion() throws Exception {
        Field canvasField = field(SkijaHost.class, "canvas"), activeField = field(SkijaHost.class, "inFrame");
        Object previousCanvas = canvasField.get(null), previousActive = activeField.get(null);
        DownloadDynamicIsland.SecondaryActivity saved = DownloadDynamicIsland.secondaryActivity();
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        long token = DownloadDynamicIsland.beginMusicDownload(() -> true, 1000);
        Path output = Path.of("build", "reports", "pulse-download");
        Files.createDirectories(output);
        try (Surface surface = Surface.makeRasterN32Premul(800, 160);
             Surface artwork = Surface.makeRasterN32Premul(64, 64); Bitmap pixels = new Bitmap()) {
            canvasField.set(null, surface.getCanvas()); activeField.set(null, true);
            artwork.getCanvas().clear(0xFF1644B0);
            renderer.tickSecondary(1000);
            int before = 0;
            try (Image cover = artwork.makeImageSnapshot()) {
                for (int frame = 0; frame < 3; frame++) {
                    if (frame > 0) DownloadDynamicIsland.updateMusicDownload(token, frame == 1 ? .15 : .75);
                    renderer.tickSecondary(1800 + frame * 300);
                    Canvas canvas = surface.getCanvas();
                    canvas.clear(0xFF718EA8);
                    int save = canvas.save();
                    canvas.scale(3, 3);
                    renderer.draw(30, 10, 152, 34, 1, true, "STATUS", "", "", 0, false, false, 1800 + frame * 300, cover);
                    canvas.restoreToCount(save);
                    assertTrue(pixels.allocN32Pixels(800, 160, false));
                    assertTrue(surface.readPixels(pixels, 0, 0));
                    if (frame == 1) before = pixels.getColor(644, 81) & 255;
                    if (frame == 2) assertTrue((pixels.getColor(644, 81) & 255) > before + 80,
                            "ring before=" + before + " after=" + (pixels.getColor(644, 81) & 255));
                    try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                        Files.write(output.resolve(frame + ".png"), png.getBytes());
                    }
                }
            }
            DownloadDynamicIsland.completeMusicDownload(token, 2500);
            assertEquals(token, DownloadDynamicIsland.beginMusicDecode(() -> true, 2505));
            DownloadDynamicIsland.completeMusicDecode(token, 2510);
            String[] icons = {"island-check", "island-decode", "island-check"};
            long[] changes = {2500, 2980, 3580};
            for (int i = 0; i < changes.length; i++) {
                renderer.tickSecondary(changes[i]);
                long now = changes[i] + 260;
                renderer.tickSecondary(now);
                assertEquals(icons[i], DownloadDynamicIsland.secondaryActivity(now).icon());
                Canvas canvas = surface.getCanvas();
                canvas.clear(0xFF718EA8);
                int save = canvas.save();
                canvas.scale(3, 3);
                renderer.draw(30, 10, 152, 34, 1, true, "STATUS", "", "", 0, false, false, now);
                canvas.restoreToCount(save);
                assertTrue(surface.readPixels(pixels, 0, 0));
                int lit = 0;
                for (int y = 58; y < 104; y++) for (int x = 592; x < 638; x++) {
                    if ((pixels.getColor(x, y) & 255) > 180) lit++;
                }
                assertTrue(lit > 30, icons[i]);
                try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                    Files.write(output.resolve("stage-" + i + ".png"), png.getBytes());
                }
            }
            renderer.tickSecondary(4300);
            assertTrue(renderer.secondaryProgress(4450) > .01);
            renderer.tickSecondary(4800);
            assertEquals(0, renderer.secondaryProgress(4800), 1e-6);
        } finally {
            DownloadDynamicIsland.finishMusicDownload(token);
            if (saved != null) DownloadDynamicIsland.setSecondaryActivity(saved.key(), saved.icon(), saved.color(), saved.onActivate());
            canvasField.set(null, previousCanvas); activeField.set(null, previousActive);
            renderer.reset();
        }
    }

    @Test
    void expandedContentCannotEscapeThePlayerTransitionSurface() throws Exception {
        Field canvasField = field(SkijaHost.class, "canvas"), activeField = field(SkijaHost.class, "inFrame");
        Field expandedField = field(PulseDynamicIsland.class, "playerFromExpanded");
        Field snapshotField = field(PulseDynamicIsland.class, "drawnSnapshot");
        Object previousCanvas = canvasField.get(null), previousActive = activeField.get(null);
        Object previousExpanded = expandedField.get(PulseDynamicIsland.INSTANCE);
        Object previousSnapshot = snapshotField.get(PulseDynamicIsland.INSTANCE);
        try (Surface surface = Surface.makeRasterN32Premul(400, 240); Bitmap pixels = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvasField.set(null, canvas);
            activeField.set(null, true);
            expandedField.set(PulseDynamicIsland.INSTANCE, true);
            snapshotField.set(PulseDynamicIsland.INSTANCE, new CloudMusic.PlaybackSnapshot(1, 1, 57000, 118000, true, null, null));
            canvas.clear(0xFF7194BA);
            PulseDynamicIsland.drawTransition(24, 24, 176, 34, 17, 0, 0xFF000000);
            pixels.allocN32Pixels(400, 240, false);
            assertTrue(surface.readPixels(pixels, 0, 0));
            for (int y = 60; y < 230; y++) for (int x = 0; x < 400; x++) {
                assertEquals(0xFF7194BA, pixels.getColor(x, y));
            }
            canvas.drawRect(Rect.makeXYWH(2, 2, 2, 2), SkijaGfx.fill(0xFFFFFFFF));
            assertTrue(surface.readPixels(pixels, 0, 0));
            assertEquals(0xFFFFFFFF, pixels.getColor(2, 2));
        } finally {
            canvasField.set(null, previousCanvas);
            activeField.set(null, previousActive);
            expandedField.set(PulseDynamicIsland.INSTANCE, previousExpanded);
            snapshotField.set(PulseDynamicIsland.INSTANCE, previousSnapshot);
        }
    }

    @Test
    void expandedDetailsAnimateAtSixtyFramesWithoutMovingThePanel() throws Exception {
        Field canvasField = field(SkijaHost.class, "canvas"), activeField = field(SkijaHost.class, "inFrame");
        Field seekingField = field(PulseDynamicIsland.class, "seeking"), fractionField = field(PulseDynamicIsland.class, "seekFraction");
        Object previousCanvas = canvasField.get(null), previousActive = activeField.get(null);
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        Music music = new Music("We Never (Radio edit)", "", "", 123L,
                java.util.Collections.emptyList(), java.util.Collections.emptyList(), null, 248000L,
                0L, 0L, java.util.Collections.emptyList());
        music.setArtistsName("Hi Noise / We Never (Radio edit) / Absolute suppression");
        Path output = Path.of("build", "reports", "pulse-expanded-details");
        Files.createDirectories(output);
        try (Surface surface = Surface.makeRasterN32Premul(760, 400);
             Surface artwork = Surface.makeRasterN32Premul(128, 128); Bitmap pixels = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvasField.set(null, canvas);
            activeField.set(null, true);
            artwork.getCanvas().clear(0xFF1644B0);
            artwork.getCanvas().drawRect(Rect.makeXYWH(40, 24, 40, 80), SkijaGfx.fill(0xFFF2F2F5));
            pixels.allocN32Pixels(760, 400, false);
            try (Image cover = artwork.makeImageSnapshot()) {
                for (int frame = 0; frame <= 330; frame++) {
                    long now = 1000 + Math.round(frame * 1000.0 / 60);
                    boolean playing = frame < 30 || frame >= 66 && frame < 240 || frame >= 245 && frame < 250 || frame >= 255;
                    boolean seek = frame >= 102 && frame < 138;
                    seekingField.setBoolean(renderer, seek);
                    fractionField.setDouble(renderer, .25 + .5 * Math.max(0, Math.min(1, (frame - 102) / 36.0)));
                    if (frame == 162 || frame == 169) renderer.tapControl(3, now);
                    if (frame == 198) renderer.tapControl(1, now);
                    if (frame == 228) renderer.tapControl(0, now);
                    if (frame == 30 || frame == 66 || frame == 240 || frame == 245 || frame == 250 || frame == 255) renderer.tapControl(2, now);
                    CloudMusic.PlaybackSnapshot snapshot = new CloudMusic.PlaybackSnapshot(1, 123,
                            57000 + now - 1000, 248000, playing, null, music);
                    canvas.clear(0xFF7194BA);
                    canvas.drawRRect(io.github.humbleui.types.RRect.makeXYWH(28, 20, 704, 350, 74), SkijaGfx.fill(0xFF000000));
                    int saves = canvas.getSaveCount();
                    renderer.drawExpanded(canvas, null, cover, snapshot, 28, 20, 2, 1, 0, 780, now);
                    assertEquals(saves, canvas.getSaveCount(), "canvas at " + frame);
                    assertTrue(surface.readPixels(pixels, 0, 0));
                    assertEquals(0xFF7194BA, pixels.getColor(28, 20));
                    assertEquals(0xFF000000, pixels.getColor(380, 22));
                    assertNotEquals(0xFF000000, pixels.getColor(28 + 47 * 2, 20 + 48 * 2), "cover at " + frame);
                    if (frame == 0) assertTrue((pixels.getColor(122, 116) & 255) > 220);
                    if (frame == 60) {
                        int center = pixels.getColor(122, 116) & 255;
                        assertTrue(center > 140 && center < 200, "paused cover brightness " + center);
                        assertEquals(0xFF000000, pixels.getColor(28 + 21 * 2, 116));
                    }
                    if (frame == 125) assertNotEquals(0xFF000000, pixels.getColor(28 + 100 * 2, 20 + 95 * 2));
                    if (frame == 180) assertEquals(0xFF000000, pixels.getColor(28 + 100 * 2, 20 + 95 * 2));
                    try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                        Files.write(output.resolve(String.format("frame-%03d.png", frame)), png.getBytes());
                    }
                }
            }
        } finally {
            canvasField.set(null, previousCanvas);
            activeField.set(null, previousActive);
            renderer.reset();
        }
    }

    @Test
    void expandedPanelRendersProgressTransportAndAutomixWithoutLeakingCanvasState() throws Exception {
        Field canvasField = field(SkijaHost.class, "canvas"), activeField = field(SkijaHost.class, "inFrame");
        Object previousCanvas = canvasField.get(null), previousActive = activeField.get(null);
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        Music music = new Music("When our momma sang us to sleep", "", "", 123L,
                java.util.Collections.emptyList(), java.util.Collections.emptyList(), null, 118000L,
                0L, 0L, java.util.Collections.emptyList());
        music.setArtistsName("Twenty One Pilots · Stressed Out");
        CloudMusic.PlaybackSnapshot snapshot = new CloudMusic.PlaybackSnapshot(1, 123, 57000, 118000, true, null, music);
        try (Surface surface = Surface.makeRasterN32Premul(792, 460);
             Surface artwork = Surface.makeRasterN32Premul(64, 64);
             Bitmap pixels = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvasField.set(null, canvas);
            activeField.set(null, true);
            canvas.clear(0xFF7194BA);
            artwork.getCanvas().clear(0xFF1644B0);
            artwork.getCanvas().drawRect(Rect.makeXYWH(20, 12, 20, 40), SkijaGfx.fill(0xFFF2F2F5));
            try (Image cover = artwork.makeImageSnapshot()) {
                canvas.drawRRect(io.github.humbleui.types.RRect.makeXYWH(44, 32, 704, 350, 74), SkijaGfx.fill(0xFF000000));
                renderer.drawExpanded(canvas, null, cover, snapshot, 44, 32, 2, 1, 0, 780, 1000);
            }
            canvas.drawRect(Rect.makeXYWH(2, 2, 2, 2), SkijaGfx.fill(0xFFFFFFFF));
            pixels.allocN32Pixels(792, 460, false);
            assertTrue(surface.readPixels(pixels, 0, 0));
            assertEquals(0xFFFFFFFF, pixels.getColor(2, 2));
            assertEquals(0xFF7194BA, pixels.getColor(44, 32));
            assertEquals(0xFF99999F, pixels.getColor(44 + 160 * 2, 32 + 98 * 2));
            assertEquals(0xFF232326, pixels.getColor(44 + 250 * 2, 32 + 98 * 2));
            assertEquals(0xFFFFFFFF, pixels.getColor(44 + 170 * 2, 32 + 137 * 2));
            assertNotEquals(0xFF000000, pixels.getColor(44 + 303 * 2, 32 + 131 * 2));
            Path output = Path.of("build", "reports", "pulse-expanded-panel.png");
            Files.createDirectories(output.getParent());
            try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                Files.write(output, png.getBytes());
            }
        } finally {
            canvasField.set(null, previousCanvas);
            activeField.set(null, previousActive);
            renderer.reset();
        }
    }

    @Test
    void secondaryNeckSplitsIntoTwoSurfacesAndKeepsTranslucencyUniform() throws Exception {
        try (Surface surface = Surface.makeRasterN32Premul(240, 80); Bitmap pixels = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            for (double split : new double[]{.85, 1}) {
                canvas.clear(0xFF8090A0);
                try (io.github.humbleui.skija.Path shape = PulseDynamicIsland.compoundSurface(20, 20, 152, 34, 17, 0, split)) {
                    canvas.drawPath(shape, SkijaGfx.fill(0xFF000000));
                }
                pixels.allocN32Pixels(240, 80, false);
                assertTrue(surface.readPixels(pixels, 0, 0));
                assertEquals(0xFF000000, pixels.getColor(100, 37));
                assertEquals(0xFF000000, pixels.getColor(195, 37));
                assertEquals(split == 1 ? 0xFF8090A0 : 0xFF000000, pixels.getColor(174, 37));
            }
            canvas.clear(0xFFFFFFFF);
            try (io.github.humbleui.skija.Path shape = PulseDynamicIsland.compoundSurface(20, 20, 152, 34, 17, 0, .85)) {
                canvas.drawPath(shape, SkijaGfx.fill(0x80000000));
            }
            assertTrue(surface.readPixels(pixels, 0, 0));
            assertEquals(pixels.getColor(100, 37), pixels.getColor(180, 37));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void artworkSurvivesEveryFrameOfNormalAndInterruptedExpansion(boolean interrupted) throws Exception {
        Field canvasField = field(SkijaHost.class, "canvas"), activeField = field(SkijaHost.class, "inFrame");
        Object oldCanvas = canvasField.get(null), oldActive = activeField.get(null);
        boolean enabled = HudConfig.dynamicIslandEnabled, expand = HudConfig.islandHoverExpand;
        int trigger = HudConfig.islandExpandTrigger;
        DownloadDynamicIsland.SecondaryActivity activity = DownloadDynamicIsland.secondaryActivity();
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        Path output = Path.of("build", "reports", interrupted ? "pulse-continuity-rapid" : "pulse-continuity-normal");
        Files.createDirectories(output);
        try (Surface surface = Surface.makeRasterN32Premul(1200, 690);
             Surface artwork = Surface.makeRasterN32Premul(64, 64); Bitmap pixels = new Bitmap()) {
            canvasField.set(null, surface.getCanvas()); activeField.set(null, true);
            HudConfig.dynamicIslandEnabled = HudConfig.islandHoverExpand = true;
            HudConfig.islandExpandTrigger = 0;
            DownloadDynamicIsland.setSecondaryActivity("render-session", "", 0xFFFF453A, null);
            renderer.tickSecondary(0);
            artwork.getCanvas().clear(0xFF1644B0);
            artwork.getCanvas().drawRect(Rect.makeXYWH(20, 12, 20, 40), SkijaGfx.fill(0xFFF2F2F5));
            try (Image cover = artwork.makeImageSnapshot()) {
                for (int frame = 0; frame <= 162; frame++) {
                    long now = Math.round(frame * 1000.0 / 60);
                    if (now >= 600 && now < 1650) renderer.tickExpansion(!interrupted || (frame / 6) % 2 == 0, false, true, now, null, null);
                    if (now >= 1650) renderer.tickExpansion(false, false, true, now, null, null);
                    double split = renderer.tickSecondary(now);
                    double width = PulseDynamicIsland.compactWidth(176, split);
                    width += (352 - width) * renderer.sizeProgress(now, true);
                    double height = 34 + (PulseDynamicIsland.EXPANDED_HEIGHT - 34) * renderer.sizeProgress(now, false);
                    double x = 200 - width * .5 + PulseDynamicIsland.compactOffset(split);
                    Canvas canvas = surface.getCanvas();
                    canvas.clear(0xFF718EA8);
                    int save = canvas.save();
                    canvas.scale(3, 3);
                    renderer.draw(x, 10, width, height, 1, true, "STATUS", "When our momma sang us to sleep",
                            "Twenty One Pilots · Stressed Out", 0, false, false, now, cover);
                    canvas.restoreToCount(save);
                    assertTrue(width > 80 && height > 28 && width < 358 && height < 178);
                    pixels.allocN32Pixels(1200, 690, false);
                    assertTrue(surface.readPixels(pixels, 0, 0));
                    assertEquals(0xFF718EA8, pixels.getColor(0, 0));
                    double coverPixels = 0;
                    for (int py = 30; py < 560; py += 2) for (int px = 60; px < 650; px += 2) {
                        int color = pixels.getColor(px, py);
                        coverPixels += Math.max(0, (color & 255) - Math.max((color >>> 16) & 255, (color >>> 8) & 255) - 30) / 130.0;
                    }
                    try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                        Files.write(output.resolve(String.format("frame-%03d.png", frame)), png.getBytes());
                    }
                    assertTrue(coverPixels > 180, "artwork disappeared at " + now + ": " + coverPixels);
                }
            }
            assertEquals(1, renderer.secondaryProgress(2700), 1e-9);
            assertEquals(0, renderer.sizeProgress(2700, false));
        } finally {
            DownloadDynamicIsland.clearSecondaryActivity("render-session");
            if (activity != null) DownloadDynamicIsland.setSecondaryActivity(activity.key(), activity.icon(), activity.color(), activity.onActivate());
            HudConfig.dynamicIslandEnabled = enabled; HudConfig.islandHoverExpand = expand;
            HudConfig.islandExpandTrigger = trigger;
            canvasField.set(null, oldCanvas); activeField.set(null, oldActive);
            renderer.reset();
        }
    }

    @Test
    void songChangeBlursAndReplacesArtworkWithoutEscapingItsBounds() throws Exception {
        try (Surface surface = Surface.makeRasterN32Premul(1260, 160);
             Surface oldArt = Surface.makeRasterN32Premul(64, 64);
             Surface newArt = Surface.makeRasterN32Premul(64, 64);
             Bitmap bitmap = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvas.clear(0xFF18191C);
            oldArt.getCanvas().clear(0xFF2253C4);
            oldArt.getCanvas().drawRect(Rect.makeXYWH(32, 0, 32, 64), SkijaGfx.fill(0xFFF0BC65));
            newArt.getCanvas().clear(0xFFB52C65);
            newArt.getCanvas().drawRect(Rect.makeXYWH(32, 0, 32, 64), SkijaGfx.fill(0xFF68D2AB));
            long[] times = {0, 38, 133, 169, 284, 493, 780};
            try (Image previous = oldArt.makeImageSnapshot(); Image current = newArt.makeImageSnapshot()) {
                for (int i = 0; i < times.length; i++) {
                    int save = canvas.save();
                    canvas.translate(i * 180, 0);
                    canvas.scale(3, 3);
                    PulseDynamicIsland.drawArtwork(canvas, previous, current, 18, 15, 22, 1, times[i]);
                    canvas.restoreToCount(save);
                }
                assertTrue(bitmap.allocN32Pixels(1260, 160, false));
                assertTrue(surface.readPixels(bitmap, 0, 0));
                assertEquals(0xFF2253C4, bitmap.getColor(64, 78));
                assertEquals(bitmap.getColor(64, 78), bitmap.getColor(244, 78));
                assertNotEquals(bitmap.getColor(64, 78), bitmap.getColor(424, 78));
                assertEquals(0xFFB52C65, bitmap.getColor(1144, 78));
                assertEquals(0xFF68D2AB, bitmap.getColor(1188, 78));
                assertNotEquals(0xFF18191C, bitmap.getColor(987, 45));
                assertEquals(0xFF68D2AB, bitmap.getColor(1169, 45));
                for (int i = 0; i < times.length; i++) {
                    assertEquals(0xFF18191C, bitmap.getColor(i * 180 + 52, 78));
                    assertEquals(0xFF18191C, bitmap.getColor(i * 180 + 121, 78));
                }
            }
            Path output = Path.of("build", "reports", "pulse-track-transition.png");
            Files.createDirectories(output.getParent());
            try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                Files.write(output, png.getBytes());
            }
        }
    }

    @Test
    void artworkAndSpectrumStayInsideTheirClips() throws Exception {
        Field canvasField = field(SkijaHost.class, "canvas"), activeField = field(SkijaHost.class, "inFrame");
        Object previousCanvas = canvasField.get(null), previousActive = activeField.get(null);
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        PulseDynamicIsland.Motion[] bars = (PulseDynamicIsland.Motion[]) field(PulseDynamicIsland.class, "bars").get(renderer);
        for (int i = 0; i < bars.length; i++) bars[i].snap(new double[]{.35, .55, .85, 1, .85, .45}[i], 1000);
        try (Surface surface = Surface.makeRasterN32Premul(900, 320);
             Surface artwork = Surface.makeRasterN32Premul(80, 80);
             Bitmap bitmap = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvas.clear(0xFF18191C);
            canvasField.set(null, canvas);
            activeField.set(null, true);
            artwork.getCanvas().clear(0xFF2253C4);
            artwork.getCanvas().drawRect(Rect.makeXYWH(38, 0, 42, 80), SkijaGfx.fill(0xFFE3B76A));
            try (Image cover = artwork.makeImageSnapshot()) {
                int save = canvas.save();
                canvas.scale(3, 3);
                renderer.draw(62, 12, 176, 34, 1, true, "STATUS", "愚公移山", "马思唯",
                        0, false, true, 1000, cover);
                renderer.draw(20, 58, 260, 40, 1, false, "DOWNLOAD", "正在下载", "4.8 MB/s",
                        .62, true, true, 1000, cover);
                canvas.restoreToCount(save);
            }
            assertTrue(bitmap.allocN32Pixels(900, 320, false));
            assertTrue(surface.readPixels(bitmap, 0, 0));
            assertEquals(0xFF18191C, bitmap.getColor(5, 5));
            assertEquals(0xFF18191C, bitmap.getColor(62, 37));
            assertNotEquals(0xFF18191C, bitmap.getColor(220, 72));
            assertEquals(0xFF000000, bitmap.getColor(450, 87));
            assertNotEquals(bitmap.getColor(450, 87), bitmap.getColor(648, 87));
            canvas.drawRect(Rect.makeXYWH(2, 2, 2, 2), SkijaGfx.fill(0xFFFFFFFF));
            assertTrue(surface.readPixels(bitmap, 0, 0));
            assertEquals(0xFFFFFFFF, bitmap.getColor(2, 2));
            canvas.drawRect(Rect.makeXYWH(2, 2, 2, 2), SkijaGfx.fill(0xFF18191C));
            Path output = Path.of("build", "reports", "pulse-island-preview.png");
            Files.createDirectories(output.getParent());
            try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                assertNotNull(png);
                Files.write(output, png.getBytes());
            }
        } finally {
            canvasField.set(null, previousCanvas);
            activeField.set(null, previousActive);
        }
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @Test
    void spectrumKeepsArtworkColorAndEveryBarHasTheSamePeakAndDotSize() throws Exception {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        PulseDynamicIsland.Motion[] bars = (PulseDynamicIsland.Motion[]) field(PulseDynamicIsland.class, "bars").get(renderer);
        try (Surface surface = Surface.makeRasterN32Premul(112, 160);
             Surface artwork = Surface.makeRasterN32Premul(32, 32);
             Bitmap pixels = new Bitmap()) {
            artwork.getCanvas().clear(0xFF2050A0);
            Canvas canvas = surface.getCanvas();
            canvas.clear(0xFF000000);
            canvas.scale(4, 4);
            try (Image cover = artwork.makeImageSnapshot()) {
                for (PulseDynamicIsland.Motion bar : bars) bar.snap(1, 1000);
                renderer.drawBars(canvas, cover, 3, 12, 1, 1000);
                for (PulseDynamicIsland.Motion bar : bars) bar.snap(0, 1000);
                renderer.drawBars(canvas, cover, 3, 34, 1, 1000);
            }
            assertTrue(pixels.allocN32Pixels(112, 160, false));
            assertTrue(surface.readPixels(pixels, 0, 0));
            for (int i = 0; i < bars.length; i++) {
                int x = 16 + i * 14;
                int color = pixels.getColor(x, 48);
                assertEquals(29, (color >>> 16) & 255, 1);
                assertEquals(72, (color >>> 8) & 255, 1);
                assertEquals(144, color & 255, 1);
                assertNotEquals(0xFF000000, pixels.getColor(x, 9));
                assertNotEquals(0xFF000000, pixels.getColor(x, 86));
                assertEquals(0xFF000000, pixels.getColor(x, 4));
                assertEquals(0xFF000000, pixels.getColor(x, 92));
                assertEquals(color, pixels.getColor(x, 136));
                assertEquals(0xFF000000, pixels.getColor(x, 130));
                assertEquals(0xFF000000, pixels.getColor(x + 7, 48));
            }
        }
    }

    @Test
    void darkArtworkRemainsVisibleAndRetainsItsBlueTone() throws Exception {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        PulseDynamicIsland.Motion[] bars = (PulseDynamicIsland.Motion[]) field(PulseDynamicIsland.class, "bars").get(renderer);
        for (PulseDynamicIsland.Motion bar : bars) bar.snap(.5, 1000);
        try (Surface surface = Surface.makeRasterN32Premul(112, 100);
             Surface artwork = Surface.makeRasterN32Premul(32, 32);
             Bitmap pixels = new Bitmap()) {
            artwork.getCanvas().clear(0xFF08081C);
            Canvas canvas = surface.getCanvas();
            canvas.clear(0xFF000000);
            canvas.scale(4, 4);
            try (Image cover = artwork.makeImageSnapshot()) {
                renderer.drawBars(canvas, cover, 3, 12, 1, 1000);
            }
            assertTrue(pixels.allocN32Pixels(112, 100, false));
            assertTrue(surface.readPixels(pixels, 0, 0));
            int color = pixels.getColor(16, 48);
            int red = (color >>> 16) & 255, blue = color & 255;
            assertTrue(red >= 80 && red <= 105);
            assertTrue(blue > red + 12 && blue < 135);
            assertEquals(0xFF000000, pixels.getColor(23, 48));
        } finally {
            renderer.reset();
        }
    }

    @Test
    void coverLiftsOnlyShadowsAndKeepsTheSameToneDuringTheFlip() {
        try (Surface surface = Surface.makeRasterN32Premul(160, 40);
             Surface artwork = Surface.makeRasterN32Premul(32, 32);
             Bitmap pixels = new Bitmap()) {
            artwork.getCanvas().clear(0xFF08081C);
            Canvas canvas = surface.getCanvas();
            canvas.clear(0xFF000000);
            try (Image cover = artwork.makeImageSnapshot()) {
                PulseDynamicIsland.drawCover(canvas, cover, 0, 0, 32, 1);
                PulseDynamicIsland.drawArtwork(canvas, cover, cover, 40, 0, 32, 1, 0);
                PulseDynamicIsland.drawArtwork(canvas, cover, cover, 80, 0, 32, 1, 379);
            }
            artwork.getCanvas().clear(0xFFFFFFFF);
            try (Image cover = artwork.makeImageSnapshot()) {
                PulseDynamicIsland.drawCover(canvas, cover, 120, 0, 32, 1);
            }
            assertTrue(pixels.allocN32Pixels(160, 40, false));
            assertTrue(surface.readPixels(pixels, 0, 0));
            assertEquals(0xFF111125, pixels.getColor(16, 16));
            assertEquals(pixels.getColor(16, 16), pixels.getColor(56, 16));
            assertTrue((pixels.getColor(96, 16) & 255) > 34);
            assertEquals(0xFFFFFFFF, pixels.getColor(136, 16));
            assertEquals(0xFF000000, pixels.getColor(0, 0));
        }
    }

    @Test
    void saturatedHighlightsKeepTheirColorDuringCompensationAndTheFlash() throws Exception {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        PulseDynamicIsland.Motion[] bars = (PulseDynamicIsland.Motion[]) field(PulseDynamicIsland.class, "bars").get(renderer);
        for (PulseDynamicIsland.Motion bar : bars) bar.snap(1, 1000);
        int[] colors = {0xFFFFC020, 0xFFFF2020, 0xFF2040FF, 0xFF40E080};
        try (Surface surface = Surface.makeRasterN32Premul(160, 120);
             Surface artwork = Surface.makeRasterN32Premul(100, 100);
             Bitmap pixels = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            for (int color : colors) {
                canvas.clear(0xFF000000);
                artwork.getCanvas().clear(color);
                try (Image cover = artwork.makeImageSnapshot()) {
                    PulseDynamicIsland.drawCover(canvas, cover, 0, 0, 32, 1);
                    PulseDynamicIsland.drawArtwork(canvas, cover, cover, 40, 0, 32, 1, 190);
                }
                artwork.getCanvas().clear(0xFF000000);
                artwork.getCanvas().drawRect(Rect.makeXYWH(38, 0, 25, 100), SkijaGfx.fill(color));
                try (Image cover = artwork.makeImageSnapshot()) {
                    renderer.drawBars(canvas, cover, 70, 70, 1, 1000);
                }
                assertTrue(pixels.allocN32Pixels(160, 120, false));
                assertTrue(surface.readPixels(pixels, 0, 0));
                assertEquals(color, pixels.getColor(16, 16));
                int flashed = pixels.getColor(56, 16);
                assertNotEquals(0xFFFFFFFF, flashed);
                int barColor = pixels.getColor(78, 70);
                int red = (barColor >>> 16) & 255, green = (barColor >>> 8) & 255, blue = barColor & 255;
                assertTrue(Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue)) > 25);
                for (int shift : new int[]{0, 8, 16}) {
                    int channel = (color >>> shift) & 255;
                    assertTrue(((flashed >>> shift) & 255) <= channel + 8);
                }
            }
        } finally {
            renderer.reset();
        }
    }

    @Test
    void whiteDetailsSurviveBlueArtworkWithoutBleachingTheWholeSpectrum() throws Exception {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        PulseDynamicIsland.Motion[] bars = (PulseDynamicIsland.Motion[]) field(PulseDynamicIsland.class, "bars").get(renderer);
        for (PulseDynamicIsland.Motion bar : bars) bar.snap(1, 1000);
        try (Surface surface = Surface.makeRasterN32Premul(112, 200);
             Surface artwork = Surface.makeRasterN32Premul(100, 100);
             Bitmap pixels = new Bitmap()) {
            artwork.getCanvas().clear(0xFF1038C0);
            artwork.getCanvas().drawRect(Rect.makeXYWH(40, 0, 20, 100), SkijaGfx.fill(0xFFF5F5F5));
            Canvas canvas = surface.getCanvas();
            canvas.clear(0xFF000000);
            canvas.scale(4, 4);
            try (Image cover = artwork.makeImageSnapshot()) {
                renderer.drawBars(canvas, cover, 3, 12, 1, 1000);
            }
            artwork.getCanvas().clear(0xFF1038C0);
            try (Image cover = artwork.makeImageSnapshot()) {
                renderer.drawBars(canvas, cover, 3, 37, 1, 1000);
            }
            assertTrue(pixels.allocN32Pixels(112, 200, false));
            assertTrue(surface.readPixels(pixels, 0, 0));
            int brightest = 0;
            for (int i = 0; i < bars.length; i++) {
                int color = pixels.getColor(16 + i * 14, 48);
                int red = (color >>> 16) & 255, blue = color & 255;
                brightest = Math.max(brightest, red);
                assertTrue(blue >= red);
                assertEquals(0xFF0E32AC, pixels.getColor(16 + i * 14, 148));
            }
            assertTrue(brightest > 140);
            int edge = pixels.getColor(16, 48);
            assertTrue((edge & 255) > ((edge >>> 16) & 255) + 40);
            assertTrue(((pixels.getColor(16, 48) >>> 16) & 255) < brightest - 10);
            assertEquals(0xFF000000, pixels.getColor(23, 48));
        } finally {
            renderer.reset();
        }
    }

    @Test
    void detailedArtworkBecomesASmoothGradientInsideTheBars() throws Exception {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        PulseDynamicIsland.Motion[] bars = (PulseDynamicIsland.Motion[]) field(PulseDynamicIsland.class, "bars").get(renderer);
        for (PulseDynamicIsland.Motion bar : bars) bar.snap(1, 1000);
        try (Surface surface = Surface.makeRasterN32Premul(112, 100);
             Surface artwork = Surface.makeRasterN32Premul(512, 512);
             Bitmap pixels = new Bitmap()) {
            for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) {
                int color = ((x * 73 ^ y * 131 ^ x * y * 19) & 8) == 0 ? 0xFFF5F5F5 : 0xFF1038C0;
                artwork.getCanvas().drawRect(Rect.makeXYWH(x * 8, y * 8, 8, 8), SkijaGfx.fill(color));
            }
            Canvas canvas = surface.getCanvas();
            canvas.clear(0xFF000000);
            canvas.scale(4, 4);
            try (Image cover = artwork.makeImageSnapshot()) {
                renderer.drawBars(canvas, cover, 3, 12, 1, 1000);
            }
            assertTrue(pixels.allocN32Pixels(112, 100, false));
            assertTrue(surface.readPixels(pixels, 0, 0));
            for (int i = 0; i < bars.length; i++) {
                int x = 16 + i * 14;
                assertTrue((pixels.getColor(x, 48) & 255) > 80);
                for (int y = 12; y < 83; y++) {
                    int previous = pixels.getColor(x, y - 1), current = pixels.getColor(x, y);
                    for (int shift : new int[]{0, 8, 16}) {
                        assertEquals((previous >>> shift) & 255, (current >>> shift) & 255, 8);
                    }
                }
            }
        } finally {
            renderer.reset();
        }
    }

    @Test
    void borderKeepsFixedOpacityAcrossFramesAndBackgrounds() throws Exception {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        try (Surface surface = Surface.makeRasterN32Premul(1200, 240); Bitmap pixels = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            for (int i = 0; i < 6; i++) {
                int save = canvas.save();
                canvas.translate(i % 3 * 400, i / 3 * 120);
                canvas.drawRect(Rect.makeXYWH(0, 0, 400, 120), SkijaGfx.fill(i < 3 ? 0xFF000000 : 0xFFFFFFFF));
                canvas.scale(2, 2);
                PulseDynamicIsland.drawSurface(canvas, 10, 12, 176, 34, 1);
                renderer.drawBorder(canvas, 10, 12, 176, 34, 1, i * 120);
                canvas.restoreToCount(save);
            }
            pixels.allocN32Pixels(1200, 240, false);
            assertTrue(surface.readPixels(pixels, 0, 0));
            int dark = pixels.getColor(180, 24) & 255;
            int light = pixels.getColor(180, 144) & 255;
            assertEquals(46, dark, 1);
            assertEquals(dark, light);
            for (int i = 0; i < 6; i++) {
                int x = i % 3 * 400 + 180, y = i / 3 * 120;
                assertEquals(dark, pixels.getColor(x, y + 24) & 255);
                assertEquals(0xFF000000, pixels.getColor(x, y + 58));
            }
            Path output = Path.of("build", "reports", "pulse-fixed-border.png");
            Files.createDirectories(output.getParent());
            try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                Files.write(output, png.getBytes());
            }
        } finally { renderer.reset(); }
    }

    @Test
    void automixUsesCrossfadeStreamsAndBrightnessWithoutAContainer() {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        try (Surface surface = Surface.makeRasterN32Premul(240, 100); Bitmap pixels = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvas.clear(0xFF000000);
            for (int i = 0; i < 2; i++) {
                int save = canvas.save();
                canvas.translate(60 + i * 120, 50);
                canvas.scale(3, 3);
                renderer.drawAutomix(canvas, i);
                canvas.restoreToCount(save);
            }
            pixels.allocN32Pixels(240, 100, false);
            assertTrue(surface.readPixels(pixels, 0, 0));
            assertEquals(97, pixels.getColor(30, 32) & 255, 2);
            assertEquals(242, pixels.getColor(150, 32) & 255, 2);
            for (int i = 0; i < 2; i++) {
                assertEquals(0xFF000000, pixels.getColor(21 + 120 * i, 50));
                assertEquals(0xFF000000, pixels.getColor(60 + 120 * i, 89));
            }
            Path output = Path.of("build", "reports", "pulse-automix.png");
            Files.createDirectories(output.getParent());
            try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                Files.write(output, png.getBytes());
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } finally { renderer.reset(); }
    }

    @Test
    void bodyFollowsTheMeasuredReferenceContour() {
        int[] rows = {48, 52, 58, 65, 75, 85, 96};
        double[] edges = {76.86, 69.80, 62.51, 56.73, 51.04, 47.86, 46.76};
        for (int scale : new int[]{1, 2, 4}) {
            try (Surface surface = Surface.makeRasterN32Premul(662 * scale, 180 * scale);
                 Bitmap pixels = new Bitmap()) {
                Canvas canvas = surface.getCanvas();
                canvas.clear(0xFFFFFFFF);
                canvas.scale(scale, scale);
                PulseDynamicIsland.drawSurface(canvas, 46.65736, 42.21930, 567, 108.56961, 1);
                assertTrue(pixels.allocN32Pixels(662 * scale, 180 * scale, false));
                assertTrue(surface.readPixels(pixels, 0, 0));
                for (int i = 0; i < rows.length; i++) {
                    int x = 0;
                    while ((pixels.getColor(x, rows[i] * scale) & 255) > 127) x++;
                    assertEquals(edges[i], x / (double) scale, 1.5);
                }
            }
        }
    }
}

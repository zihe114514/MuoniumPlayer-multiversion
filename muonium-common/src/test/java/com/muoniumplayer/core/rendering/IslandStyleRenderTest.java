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
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.EncoderPNG;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.PathDirection;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.OS;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs({OS.MAC, OS.WINDOWS})
@EnabledIfSystemProperty(named = "muonium.test.islandStyles", matches = "true")
class IslandStyleRenderTest {
    @BeforeAll
    static void fonts() {
        assertTrue(SkijaNatives.ensureLoaded(), () -> SkijaNatives.status().toString());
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
    void bothExpandedLayoutsRenderAtNormalAndSmallScales() throws Exception {
        Field canvasField = field(SkijaHost.class, "canvas"), activeField = field(SkijaHost.class, "inFrame");
        Object oldCanvas = canvasField.get(null), oldActive = activeField.get(null);
        int oldStyle = HudConfig.dynamicIslandStyle;
        Music music = new Music("晴天（20周年现场版 / Live at Taipei Arena）", "", "", 123L,
                Collections.emptyList(), Collections.emptyList(), null, 248000L, 0L, 0L, Collections.emptyList());
        music.setArtistsName("周杰伦 / Jay Chou");
        CloudMusic.PlaybackSnapshot snapshot = new CloudMusic.PlaybackSnapshot(1, 123, 57000, 248000, true, null, music);
        Path output = Path.of("build", "reports", "island-styles");
        Files.createDirectories(output);
        try (Surface surface = Surface.makeRasterN32Premul(760, 440);
             Surface artwork = Surface.makeRasterN32Premul(128, 128); Bitmap pixels = new Bitmap()) {
            canvasField.set(null, surface.getCanvas());
            activeField.setBoolean(null, true);
            artwork.getCanvas().clear(0xFF1644B0);
            artwork.getCanvas().drawRect(Rect.makeXYWH(35, 20, 50, 90), SkijaGfx.fill(0xFFF2F2F5));
            assertTrue(pixels.allocN32Pixels(760, 440, false));
            try (Image cover = artwork.makeImageSnapshot()) {
                for (int style : new int[]{8, 9}) for (double scale : new double[]{2, .75}) {
                    HudConfig.dynamicIslandStyle = style;
                    PulseDynamicIsland renderer = new PulseDynamicIsland();
                    renderer.syncStyle();
                    Canvas canvas = surface.getCanvas();
                    canvas.clear(0xFF7194BA);
                    double w = PulseDynamicIsland.designWidth() * scale, h = PulseDynamicIsland.designHeight() * scale;
                    try (io.github.humbleui.skija.PathBuilder builder = new io.github.humbleui.skija.PathBuilder();
                         io.github.humbleui.skija.Path shape = builder.addRRect(io.github.humbleui.types.RRect.makeXYWH(28, 20, (float) w, (float) h,
                                    (float) ((style == 8 ? 28 : 37) * scale)), PathDirection.CLOCKWISE).detach()) {
                        if (style == 8) ClassicMusicIsland.paintSurface(canvas, shape, 28, 20, w, h, 1, snapshot);
                        else canvas.drawPath(shape, SkijaGfx.fill(0xFF000000));
                    }
                    int saved = canvas.getSaveCount();
                    renderer.drawExpanded(canvas, null, cover, snapshot, 28, 20, scale, 1, 0,
                            PulseDynamicIsland.COVER_DURATION, 2000);
                    assertEquals(saved, canvas.getSaveCount());
                    assertTrue(surface.readPixels(pixels, 0, 0));
                    assertNotEquals(0xFF7194BA, pixels.getColor((int) (28 + w * .5), (int) (20 + h * .5)));
                    assertEquals(0xFF7194BA, pixels.getColor(0, 0));
                    try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                        Files.write(output.resolve(style + "-" + scale + ".png"), png.getBytes());
                    }
                    renderer.reset();
                }
            }
        } finally {
            HudConfig.dynamicIslandStyle = oldStyle;
            canvasField.set(null, oldCanvas);
            activeField.set(null, oldActive);
        }
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}

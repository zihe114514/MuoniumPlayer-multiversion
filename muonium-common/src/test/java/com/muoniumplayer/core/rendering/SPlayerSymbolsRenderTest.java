package com.muoniumplayer.core.rendering;

import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaHost;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.EncoderPNG;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class SPlayerSymbolsRenderTest {
    @Test
    @SuppressWarnings("unchecked")
    void vectorIconsRenderWithoutMissingPaths() throws Exception {
        PulseDynamicIslandRenderTest.fonts();
        Field canvasField = SkijaHost.class.getDeclaredField("canvas");
        Field activeField = SkijaHost.class.getDeclaredField("inFrame");
        canvasField.setAccessible(true);
        activeField.setAccessible(true);
        var names = SPlayerIcons.namesForTest();
        int height = ((names.size() + 11) / 12) * 60;
        Object previousCanvas = canvasField.get(null), previousActive = activeField.get(null);
        try (Surface surface = Surface.makeRasterN32Premul(720, height); Bitmap pixels = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvasField.set(null, canvas); activeField.set(null, true);
            for (int pass = 0; pass < 2; pass++) {
                canvas.clear(0xFF141416);
                int i = 0;
                for (String name : names) {
                    int x = i % 12 * 60 + 30, y = i / 12 * 60 + 30;
                    assertTrue(SPlayerIcons.draw(name, x, y, 25, 0xFFF5F5F7, pass == 1), name);
                    i++;
                }
                assertTrue(pixels.allocN32Pixels(720, height, false));
                assertTrue(surface.readPixels(pixels, 0, 0));
                i = 0;
                for (String name : names) {
                    int ink = 0, left = i % 12 * 60, top = i / 12 * 60;
                    for (int y = top + 10; y < top + 50; y++) {
                        for (int x = left + 10; x < left + 50; x++) {
                            if ((pixels.getColor(x, y) & 255) > 128) ink++;
                        }
                    }
                    assertTrue(ink > 0, name + ": " + ink);
                    i++;
                }
            }
            Path output = Path.of("build", "reports", "vector-icons.png");
            Files.createDirectories(output.getParent());
            try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                Files.write(output, png.getBytes());
            }
            try (Surface icon = Surface.makeRasterN32Premul(128, 128); Bitmap ink = new Bitmap()) {
                canvasField.set(null, icon.getCanvas());
                icon.getCanvas().clear(0xFF141416);
                assertTrue(SPlayerIcons.draw("hand-pinch-fill", 64, 64, 96, 0xFFF5F5F7));
                assertTrue(ink.allocN32Pixels(128, 128, false));
                assertTrue(icon.readPixels(ink, 0, 0));
                assertTrue((ink.getColor(80, 78) & 255) > 128);
                try (Image image = icon.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                    Files.write(output.resolveSibling("hand-pinch-fill.png"), png.getBytes());
                }
            }
        } finally {
            canvasField.set(null, previousCanvas); activeField.set(null, previousActive);
        }
    }
}

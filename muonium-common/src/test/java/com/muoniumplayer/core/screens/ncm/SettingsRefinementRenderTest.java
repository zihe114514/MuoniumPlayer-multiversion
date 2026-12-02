package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.ProjectPaths;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.EncoderPNG;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Surface;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import sun.misc.Unsafe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@RequiresSkijaNative
@EnabledOnOs(OS.WINDOWS)
class SettingsRefinementRenderTest {
    private static Field minecraftSingleton;
    private static Object previousMinecraft;
    @BeforeAll
    static void seedScreenHost() throws Exception {
        Unsafe unsafe = unsafe();
        for (Field field : Minecraft.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == Minecraft.class) {
                minecraftSingleton = field;
                break;
            }
        }
        assertTrue(minecraftSingleton != null, "Minecraft singleton field was not found");
        previousMinecraft = unsafe.getObject(unsafe.staticFieldBase(minecraftSingleton),
                unsafe.staticFieldOffset(minecraftSingleton));
        Minecraft fake = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        Field font = Minecraft.class.getDeclaredField("font");
        unsafe.putObject(fake, unsafe.objectFieldOffset(font), unsafe.allocateInstance(font.getType()));
        unsafe.putObject(unsafe.staticFieldBase(minecraftSingleton),
                unsafe.staticFieldOffset(minecraftSingleton), fake);
    }

    @AfterAll
    static void restoreScreenHost() throws Exception {
        if (minecraftSingleton == null) return;
        Unsafe unsafe = unsafe();
        unsafe.putObject(unsafe.staticFieldBase(minecraftSingleton),
                unsafe.staticFieldOffset(minecraftSingleton), previousMinecraft);
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }


    @Test
    void settingsStayAlignedAcrossCategoriesThemesAndWindowSizes() throws Exception {
        seedApi();
        assertTrue(SkijaNatives.ensureLoaded());
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/ui-refinement");
        Files.createDirectories(output);
        Field preset = NCMTheme.class.getDeclaredField("current");
        preset.setAccessible(true);
        Field loaded = NCMTheme.class.getDeclaredField("loaded");
        loaded.setAccessible(true);
        Object previous = preset.get(null);
        boolean wasLoaded = loaded.getBoolean(null);
        long[] nanos = {1};
        SPlayerSettingsMotion.clock(() -> nanos[0]);
        loaded.setBoolean(null, true);
        try {
            for (int[] size : new int[][]{{928,473}, {640,360}, {1280,720}}) {
                for (boolean light : new boolean[]{false, true}) {
                    preset.set(null, light ? NCMTheme.ThemePreset.PEARL_LIGHT : NCMTheme.ThemePreset.VELVET_ROSE);
                    for (int category = 0; category < HudSettingsModel.categories().length; category++) {
                        int width = size[0], height = size[1];
                        try (Surface surface = Surface.makeRasterN32Premul(width * (width == 928 ? 2 : 1), height * (width == 928 ? 2 : 1))) {
                            Canvas canvas = surface.getCanvas();
                            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
                            sheet.setBounds(width, height);
                            sheet.onInit();
                            set(sheet, "activeCategory", HudSettingsModel.categories()[category].title);
                            for (int frame = 0; frame < 8; frame++) {
                                nanos[0] += 50_000_000;
                                assertTrue(SkijaGfx.renderTo(canvas, () -> {
                                    canvas.clear(light ? 0xFFE6E6E9 : 0xFF111114);
                                    canvas.save();
                                    canvas.scale(width == 928 ? 2 : 1, width == 928 ? 2 : 1);
                                    sheet.renderWidget(-1e6, -1e6, 0);
                                    canvas.restore();
                                }));
                            }
                            var body = (com.muoniumplayer.core.rendering.ui.container.ScrollPanel) get(sheet, "body");
                            double bottom = Double.NEGATIVE_INFINITY;
                            for (var row : body.getChildren()) {
                                assertTrue(row.getHeight() > 0);
                                assertTrue(row.getY() >= bottom - .1);
                                assertEquals(body.getWidth(), row.getWidth(), .1);
                                bottom = row.getY() + row.getHeight();
                                if (row.getClass().getSimpleName().equals("SettingRow")) {
                                    var control = (com.muoniumplayer.core.rendering.ui.AbstractWidget<?>) get(row, "control");
                                    assertTrue(control.getX() >= row.getX());
                                    assertTrue(control.getX() + control.getWidth() <= row.getX() + row.getWidth());
                                    assertTrue(control.getY() >= row.getY());
                                    assertTrue(control.getY() + control.getHeight() <= bottom);
                                }
                            }
                            if (width == 928) {
                                try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
                                    Files.write(output.resolve((light ? "light-" : "dark-") + category + ".png"), png.getBytes());
                                }
                            }
                            sheet.flush();
                        }
                    }
                }
            }
        } finally {
            preset.set(null, previous);
            loaded.setBoolean(null, wasLoaded);
            SPlayerSettingsMotion.clock(null);
        }
    }

    @Test
    void textFittingAndBaselinesUseTheRenderedFont() throws Exception {
        seedApi();
        assertTrue(SkijaNatives.ensureLoaded());
        FontManager.loadFonts();
        for (var font : new com.muoniumplayer.core.rendering.font.CFontRenderer[]{
                FontManager.pf16, FontManager.pf18, FontManager.pf24bold}) {
            var ink = font.getGlyphBounds("国");
            assertNotNull(ink);
            assertEquals(40, font.centeredY(40) + (ink.getTop() + ink.getBottom()) * .5, .01);
            for (String title : new String[]{"中文和 Music 混合排版", "A long song title with punctuation", "你好🙂音乐"}) {
                for (double width : new double[]{0, 2, 12, 30, 72}) {
                    String shown = SPlayerStyle.truncate(font, title, width);
                    assertTrue(font.getStringWidthD(shown) <= width + .01);
                    assertFalse(shown.contains("...…"));
                    assertSame(shown, SPlayerStyle.truncate(font, title, width));
                    if (shown.length() > 1 && shown.endsWith("…"))
                        assertFalse(Character.isHighSurrogate(shown.charAt(shown.length() - 2)));
                }
            }
        }
    }

    @Test
    void searchNavigationAndInlineParameterExpansionWork() throws Exception {
        seedApi();
        assertTrue(SkijaNatives.ensureLoaded());
        FontManager.loadFonts();
        long[] nanos = {1};
        SPlayerSettingsMotion.clock(() -> nanos[0]);
        try (Surface surface = Surface.makeRasterN32Premul(928, 473)) {
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.setBounds(928, 473);
            sheet.onInit();
            set(sheet, "activeCategory", HudSettingsModel.categories()[0].title);
            settle(surface.getCanvas(), sheet, nanos);
            List<?> rows = (List<?>) get(sheet, "rows");
            boolean sliderChecked = false, choiceChecked = false;
            for (Object value : rows) {
                var row = (com.muoniumplayer.core.rendering.ui.AbstractWidget<?>) value;
                var entry = (HudSettingsModel.Entry) get(row, "entry");
                if (!sliderChecked && entry.kind == HudSettingsModel.Kind.SLIDER) {
                    double height = row.getHeight();
                    assertTrue(row.onMouseClicked(1, 1, 1));
                    assertTrue(row.getHeight() > height);
                    var control = (com.muoniumplayer.core.rendering.ui.AbstractWidget<?>) get(row, "control");
                    assertTrue(control.getY() > row.getY() + height * .5);
                    assertTrue(row.onMouseClicked(1, 1, 1));
                    assertEquals(height, row.getHeight(), .01);
                    sliderChecked = true;
                }
                if (!choiceChecked && entry.kind == HudSettingsModel.Kind.CHOICE && entry.getChoices().length > 0) {
                    var control = (com.muoniumplayer.core.rendering.ui.AbstractWidget<?>) get(row, "control");
                    assertTrue(control.onMouseClicked(1, 1, 0));
                    assertSame(entry, get(sheet, "openChoice"));
                    settle(surface.getCanvas(), sheet, nanos);
                    sheet.handleEscape();
                    assertNull(get(sheet, "openChoice"));
                    choiceChecked = true;
                }
            }
            assertTrue(sliderChecked && choiceChecked);
            var search = (TextFieldWidget) get(sheet, "search");
            search.setText("灵动岛");
            settle(surface.getCanvas(), sheet, nanos);
            var results = (com.muoniumplayer.core.rendering.ui.container.ScrollPanel) get(sheet, "searchList");
            assertFalse(results.getChildren().isEmpty());
            assertTrue(results.getChildren().get(0).onMouseClicked(1, 1, 0));
            settle(surface.getCanvas(), sheet, nanos);
            assertEquals("", search.getText());
            assertEquals("灵动岛", get(sheet, "activeCategory"));
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    private static void settle(Canvas canvas, SPlayerSettingsSheet sheet, long[] nanos) {
        for (int frame = 0; frame < 8; frame++) {
            nanos[0] += 50_000_000;
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                canvas.clear(0xFF111114);
                sheet.renderWidget(-1e6, -1e6, 0);
            }));
        }
    }

    private static Object get(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
    private static void seedApi() {
        OpenAPI.setInstance(new OpenAPI() {
            public void registerEvent(EventHandler handler) {}
            public void unregisterEvent(EventHandler handler) {}
            public void registerFeature(Object feature) {}
            public void displayScreen(ExtensionScreen screen) {}
            public void printMessage(String message) {}
            public ValueManager getValueManager() { return null; }
            public GLStateManager getGLStateManager() { return new ProbeGl(); }
            public ShaderUtil getShaderUtil() { return null; }
            public FontUtil getFontUtil() { return null; }
            public RenderUtil getRenderUtil() { return null; }
        });
    }

    private static final class ProbeGl implements GLStateManager {
        public void pushMatrix() { SkijaGfx.pushMatrix(); }
        public void popMatrix() { SkijaGfx.popMatrix(); }
        public void pushAttrib() { SkijaGfx.pushAttrib(); }
        public void popAttrib() { SkijaGfx.popAttrib(); }
        public void resetColor() { SkijaGfx.resetColor(); }
        public void translate(double x, double y, double z) { SkijaGfx.translate(x, y); }
        public void scale(double x, double y, double z) { SkijaGfx.scale(x, y); }
        public void rotate(float angle, float x, float y, float z) { SkijaGfx.rotateZ(angle); }
        public void color(float r, float g, float b, float a) { SkijaGfx.setColor(r, g, b, a); }
        public void alphaFunc(int func, float ref) {}
        public void blendFunc(int srcFactor, int dstFactor) {}
        public void tryBlendFuncSeparate(int s, int d, int sa, int da) {}
        public void shadeModel(int mode) {}
        public void matrixMode(int mode) {}
        public void loadIdentity() {}
        public void ortho(double l, double r, double b, double t, double n, double f) {}
        public void clear(int mask) {}
        public void clearColor(float r, float g, float b, float a) {}
        public void clearDepth(double depth) {}
        public void viewport(int x, int y, int w, int h) {}
        public void colorMask(boolean r, boolean g, boolean b, boolean a) {}
        public void depthMask(boolean flag) {}
        public void bindTexture(int texture) {}
        public void deleteTexture(int texture) {}
        public int generateTexture() { return 0; }
        public void setActiveTexture(int unit) {}
        public void callList(int list) {}
        public void enableBlend() {}
        public void disableBlend() {}
        public void enableAlpha() {}
        public void disableAlpha() {}
        public void enableTexture2D() {}
        public void disableTexture2D() {}
        public void enableDepth() {}
        public void disableDepth() {}
        public void enableCull() {}
        public void disableCull() {}
        public void enableLighting() {}
        public void disableLighting() {}
        public void enableColorMaterial() {}
    }

}

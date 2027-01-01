package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.texture.AbstractTexture;
import com.muoniumplayer.render.skija.SkijaImages;
import com.muoniumplayer.core.rendering.PlayerQueueIcons;
import com.muoniumplayer.core.rendering.ui.widgets.IconWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.ApiHost;
import com.muoniumplayer.testsupport.ProjectPaths;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.EncoderPNG;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 搜索结果页的离屏渲染探针：不出网，直接往列表里塞固定歌曲，验证 SPlayer 的两处版式。
 *
 * <ul>
   <li>{@code STabs type="bar"}：页签宽度随文字自适应、指示条是 24×3 的胶囊落在当前项中心，
       切换时 320ms 滑过去（不是旧的消失、新的出现）；</li>
   <li>紧凑歌曲行的序号列：一位数与两位数的序号墨迹中心同 x，
       之前是右对齐贴着封面，一位数左边空出一大截。</li>
 * </ul>
 *
 * <p>依赖本树的 {@code Minecraft} 类，所以留在 26.3 树内。</p>
 */
@RequiresSkijaNative
@EnabledOnOs(OS.WINDOWS)
class MusicSearchResultsPanelRenderProbeTest {

    /** 贴近实机：1920 窗口、GUI scale 2 时播放器内容区约 928 逻辑宽。 */
    private static final int WIDTH = 928;
    private static final int HEIGHT = 473;
    private static final int SETTLE_FRAMES = 20;
    private static final long SETTLE_FRAME_SLEEP_MS = 40L;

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

    /** 还回测试前那一格 OpenAPI 与 SharedConstants.api：进程级单例不还原会污染后面的类。 */
    @AfterAll
    static void restoreApiHost() {
        if (apiSeeded) ApiHost.restore(previousApi);
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }

    @Test
    void inlineSearchOnlySubmitsFocusedInputAndEscapePreservesDraft() {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        List<String> submitted = new ArrayList<>();
        var input = new SPlayerSearchField().onSubmit(submitted::add);
        input.setText("  故事  ");
        input.onKeyTypedReceived('\0', com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_RETURN);
        assertTrue(submitted.isEmpty());
        input.requestFocus();
        assertTrue(input.onKeyTypedReceived('\0', com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_ESCAPE));
        assertEquals("  故事  ", input.text());
        assertTrue(!input.isFocused() && submitted.isEmpty());
        input.requestFocus();
        assertTrue(input.onKeyTypedReceived('\0', com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_RETURN));
        assertEquals(List.of("故事"), submitted);
        assertTrue(!input.isFocused());
    }

    @Test
    void favoritesReuseOnlySettledCardsAndKeepLiveCoversAndInput() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        boolean raster = SkijaImages.usesRasterTextures(), portable = SkijaImages.recordingPortable();
        int handle = SkijaImages.newRasterHandle();
        var texture = new AbstractTexture() {
            @Override public int getGlTextureId() {
                SkijaGfx.setBoundTexture(handle);
                return handle;
            }
            @Override public void linearFilter() { SkijaGfx.setLinearFiltering(true); }
        };
        List<PlayList> samples = new ArrayList<>();
        var manager = TextureManager.getInstance();
        try (Surface surface = Surface.makeRasterN32Premul(784, 391)) {
            SkijaImages.useRasterTextures(true);
            SkijaImages.recordPortable(true);
            SkijaImages.uploadArgb(handle, 1, 1, new int[]{0xFF326699});
            for (int i = 0; i < 46; i++) {
                var songList = new PlayList(-640000000L - i, "收藏测量 " + i, "", 42, 0, null, "", 0);
                samples.add(songList);
                manager.loadTexture(songList.getCoverLocation(), texture);
            }
            FavoritesPanel page = new FavoritesPanel(samples, List.of(), List.of());
            page.setBounds(0, 0, 784, 391);
            page.onInit();
            ScrollPanel grid = (ScrollPanel) get(page, "grid");
            Canvas canvas = surface.getCanvas();
            assertTrue(SkijaGfx.renderTo(canvas, () -> page.renderWidget(-1, -1, 0)));
            page.finishTransientAnimations();
            assertEquals(8, grid.getChildren().get(0).getChildren().size());
            var first = grid.getChildren().get(0).getChildren().get(0);
            var next = grid.getChildren().get(0).getChildren().get(1);
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                for (int i = 0; i < 18; i++) page.renderWidget(-1, -1, 0);
            }));
            assertEquals(true, get(first, "cached"));
            assertTrue(SkijaGfx.renderTo(canvas, () -> page.renderWidget(first.getX() + 10, first.getY() + 10, 0)));
            assertEquals(false, get(first, "cached"));
            assertEquals(true, get(next, "cached"));
            SkijaImages.uploadArgb(handle, 1, 1, new int[]{0xFFAA5500});
            assertTrue(SkijaGfx.renderTo(canvas, () -> page.renderWidget(-1, -1, 0)));
            try (Bitmap bitmap = new Bitmap()) {
                assertTrue(bitmap.allocN32Pixels(784, 391));
                assertTrue(surface.readPixels(bitmap, 0, 0));
                assertEquals(0xFFAA5500, bitmap.getColor((int) next.getX() + 34, (int) next.getY() + 36));
            }
            grid.scrollToOffsetImmediately(200);
            assertTrue(SkijaGfx.renderTo(canvas, () -> page.renderWidget(-1, -1, 0)));
            assertTrue(grid.actualScrollOffset > 0);
            page.setBounds(0, 0, 390, 391);
            assertTrue(SkijaGfx.renderTo(canvas, () -> page.renderWidget(-1, -1, 0)));
            assertEquals(3, grid.getChildren().get(0).getChildren().size());
        } finally {
            FavoriteCardCache.clear();
            for (var item : samples) manager.mapTextureObjects.remove(item.getCoverLocation(), texture);
            SkijaImages.deleteRaster(handle);
            SkijaImages.recordPortable(portable);
            SkijaImages.useRasterTextures(raster);
        }
    }

    @Test
    void tabsSlideAndIndexColumnIsCentered() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/music-search-results-probe");
        Files.createDirectories(output);

        // 固定数据走生产结果排版，确保行距、序号列与实际搜索页一致。
        MusicSearchResultsPanel panel = new MusicSearchResultsPanel("东北爱情故事",
                com.muoniumplayer.core.ncm.music.MusicPlatform.NETEASE,
                com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService.Category.SONG);
        panel.onInit();
        ScrollPanel results = (ScrollPanel) get(panel, "results");
        List<Music> songs = new ArrayList<>();
        for (int i = 1; i <= 12; i++) songs.add(track("歌曲 " + i, "歌手 " + i));
        var songItems = UnifiedMusicSearchService.class.getDeclaredMethod("songItems", List.class);
        songItems.setAccessible(true);
        @SuppressWarnings("unchecked")
        var items = (List<UnifiedMusicSearchService.Item>) get(panel, "items");
        @SuppressWarnings("unchecked")
        var fixedSongs = (List<UnifiedMusicSearchService.Item>) songItems.invoke(null, songs);
        items.addAll(fixedSongs);
        var rebuild = MusicSearchResultsPanel.class.getDeclaredMethod("renderResults");
        rebuild.setAccessible(true);
        rebuild.invoke(panel);
        // onInit 会真的发一次搜索，把内容槽切进「搜索中」态：状态层盖在上面，
        // 行就算塞进 results 也画不出来。探针自己把内容层切成可见。
        ((com.muoniumplayer.core.screens.ncm.panels.SPlayerContentSlot) get(panel, "contentSlot"))
                .snapToContent();
        panel.setBounds(0, 0, WIDTH, HEIGHT);
        panel.setAlpha(1f);

        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                for (int frame = 0; frame < SETTLE_FRAMES; frame++) {
                    canvas.clear(0xFF17171A);
                    panel.renderWidget(-1e6, -1e6, 0);
                    sleep();
                }
            }), "renderTo rejected the canvas");
            write(surface, output.resolve("songs-928x473.png"));

            byte[] pixels = readPixels(surface);
            assertIndexColumnIsCentered(pixels, panel);
            assertRowActionsInside(results.getChildren().get(0));
            assertTabGeometry(panel);
            var font = SPlayerStyle.text3xl();
            String longTitle = "夜间公路 · 城市与海岸\n" + "听见风的声音".repeat(20);
            String fitted = SPlayerStyle.fitTitle(font, longTitle, 160);
            assertTrue(fitted.endsWith("…") && !fitted.endsWith("...…") && !fitted.contains("\n"));
            assertTrue(font.getStringWidthD(fitted) <= 160);
            assertEquals("", SPlayerStyle.fitTitle(font, longTitle, 1));

            Panel host = new Panel();
            DetailHeader header = new DetailHeader().title(() -> longTitle)
                    .titleIcons(SPlayerIcons.MUSIC, SPlayerIcons.MUSIC)
                    .cover(new RoundedImageWidget(0, 0, 1, 1), false);
            host.addChild(header);
            for (int width : new int[]{350, WIDTH}) {
                host.setBounds(0, 0, width, HEIGHT);
                header.resetCollapse();
                assertTrue(SkijaGfx.renderTo(canvas, () -> {
                    canvas.clear(0xFF17171A);
                    host.renderWidget(-1e6, -1e6, 0);
                }));
                assertEquals(width < DetailHeader.COMPACT_BELOW ? 1.0 : 0.0, (Double) get(header, "t"), .001);
                Object titleLine = get(header, "titleLine");
                String actual = (String) get(titleLine, "preview");
                assertTrue(actual.endsWith("…") && !actual.contains("\n"));
                assertEquals(SPlayerStyle.pageTitle(), get(titleLine, "measuredFont"));
                assertTrue(SPlayerStyle.pageTitle().getStringWidthD(actual) <= (Double) get(titleLine, "budget"));
                write(surface, output.resolve("detail-" + width + ".png"));
            }

            var category = MusicSearchResultsPanel.class.getDeclaredField("category");
            category.setAccessible(true);
            category.set(panel, UnifiedMusicSearchService.Category.PLAYLIST);
            var factory = UnifiedMusicSearchService.class.getDeclaredMethod("fromPlayList",
                    MusicPlatform.class, UnifiedMusicSearchService.Category.class, PlayList.class);
            factory.setAccessible(true);
            items.clear();
            for (int i = 1; i <= 20; i++) {
                PlayList sample = new PlayList(i, i % 2 == 0 ? longTitle : "午后散步 " + i,
                        "", 32, 0L, null, i == 1 ? "城市电台的超长作者名称".repeat(6) : "城市电台", 0L);
                items.add((UnifiedMusicSearchService.Item) factory.invoke(null, MusicPlatform.NETEASE,
                        UnifiedMusicSearchService.Category.PLAYLIST, sample));
            }
            rebuild.invoke(panel);
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                for (int frame = 0; frame < SETTLE_FRAMES; frame++) {
                    canvas.clear(0xFF17171A);
                    panel.renderWidget(-1e6, -1e6, 0);
                    sleep();
                }
            }));
            assertTrue(results.getChildren().get(1).getX() >= results.getChildren().get(0).getX()
                    + results.getChildren().get(0).getWidth());
            write(surface, output.resolve("playlists.png"));
            // 复现 1280 窗口下小数间距曾把第五列挤到下一行的情况。
            for (double width : new double[]{486.4, 486.5, 487, 638.75, 928}) {
                panel.setBounds(0, 0, width, HEIGHT);
                assertTrue(SkijaGfx.renderTo(canvas, () -> panel.renderWidget(-1e6, -1e6, 0)));
                int columns = Math.max(1, (int) Math.floor((results.getWidth() + SPlayerStyle.px(16))
                        / SPlayerStyle.px(156)));
                AbstractWidget<?> first = results.getChildren().get(0);
                String byline = (String) get(first, "shownDetail");
                assertTrue(byline.endsWith("32 首") && !byline.contains("..."));
                assertTrue(SPlayerStyle.textXs(false).getStringWidthD(byline) <= first.getWidth() - SPlayerStyle.px(20));
                AbstractWidget<?> last = results.getChildren().get(columns - 1);
                assertEquals(first.getY(), last.getY(), .01);
                assertTrue(results.getChildren().get(columns).getY() > first.getY());
            }
        }
    }

    private static void assertRowActionsInside(AbstractWidget<?> row) {
        IconWidget add = null, next = null;
        for (AbstractWidget<?> child : row.getChildren()) {
            if (child instanceof IconWidget icon && !icon.isHidden()) {
                if (PlayerQueueIcons.PLAY_NEXT.equals(icon.getIcon())) next = icon;
                if (PlayerQueueIcons.ADD_TO_PLAYLIST.equals(icon.getIcon())) add = icon;
            }
        }
        assertTrue(add != null && next != null);
        assertTrue(next.getX() > row.getX() + MusicWidget.TRACK_ROW_COVER_LEFT_INSET + 24);
        assertTrue(next.getX() + next.getWidth() < add.getX());
        assertTrue(add.getX() + add.getWidth() < row.getX() + row.getWidth() - MusicWidget.durationSlotWidth(false));
    }

    /** 一位数与两位数的序号，墨迹中心要落在同一个 x 上。 */
    private static void assertIndexColumnIsCentered(byte[] pixels, MusicSearchResultsPanel panel) throws Exception {
        ScrollPanel results = (ScrollPanel) get(panel, "results");
        List<AbstractWidget<?>> rows = results.getChildren();
        assertTrue(rows.size() >= 11, "至少要有 11 行才能比较一位数与两位数，实际 " + rows.size());
        double one = inkCenterX(pixels, rows.get(0));
        double two = inkCenterX(pixels, rows.get(10));
        System.out.printf("[search results probe] index ink center: 1-digit=%.1f 2-digit=%.1f%n", one, two);
        assertEquals(one, two, 1.5, "序号列应当居中：一位数与两位数的墨迹中心要同 x");
    }

    /** 量某一行的序号墨迹（行内最左侧那段有颜色的像素）的水平中心。 */
    private static double inkCenterX(byte[] pixels, AbstractWidget<?> row) {
        int x0 = (int) Math.floor(row.getX());
        int x1 = x0 + (int) MusicWidget.TRACK_ROW_COVER_LEFT_INSET;
        int y0 = (int) Math.round(row.getY());
        int y1 = y0 + (int) Math.round(row.getHeight());
        assertTrue(y0 >= 0 && y1 <= HEIGHT, "待测序号必须整行落在截图内，实际 y=" + y0 + ".." + y1);
        int background = rgb(pixels, x0 + 2, y0 + 2);
        int left = -1, right = -1;
        for (int x = x0; x < x1; x++) {
            for (int y = y0; y < y1; y++) {
                if (Math.abs(luminance(pixels, x, y) - luminance(background)) > 60) {
                    if (left < 0) left = x;
                    right = x;
                    break;
                }
            }
        }
        assertTrue(left >= 0, "第 " + row + " 行没量到序号墨迹");
        return (left + right) * .5;
    }

    private static OpenAPI previousApi;
    private static boolean apiSeeded;

    /** 页签宽度随文字自适应；指示条落在激活项中心，宽 24px。 */
    private static void assertTabGeometry(MusicSearchResultsPanel panel) throws Exception {
        List<AbstractWidget<?>> tabs = new ArrayList<>();
        Object indicator = null;
        for (AbstractWidget<?> child : panel.getChildren()) {
            String type = child.getClass().getSimpleName();
            if (type.equals("CategoryTab")) tabs.add(child);
            if (type.equals("TabIndicator")) indicator = child;
        }
        assertEquals(4, tabs.size(), "应当有 4 个分类页签");
        assertTrue(indicator != null, "缺少滑动指示条");
        AbstractWidget<?> first = tabs.get(0), second = tabs.get(1);
        assertTrue(second.getX() > first.getX() + first.getWidth(),
                "页签应当按文字宽度依次排开，不该是等宽");
        double center = (Double) get(indicator, "center");
        assertEquals(first.getX() + first.getWidth() * .5, center, .5,
                "指示条中心应当落在激活页签（第一个）的中心");
    }

    private static Music track(String name, String artist) {
        List<com.muoniumplayer.core.ncm.music.dto.Artist> artists = List.of(
                new com.muoniumplayer.core.ncm.music.dto.Artist(1L, artist, List.of(), List.of()));
        com.muoniumplayer.core.ncm.music.dto.Album album =
                new com.muoniumplayer.core.ncm.music.dto.Album(1L, "专辑", "", List.of());
        return new Music(name, name, "", (long) name.hashCode(), artists, List.of(), album,
                200_000L, 0L, 0L, List.of());
    }

    private static void sleep() {
        try {
            Thread.sleep(SETTLE_FRAME_SLEEP_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static byte[] readPixels(Surface surface) {
        Bitmap bitmap = new Bitmap();
        bitmap.allocPixels(ImageInfo.makeN32Premul(WIDTH, HEIGHT));
        assertTrue(surface.readPixels(bitmap, 0, 0), "readPixels 失败");
        byte[] pixels = bitmap.readPixels();
        bitmap.close();
        return pixels;
    }

    private static int rgb(byte[] pixels, int x, int y) {
        int index = (y * WIDTH + x) * 4;
        return ((pixels[index + 2] & 0xFF) << 16) | ((pixels[index + 1] & 0xFF) << 8) | (pixels[index] & 0xFF);
    }

    private static int luminance(byte[] pixels, int x, int y) {
        int c = rgb(pixels, x, y);
        return (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
    }

    private static int luminance(int c) {
        return (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
    }

    private static Object get(Object target, String name) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                // 往父类找。
            }
        }
        throw new NoSuchFieldException(target.getClass().getSimpleName() + "." + name);
    }

    private static void write(Surface surface, Path file) throws Exception {
        try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
            assertTrue(png != null && png.getBytes().length > 2048, "PNG 输出为空");
            Files.write(file, png.getBytes());
        }
        System.out.println("[search results probe] " + file.toAbsolutePath());
    }

    private static void seedApi() {
        OpenAPI stub = new com.muoniumplayer.compat.mc.GameOpenAPI() {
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
        };
        if (!apiSeeded) { previousApi = OpenAPI.getInstance(); apiSeeded = true; }
        ApiHost.install(stub);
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

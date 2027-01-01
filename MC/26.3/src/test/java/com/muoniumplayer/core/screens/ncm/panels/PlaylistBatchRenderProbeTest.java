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
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Artist;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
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
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 歌单页「批量管理」的离屏探针：不出网，把固定歌曲塞进一张本地单，进入批量模式后真渲染、真点击。
 *
 * <p>钉的是人工验收报的「批量管理不能使用」那一类断点：进了批量模式操作栏不出现、点行勾不上、
 * 全选/反选不生效、操作栏被别的控件挡住点不到。每一步都读真实的 {@link TrackBatch} 选择集与
 * 控件几何，不靠读源码。</p>
 *
 * <p>依赖本树的 {@code Minecraft} 类，所以留在 26.3 树内。</p>
 */
@RequiresSkijaNative
@EnabledOnOs(OS.WINDOWS)
class PlaylistBatchRenderProbeTest {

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
    void reopeningKeepsTheGridAndEscapeDoesNotWalkHistory() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        PlayList sample = new PlayList(70L, "原位重开", "", 0, 0L, null, "简介", 0L);
        HomePanel home = new HomePanel(List.of(sample), "推荐");
        home.setBounds(0, 0, WIDTH, HEIGHT);
        NCMScreen screen = new NCMScreen();
        screen.setCurrentPanel(home);
        Method apply = HomePanel.class.getDeclaredMethod("applyPendingLayout");
        Method build = HomePanel.class.getDeclaredMethod("buildPendingCards");
        apply.setAccessible(true);
        build.setAccessible(true);
        apply.invoke(home);
        build.invoke(home);
        ScrollPanel grid = home.scrollPanel;
        assertNotNull(grid);
        int size = grid.getChildren().size();
        assertTrue(size > 0);
        Object card = grid.getChildren().get(size - 1);
        for (int i = 0; i < 3; i++) {
            home.onHostClosed();
            home.onHostOpened();
            apply.invoke(home);
            assertTrue(grid == home.scrollPanel);
            assertTrue(card == grid.getChildren().get(size - 1));
        }
        HomePanel result = HomePanel.playlistSearch(List.of(sample), "搜索", "歌曲");
        screen.setCurrentPanel(result);
        screen.navigateBack();
        assertTrue(screen.getCurrentPanel() == home);
        screen.navigateForward();
        assertTrue(screen.canNavigateBack());
        screen.keyTyped('\0', Keyboard.KEY_ESCAPE);
        assertTrue((boolean) get(screen, "closing"));
        assertTrue(screen.getCurrentPanel() == result);
        assertTrue(screen.canNavigateBack());
    }

    @Test
    void openingTextUsesSkiaBoundsAndThePlaceholderDoesNotAccumulateScreenAlpha() {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        var ink = FontManager.pf16.getGlyphBounds("国");
        assertNotNull(ink);
        double y = SPlayerStyle.centeredTextY(FontManager.pf16, 15);
        assertEquals(15, y + ink.getTop() + ink.getHeight() * .5, 1e-5);
        Panel header = new Panel().setBounds(0, 0, 180, 32);
        var hint = new TextFieldWidget(FontManager.pf16).drawUnderline(false)
                .setPlaceholder("搜索歌曲").setEnabled(false).setBounds(0, 0, 180, 32);
        hint.setColor(0xffffff);
        header.addChild(hint);
        try (Surface surface = Surface.makeRasterN32Premul(180, 32); Bitmap image = new Bitmap()) {
            assertTrue(image.allocN32Pixels(180, 32));
            int[] peaks = new int[4];
            assertTrue(SkijaGfx.renderTo(surface.getCanvas(), () -> {
                for (int i = 0; i < peaks.length; i++) {
                    surface.getCanvas().clear(0);
                    header.setAlpha(i == 0 ? 1 : .2f);
                    if (i == 3) header.paintLayer(() -> hint.onRender(-1, -1));
                    else hint.onRender(-1, -1);
                    assertTrue(surface.readPixels(image, 0, 0));
                    for (int row = 0; row < 32; row++) {
                        for (int x = 0; x < 180; x++) {
                            peaks[i] = Math.max(peaks[i], image.getColor(x, row) >>> 24);
                        }
                    }
                }
            }));
            assertTrue(peaks[0] > 15);
            assertEquals(peaks[0] * .2, peaks[1], 2);
            assertEquals(peaks[1], peaks[2]);
            assertEquals(peaks[0], peaks[3]);
            assertEquals(.2f, header.getAlpha());
        }
    }

    @Test
    void sidebarPublishesRegisteredRowsInOrderEvenWhenKeysRepeat() {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        NavigateBar bar = new NavigateBar();
        SidebarTransitions batch = new SidebarTransitions(bar, null, true, "test");
        PlaylistItem first = new PlaylistItem("A", () -> "A", () -> {});
        PlaylistItem second = new PlaylistItem("D", () -> "B", () -> {});
        NavigateBar.SectionHeader header = new NavigateBar.SectionHeader("分组", false);
        List<AbstractWidget<?>> rows = bar.playlistPanel.getChildren();
        int before = rows.size();
        batch.addSidebarRow("local:1", first);
        batch.addSidebarSection("section:local", header);
        batch.addSidebarRow("local:1", second);
        assertEquals(before, rows.size());
        batch.publish();
        assertEquals(List.of(first, header, second), rows.subList(before, rows.size()));
        assertTrue(first.getParent() == bar.playlistPanel && second.getParent() == bar.playlistPanel);
    }

    @Test
    void onlyMotionInsideTheHoveredCoverKeepsTheGridSnapshot() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        PlayList first = new PlayList(70L, "上一张", "", 0, 0L, null, "简介", 0L);
        PlayList second = new PlayList(71L, "下一张", "", 0, 0L, null, "简介", 0L);
        HomePanel home = new HomePanel(List.of(first, second), "推荐");
        home.setBounds(0, 0, WIDTH, HEIGHT);
        new NCMScreen().setCurrentPanel(home);
        Method apply = findMethod(HomePanel.class, "applyPendingLayout");
        Method build = findMethod(HomePanel.class, "buildPendingCards");
        apply.setAccessible(true);
        build.setAccessible(true);
        apply.invoke(home);
        build.invoke(home);
        build.invoke(home);
        ScrollPanel grid = home.scrollPanel;
        grid.setBounds(0, 0, WIDTH, HEIGHT);
        grid.finishTransientAnimations();
        List<PlaylistWidget> cards = grid.getChildren().stream().filter(PlaylistWidget.class::isInstance)
                .map(PlaylistWidget.class::cast).toList();
        assertEquals(2, cards.size());
        PlaylistWidget card = cards.get(0);
        PlayerEntrance page = (PlayerEntrance) get(home, "pageEntrance");
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            assertTrue(SkijaGfx.renderTo(surface.getCanvas(), () -> {
                // The greeting first takes the grid width, then the cards wrap onto their own row.
                for (int frame = 0; frame < 3; frame++) grid.renderWidget(-1, -1, 0);
                double x = card.getX() + card.getWidth() * .5;
                double y = card.getY() + card.getWidth() * .5;
                assertFalse(home.keepsCoverHover(x, y, x + 1, y));
                grid.renderWidget(x, y, 0);
                assertTrue(card.emphasizeAnim > 0 && card.emphasizeAnim < 1, "entry begins on this frame");
                assertFalse(home.keepsCoverHover(x, y, x + 1, y));
                for (int frame = 0; frame < SETTLE_FRAMES; frame++) grid.renderWidget(x, y, 0);
                assertTrue(card.keepsCoverHover(x + 1, y - 1), "card hover must settle first");
                // Rendering the grid alone omits HomePanel.onRender, which advances the page entrance.
                // Supply the omitted ticks without a real-time sleep or a production fast path.
                long start = System.nanoTime();
                for (int frame = 0; frame <= SETTLE_FRAMES; frame++) {
                    page.advance(start + frame * 60_000_000L, 1.0);
                }
                assertTrue(home.isIdleGrid(), "both the page and viewport must now be settled");
                assertTrue(home.keepsCoverHover(x, y, x + 1, y - 1));
                assertFalse(home.keepsCoverHover(x, grid.getY() - 1, x, y));
                assertFalse(home.keepsCoverHover(x, y, card.getX() + 1, y));
                assertFalse(home.keepsCoverHover(x, y, x, card.getY() + card.getHeight() - 1));
                assertFalse(home.keepsCoverHover(x, y, cards.get(1).getX() + 10, y));
                grid.renderWidget(cards.get(1).getX() + 10, y, 0);
                assertTrue(card.emphasizeAnim < 1 && cards.get(1).emphasizeAnim > 0,
                        "old and new cards hand off within the same frame");
                grid.targetScrollOffset = 10;
                assertFalse(home.keepsCoverHover(x, y, x + 1, y));
            }));
        }
    }

    @Test
    void batchModeBarAppearsAndSelectionWorks() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/playlist-batch-probe");
        Files.createDirectories(output);

        // searchMode + 预填曲目：loadMusicsWithCallback 同步回调，不出网。localPlaylist 让「从歌单移除」成立。
        PlayList playlist = new PlayList(7_000_001L, "批量探针歌单", "", 12, 0L, null,
                "清晨的通勤歌单\r\n第一辑\n给今天一个好心情", 0L);
        playlist.setLocalPlaylist(true);
        playlist.setSearchMode(true);
        playlist.musics = new CopyOnWriteArrayList<>();
        String[] tiers = {"higher", "hires", "lossless", "standard"};
        for (int i = 0; i < 12; i++) {
            Music song = track("歌曲 " + (i + 1), "歌手 " + (i + 1));
            var metadata = new com.google.gson.JsonObject();
            metadata.addProperty("maxBrLevel", tiers[i % tiers.length]);
            song.applyNeteaseMetadata(metadata, null);
            song.setVipRestricted(i % 3 == 1);
            playlist.musics.add(song);
        }
        playlist.setMusicsLoaded(true);

        PlaylistPanel panel = new PlaylistPanel(playlist, false);
        panel.onInit();
        panel.setBounds(0, 0, WIDTH, HEIGHT);
        panel.setAlpha(1f);

        TrackBatch batch = (TrackBatch) get(panel, "trackBatch");
        assertNotNull(batch, "歌单页没有批量会话");

        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            // 虚拟列表只绑定歌曲。末尾给浮动按钮留出的第 13 行计入滚动长度，不实例化控件。
            PlaylistViewport viewport = (PlaylistViewport) get(panel, "musicsPanel");
            for (int round = 0; round < 8 && rows(panel).size() < 12; round++) settle(canvas, panel);
            assertEquals(12, viewport.uniformRowCount());
            assertEquals(13 * 30.0, viewport.uniformContentLength(), "歌曲和底部留白的总高度");
            assertEquals(12, rows(panel).size(), "当前视口应绑定所有 12 首歌");
            for (int i = 0; i < 12; i++) assertEquals(i, ((MusicWidget) rows(panel).get(i)).sourceIndex());
            write(surface, output.resolve("01-normal.png"));

            // ── 进入批量模式 ────────────────────────────────────────────────
            batch.enter();
            // 逐帧盯：操作栏的显隐、它自己的 bounds、行首复选框有没有画出来。
            AbstractWidget<?> bar = batchBar(panel);
            assertNotNull(bar, "歌单页里找不到批量操作栏");
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                for (int frame = 0; frame < SETTLE_FRAMES; frame++) {
                    canvas.clear(0xFF000000 | SPlayerStyle.surface());
                    panel.renderWidget(-1e6, -1e6, 0);
                    System.out.printf("[batch probe] frame %2d batchActive=%s barHidden=%s bar=(%.1f,%.1f %.1fx%.1f) alpha=%.2f%n",
                            frame, batch.isActive(), bar.isHidden(), bar.getX(), bar.getY(),
                            bar.getWidth(), bar.getHeight(), bar.getAlpha());
                    sleep();
                }
            }), "renderTo rejected the canvas");
            write(surface, output.resolve("02-batch-entered.png"));
            assertFalse(bar.isHidden(), "进入批量模式后操作栏仍是隐藏的");
            assertTrue(bar.getHeight() > 1.0 && bar.getWidth() > 1.0,
                    "操作栏没有尺寸：" + bar.getWidth() + "x" + bar.getHeight());
            System.out.printf("[batch probe] bar x=%.1f y=%.1f w=%.1f h=%.1f%n",
                    bar.getX(), bar.getY(), bar.getWidth(), bar.getHeight());
            for (AbstractWidget<?> child : bar.getChildren()) {
                System.out.printf("[batch probe]   %-28s hidden=%-5s x=%.1f w=%.1f clickable=%s%n",
                        child.getClass().getSimpleName(), child.isHidden(), child.getX(), child.getWidth(),
                        child.isClickable());
            }

            // ── 点第 3 行：应当勾上，而不是播放 ──────────────────────────────
            AbstractWidget<?> third = rows(panel).get(2);
            click(panel, third.getX() + third.getWidth() * .5, third.getY() + third.getHeight() * .5);
            assertEquals(1, batch.size(), "批量模式下点一行没有勾选");
            assertTrue(batch.isSelected(playlist.musics.get(2)), "勾上的不是被点的那一行");
            settle(canvas, panel);
            write(surface, output.resolve("03-row-checked.png"));

            // ── 点「全选」复选框 ────────────────────────────────────────────
            clickButton(panel, bar, "selectAllBox");
            assertEquals(12, batch.size(), "点「全选」后没有全选：" + batch.size());
            settle(canvas, panel);
            write(surface, output.resolve("04-all-selected.png"));

            // ── 点「反选」：全选态下应当清空 ────────────────────────────────
            clickButton(panel, bar, "invert");
            assertEquals(0, batch.size(), "全选后点「反选」应当清空：" + batch.size());

            // ── 再点「全选」复选框：空选态下应当全选（toggleAll 的另一头）──────────
            clickButton(panel, bar, "selectAllBox");
            assertEquals(12, batch.size(), "空选态点「全选」应当全选：" + batch.size());

            // ── 点「退出」 ────────────────────────────────────────────────
            clickButton(panel, bar, "exit");
            assertFalse(batch.isActive(), "点「退出」后仍在批量模式");
            settle(canvas, panel);
            assertTrue(bar.isHidden(), "退出后操作栏仍可见");
            write(surface, output.resolve("05-exited.png"));
        }
    }

    private static List<AbstractWidget<?>> rows(PlaylistPanel panel) throws Exception {
        ScrollPanel list = (ScrollPanel) get(panel, "musicsPanel");
        return list.getChildren();
    }

    private static AbstractWidget<?> batchBar(PlaylistPanel panel) {
        for (AbstractWidget<?> child : panel.getChildren()) {
            if ("BatchBar".equals(child.getClass().getSimpleName())) return child;
        }
        return null;
    }

    /** 在批量操作栏里按字段名找按钮（selectAll / invert / playNext / remove / exit）。 */
    private static void clickButton(PlaylistPanel panel, AbstractWidget<?> bar, String field) throws Exception {
        AbstractWidget<?> button = (AbstractWidget<?>) get(bar, field);
        assertFalse(button.isHidden(), "操作栏的「" + field + "」此刻是隐藏的");
        assertTrue(button.isClickable(), "操作栏的「" + field + "」此刻不可点击");
        double x = button.getX() + button.getWidth() * .5;
        double y = button.getY() + button.getHeight() * .5;
        assertTrue(bar.getX() <= x && x <= bar.getX() + bar.getWidth()
                        && bar.getY() <= y && y <= bar.getY() + bar.getHeight(),
                "「" + field + "」跑到了操作栏外面：(" + x + "," + y + ")");
        click(panel, x, y);
    }

    private static OpenAPI previousApi;
    private static boolean apiSeeded;

    /** 走面板自己的点击分发（iterateChildrenMouseClick），与游戏里点一下是同一条路。 */
    private static void click(PlaylistPanel panel, double x, double y) throws Exception {
        Method method = findMethod(panel.getClass(), "iterateChildrenMouseClick",
                List.class, double.class, double.class, int.class);
        method.setAccessible(true);
        // 点击分发用 isHovering()，它读的是「鼠标此刻在哪儿」；渲染一帧把悬停态刷新到位再分发。
        panel.renderWidget(x, y, 0);
        panel.renderWidget(x, y, 0);
        Object handled = method.invoke(panel, panel.getChildren(), x, y, 0);
        System.out.printf("[batch probe] click (%.1f, %.1f) handled=%s%n", x, y, handled);
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... parameters) throws Exception {
        for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass()) {
            try {
                return cursor.getDeclaredMethod(name, parameters);
            } catch (NoSuchMethodException ignored) {
                // 往父类找。
            }
        }
        throw new NoSuchMethodException(type.getSimpleName() + "." + name);
    }

    private static void settle(Canvas canvas, PlaylistPanel panel) {
        assertTrue(SkijaGfx.renderTo(canvas, () -> {
            for (int frame = 0; frame < SETTLE_FRAMES; frame++) {
                canvas.clear(0xFF000000 | SPlayerStyle.surface());
                panel.renderWidget(-1e6, -1e6, 0);
                sleep();
            }
        }), "renderTo rejected the canvas");
    }

    private static Music track(String name, String artist) {
        List<Artist> artists = List.of(new Artist(1L, artist, List.of(), List.of()));
        Album album = new Album(1L, "专辑", "", List.of());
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
        System.out.println("[batch probe] " + file.toAbsolutePath());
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

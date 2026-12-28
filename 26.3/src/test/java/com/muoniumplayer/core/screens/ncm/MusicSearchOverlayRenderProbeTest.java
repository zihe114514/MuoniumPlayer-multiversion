package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.panels.NavigateBar;
import com.muoniumplayer.core.screens.ncm.panels.IconGesture;
import com.muoniumplayer.core.screens.ncm.panels.PlayerEntrance;
import com.muoniumplayer.core.screens.ncm.panels.DropdownMenu;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 搜索弹窗的离屏渲染探针：不启动游戏、不出网，用生产绘制路径把弹窗画到 raster 画布并出 PNG。
 *
 * <p>针对的是「搜索历史与热搜被当成一个组件」那类版式问题：两栏必须各自成块，
 * 历史标签按内容自适应宽度并自动换行，热搜左右两列各自独立、名次对齐成一列。</p>
 *
 * <p>依赖本树的 {@code Minecraft} 类（{@code NCMScreen} 的类初始化会构造它的 Screen），
 * 所以留在 26.3 树内，不放进共享测试。</p>
 */
@RequiresSkijaNative
@EnabledOnOs(OS.WINDOWS)
class MusicSearchOverlayRenderProbeTest {

    /** 与参考截图同一窗口尺寸，便于逐像素对照。 */
    private static final int WIDTH = 1920;
    private static final int HEIGHT = 1025;
    /** 入场是 {@code 460ms / speed()} 的真实时钟动画；给足时间让它走完。 */
    private static final int SETTLE_FRAMES = 12;
    private static final long SETTLE_FRAME_SLEEP_MS = 60L;

    private static final String[] HISTORY = {"孙淼姿", "就是爱你", "老男孩", "time machine", "晚风"};
    private static final String[] HOT = {
            "汤令山", "主角", "一起听", "Time Machine", "降温", "晚风", "我好想你", "九张机",
            "time machine (feat. aren park)", "传奇", "趁早", "天龙八部之宿敌", "一眼万年", "99",
            "薛之谦", "我不难过", "海屿你", "老男孩", "Call your name", "还记得前世盟誓"
    };

    private static Field minecraftSingleton;
    private static Object previousMinecraft;

    /** 与 SPlayerSettingsRenderProbeTest 同一做法：给 NCMScreen 的类初始化塞一个最小 Minecraft。 */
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

    @Test
    void pageNavigationSelectsExactlyOneFixedSidebarRowWithoutAPointerClick() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        NavigateBar bar = new NavigateBar();
        var rows = (java.util.Map<?, ?>) get(get(bar, "transitions"), "sidebarRows");
        NCMPanel destination = new NCMPanel() {
            @Override public void onInit() {}
        };
        for (String key : List.of("nav:stats", "nav:library", "nav:home", "nav:stats")) {
            destination.setNavigationKey(key);
            bar.selectCurrentPanel(destination);
            assertTrue(rows.containsKey(key));
            for (var entry : rows.entrySet()) {
                assertEquals(key.equals(entry.getKey()), get(entry.getValue(), "selected"), key);
            }
        }
    }

    @Test
    void likedSidebarHeartIsHollowUntilSelectedAndReversesOnExit() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        NavigateBar bar = new NavigateBar();
        var rows = (java.util.Map<?, ?>) get(get(bar, "transitions"), "sidebarRows");
        var liked = (AbstractWidget<?>) rows.get("nav:liked");
        assertEquals(SPlayerIcons.HEART, get(liked, "splayerIcon"));
        ((AbstractWidget<?>) get(bar, "playlistPanel")).setBounds(0, 0, 144, 64);
        liked.setPosition(0, 0);
        liked.setTransformations(null);
        liked.setAlpha(1);
        NCMPanel page = new NCMPanel() {
            @Override public void onInit() {}
        };
        try (Surface surface = Surface.makeRasterN32Premul(432, 90); Bitmap pixels = new Bitmap()) {
            assertTrue(pixels.allocN32Pixels(432, 90));
            // 顶栏负责推进侧栏共用的入场时间线，单画一行会使图标一直处在首帧。
            var header = bar.getHeaderLayer();
            header.setBounds(0, 0, 570, SPlayerStyle.HEADER_HEIGHT);
            header.beginOpening(1);
            for (int frame = 0; frame <= 90; frame++) {
                if (frame < 24) paintFrame(surface.getCanvas(), header, frame, -100, -100);
                if (frame == 30 || frame == 60) {
                    page.setNavigationKey(frame == 30 ? "nav:liked" : "nav:home");
                    bar.selectCurrentPanel(page);
                }
                paintFrame(surface.getCanvas(), liked, frame, -100, -100);
                if (frame == 35) assertTrue(((IconGesture) get(liked, "gesture")).moving());
                if (frame == 29 || frame == 59 || frame == 90) {
                    assertTrue(surface.readPixels(pixels, 0, 0));
                    int x = (int) Math.round((liked.getX() + SPlayerStyle.px(22)) * 3);
                    int y = (int) Math.round((liked.getY() + liked.getHeight() * .5) * 3);
                    int background = pixels.getColor(x + 26, y);
                    assertTrue(pixels.getColor(x - 12, y) != background || pixels.getColor(x - 14, y) != background,
                            "爱心的轮廓应始终可见");
                    assertEquals(frame == 59, pixels.getColor(x, y) != background, "frame " + frame);
                }
            }
        }
    }

    @Test
    void acceptedTapDrivesTheGlyphAfterPointerExitAndRestoresItsOriginalPixels() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        try (Surface surface = Surface.makeRasterN32Premul(96, 96)) {
            for (String glyph : List.of(SPlayerIcons.DICES, SPlayerIcons.HISTORY, SPlayerIcons.CALENDAR_DAYS,
                    SPlayerIcons.RADIO, SPlayerIcons.SLIDERS, SPlayerIcons.DOWNLOAD, SPlayerIcons.VOLUME_2,
                    SPlayerIcons.CAPTIONS, SPlayerIcons.LIST_MUSIC, SPlayerIcons.SETTINGS, SPlayerIcons.SKIP_FORWARD)) {
                SPlayerButton button = SPlayerButton.icon(glyph, SPlayerButton.Variant.GHOST);
                button.setBounds(0, 0, 32, 32);
                int[] calls = {0};
                button.onPrimaryClick(() -> calls[0]++);
                IconGesture pose = (IconGesture) get(button, "activation");
                paintFrame(surface.getCanvas(), button, 0, 16, 16);
                assertFalse(pose.moving());
                assertFalse(button.onMouseClicked(16, 16, 1));
                button.disabled(() -> true);
                assertFalse(button.onMouseClicked(16, 16, 0));
                assertFalse(pose.moving());
                button.disabled(() -> false);
                assertTrue(button.onMouseClicked(16, 16, 0));
                assertTrue(pose.moving());
                paintFrame(surface.getCanvas(), button, 1, -100, -100);
                byte[] initial = glyphPixels(surface, pose, glyph);
                for (int frame = 2; frame <= 9; frame++) paintFrame(surface.getCanvas(), button, frame, -100, -100);
                assertFalse(Arrays.equals(initial, glyphPixels(surface, pose, glyph)), glyph);
                for (int frame = 10; frame <= 26; frame++) paintFrame(surface.getCanvas(), button, frame, -100, -100);
                assertFalse(pose.moving());
                assertEquals(1, calls[0]);
                assertTrue(Arrays.equals(glyphPixels(surface, new IconGesture(), glyph), glyphPixels(surface, pose, glyph)), glyph);
            }
        }
    }

    // 只采样图标，避免按钮涟漪、背景或悬停变化让断言误通过。
    private static byte[] glyphPixels(Surface surface, IconGesture pose, String glyph) {
        assertTrue(SkijaGfx.renderTo(surface.getCanvas(), () -> {
            surface.getCanvas().clear(0);
            pose.paint(glyph, 48, 48, 64, 0xff65418a, false);
        }));
        try (Image image = surface.makeImageSnapshot(); Data data = EncoderPNG.encode(image)) {
            return data.getBytes();
        }
    }

    @Test
    void sourceDropdownUsesPaintedRowsAndRoutesManagementSeparately() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/account-source-probe");
        Files.createDirectories(output);
        SourceDropdown menu = new SourceDropdown();
        PlayerEntrance opening = new PlayerEntrance();
        Method advance = PlayerEntrance.class.getDeclaredMethod("advance", long.class, double.class);
        advance.setAccessible(true);
        for (int frame = 0; frame <= 20; frame++) advance.invoke(opening, frame * 20_000_000L, 3.0);
        var constructor = Class.forName("com.muoniumplayer.core.screens.ncm.panels.SidebarAccountPill")
                .getDeclaredConstructor(PlayerEntrance.class);
        constructor.setAccessible(true);
        AbstractWidget<?> account = (AbstractWidget<?>) constructor.newInstance(opening);
        // Match SidebarHeader's first frame: bind the account identity before measuring and painting.
        Method refresh = account.getClass().getDeclaredMethod("refresh");
        refresh.setAccessible(true);
        refresh.invoke(account);
        Method preferred = account.getClass().getDeclaredMethod("preferredWidthFor", double.class);
        preferred.setAccessible(true);
        double width = (double) preferred.invoke(account, 24.0);
        account.setBounds(350 - width, 6, width, 24);
        account.setAlpha(1f);
        int[] route = {0};
        Runnable manage = () -> route[0] = 1;
        Runnable gd = () -> route[0] = 2;
        try (Surface surface = Surface.makeRasterN32Premul(360, 330)) {
            Canvas canvas = surface.getCanvas();
            menu.open();
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                for (int frame = 0; frame < 30; frame++) {
                    canvas.clear(0xFF17171A);
                    account.renderWidget(-1, -1, 0);
                    menu.draw(300, 38, 10, 350, 320, 255, 92, 1f);
                    assertEquals(1, menu.hit(255, 92));
                }
            }));
            write(surface, output.resolve("quick.png"));
            menu.choose(255, 287, manage, gd);
            assertEquals(1, route[0]);
            assertFalse(menu.isOpen());
            menu.open();
            account.setBounds(326, 6, 24, 24);
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                canvas.clear(0xFF17171A);
                account.renderWidget(-1, -1, 0);
                menu.draw(35, 38, 10, 350, 210, 200, 155, 1f);
            }));
            write(surface, output.resolve("compact.png"));
            assertEquals(9, menu.hit(200, 155));
            menu.choose(200, 155, manage, gd);
            assertEquals(2, route[0]);
            assertEquals(-1, menu.hit(200, 155));
        }
    }

    @Test
    void switchingCenterTabsAndResizingKeepsContentSource() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/account-source-probe");
        Files.createDirectories(output);
        var current = com.muoniumplayer.core.ncm.music.MusicServices.getCurrentPlatform();
        AccountManagerOverlay center = new AccountManagerOverlay();
        center.onInit();
        try (Surface surface = Surface.makeRasterN32Premul(900, 620)) {
            center.setAlpha(1f);
            center.setBounds(0, 0, 900, 620);
            renderCenter(surface, center, -1, -1);
            assertTrue(hasVisibleLabel(center, "账号概览"));
            assertTrue(hasVisibleLabel(center, "我的平台"));
            write(surface, output.resolve("accounts.png"));
            LabelWidget first = visibleLabel(center, "网易云");
            LabelWidget second = visibleLabel(center, "QQ音乐");
            LabelWidget last = visibleLabel(center, "Apple Music");
            assertTrue(first != null && second != null && last != null);
            assertEquals(first.getY(), second.getY(), 1);
            assertTrue(second.getX() > first.getX() && last.getY() > first.getY());
            clickCenterLabel(surface, center, "Apple Music");
            renderCenter(surface, center, -1, -1);
            assertTrue(hasVisibleLabel(center, "导入 cookies.txt"));
            assertFalse(hasVisibleLabel(center, "播放解析 · 独立于内容来源"));
            assertEquals(current, com.muoniumplayer.core.ncm.music.MusicServices.getCurrentPlatform());
            clickCenterLabel(surface, center, "音源选择");
            renderCenter(surface, center, -1, -1);
            assertTrue(hasVisibleLabel(center, "音源与解析"));
            assertTrue(hasVisibleLabel(center, "内容来源"));
            assertFalse(hasVisibleLabel(center, "我的平台"));
            write(surface, output.resolve("sources.png"));
            // 先缩窄再选择，覆盖只有列表、只有详情两种布局。
            center.setBounds(0, 0, 410, 500);
            renderCenter(surface, center, -1, -1);
            assertTrue(hasVisibleLabel(center, "音源与解析"));
            assertFalse(hasVisibleLabel(center, "内容来源"));
            clickCenterLabel(surface, center, "网易云");
            renderCenter(surface, center, -1, -1);
            assertTrue(hasVisibleLabel(center, "内容来源"));
            assertFalse(hasVisibleLabel(center, "音源与解析"));
            write(surface, output.resolve("detail.png"));
            center.handleEscape();
            renderCenter(surface, center, -1, -1);
            assertTrue(hasVisibleLabel(center, "音源与解析"));
            assertFalse(hasVisibleLabel(center, "内容来源"));
            write(surface, output.resolve("list.png"));
            center.openPlatform(com.muoniumplayer.core.ncm.music.MusicPlatform.YOUTUBE);
            renderCenter(surface, center, -1, -1);
            assertTrue(hasVisibleLabel(center, "YouTube · 登录"));
            center.handleEscape();
            renderCenter(surface, center, -1, -1);
            assertTrue(hasVisibleLabel(center, "音源与解析"));
            assertFalse(center.isDismissing());
            assertEquals(current, com.muoniumplayer.core.ncm.music.MusicServices.getCurrentPlatform());
        } finally {
            center.dispose();
        }
    }

    private static boolean hasVisibleLabel(AbstractWidget<?> widget, String expected) {
        return visibleLabel(widget, expected) != null;
    }

    private static LabelWidget visibleLabel(AbstractWidget<?> widget, String expected) {
        if (widget.isHidden()) return null;
        if (widget instanceof LabelWidget label && expected.equals(label.getLabel())) return label;
        for (AbstractWidget<?> child : widget.getChildren()) {
            LabelWidget match = visibleLabel(child, expected);
            if (match != null) return match;
        }
        return null;
    }

    private static void clickCenterLabel(Surface surface, AccountManagerOverlay center, String text) {
        LabelWidget label = visibleLabel(center, text);
        if (label == null) throw new AssertionError("找不到可见标签 " + text);
        int x = (int) Math.round(label.getX() + label.getWidth() / 2);
        int y = (int) Math.round(label.getY() + label.getHeight() / 2);
        // 控件树按上一绘制帧的悬停状态分发点击。缩放后重新取实际绘制坐标。
        renderCenter(surface, center, x, y);
        center.onMouseClickReceived(x, y, 0);
    }

    private static void renderCenter(Surface surface, AccountManagerOverlay center, int x, int y) {
        Canvas canvas = surface.getCanvas();
        assertTrue(SkijaGfx.renderTo(canvas, () -> {
            for (int frame = 0; frame < SETTLE_FRAMES; frame++) {
                canvas.clear(0xFF17171A);
                center.renderWidget(x, y, 0);
                sleep();
            }
        }));
    }

    @Test
    void searchHeadingKeepsAStableFieldAndCloseNeverSubmits() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        var overlay = new MusicSearchOverlay();
        overlay.onInit();
        overlay.setBounds(7, 5, 500, 350);
        set(overlay, "history", Arrays.asList(HISTORY));
        set(overlay, "hotWords", hotWords());
        rebuild(overlay);
        try (Surface surface = Surface.makeRasterN32Premul(1550, 1080)) {
            for (int i = 0; i < 22; i++) paintFrame(surface.getCanvas(), overlay, i, -1, -1);
            var input = (TextFieldWidget) get(overlay, "searchField");
            double y = input.getY();
            double cx = (double) get(overlay, "closeX"), cy = (double) get(overlay, "closeY");
            assertTrue(cy < y && cx < overlay.getX() + overlay.getWidth());
            input.setText("晚风");
            set(overlay, "prefetchedQuery", "晚风");
            for (int i = 22; i < 42; i++) paintFrame(surface.getCanvas(), overlay, i, cx, cy);
            assertEquals(y, input.getY(), .01);
            overlay.onMouseClickReceived(cx, cy, 0);
            assertTrue(overlay.isDismissing());
            assertEquals(null, overlay.consumePendingPanel());
        }
    }

    @Test
    void narrowSearchStacksPairsAndClearsTheQueryWithoutClosing() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        MusicSearchOverlay overlay = new MusicSearchOverlay();
        overlay.onInit();
        set(overlay, "history", Arrays.asList(HISTORY));
        set(overlay, "hotWords", hotWords());
        Method rebuild = MusicSearchOverlay.class.getDeclaredMethod("rebuildEntries");
        rebuild.setAccessible(true);
        rebuild.invoke(overlay);
        overlay.setBounds(0, 0, SPlayerStyle.px(390), SPlayerStyle.px(690));
        overlay.setAlpha(1);
        Path output = ProjectPaths.versionRoot().resolve("build/music-search-probe");
        Files.createDirectories(output);
        try (Surface surface = Surface.makeRasterN32Premul(702, 1242)) {
            Canvas canvas = surface.getCanvas();
            for (int i = 0; i < 24; i++) paintFrame(canvas, overlay, i, -1, -1);
            var tags = sections(overlay).get(1).getChildren();
            for (int index = 1; index < tags.size(); index++) {
                AbstractWidget<?> previous = tags.get(index - 1), tag = tags.get(index);
                if (previous.getY() == tag.getY()) {
                    assertEquals(SPlayerStyle.px(6), tag.getX() - previous.getX() - previous.getWidth(), .01);
                }
            }
            AbstractWidget<?> pair = sections(overlay).get(3);
            AbstractWidget<?> first = pair.getChildren().get(0), second = pair.getChildren().get(1);
            assertEquals(first.getX(), second.getX(), .01);
            assertEquals(first.getY() + first.getHeight(), second.getY(), .01);
            assertFalse(overlap(first, second));
            write(surface, output.resolve("search-compact.png"));
            TextFieldWidget input = (TextFieldWidget) get(overlay, "searchField");
            input.setText("late night");
            for (int i = 24; i < 35; i++) paintFrame(canvas, overlay, i, -1, -1);
            double size = (double) get(overlay, "clearSize");
            double x = (double) get(overlay, "clearX") + size * .5;
            double y = (double) get(overlay, "clearY") + size * .5;
            assertTrue(input.getX() + input.getWidth() <= x - size * .5 + .01);
            overlay.onMouseClickReceived(x, y, 0);
            assertEquals("", input.getText());
            assertTrue(input.isFocused());
            assertFalse(overlay.isDismissing());
            assertEquals("搜索历史", text(sections(overlay).get(0)));
        }
    }

    @Test
    void firstReverseJumpRevealsTheEntireLastHotCellEvenBeforeItHasPainted() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        try (Surface surface = Surface.makeRasterN32Premul(1200, 900)) {
            for (int width : new int[]{390, 680, 960}) {
                MusicSearchOverlay overlay = new MusicSearchOverlay();
                overlay.onInit();
                set(overlay, "history", Arrays.asList(HISTORY));
                set(overlay, "hotWords", hotWords());
                Method rebuild = MusicSearchOverlay.class.getDeclaredMethod("rebuildEntries");
                rebuild.setAccessible(true);
                rebuild.invoke(overlay);
                overlay.setBounds(0, 0, SPlayerStyle.px(width), SPlayerStyle.px(480));
                overlay.setAlpha(1);
                for (int i = 0; i < 14; i++) paintFrame(surface.getCanvas(), overlay, i, -1, -1);
                ScrollPanel scroll = (ScrollPanel) get(overlay, "entries");
                var rows = sections(overlay);
                AbstractWidget<?> last = rows.get(rows.size() - 1).getChildren().get(1);
                assertTrue(last.getY() > scroll.getY() + scroll.getHeight());
                assertEquals(SPlayerStyle.px(44), last.getHeight(), .01);
                assertTrue(overlay.onKeyTypedReceived('\0', Keyboard.KEY_UP));
                assertEquals(HISTORY.length + HOT.length - 1, get(overlay, "activeIndex"));
                scroll.scrollToOffsetImmediately(scroll.targetScrollOffset);
                paintFrame(surface.getCanvas(), overlay, 14, -1, -1);
                assertTrue(last.getY() >= scroll.getY());
                assertTrue(last.getY() + last.getHeight() <= scroll.getY() + scroll.getHeight() + .01);
            }
        }
    }

    @Test
    void deletingHistoryRetargetsPaintedPositionsAndShrinksTheEmptyGroup() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        MusicSearchOverlay overlay = new MusicSearchOverlay();
        overlay.onInit();
        set(overlay, "history", Arrays.asList(HISTORY));
        set(overlay, "hotWords", hotWords());
        Method rebuild = MusicSearchOverlay.class.getDeclaredMethod("rebuildEntries");
        rebuild.setAccessible(true);
        rebuild.invoke(overlay);
        Method change = MusicSearchOverlay.class.getDeclaredMethod("changeHistory", List.class);
        change.setAccessible(true);
        overlay.setBounds(0, 0, 510, 340);
        overlay.setAlpha(1);
        long[] now = {1_000_000_000L};
        SPlayerSettingsMotion.clock(() -> now[0]);
        try (Surface surface = Surface.makeRasterN32Premul(1530, 1020)) {
            Canvas canvas = surface.getCanvas();
            paintFrame(canvas, overlay, 0, -1, -1);
            now[0] += 400_000_000L;
            paintFrame(canvas, overlay, 20, -1, -1);
            double oldX = sections(overlay).get(1).getChildren().get(1).getX();
            double left = sections(overlay).get(1).getChildren().get(0).getX();
            change.invoke(overlay, Arrays.asList(HISTORY).subList(1, HISTORY.length));
            paintFrame(canvas, overlay, 20, -1, -1);
            var tags = sections(overlay).get(1).getChildren();
            assertEquals(HISTORY.length - 1, tags.size());
            assertEquals(oldX, tags.get(0).getX(), .01);
            now[0] += 80_000_000L;
            paintFrame(canvas, overlay, 24, -1, -1);
            assertTrue(tags.get(0).getX() > left && tags.get(0).getX() < oldX);
            double interrupted = tags.get(1).getX();
            change.invoke(overlay, Arrays.asList(HISTORY).subList(2, HISTORY.length));
            paintFrame(canvas, overlay, 24, -1, -1);
            assertEquals(interrupted, sections(overlay).get(1).getChildren().get(0).getX(), .01);
            now[0] += 250_000_000L;
            paintFrame(canvas, overlay, 37, -1, -1);
            assertEquals(left, sections(overlay).get(1).getChildren().get(0).getX(), .01);
            double originalY = sections(overlay).get(2).getY() + SPlayerStyle.px(16);
            change.invoke(overlay, List.of());
            now[0] += 80_000_000L;
            paintFrame(canvas, overlay, 41, -1, -1);
            double middleY = sections(overlay).get(1).getY();
            assertTrue(middleY < originalY);
            assertTrue(sections(overlay).get(0).getChildren().isEmpty());
            now[0] += 200_000_000L;
            paintFrame(canvas, overlay, 51, -1, -1);
            assertEquals("热搜榜", text(sections(overlay).get(0)));
            assertTrue(sections(overlay).get(0).getY() < middleY);
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    @Test
    void retiringSubmenuStopsHandlingInputAndReopeningRestoresIt() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        Panel host = new Panel();
        host.setBounds(0, 0, 410, 230);
        DropdownMenu menu = new DropdownMenu();
        host.addChild(menu);
        int[] calls = {0};
        DropdownMenu.Items items = () -> List.of(
                DropdownMenu.Item.item(SPlayerIcons.PLAY, "播放", () -> calls[0] += 10),
                DropdownMenu.Item.submenu(SPlayerIcons.ELLIPSIS, "更多操作",
                        DropdownMenu.Item.item(SPlayerIcons.COPY, "复制歌曲名称", () -> calls[0]++)));
        try (Surface surface = Surface.makeRasterN32Premul(1230, 690)) {
            Canvas canvas = surface.getCanvas();
            SPlayerStyle.beginFrame(1_000_000_000L);
            try {
                menu.showAtScreen(items, null, 36, 36);
            } finally {
                SPlayerStyle.endFrame();
            }
            for (int i = 1; i <= 20; i++) paintFrame(canvas, host, i, 62, 68);
            assertEquals(1, get(menu, "submenuIndex"));
            double childX = (double) get(menu, "submenuX") + 12;
            double childY = (double) get(menu, "submenuY") + 12;
            paintFrame(canvas, host, 21, childX, childY);
            paintFrame(canvas, host, 22, 40, 43);
            assertEquals(-1, get(menu, "submenuIndex"));
            assertEquals(1, get(menu, "retiringSubmenu"));
            Method hit = DropdownMenu.class.getDeclaredMethod("submenuAt", double.class, double.class);
            hit.setAccessible(true);
            assertEquals(-1, hit.invoke(menu, childX, childY));
            for (int i = 23; i <= 33; i++) paintFrame(canvas, host, i, 62, 68);
            assertEquals(0, hit.invoke(menu, childX, childY));
            assertTrue(menu.onMouseClicked(childX, childY, 0));
            assertEquals(1, calls[0]);
            assertFalse(menu.isOpen());
            assertFalse(menu.onMouseClicked(childX, childY, 0));
            assertEquals(1, calls[0]);
        }
    }

    @Test
    void quickClickTargetsTheNewButtonAndNeverReusesHiddenOrPooledBounds() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        Panel root = new Panel();
        root.setBounds(0, 0, 200, 80);
        int[] clicks = new int[2];
        SPlayerButton left = SPlayerButton.icon(SPlayerIcons.SEARCH, SPlayerButton.Variant.GHOST);
        SPlayerButton right = SPlayerButton.icon(SPlayerIcons.ELLIPSIS, SPlayerButton.Variant.GHOST);
        left.setBounds(0, 0, 30, 30);
        right.setBounds(50, 0, 30, 30);
        left.onPrimaryClick(() -> clicks[0]++);
        right.onPrimaryClick(() -> clicks[1]++);
        root.addChild(left, right);
        try (Surface surface = Surface.makeRasterN32Premul(600, 240)) {
            root.onMouseClickReceived(60, 10, 0);
            assertEquals(0, clicks[1]);
            paintFrame(surface.getCanvas(), root, 0, 60, 10);
            root.onMouseClickReceived(12, 10, 0);
            assertEquals(1, clicks[0]);
            assertEquals(0, clicks[1]);
            left.setHidden(true);
            left.setHidden(false);
            right.resetForReuse();
            root.onMouseClickReceived(12, 10, 0);
            root.onMouseClickReceived(60, 10, 0);
            assertEquals(1, clicks[0]);
            assertEquals(0, clicks[1]);
        }
    }

    @Test
    void headerOpensInOrderAndSupportsMenuKeyboardNavigation() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        NavigateBar.HeaderLayer header = new NavigateBar().getHeaderLayer();
        header.beginOpening(1);
        header.setBounds(0, 0, 570, SPlayerStyle.HEADER_HEIGHT);
        Path output = ProjectPaths.versionRoot().resolve("build/music-search-probe");
        Files.createDirectories(output);
        try (Surface surface = Surface.makeRasterN32Premul(1710, 750)) {
            Canvas canvas = surface.getCanvas();
            for (int frame = 0; frame < 24; frame++) {
                paintFrame(canvas, header, frame, -1, -1);
                if (frame == 4) {
                    assertTrue(header.getChildren().get(0).getWidgetAlpha() > header.getChildren().get(6).getWidgetAlpha());
                    write(surface, output.resolve("header-enter.png"));
                }
            }
            AbstractWidget<?> settings = header.getChildren().get(6);
            assertEquals(1, settings.getWidgetAlpha(), .001);
            // 指针上帧还在顶栏之外，不依赖上一帧的 hovering。
            header.onMouseClickReceived(settings.getX() + 5, settings.getY() + 5, 0);
            assertTrue(header.isMenuOpen());
            assertTrue(header.onKeyTypedReceived('\0', Keyboard.KEY_DOWN));
            for (int frame = 24; frame < 42; frame++) paintFrame(canvas, header, frame, -1, -1);
            write(surface, output.resolve("header-menu.png"));
            assertTrue(header.onKeyTypedReceived('\0', Keyboard.KEY_ESCAPE));
            assertFalse(header.isMenuOpen());
            header.beginOpening(1);
            paintFrame(canvas, header, 42, -1, -1);
            assertEquals(1, settings.getWidgetAlpha(), .001);
            header.beginOpening(2);
            paintFrame(canvas, header, 43, -1, -1);
            assertTrue(settings.getWidgetAlpha() < .5);
        }
    }

    private static void paintFrame(Canvas canvas, AbstractWidget<?> widget, int index, double x, double y) {
        SPlayerStyle.beginFrame(1_000_000_000L + index * 20_000_000L);
        try {
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                canvas.clear(0xFF17171A);
                SkijaGfx.pushMatrix();
                try {
                    SkijaGfx.scale(3, 3);
                    widget.renderWidget(x, y, 0);
                } finally {
                    SkijaGfx.popMatrix();
                }
            }));
        } finally {
            SPlayerStyle.endFrame();
        }
    }

    @Test
    void rendersHistoryAndHotListAsSeparateSections() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();

        Path output = ProjectPaths.versionRoot().resolve("build/music-search-probe");
        Files.createDirectories(output);

        MusicSearchOverlay overlay = new MusicSearchOverlay();
        overlay.onInit();
        // onInit 会起一个后台任务去读历史、拉热搜；这里直接换成固定数据，探针不出网、不碰用户文件。
        set(overlay, "history", Arrays.asList(HISTORY));
        set(overlay, "hotWords", hotWords());
        Method rebuild = MusicSearchOverlay.class.getDeclaredMethod("rebuildEntries");
        rebuild.setAccessible(true);
        rebuild.invoke(overlay);

        overlay.setBounds(0, 0, WIDTH, HEIGHT);
        overlay.setAlpha(1f);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                for (int frame = 0; frame < SETTLE_FRAMES; frame++) {
                    canvas.clear(0xFF17171A);
                    overlay.renderWidget(-1e6, -1e6, 0);
                    sleep();
                }
            }), "renderTo rejected the canvas");

            byte[] pixels = readPixels(surface);
            assertLayout(overlay);
            assertSectionGapsArePainted(pixels, overlay);
            assertRankColumnIsCentered(pixels, overlay);
            assertNoFooterHintBar(overlay);
            write(surface, output.resolve("search-1920x1025.png"));
        }
    }

    /** 原作没有按键提示栏：弹窗底到最后一行热搜之间只应剩下 pb-4 的 16px。 */
    private static void assertNoFooterHintBar(MusicSearchOverlay overlay) throws Exception {
        double px = SPlayerStyle.UNIT;
        List<AbstractWidget<?>> sections = sections(overlay);
        AbstractWidget<?> last = sections.get(sections.size() - 1);
        double dialogBottom = (Double) get(overlay, "dialogY") + (Double) get(overlay, "dialogHeight");
        // 最后一行热搜的底 = 行顶 + 行高；行高已含自己的上外边距。控件的 Y 是绝对坐标。
        double lastRowBottom = last.getY() + last.getHeight();
        double tail = dialogBottom - lastRowBottom;
        assertEquals(16 * px, tail, 2.0,
                "正文底部到弹窗底应为 pb-4 的 16px；若是 ~34px 说明按键提示栏还在");
    }

    /**
     * 区域内第一行 / 最后一行「与弹窗底色明显不同」的像素的 y；没有则返回 {-1, -1}。
     * 用来量实际画出来的墨迹，而不是控件盒子的算术。
     */
    private static int[] inkRows(byte[] pixels, double x0, double y0, double x1, double y1, int background) {
        int left = (int) Math.floor(x0);
        int right = (int) Math.ceil(x1);
        int top = (int) Math.floor(y0);
        int bottom = (int) Math.ceil(y1);
        int first = -1;
        int last = -1;
        for (int y = Math.max(0, top); y < Math.min(HEIGHT, bottom); y++) {
            boolean rowHasInk = false;
            for (int x = Math.max(0, left); x < Math.min(WIDTH, right); x++) {
                if (Math.abs(luminance(pixels, x, y) - background) > 40) {
                    rowHasInk = true;
                    break;
                }
            }
            if (rowHasInk) {
                if (first < 0) first = y;
                last = y;
            }
        }
        return new int[] {first, last};
    }

    /** 栏目里的间距必须是画出来的空白，不能只是测高里的一个数字。 */
    private static void assertSectionGapsArePainted(byte[] pixels, MusicSearchOverlay overlay) throws Exception {
        double px = SPlayerStyle.UNIT;
        List<AbstractWidget<?>> sections = sections(overlay);
        AbstractWidget<?> historyHeader = sections.get(0);
        AbstractWidget<?> flow = sections.get(1);
        AbstractWidget<?> hotHeader = sections.get(2);
        int background = luminance(pixels, (int) (historyHeader.getX() + historyHeader.getWidth() - 2),
                (int) (historyHeader.getY() + 10 * px));

        // 历史标题：整块盒子都是它的，量文字墨迹的上下缘。
        int[] historyInk = inkRows(pixels, historyHeader.getX(), historyHeader.getY(),
                historyHeader.getX() + historyHeader.getWidth() * .5, historyHeader.getY() + historyHeader.getHeight(),
                background);
        assertTrue(historyInk[0] >= 0, "没找到「搜索历史」标题的墨迹");

        // 第一枚历史标签：胶囊的填充就是它的可见边界。
        AbstractWidget<?> firstTag = flow.getChildren().get(0);
        double gapAfterHistoryTitle = firstTag.getY() - historyInk[1];
        assertTrue(gapAfterHistoryTitle >= 12 * px - 1.5,
                "历史标题到第一枚标签应留出 12px 的空白，实测墨迹间距 " + gapAfterHistoryTitle);

        // 热搜标题：量文字墨迹的上缘；它到最后一行标签的底应有 16px。
        int[] hotInk = inkRows(pixels, hotHeader.getX(), hotHeader.getY(),
                hotHeader.getX() + hotHeader.getWidth() * .5, hotHeader.getY() + hotHeader.getHeight(),
                background);
        assertTrue(hotInk[0] >= 0, "没找到「热搜榜」标题的墨迹");
        double flowBottom = flow.getY() + flow.getHeight();
        // 直接量墨迹：标题文字在 20px 行里居中，墨迹顶只会比 16px 间距的下缘更低。
        double gapBeforeHotTitle = hotInk[0] - flowBottom;
        assertTrue(gapBeforeHotTitle >= 16 * px - 1.5,
                "历史标签到热搜标题应留出 16px 的栏目间距，实测墨迹间距 " + gapBeforeHotTitle);
    }

    /** 读回整张 raster 表面（N32Premul，小端机上是 BGRA）。 */
    private static byte[] readPixels(Surface surface) {
        Bitmap bitmap = new Bitmap();
        bitmap.allocPixels(ImageInfo.makeN32Premul(WIDTH, HEIGHT));
        assertTrue(surface.readPixels(bitmap, 0, 0), "readPixels 失败");
        byte[] pixels = bitmap.readPixels();
        bitmap.close();
        return pixels;
    }

    /** 取某一点的亮度（0..255），用来区分「有字」和「弹窗底色」。 */
    private static int luminance(byte[] pixels, int x, int y) {
        int index = (y * WIDTH + x) * 4;
        int b = pixels[index] & 0xFF;
        int g = pixels[index + 1] & 0xFF;
        int r = pixels[index + 2] & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    /**
     * 名次在固定宽的列里居中：一位数（1、3、5…）和两位数（10、12…）的墨迹中心要落在同一个 x 上，
     * 标题左缘才会对齐。这里不看控件矩形，直接在画出来的像素里量名次墨迹的左右缘。
     */
    private static void assertRankColumnIsCentered(byte[] pixels, MusicSearchOverlay overlay) throws Exception {
        List<AbstractWidget<?>> sections = sections(overlay);
        // 弹窗底色取行内一处保证没有文字的位置（两列之间的沟槽正中）。
        AbstractWidget<?> sampleRow = sections.get(3);
        AbstractWidget<?> sampleCell = sampleRow.getChildren().get(0);
        AbstractWidget<?> sampleRight = sampleRow.getChildren().get(1);
        int background = luminance(pixels, (int) ((sampleCell.getX() + sampleCell.getWidth()
                + sampleRight.getX()) * .5),
                (int) (sampleCell.getY() + sampleCell.getHeight() * .5));
        // 名次是 50% 透明度的次要文字。40 高于噪声、低于名次墨迹；深浅主题都适用。
        int rankInk = 40;
        double unit = SPlayerStyle.UNIT;

        for (int side = 0; side < 2; side++) {
            double center = -1;
            for (int index = 3; index < sections.size(); index++) {
                AbstractWidget<?> cell = sections.get(index).getChildren().get(side);
                if (cell.isHidden()) continue;
                // 只扫名次列 [格左缘 + 8px 内边距, 再加 20px 列宽]，不会把标题框进来。
                int x0 = (int) Math.floor(cell.getX() + 8 * unit);
                int x1 = (int) Math.ceil(cell.getX() + 28 * unit);
                int y0 = (int) Math.floor(cell.getY() + SPlayerStyle.px(14));
                int y1 = (int) Math.ceil(cell.getY() + cell.getHeight() - SPlayerStyle.px(14));
                int inkLeft = -1;
                int inkRight = -1;
                for (int x = x0; x < x1 && x < WIDTH; x++) {
                    if (columnHasInk(pixels, x, y0, y1, background, rankInk)) {
                        if (inkLeft < 0) inkLeft = x;
                        inkRight = x;
                    }
                }
                assertTrue(inkLeft >= 0, "第 " + (index - 2) + " 行第 " + (side + 1) + " 列没找到名次墨迹");
                double inkCenter = (inkLeft + inkRight) * .5;
                if (center < 0) {
                    center = inkCenter;
                } else {
                    assertEquals(center, inkCenter, 1.5, "名次没有在列内居中：第 " + (index - 2) + " 行第 "
                            + (side + 1) + " 列的名次中心在 " + inkCenter + "，其它行在 " + center);
                }
            }
        }

        // 两列之间是 SPlayer 的 gap-x-2：左右格各退开 4px，墨迹之间至少隔 8px。
        for (int index = 3; index < sections.size(); index++) {
            AbstractWidget<?> left = sections.get(index).getChildren().get(0);
            AbstractWidget<?> right = sections.get(index).getChildren().get(1);
            if (right.isHidden()) continue;
            int y0 = (int) Math.floor(left.getY() + SPlayerStyle.px(14));
            int y1 = (int) Math.ceil(left.getY() + left.getHeight() - SPlayerStyle.px(14));
            int leftInkRight = -1;
            int rightInkLeft = -1;
            for (int x = (int) Math.floor(left.getX()); x < (int) Math.ceil(left.getX() + left.getWidth()); x++) {
                if (columnHasInk(pixels, x, y0, y1, background, rankInk)) leftInkRight = x;
            }
            for (int x = (int) Math.ceil(right.getX() + right.getWidth()) - 1;
                 x >= (int) Math.floor(right.getX()); x--) {
                if (columnHasInk(pixels, x, y0, y1, background, rankInk)) rightInkLeft = x;
            }
            assertTrue(leftInkRight >= 0 && rightInkLeft >= 0,
                    "第 " + (index - 2) + " 行两侧都该有墨迹，实测左 " + leftInkRight + " 右 " + rightInkLeft);
            double gap = rightInkLeft - leftInkRight;
            assertTrue(gap >= 8 * unit - 1.5,
                    "热搜两列贴在一起：第 " + (index - 2) + " 行列间只有 " + gap + "px");
        }
    }

    private static boolean columnHasInk(byte[] pixels, int x, int y0, int y1, int background, int threshold) {
        for (int y = y0; y < y1 && y < HEIGHT; y++) {
            if (Math.abs(luminance(pixels, x, y) - background) > threshold) return true;
        }
        return false;
    }

    private static List<UnifiedMusicSearchService.HotWord> hotWords() {
        // 热度值取参考截图里那串数量级，只为验证「万以上保留一位小数」的排版。
        long[] scores = {93000, 44000, 22000, 44000, 39000, 39000, 38000, 29000, 35000, 36000,
                48000, 38000, 43000, 32000, 30000, 50000, 30000, 22000, 48000, 21000};
        List<UnifiedMusicSearchService.HotWord> words = new ArrayList<>();
        for (int index = 0; index < HOT.length; index++) {
            words.add(new UnifiedMusicSearchService.HotWord(HOT[index], scores[index]));
        }
        return words;
    }

    @Test
    void opensWithScaleUpAndClosesWithScaleDown() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();

        MusicSearchOverlay overlay = new MusicSearchOverlay();
        overlay.onInit();
        set(overlay, "history", Arrays.asList(HISTORY));
        set(overlay, "hotWords", hotWords());
        rebuild(overlay);
        // 动效采样用小窗口：整帧是 CPU 光栅，1920 宽时一帧就要一百多毫秒，采不到入场过程。
        int width = 720, height = 620;
        overlay.setBounds(0, 0, width, height);
        overlay.setAlpha(1f);

        try (Surface surface = Surface.makeRasterN32Premul(width, height)) {
            Canvas canvas = surface.getCanvas();
            List<double[]> samples = new ArrayList<>();
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                long start = System.nanoTime();
                // 采到远超入场时长为止，确认它停稳后不再漂移。
                for (int frame = 0; frame < 40; frame++) {
                    canvas.clear(0xFF17171A);
                    overlay.renderWidget(-1e6, -1e6, 0);
                    samples.add(new double[] {
                            (System.nanoTime() - start) / 1_000_000.0,
                            scaleOf(overlay), tweenOf(overlay, "dialog"), tweenOf(overlay, "scrim")});
                    sleep(4L);
                }
            }), "renderTo rejected the canvas");

            // 入场：从小于 1 起步、逐帧不减、最终停在 1。
            assertTrue(samples.get(0)[1] < .999, "入场第一帧缩放应小于 1，实测 " + samples.get(0)[1]);
            for (int index = 1; index < samples.size(); index++) {
                assertTrue(samples.get(index)[1] >= samples.get(index - 1)[1] - 1e-6,
                        "入场缩放不应回退：" + samples.get(index - 1)[1] + " -> " + samples.get(index)[1]);
            }
            assertEquals(1.0, samples.get(samples.size() - 1)[1], 1e-6, "入场结束后缩放应停在 1");

            // 遮罩与弹窗是两条独立通道：入场中途两者的透明度不应始终相等。
            boolean diverged = false;
            for (double[] sample : samples) {
                if (Math.abs(sample[2] - sample[3]) > .02) {
                    diverged = true;
                    break;
                }
            }
            assertTrue(diverged, "遮罩与弹窗的淡入应是两条独立通道，实测两条进度始终相同");

            // 退场：缩回 0.96，透明度归零后宿主才可回收。
            // 这里只验证终态；时长由 dialogTweensLastExactlyTheirConfiguredDuration 用受控时钟单独验证。
            overlay.requestClose();
            for (int frame = 0; frame < 40; frame++) {
                canvas.clear(0xFF17171A);
                overlay.renderWidget(-1e6, -1e6, 0);
                sleep(8L);
            }
            double closedScale = (Double) get(overlay, "dialogScale");
            assertEquals(.96, closedScale, 1e-3, "退场应缩回 0.96");
            assertTrue(overlay.shouldClose(), "退场走完后宿主应可回收这一层");
        }
    }

    /**
     * 时长按受控时钟验证：与弹窗相同参数的补间，在 240ms 处必须精确到位，
     * 且不会在时长过半前就提前到位。这样「240ms 入场」是测出来的，不是写死在断言里的。
     *
     * <p>不拿「差 1ms」做断言：缓动的尾巴极平，末段的浮点结果早就贴到 1.0 了，
     * 那是曲线的性质，不是时长没守住。</p>
     */
    @Test
    void dialogTweensLastExactlyTheirConfiguredDuration() {
        Tween enter = new Tween(
                0, 240, TransitionCurveCache.COVER);
        long start = SPlayerSettingsMotion.now();
        assertEquals(0.0, enter.update(1, start), 0.0, "起点应为 0");
        double halfway = enter.update(1, start + (long) (240 * .5 * 1_000_000L));
        assertTrue(halfway > 0.0 && halfway < 1.0, "走到一半时不应已经到位，实测 " + halfway);
        double atEnd = enter.update(1, start + (long) (240 * 1_000_000L));
        assertEquals(1.0, atEnd, 0.0, "到期时应精确到位");
        assertEquals(1.0, enter.update(1, start + 10_000_000_000L), 0.0, "到期后不得越过 1");

        Tween leave = new Tween(
                1, SettingsMotion.DIALOG_OUT_MS, SettingsMotion.EASE_IN);
        long closeStart = SPlayerSettingsMotion.now();
        leave.update(0, closeStart);
        double closing = leave.update(0, closeStart + (long) (SettingsMotion.DIALOG_OUT_MS * .5 * 1_000_000L));
        assertTrue(closing > 0.0 && closing < 1.0, "退场走到一半时不应已经归零，实测 " + closing);
        assertEquals(0.0, leave.update(0, closeStart + (long) (SettingsMotion.DIALOG_OUT_MS * 1_000_000L)),
                0.0, "退场到期时应精确归零");
    }

    /** 读一条补间的当前进度；Tween.value() 是包内可见方法，用反射调以免把字段抄一份。 */
    private static double tween(MusicSearchOverlay overlay, String name) throws Exception {
        Object tween = get(overlay, name);
        Method value = tween.getClass().getDeclaredMethod("value");
        value.setAccessible(true);
        return (Double) value.invoke(tween);
    }

    /** 渲染回调里读不到受检异常，这里把反射失败原样包成未受检异常抛出，不吞。 */
    private static double scaleOf(MusicSearchOverlay overlay) {
        try {
            return (Double) get(overlay, "dialogScale");
        } catch (Exception failure) {
            throw new IllegalStateException("cannot read dialogScale", failure);
        }
    }

    private static double tweenOf(MusicSearchOverlay overlay, String name) {
        try {
            return tween(overlay, name);
        } catch (Exception failure) {
            throw new IllegalStateException("cannot read tween " + name, failure);
        }
    }

    @Test
    void wrapsLongHistoryWithoutOverlapAndShrinksWhenCleared() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/music-search-probe");
        Files.createDirectories(output);

        String[] longHistory = new String[60];
        for (int index = 0; index < longHistory.length; index++) {
            longHistory[index] = index % 3 == 0 ? "time machine (feat. aren park)" : "关键词" + index;
        }
        MusicSearchOverlay overlay = new MusicSearchOverlay();
        overlay.onInit();
        set(overlay, "history", Arrays.asList(longHistory));
        set(overlay, "hotWords", hotWords());
        rebuild(overlay);
        overlay.setBounds(0, 0, WIDTH, HEIGHT);
        overlay.setAlpha(1f);

        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            assertTrue(SkijaGfx.renderTo(canvas, () -> settle(overlay, canvas)), "renderTo rejected the canvas");

            AbstractWidget<?> flow = sections(overlay).get(1);
            List<AbstractWidget<?>> tags = flow.getChildren();
            assertEquals(longHistory.length, tags.size());
            double contentWidth = flow.getWidth();
            // 标签的 X/Y 是绝对坐标，要换回标签流的局部坐标再和内容宽比。
            double flowX = flow.getX();
            assertTrue(flow.getHeight() >= 3 * SPlayerStyle.px(24 + 6),
                    "14 枚长标签应换成多行，实测高度 " + flow.getHeight());
            for (int index = 0; index < tags.size(); index++) {
                AbstractWidget<?> tag = tags.get(index);
                assertTrue(tag.getX() - flowX >= -.6 && tag.getX() - flowX + tag.getWidth() <= contentWidth + .6,
                        "标签 " + index + " 超出内容宽：[" + (tag.getX() - flowX) + ", "
                                + (tag.getX() - flowX + tag.getWidth()) + "] > " + contentWidth);
                for (int other = index + 1; other < tags.size(); other++) {
                    assertFalse(overlap(tag, tags.get(other)), "换行后标签 " + index + " 与 " + other + " 重叠");
                }
            }
            write(surface, output.resolve("search-long-history.png"));

            // 点「×」移除一条后整棵重建：高度要跟着回落，不能卡在旧行数上。
            double before = flow.getHeight();
            List<String> fewer = new ArrayList<>(Arrays.asList(longHistory));
            fewer.subList(4, fewer.size()).clear();
            set(overlay, "history", fewer);
            rebuild(overlay);
            assertTrue(SkijaGfx.renderTo(canvas, () -> settle(overlay, canvas)), "renderTo rejected the canvas");
            AbstractWidget<?> shrunk = sections(overlay).get(1);
            assertTrue(shrunk.getHeight() < before,
                    "移除标签后高度应回落：" + before + " -> " + shrunk.getHeight());
            assertEquals(fewer.size(), shrunk.getChildren().size());
        }
    }

    private static void settle(MusicSearchOverlay overlay, Canvas canvas) {
        for (int frame = 0; frame < SETTLE_FRAMES; frame++) {
            canvas.clear(0xFF17171A);
            overlay.renderWidget(-1e6, -1e6, 0);
            sleep();
        }
    }

    /**
     * 内容溢出、滚动条出现时，它不能压到右上角的清空按钮，也不能压到右列的热度值。
     *
     * <p>不看控件矩形：滚动条是滚动区在裁剪之后自己画的，不在控件树里。这里直接在画出来的
     * 像素里找它——一根在正文首尾多处都有墨迹的竖线——再和清空按钮、右列热度值的墨迹比位置。</p>
     */
    @Test
    void scrollbarSitsInItsOwnGutterAndClearsContent() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/music-search-probe");
        Files.createDirectories(output);

        String[] longHistory = new String[60];
        for (int index = 0; index < longHistory.length; index++) {
            longHistory[index] = index % 3 == 0 ? "time machine (feat. aren park)" : "关键词" + index;
        }
        MusicSearchOverlay overlay = new MusicSearchOverlay();
        overlay.onInit();
        set(overlay, "history", Arrays.asList(longHistory));
        set(overlay, "hotWords", hotWords());
        rebuild(overlay);
        // 宽屏全高下这组数据只溢出约 2px。缩短视口，让标题和清空按钮能完整滚出。
        overlay.setBounds(0, 0, WIDTH, 760);
        overlay.setAlpha(1f);

        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            assertTrue(SkijaGfx.renderTo(canvas, () -> settle(overlay, canvas)), "renderTo rejected the canvas");
            ScrollPanel entries = (ScrollPanel) get(overlay, "entries");
            AbstractWidget<?> clear = (AbstractWidget<?>) get(overlay, "clearHistory");
            byte[] topPixels = readPixels(surface);
            int clearTop = (int) Math.floor(clear.getY());
            int clearBottom = (int) Math.ceil(clear.getY() + clear.getHeight());
            assertTrue(entries.getHeight() > 1, "滚动区应有高度");

            // 滚一下让指示条出现，再多跑几帧等它淡入到位。
            // 指示条的淡入按「帧时长」推进，而探针里没有宿主在每帧喂 delta：
            // 不显式给一个，alpha 永远停在 0，画面上根本不会有滚动条。
            double oldDelta = com.muoniumplayer.core.rendering.rendersystem.RenderSystem.getFrameDeltaTime();
            com.muoniumplayer.core.rendering.rendersystem.RenderSystem.setFrameDeltaTime(1.6);
            try {
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                // 每帧都滚一下：指示条的「最近滚动」窗口按真实时钟算，探针的离屏渲染一帧
                // 可能就花掉几十毫秒，只在第一帧滚一次会让它在淡入途中就过期。
                for (int frame = 0; frame < 25; frame++) {
                    entries.forwardWheel(-120);
                    canvas.clear(0xFF17171A);
                    overlay.renderWidget(-1e6, -1e6, 0);
                    sleep(4L);
                }
            }), "renderTo rejected the canvas");
            } finally {
                com.muoniumplayer.core.rendering.rendersystem.RenderSystem.setFrameDeltaTime(oldDelta);
            }
            byte[] pixels = readPixels(surface);

            double dialogX = (Double) get(overlay, "dialogX");
            double dialogWidth = (Double) get(overlay, "dialogWidth");
            double dialogRight = overlay.getX() + dialogX + dialogWidth;
            int background = luminance(pixels, (int) dialogRight - 2, (int) (entries.getY() + 6));
            int inkThreshold = 12;

            // 只在「内容右缘到弹窗右缘」这条带子里找滚动条：内容已经让出了整个槽。
            int contentRight = (int) Math.floor(entries.getX() + entries.getWidth());
            int bandLeft = contentRight;
            int bandRight = (int) Math.ceil(dialogRight) - 1;
            int bodyTop = (int) Math.floor(entries.getY() + 2);
            int bodyBottom = (int) Math.ceil(entries.getY() + entries.getHeight() - 2);
            assertTrue(bandRight - bandLeft >= 6,
                    "内容右缘到弹窗右缘应留出一条带子，实测 " + (bandRight - bandLeft) + "px");

            int barLeft = -1, barRight = -1;
            for (int x = bandLeft; x <= bandRight && x < WIDTH; x++) {
                // 滚动条是一根竖线。滑块长度随内容比例变化，滚到底时它只盖住正文下半段，
                // 所以按「多处有墨迹」找列，再沿这一列确认墨迹连续，而不是要求贯穿整段正文。
                int hits = 0;
                for (int probe = 0; probe < 12; probe++) {
                    int y = bodyTop + (bodyBottom - bodyTop) * probe / 12;
                    if (Math.abs(luminance(pixels, x, y) - background) > inkThreshold) hits++;
                }
                if (hits >= 4) {
                    if (barLeft < 0) barLeft = x;
                    barRight = x;
                }
            }
            assertTrue(barLeft >= 0, "没找到滚动指示条：带子 x[" + bandLeft + ".." + bandRight + "]，内容溢出 "
                    + (entries.getHeight()) + " 高");

            // 清空按钮随历史标题一起滚走，使用顶部那帧核对按钮与滚动条槽的横向间距。
            assertTrue(entries.actualScrollOffset > clear.getHeight(), "探针没有滚过标题行");
            assertTrue(clear.getY() + clear.getHeight() <= entries.getY(), "历史标题滚走后清空按钮仍覆盖热搜");
            assertEquals(sections(overlay).get(0), clear.getParent());
            int clearLeft = -1, clearRight = -1;
            for (int x = (int) Math.floor(clear.getX()); x <= (int) Math.ceil(clear.getX() + clear.getWidth()) && x < WIDTH; x++) {
                if (columnHasInk(topPixels, x, clearTop, clearBottom, background, inkThreshold)) {
                    if (clearLeft < 0) clearLeft = x;
                    clearRight = x;
                }
            }
            assertTrue(clearLeft >= 0, "没找到清空按钮的墨迹");
            // 清空按钮的右缘本来就贴着内容右缘，滚动条中心在内容右缘之外 2.4px：
            // 两者的抗锯齿边可以相接，但不能互相压住。
            assertTrue(clearRight <= barLeft,
                    "滚动条压到了清空按钮：按钮墨迹右缘 " + clearRight + "，滚动条左缘 " + barLeft);

            // 右列热度值的墨迹：只扫此刻真的落在视口里的热搜行（长历史会把前几行顶出去），
            // 在槽左侧的内容区最右 60px 里逐行取最靠右的墨迹。
            int heatRight = -1;
            for (AbstractWidget<?> section : sections(overlay)) {
                if (section.getChildren().size() != 2) continue;
                AbstractWidget<?> right = section.getChildren().get(1);
                if (right.isHidden()) continue;
                // 行高是 44 CSS px（=26 逻辑单位），内缩也必须走同一把尺子；
                // 直接减 14 个逻辑单位会把扫描区间减成负的，什么都扫不到。
                int y0 = (int) Math.floor(right.getY() + SPlayerStyle.px(14));
                int y1 = (int) Math.ceil(right.getY() + right.getHeight() - SPlayerStyle.px(14));
                if (y1 <= bodyTop || y0 >= bodyBottom) continue;
                for (int x = contentRight - 1; x >= contentRight - 60 && x >= 0; x--) {
                    if (columnHasInk(pixels, x, y0, y1, background, inkThreshold)) {
                        heatRight = Math.max(heatRight, x);
                        break;
                    }
                }
            }
            assertTrue(heatRight >= 0, "没找到右列热度值的墨迹");
            assertTrue(heatRight < barLeft,
                    "滚动条压到了热度值：热度值右缘 " + heatRight + "，滚动条左缘 " + barLeft);

            // 指示条落在 bodyWidth 为它预留的那条槽里（宽 SCROLL_GUTTER = 8 CSS px），
            // 槽之外还有 INSET 的页面内边距；要求它居中于「内容右缘↔弹窗右缘」整条带子
            // 会把它推进内边距里，反而贴着弹窗。
            double barCenter = (barLeft + barRight) * .5;
            double toContent = barCenter - contentRight;
            double gutter = SPlayerStyle.px(8);
            assertTrue(toContent >= 0 && toContent <= gutter,
                    "滚动条应落在内容右缘外的滚动条槽里：距内容右缘 " + toContent + "，槽宽 " + gutter);
            write(surface, output.resolve("search-scrollbar.png"));
        }
    }

    private static void rebuild(MusicSearchOverlay overlay) throws Exception {
        Method rebuild = MusicSearchOverlay.class.getDeclaredMethod("rebuildEntries");
        rebuild.setAccessible(true);
        rebuild.invoke(overlay);
    }

    private static List<AbstractWidget<?>> sections(MusicSearchOverlay overlay) throws Exception {
        return ((AbstractWidget<?>) get(overlay, "entries")).getChildren();
    }

    private static void assertLayout(MusicSearchOverlay overlay) throws Exception {
        double unit = SPlayerStyle.UNIT;
        assertEquals(680 * unit, (Double) get(overlay, "dialogWidth"), .5, "宽屏下搜索弹窗应为 680 个设计像素");

        AbstractWidget<?> entries = (AbstractWidget<?>) get(overlay, "entries");
        List<AbstractWidget<?>> sections = entries.getChildren();
        // [历史标题][历史标签流][热搜标题][热搜 10 行]
        assertEquals(2 + 1 + 10, sections.size(), "历史与热搜应是各自独立的栏目");
        assertEquals("搜索历史", text(sections.get(0)));
        assertEquals("热搜榜", text(sections.get(2)));
        double px = SPlayerStyle.UNIT;
        // 栏目的间距由每个子项自带的上外边距表达，所以「上一项的底」与「下一项的顶」必须相接。
        assertEquals(sections.get(0).getY() + sections.get(0).getHeight(), sections.get(1).getY(), .6,
                "历史标题与标签流之间不该有缝（间距在标签流自带的上外边距里）");
        assertEquals(sections.get(1).getY() + sections.get(1).getHeight(), sections.get(2).getY(), .6,
                "历史标签流与热搜标题之间不该有缝（间距在热搜标题自带的上外边距里）");
        // 但画出来的内容要真的隔开 12px / 16px，而不是贴在一起。
        AbstractWidget<?> firstTag = sections.get(1).getChildren().get(0);
        assertEquals(12 * px, firstTag.getY() - (sections.get(0).getY() + 20 * px), .6,
                "历史标题文字行到第一枚标签应隔 12px");

        // 历史标签：宽度随文案变化、同一行不重叠、放不下就换行。
        AbstractWidget<?> flow = sections.get(1);
        List<AbstractWidget<?>> tags = flow.getChildren();
        assertEquals(HISTORY.length, tags.size());
        double narrow = Double.MAX_VALUE;
        double wide = Double.MIN_VALUE;
        for (int index = 0; index < tags.size(); index++) {
            AbstractWidget<?> tag = tags.get(index);
            assertEquals(SPlayerStyle.px(24), tag.getHeight(), .01, "历史标签高应为 24px");
            narrow = Math.min(narrow, tag.getWidth());
            wide = Math.max(wide, tag.getWidth());
            for (int other = index + 1; other < tags.size(); other++) {
                assertFalse(overlap(tag, tags.get(other)), "历史标签 " + index + " 与 " + other + " 重叠");
            }
        }
        assertTrue(wide - narrow > SPlayerStyle.px(40),
                "历史标签宽度应随文案变化，实测最窄 " + narrow + " 最宽 " + wide);
        // 这组历史只有五枚、总宽小于内容宽：应排成一行，高度正好是一枚标签。
        assertEquals(SPlayerStyle.px(12 + 24), flow.getHeight(), .6,
                "五枚短标签放得下时应排成一行，实测高度 " + flow.getHeight());

        // 热搜：左右两格各占一半、互不重叠，名次在固定列内居中。
        for (int index = 3; index < sections.size(); index++) {
            AbstractWidget<?> row = sections.get(index);
            double expectedHeight = index == 3 ? SPlayerStyle.px(12 + 44) : SPlayerStyle.px(44);
            assertEquals(expectedHeight, row.getHeight(), .01, "热搜行高应为 44px（首行另含 12px 上间距）");
            assertEquals(2, row.getChildren().size(), "热搜每行应有左右两格");
            AbstractWidget<?> left = row.getChildren().get(0);
            AbstractWidget<?> right = row.getChildren().get(1);
            assertEquals(0, left.getRelativeX(), .01);
            assertEquals(SPlayerStyle.px(44), left.getHeight(), .01, "热搜格内容高应为 44px");
            // SPlayer 的 gap-x-2：两列之间留 8px，左右格各退开 4px。
            double half = row.getWidth() * .5;
            assertEquals(half - 4 * px, left.getWidth(), .6, "左格应止于中线前 4px");
            assertEquals(half + 4 * px, right.getRelativeX(), .6, "右格应从中线后 4px 开始");
            assertEquals(half - 4 * px, right.getWidth(), .6, "右格宽应为半行减 4px");
            assertFalse(overlap(left, right), "热搜第 " + (index - 2) + " 行左右两格重叠");
        }
    }

    /** 两个控件的屏幕矩形是否相交。 */
    private static boolean overlap(AbstractWidget<?> a, AbstractWidget<?> b) {
        return a.getX() < b.getX() + b.getWidth() && b.getX() < a.getX() + a.getWidth()
                && a.getY() < b.getY() + b.getHeight() && b.getY() < a.getY() + a.getHeight();
    }

    private static String text(AbstractWidget<?> widget) throws Exception {
        return (String) field(widget, "text").get(widget);
    }

    private static Field field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Object get(Object target, String name) throws Exception {
        return field(target, name).get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        field(target, name).set(target, value);
    }

    private static void sleep() {
        sleep(SETTLE_FRAME_SLEEP_MS);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }

    private static void write(Surface surface, Path file) throws Exception {
        try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
            assertTrue(png != null && png.getBytes().length > 4096, "PNG 输出为空");
            Files.write(file, png.getBytes());
        }
        System.out.println("[music search probe] " + file.toAbsolutePath());
    }

    private static OpenAPI previousApi;
    private static boolean apiSeeded;

    /** 最小宿主：矩阵栈转给 Skija，其余能力这个探针用不到。 */
    private static void seedApi() {
        OpenAPI stub = new OpenAPI() {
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

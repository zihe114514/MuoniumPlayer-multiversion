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
import com.muoniumplayer.core.ncm.music.cover.CoverThemePalette;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.ScrollInput;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.control.ChoiceMenuLayout;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.ApiHost;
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

import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import sun.misc.Unsafe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SPlayer 全局设置弹层的离屏渲染探针：不启动游戏，用生产绘制路径画到 raster 画布并出 PNG。
 *
 * <p>重点验证两件光看代码容易漏的事：</p>
 * <ul>
   <li>首帧（不滚动）条目卡就各就各位 —— 滚动区先排版后渲染子项，行高必须在排版前定好；</li>
   <li>版式比例与 SPlayer 原版一致（左栏/右栏/卡片内边距、卡片间距）。</li>
 * </ul>
 */
@RequiresSkijaNative
@EnabledOnOs(OS.WINDOWS)
class SPlayerSettingsRenderProbeTest {

    /**
     * 贴近实机的宿主：1920×1080 窗口、GUI scale 2 下播放器面板约 928×473 逻辑单位。
     * 用这个尺寸量出来的比例才和游戏里一致。
     */
    private static final int WIDTH = 928;
    private static final int HEIGHT = 473;
    private static Field minecraftSingleton;
    private static Object previousMinecraft;

    /**
     * 弹层经由 NcmSheet 触发 NCMScreen 的类初始化，而它有个静态实例字段，
     * 构造时要走 Minecraft 的 Screen 构造器（读 client.font）。
     * 这里不启动客户端，只把那一格窄契约塞上；做法与 MConfigHudRenderProbeTest 相同。
     */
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
    void accountSettingsAndFormsKeepSourceAndScroll() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/account-settings-probe");
        Files.createDirectories(output);
        NCMScreen screen = NCMScreen.getInstance();
        var previous = screen.settingsSheet;
        var oldForm = screen.accountManagerOverlay;
        var source = MusicServices.getCurrentPlatform();
        long[] time = {0};
        SPlayerSettingsMotion.clock(() -> time[0]);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            screen.settingsSheet = null;
            screen.accountManagerOverlay = null;
            screen.openMusicSourceManager();
            SPlayerSettingsSheet sheet = screen.settingsSheet;
            assertNull(screen.accountManagerOverlay);
            sheet.setBounds(WIDTH, HEIGHT);
            renderAt(canvas, sheet, time, 0);
            renderAt(canvas, sheet, time, 108);
            write(surface, output.resolve("enter.png"));
            renderAt(canvas, sheet, time, 450);
            renderAt(canvas, sheet, time, 520);
            assertEquals("账号与音源", field(sheet, "activeCategory"));
            ScrollPanel body = (ScrollPanel) field(sheet, "body");
            assertRowsDoNotOverlap(sheet);
            for (MusicPlatform platform : MusicSourceOverlay.OFFICIAL) {
                assertNotNull(settingWidget(body, platform.getDisplayName()));
            }
            assertNotNull(settingWidget(body, "GD 音乐台"));
            assertNotNull(settingWidget(body, "LX 自定义解析"));
            assertNotNull(settingWidget(body, "灰色歌曲解灰"));
            assertNotNull(settingWidget(body, "跨平台自动换源"));
            write(surface, output.resolve("accounts.png"));

            var row = settingWidget(body, MusicPlatform.QQ.getDisplayName());
            var control = (AbstractWidget<?>) field(row, "control");
            double x = control.getX() + control.getWidth() * .75;
            double y = control.getY() + control.getHeight() * .5;
            renderAt(canvas, sheet, time, 530, x, y);
            renderAt(canvas, sheet, time, 720, x, y);
            sheet.onMouseClickReceived(x, y, 0);
            assertNotNull(screen.accountManagerOverlay);
            assertSame(sheet, screen.settingsSheet);
            renderAccountForm(surface, screen, time, output.resolve("qq.png"));
            body.scrollToOffsetImmediately(120);
            renderAt(canvas, sheet, time, 2600);
            double offset = body.actualScrollOffset;
            assertTrue(offset > 0);
            screen.openAccountManager(MusicPlatform.YOUTUBE);
            renderAccountForm(surface, screen, time, output.resolve("youtube.png"));
            screen.openAccountManager(MusicPlatform.APPLE);
            renderAccountForm(surface, screen, time, output.resolve("apple.png"));
            screen.openGdSelector();
            renderAccountForm(surface, screen, time, output.resolve("gd.png"));
            assertSame(sheet, screen.settingsSheet);
            assertEquals(offset, body.actualScrollOffset, .01);
            sheet.setBounds(410, 460);
            renderAt(canvas, sheet, time, 6200);
            renderAt(canvas, sheet, time, 6500);
            assertRowsDoNotOverlap(sheet);
            write(surface, output.resolve("compact.png"));
            assertEquals(source, MusicServices.getCurrentPlatform());
        } finally {
            if (screen.accountManagerOverlay != null) screen.accountManagerOverlay.dispose();
            if (screen.settingsSheet != null) screen.settingsSheet.dispose();
            screen.settingsSheet = previous;
            screen.accountManagerOverlay = oldForm;
            SPlayerSettingsMotion.clock(null);
        }
    }

    private static boolean containsLabel(AbstractWidget<?> widget, String text) {
        if (widget.isHidden()) return false;
        if (widget instanceof com.muoniumplayer.core.rendering.ui.widgets.LabelWidget label
                && text.equals(label.getLabel())) return true;
        for (var child : widget.getChildren()) if (containsLabel(child, text)) return true;
        return false;
    }

    private static void renderAccountForm(Surface surface, NCMScreen screen, long[] time, Path output) throws Exception {
        var form = screen.accountManagerOverlay;
        form.setBounds(WIDTH, HEIGHT);
        Canvas canvas = surface.getCanvas();
        for (int frame = 0; frame < 12; frame++) {
            time[0] += 36_000_000;
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                canvas.clear(0xFF101014);
                screen.settingsSheet.renderWidget(-1000, -1000, 0);
                form.renderWidget(-1000, -1000, 0);
            }));
        }
        write(surface, output);
        if (output.endsWith("youtube.png")) {
            var dialog = form.getChildren().get(1);
            double x = dialog.getX() + dialog.getWidth() * .75, y = dialog.getY() + 60;
            assertTrue(SkijaGfx.renderTo(canvas, () -> form.renderWidget(x, y, 0)));
            form.onMouseClickReceived(x, y, 0);
            for (int i = 0; i < 10; i++) {
                time[0] += 40_000_000;
                assertTrue(SkijaGfx.renderTo(canvas, () -> {
                    canvas.clear(0xFF101014);
                    screen.settingsSheet.renderWidget(-1000, -1000, 0);
                    form.renderWidget(-1000, -1000, 0);
                }));
            }
            assertTrue(containsLabel(dialog, "打开浏览器"));
            assertFalse(containsLabel(dialog, "Cookie"));
            write(surface, output.resolveSibling("browser.png"));
        }
        if (output.endsWith("qq.png") && !MusicServices.isLoggedIn(MusicPlatform.QQ)) {
            // 离线模拟取码后的布局变化，不启动授权或写入任何账号数据。
            var dialog = form.getChildren().get(1);
            double before = dialog.getHeight();
            Field ready = AccountManagerOverlay.class.getDeclaredField("qrReady");
            ready.setAccessible(true);
            ready.setBoolean(form, true);
            for (int i = 0; i < 24; i++) {
                time[0] += 40_000_000;
                assertTrue(SkijaGfx.renderTo(canvas, () -> {
                    canvas.clear(0xFF101014);
                    screen.settingsSheet.renderWidget(-1000, -1000, 0);
                    form.renderWidget(-1000, -1000, 0);
                }));
            }
            // 白盘和步骤展开 146，重复的取码按钮收起 49。
            assertEquals(before + 97, dialog.getHeight(), 1);
            assertTrue(containsLabel(dialog, "扫描二维码"));
            assertTrue(containsLabel(dialog, "确认登录"));
            write(surface, output.resolveSibling("layout-only.png"));
        }
        form.handleEscape();
        assertTrue(form.isDismissing());
        assertFalse(form.shouldClose());
        assertTrue(SkijaGfx.renderTo(canvas, () -> {
            form.renderWidget(-1000, -1000, 0);
            time[0] += 75_000_000;
            form.renderWidget(-1000, -1000, 0);
            assertFalse(form.shouldClose());
            time[0] += 80_000_000;
            form.renderWidget(-1000, -1000, 0);
            assertTrue(form.shouldClose());
        }));
        assertFalse(screen.settingsSheet.isDismissing());
        screen.accountManagerOverlay = null;
    }

    @Test
    void rendersWithoutScrollingAndKeepsRowsApart() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();

        Path output = ProjectPaths.versionRoot().resolve("build/splayer-settings-probe");
        Files.createDirectories(output);

        HudSettingsModel.Category[] categories = HudSettingsModel.categories();
        assertTrue(categories.length > 0);
        for (int index = 0; index < categories.length; index++) {
            renderCategory(output, index);
        }
    }

    /**
     * 进场动画必须是 SPlayer 的 {@code dialog-in}：200ms、{@code scale .96 → 1}、expo 曲线；
     * 条目每档错开 18ms，第六项起同档，滑入历时 210ms。用可控时钟采样。
     */
    @Test
    void dialogEntersWithSPlayerTiming() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/splayer-settings-probe");
        Files.createDirectories(output);

        long[] nanos = {0L};
        SPlayerSettingsMotion.clock(() -> nanos[0]);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            selectCategory(sheet, 0);

            // 第一帧在 t=0：骨架刚建，presentation 仍是 0。
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                canvas.clear(0xFF101014);
                sheet.renderWidget(-1e6, -1e6, 0);
            }), "renderTo rejected the canvas");
            double at0 = presentation(sheet), scale0 = scale(sheet);
            assertTrue(at0 < .02, "t=0 时对话框应当还没显形，实际 presentation=" + at0);
            assertTrue(scale0 < .961, "t=0 时缩放应当是 .96，实际 " + scale0);

            double[][] samples = {{60}, {120}, {200}, {400}};
            for (double[] sample : samples) {
                nanos[0] = (long) (sample[0] * 1_000_000L);
                assertTrue(SkijaGfx.renderTo(canvas, () -> {
                    canvas.clear(0xFF101014);
                    sheet.renderWidget(-1e6, -1e6, 0);
                }), "renderTo rejected the canvas");
                write(surface, output.resolve(String.format("anim-%03d.png", (int) sample[0])));
            }
            double at200 = presentation(sheet), scale200 = scale(sheet);
            assertEquals(1.0, at200, .01, "200ms 时对话框应当完全显形");
            assertEquals(1.0, scale200, .0005, "200ms 时缩放应当回到 1");
            System.out.printf("[SPlayer settings probe] anim: t0=%.3f scale=%.3f | t200=%.3f scale=%.3f%n",
                    at0, scale0, at200, scale200);
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    @Test
    void liveSearchRetainsThePageAndEscapesInLayers() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        long[] clock = {0};
        SPlayerSettingsMotion.clock(() -> clock[0]);
        SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
        boolean enabled = HudConfig.worldLyricsEnabled;
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            renderAt(canvas, sheet, clock, -200);
            renderAt(canvas, sheet, clock, 0);
            renderAt(canvas, sheet, clock, 310);
            ScrollPanel body = (ScrollPanel) field(sheet, "body");
            ScrollPanel menu = (ScrollPanel) field(sheet, "menu");
            assertTrue(menu.getChildren().get(menu.getChildren().size() - 1).getY()
                    + menu.getChildren().get(menu.getChildren().size() - 1).getHeight()
                    <= menu.getY() + menu.getHeight() + .01, "所有分类都应在标准窗口首屏可见");
            var slider = settingWidget(body, "界面淡入淡出速度");
            var preview = (AbstractWidget<?>) field(slider, "preview");
            assertTrue(preview.onMouseClicked(5, 5, 0));
            float before = HudSetting.PLAYER_FADE_SPEED.getValue();
            renderAt(canvas, sheet, clock, 330);
            assertTrue((boolean) field(preview, "playing"));
            assertEquals(before, HudSetting.PLAYER_FADE_SPEED.getValue());
            Object firstTab = ((List<?>) field(field(sheet, "tabs"), "tabs")).get(0);
            body.scrollToOffsetImmediately(42);
            TextFieldWidget search = (TextFieldWidget) field(sheet, "search");
            HudConfig.worldLyricsEnabled = false;
            search.setFocused(true);
            search.setText("动效风格");
            renderAt(canvas, sheet, clock, 345);
            assertTrue(((List<?>) field(sheet, "results")).isEmpty(), "未启用的依赖项不应出现在结果中");
            HudConfig.worldLyricsEnabled = true;
            renderAt(canvas, sheet, clock, 370);
            renderAt(canvas, sheet, clock, 620);
            assertSame(slider, settingWidget(body, "界面淡入淡出速度"));
            assertSame(firstTab, ((List<?>) field(field(sheet, "tabs"), "tabs")).get(0));
            assertEquals(42, body.actualScrollOffset, .01);
            assertFalse(((List<?>) field(sheet, "results")).isEmpty());
            assertTrue(sheet.onKeyTypedReceived((char) 0, Keyboard.KEY_RETURN));
            renderAt(canvas, sheet, clock, 650);
            renderAt(canvas, sheet, clock, 1040);
            assertEquals("3D 歌词", field(sheet, "activeCategory"));
            assertEquals("", search.getText());
            assertEquals("动效风格", ((HudSettingsModel.Entry) field(sheet, "highlightKey")).getLabel());
            search.setFocused(true);
            search.setText("没有匹配的条目zz000");
            renderAt(canvas, sheet, clock, 1060);
            assertTrue(((List<?>) field(sheet, "results")).isEmpty());
            sheet.handleEscape();
            assertFalse((boolean) field(sheet, "closing"));
            assertEquals("", search.getText());
            sheet.handleEscape();
            renderAt(canvas, sheet, clock, 1080);
            renderAt(canvas, sheet, clock, 1150);
            assertTrue(presentation(sheet) > 0 && presentation(sheet) < 1);
            renderAt(canvas, sheet, clock, 1250);
            assertTrue(sheet.shouldClose());
            assertNull(field(sheet, "workbench"));
        } finally {
            HudConfig.worldLyricsEnabled = enabled;
            sheet.flush();
            SPlayerSettingsMotion.clock(null);
        }
    }

    @Test
    void replayAndChoiceAuditionDoNotApplySettings() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        long[] clock = {0};
        SPlayerSettingsMotion.clock(() -> clock[0]);
        SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
        int original = HudConfig.fullscreenLyricStyle;
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            renderAt(canvas, sheet, clock, 0);
            renderAt(canvas, sheet, clock, 450);
            ScrollPanel body = (ScrollPanel) field(sheet, "body");
            var window = settingWidget(body, "窗口自适应缩放");
            var toggle = (HudSettingsModel.Entry) field(window, "entry");
            boolean enabled = toggle.isOn();
            var preview = (AbstractWidget<?>) field(window, "preview");
            sheet.onMouseClickReceived(preview.getX() + preview.getWidth() * .5,
                    preview.getY() + preview.getHeight() * .5, 0);
            renderAt(canvas, sheet, clock, 480);
            assertTrue((boolean) field(preview, "playing"));
            assertEquals(enabled, toggle.isOn(), "点预览不能触碰整行开关");
            assertFalse((boolean) field(sheet, "showingSave"));
            renderAt(canvas, sheet, clock, 2500);
            assertFalse((boolean) field(preview, "playing"));

            var source = settingWidget(body, "播放态来源");
            var feed = (HudSettingsModel.Entry) field(source, "entry");
            var segment = (AbstractWidget<?>) field(source, "control");
            var sample = field(source, "preview");
            String before = feed.getValueText();
            int actual = Arrays.asList(feed.getChoices()).indexOf(before);
            assertTrue(actual >= 0 && (boolean) field(segment, "segmented"));
            double hover = segment.getX() + (actual == 0 ? .75 : .25) * segment.getWidth();
            renderAt(canvas, sheet, clock, 2510, hover, segment.getY() + segment.getHeight() * .5);
            assertEquals(1 - actual, field(sample, "option"));
            assertEquals(before, feed.getValueText());
            renderAt(canvas, sheet, clock, 2550);
            assertEquals(actual, field(sample, "option"));
            assertFalse((boolean) field(sheet, "showingSave"));

            selectCategory(sheet, 2);
            renderAt(canvas, sheet, clock, 2600);
            renderAt(canvas, sheet, clock, 3100);
            var style = settingWidget(body, "全屏歌词样式");
            body.scrollToOffsetImmediately(style.getRelativeY() + body.actualScrollOffset - body.getHeight() * .25);
            renderAt(canvas, sheet, clock, 3130);
            var list = (AbstractWidget<?>) field(style, "control");
            preview = (AbstractWidget<?>) field(style, "preview");
            assertTrue(preview.getX() + preview.getWidth() < list.getX());
            sheet.onMouseClickReceived(list.getX() + 2, list.getY() + 2, 0);
            assertNotNull(field(sheet, "openChoice"));
            sheet.onKeyTypedReceived((char) 0, Keyboard.KEY_DOWN);
            renderAt(canvas, sheet, clock, 3180);
            assertEquals((original + 1) % FullscreenLyricStyle.values().length, field(preview, "option"));
            assertTrue((boolean) field(preview, "playing"));
            assertEquals(original, HudConfig.fullscreenLyricStyle);
            sheet.handleEscape();
            renderAt(canvas, sheet, clock, 3350);
            assertEquals(original, field(preview, "option"));
            assertEquals(original, HudConfig.fullscreenLyricStyle);
            assertFalse((boolean) field(sheet, "showingSave"));
        } finally {
            sheet.flush();
            SPlayerSettingsMotion.clock(null);
        }
    }

    @Test
    void rightRailFollowsTheCapturedThumbAndReleasesOnFocusLoss() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        long[] clock = {0}, focus = {1};
        var input = new ScrollInput.Capture(() -> focus[0]);
        SPlayerSettingsMotion.clock(() -> clock[0]);
        SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            var canvas = surface.getCanvas();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            selectCategory(sheet, 2);
            renderAt(canvas, sheet, clock, 0);
            renderAt(canvas, sheet, clock, 510);
            var body = (ScrollPanel) field(sheet, "body");
            double x = body.getX() + body.getWidth() + (double) field(sheet, "unit") * 12;
            double y = body.getY() + 5;
            renderAt(canvas, sheet, clock, 550, x, y);
            input.dispatch(() -> sheet.onMouseClickReceived(x, y, 0));
            assertTrue(input.active(), "拖动命中应与指示条重合");
            input.beginFrame(true);
            renderAt(canvas, sheet, clock, 695, x - 24, y + body.getHeight() * .60);
            input.endFrame();
            assertTrue(input.active());
            assertTrue(body.actualScrollOffset > body.getHeight());
            var rail = field(sheet, "rail");
            assertTrue(((Tween) field(rail, "show")).value() > .5);
            assertEquals(((SPlayerSettingsTabs) field(sheet, "tabs")).visibleSection(), field(rail, "section"));
            focus[0]++;
            input.beginFrame(true);
            assertFalse(input.active());
            renderAt(canvas, sheet, clock, 705);
            renderAt(canvas, sheet, clock, 900);
            assertEquals(0, ((Tween) field(rail, "show")).value());
        } finally {
            input.release();
            sheet.flush();
            SPlayerSettingsMotion.clock(null);
        }
    }

    @Test
    void tabsIllustrationsAndLongMenusStayWithinTheViewport() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        long[] clock = {0};
        SPlayerSettingsMotion.clock(() -> clock[0]);
        SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            selectCategory(sheet, 7);
            renderAt(canvas, sheet, clock, 0);
            renderAt(canvas, sheet, clock, 450);
            ScrollPanel body = (ScrollPanel) field(sheet, "body");
            var dialog = (AbstractWidget<?>) field(sheet, "dialog");
            var gallery = (AbstractWidget<?>) field(settingWidget(body, "配色预设"), "control");
            assertTrue(gallery.getWidth() > body.getWidth() * .9 && gallery.getHeight() > 100);
            var choice = (AbstractWidget<?>) field(settingWidget(body, "播放器主题"), "control");
            assertTrue(choice.onMouseClicked(1, 1, 0));
            renderAt(canvas, sheet, clock, 510);
            var popup = (SPlayerChoicePopup) field(sheet, "choicePopup");
            assertTrue(popup.alpha(clock[0], 1) > 0 && popup.alpha(clock[0], 1) < 1);
            int sampleTime = 700;
            for (int width : new int[] {WIDTH, 550, 830}) {
                sheet.setBounds(width, width == 550 ? 221 : HEIGHT);
                renderAt(canvas, sheet, clock, sampleTime += 300);
                ChoiceMenuLayout box = (ChoiceMenuLayout) field(popup, "layout");
                assertTrue(box.y() >= dialog.getY());
                assertTrue(box.y() + box.height() <= dialog.getY() + dialog.getHeight() + .01);
                assertTrue(box.x() >= dialog.getX());
                assertTrue(box.x() + box.width() <= dialog.getX() + dialog.getWidth() + .01);
                assertRowsDoNotOverlap(sheet);
            }
            ChoiceMenuLayout box = (ChoiceMenuLayout) field(popup, "layout");
            double mx = box.itemX() + 8, my = box.itemY(2) + box.rowHeight() * .5;
            renderAt(canvas, sheet, clock, 1610, mx, my);
            int cursor = (int) field(popup, "cursor");
            sheet.onKeyTypedReceived((char) 0, Keyboard.KEY_DOWN);
            renderAt(canvas, sheet, clock, 1618, mx, my);
            assertEquals(cursor + 1, (int) field(popup, "cursor"), "静止的鼠标不能盖住方向键选中的行");
            assertTrue((boolean) field(popup, "keyboard"));
            renderAt(canvas, sheet, clock, 1626, mx + 2, my);
            assertEquals(cursor, (int) field(popup, "cursor"));
            assertFalse((boolean) field(popup, "keyboard"));
            sheet.handleEscape();
            assertNull(field(sheet, "openChoice"));
            renderAt(canvas, sheet, clock, 1650);
            assertSame(popup, field(sheet, "choicePopup"));
            renderAt(canvas, sheet, clock, 2000);
            assertNull(field(sheet, "choicePopup"));
            AbstractWidget<?> tabs = (AbstractWidget<?>) field(sheet, "tabs");
            List<?> groups = (List<?>) field(tabs, "tabs");
            Object last = groups.get(groups.size() - 1);
            double tx = (double) field(last, "left") + (double) field(last, "width") * .5;
            assertTrue(tabs.onMouseClicked(tx, tabs.getHeight() * .5, 0));
            assertTrue(body.targetScrollOffset > 0, "分组按钮应滚到目标分组");
            for (int i : new int[] {2, 3, 4, 5, 6}) {
                selectCategory(sheet, i);
                renderAt(canvas, sheet, clock, 2200 + i * 500);
                renderAt(canvas, sheet, clock, 2600 + i * 500);
                boolean found = false;
                for (Object item : (List<?>) field(sheet, "rows")) {
                    HudSettingsModel.Entry entry = (HudSettingsModel.Entry) field(item, "entry");
                    if (entry.preview() == null) continue;
                    found = true;
                    var control = (AbstractWidget<?>) field(item, "control");
                    assertTrue(control.getRelativeX() > body.getWidth() * .27);
                    assertTrue(control.getWidth() + control.getRelativeX() <= body.getWidth());
                    var samples = (SPlayerChoiceSamples) field(control, "samples");
                    assertEquals(0, samples.hit(1, 1));
                    assertEquals(entry.getChoices().length - 1, samples.hit(samples.width() - 1, 1));
                    assertEquals(-1, samples.hit(samples.width(), 1));
                }
                assertTrue(found, "缺少图形选项 " + i);
            }
        } finally {
            sheet.flush();
            SPlayerSettingsMotion.clock(null);
        }
    }

    @Test
    void linkedItemsAnimateBothWaysWithoutRecreatingExistingControls() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        boolean enabled = HudConfig.spectrumEnabled, inHud = HudConfig.spectrumInHud;
        int preset = HudConfig.spectrumBarCountPreset;
        long[] clock = {0};
        SPlayerSettingsMotion.clock(() -> clock[0]);
        SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            HudConfig.spectrumEnabled = HudConfig.spectrumInHud = true;
            HudConfig.spectrumBarCountPreset = 0;
            Canvas canvas = surface.getCanvas();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            selectCategory(sheet, 6);
            renderAt(canvas, sheet, clock, 0);
            renderAt(canvas, sheet, clock, 500);
            ScrollPanel body = (ScrollPanel) field(sheet, "body");
            var barCount = settingWidget(body, "全宽频谱柱数");
            HudConfig.spectrumBarCountPreset = 5;
            renderAt(canvas, sheet, clock, 510);
            renderAt(canvas, sheet, clock, 580);
            var custom = settingWidget(body, "自定义频谱柱数");
            double partial = custom.getHeight();
            renderAt(canvas, sheet, clock, 790);
            assertTrue(partial > 0 && partial < custom.getHeight(), "新行需要平滑展开");
            double full = custom.getHeight();
            HudConfig.spectrumBarCountPreset = 0;
            renderAt(canvas, sheet, clock, 800);
            renderAt(canvas, sheet, clock, 875);
            assertTrue(custom.getHeight() > 0 && custom.getHeight() < full);
            assertFalse(((AbstractWidget<?>) field(custom, "control")).onMouseClicked(1, 1, 0));
            HudConfig.spectrumBarCountPreset = 5;
            renderAt(canvas, sheet, clock, 880);
            renderAt(canvas, sheet, clock, 1250);
            assertSame(custom, settingWidget(body, "自定义频谱柱数"));
            assertSame(barCount, settingWidget(body, "全宽频谱柱数"));
            assertRowsDoNotOverlap(sheet);
        } finally {
            HudConfig.spectrumEnabled = enabled;
            HudConfig.spectrumInHud = inHud;
            HudConfig.spectrumBarCountPreset = preset;
            sheet.flush();
            SPlayerSettingsMotion.clock(null);
        }
    }

    private static AbstractWidget<?> settingWidget(ScrollPanel body, String label) throws Exception {
        for (var widget : body.getChildren()) {
            if (!widget.getClass().getSimpleName().equals("SettingRow")) continue;
            if (label.equals(((HudSettingsModel.Entry) field(widget, "entry")).getLabel())) return widget;
        }
        throw new AssertionError(label);
    }

    private static double presentation(SPlayerSettingsSheet sheet) throws Exception {
        return (Double) field(sheet, "presentation");
    }

    /**
     * 切分类不能「抽搐」：换分类后的第一帧，右栏每一行就必须有最终高度，
     * 且滚动偏移已归零。之前行高要等到子项的 beforeRender 才定，而滚动区在这之前就排过版了，
     * 于是第一帧所有行都是 0 高叠在一起，下一帧才撑开 —— 那一跳就是抽搐。
     */
    @Test
    void switchingCategoryLaysOutRowsOnTheFirstFrame() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        long[] nanos = {0L};
        SPlayerSettingsMotion.clock(() -> nanos[0]);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            renderAt(canvas, sheet, nanos, 0);
            // 先滚到中段，确认切换时会归零。
            Object body = field(sheet, "body");
            invoke(body, "alignChildren");
            nanos[0] = 600_000_000L;
            renderAt(canvas, sheet, nanos, 600);
            double[] settled = rowBounds(sheet).stream().mapToDouble(b -> b[3] - b[1]).toArray();

            // 切到第二个分类：这一帧就是切换后的第一帧。
            selectCategory(sheet, 1);
            renderAt(canvas, sheet, nanos, 601);
            double[] firstFrame = rowBounds(sheet).stream().mapToDouble(b -> b[3] - b[1]).toArray();
            assertTrue(firstFrame.length >= 2, "切换后右栏应当有行，实际 " + firstFrame.length);
            for (double height : firstFrame) {
                assertTrue(height > 4, "切换后第一帧有行高接近 0（会叠在一起再撑开）："
                        + java.util.Arrays.toString(firstFrame));
            }
            // 行的起始 y 必须单调递增：没有叠行。
            List<double[]> bounds = rowBounds(sheet);
            for (int i = 1; i < bounds.size(); i++) {
                if (bounds.get(i)[1] < 0 || bounds.get(i - 1)[1] < 0) continue;
                assertTrue(bounds.get(i)[1] >= bounds.get(i - 1)[3] - .5,
                        "切换后第一帧就叠行：第 " + i + " 行顶 " + bounds.get(i)[1]
                                + " < 上一行底 " + bounds.get(i - 1)[3]);
            }
            System.out.printf("[SPlayer settings probe] switch: firstFrame=%s settled=%s%n",
                    java.util.Arrays.toString(firstFrame), java.util.Arrays.toString(settled));
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    @Test
    void globalColorTracksArtworkAndKeepsTheUnderlyingPreset() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        var original = NCMTheme.capturePresetState();
        Field colors = CoverThemePalette.class.getDeclaredField("colors");
        Field version = CoverThemePalette.class.getDeclaredField("version");
        colors.setAccessible(true);
        version.setAccessible(true);
        Object previousColors = colors.get(null);
        int previousVersion = CoverThemePalette.version();
        long[] clock = {0};
        SPlayerSettingsMotion.clock(() -> clock[0]);
        SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            var accent = NCMScreen.ColorType.ACCENT;
            var background = NCMScreen.ColorType.GENERIC_BACKGROUND;
            NCMTheme.setColorSource(ThemeColorSource.PRESET.ordinal());
            NCMTheme.setCurrent(NCMTheme.ThemePreset.VELVET_ROSE);
            NCMTheme.setCustomColor(accent, 0xA04AFF, false);
            CoverThemePalette.set(new int[]{0x181818});
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            selectCategory(sheet, 7);
            Canvas canvas = surface.getCanvas();
            renderAt(canvas, sheet, clock, 0);
            renderAt(canvas, sheet, clock, 480);
            var body = (ScrollPanel) field(sheet, "body");
            var row = settingWidget(body, "全局配色");
            var source = (HudSettingsModel.Entry) field(row, "entry");
            var control = (AbstractWidget<?>) field(row, "control");
            assertTrue((boolean) field(control, "segmented"));
            assertTrue(control.onMouseClicked(control.getWidth() * .75, control.getHeight() / 2, 0));
            assertEquals(ThemeColorSource.COVER, ThemeColorSource.current());
            assertEquals(0xA04AFF, NCMTheme.getTargetColor(accent), "无有效封面时保留自定义色");
            assertFalse(NCMTheme.hasCoverColors());
            int[] red = {0xEC3B35, 0x19181A};
            int[] blue = {0x4587FF, 0x21232A};
            CoverThemePalette.set(red);
            assertEquals(CoverThemeGenerator.generate(red, false)[accent.ordinal()], NCMTheme.getTargetColor(accent));
            CoverThemePalette.set(blue);
            assertEquals(CoverThemeGenerator.generate(blue, false)[accent.ordinal()], NCMTheme.getTargetColor(accent));
            var dark = NCMTheme.presetView();
            assertEquals(ThemeColorSource.COVER.ordinal(), dark.get("colorSource").getAsInt());
            NCMTheme.setCurrent(NCMTheme.ThemePreset.PEARL_LIGHT);
            assertEquals(CoverThemeGenerator.generate(blue, true)[background.ordinal()], NCMTheme.getTargetColor(background));
            assertNull(NCMTheme.applyPresetView(dark));
            assertEquals(CoverThemeGenerator.generate(blue, false)[background.ordinal()], NCMTheme.getTargetColor(background));
            ThemeColorSource.previous();
            assertEquals("当前主题", source.getValueText());
            assertEquals(0xA04AFF, NCMTheme.getTargetColor(accent));
            ThemeColorSource.next();
            assertEquals("跟随封面", source.getValueText());
            assertTrue(control.onMouseClicked(control.getWidth() * .25, control.getHeight() / 2, 0));
            assertEquals(ThemeColorSource.PRESET, ThemeColorSource.current());
            assertEquals(0xA04AFF, NCMTheme.getTargetColor(accent));
        } finally {
            sheet.flush();
            SPlayerSettingsMotion.clock(null);
            colors.set(null, previousColors);
            version.setInt(null, previousVersion);
            NCMTheme.restorePresetState(original);
        }
    }

    @Test
    void themeBrightnessAndGalleryCaptionsMoveThroughIntermediateFrames() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded());
        seedApi();
        FontManager.loadFonts();
        long[] clock = {0};
        SPlayerSettingsMotion.clock(() -> clock[0]);
        SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            selectCategory(sheet, 7);
            renderAt(canvas, sheet, clock, 0);
            renderAt(canvas, sheet, clock, 440);
            var body = (ScrollPanel) field(sheet, "body");
            var tiles = (AbstractWidget<?>) field(settingWidget(body, "配色预设"), "control");
            Object gallery = field(tiles, "gallery");
            double mx = tiles.getX() + 25, my = tiles.getY() + 42;
            double goal = ((SettingsPalette) field(sheet, "palette")).lightness();
            ((Tween) field(sheet, "lightness")).jump(1 - goal);
            renderAt(canvas, sheet, clock, 500, mx, my);
            renderAt(canvas, sheet, clock, 550, mx, my);
            double alpha = ((Tween) field(gallery, "hintOpacity")).value();
            assertTrue(alpha > 0 && alpha < 1);
            renderAt(canvas, sheet, clock, 640, mx, my);
            assertEquals(.5, ((SettingsPalette) field(sheet, "palette")).lightness(), .01);
            assertEquals(0, (int) field(gallery, "hintIndex"));
            renderAt(canvas, sheet, clock, 830, mx, my);
            assertEquals(1, ((Tween) field(gallery, "hintOpacity")).value());
            assertEquals(goal, ((SettingsPalette) field(sheet, "palette")).lightness());
        } finally {
            sheet.flush();
            SPlayerSettingsMotion.clock(null);
        }
    }

    private static void renderAt(Canvas canvas, SPlayerSettingsSheet sheet, long[] nanos, long ms) {
        renderAt(canvas, sheet, nanos, ms, -1e6, -1e6);
    }

    private static void renderAt(Canvas canvas, SPlayerSettingsSheet sheet, long[] nanos, long ms, double mx, double my) {
        nanos[0] = ms * 1_000_000L;
        assertTrue(SkijaGfx.renderTo(canvas, () -> {
            canvas.clear(0xFF101014);
            sheet.renderWidget(mx, my, 0);
        }), "renderTo rejected the canvas");
    }

    /** 只安装命中区域，不初始化联网表单。检查布局坐标派发、遮挡和退场期间的独占。 */
    @Test
    void cloudPlaylistModalOwnsClicksUntilRemoved() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        NCMScreen screen = new NCMScreen();
        List<String> clicks = new ArrayList<>();
        screen.addToPlaylistOverlay = new AddToPlaylistOverlay(null) {
            @Override
            public void onMouseClickReceived(double x, double y, int button) {
                clicks.add("lower");
            }
        };
        QishuiCloudPlaylistSheet form = new QishuiCloudPlaylistSheet();
        screen.qishuiCloudPlaylistSheet = form;
        form.setBounds(0, 0, WIDTH, HEIGHT);
        form.setOnClickCallback((x, y, button) -> clicks.add("form"));
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            assertTrue(SkijaGfx.renderTo(surface.getCanvas(), () -> form.renderWidget(40, 50, 0)));
        }
        Method dispatch = NCMScreen.class.getDeclaredMethod("dispatchClick", double.class, double.class,
                int.class, boolean.class, int.class);
        dispatch.setAccessible(true);
        assertTrue(screen.isModalOverlayActive());
        dispatch.invoke(screen, 40d, 50d, 0, false, -1);
        assertEquals(List.of("form"), clicks);
        form.dispose();
        dispatch.invoke(screen, 40d, 50d, 0, false, -1);
        assertEquals(List.of("form"), clicks);
        screen.qishuiCloudPlaylistSheet = null;
        dispatch.invoke(screen, 40d, 50d, 0, false, -1);
        assertEquals(List.of("form", "lower"), clicks);
    }

    /** 单独运行以比较同机前后差异。只测 raster 帧，不含 PNG 编码或游戏宿主。 */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "MUONIUM_SETTINGS_BENCH", matches = "1")
    void measureSettledSettingsFrames() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        long[] clock = {0};
        SPlayerSettingsMotion.clock(() -> clock[0]);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            for (int category = 0; category < HudSettingsModel.categories().length; category++) {
                SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
                sheet.onInit();
                sheet.setBounds(WIDTH, HEIGHT);
                selectCategory(sheet, category);
                measureCategory(canvas, sheet, clock, category);
                assertRowsDoNotOverlap(sheet);
            }
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    private static void measureCategory(Canvas canvas, SPlayerSettingsSheet sheet, long[] clock, int category) {
        var bean = ManagementFactory.getThreadMXBean();
        var memory = bean instanceof com.sun.management.ThreadMXBean m && m.isThreadAllocatedMemoryEnabled() ? m : null;
        long[] samples = new long[100];
        long start = clock[0] / 1_000_000L;
        for (int frame = 1; frame <= 60; frame++) renderAt(canvas, sheet, clock, start + frame * 16L);
        long before = memory == null ? -1 : memory.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < samples.length; i++) {
            long t = System.nanoTime();
            renderAt(canvas, sheet, clock, start + (61 + i) * 16L);
            samples[i] = System.nanoTime() - t;
        }
        long bytes = before < 0 ? -1 : (memory.getCurrentThreadAllocatedBytes() - before) / samples.length;
        Arrays.sort(samples);
        System.out.printf("[settings-raster] category=%d p50_ns=%d p95_ns=%d bytes_per_frame=%d%n",
                category, samples[49], samples[94], bytes);
    }

    private static double scale(SPlayerSettingsSheet sheet) throws Exception {
        return (Double) field(sheet, "dialogScale");
    }

    private static void renderCategory(Path output, int category) throws Exception {
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            selectCategory(sheet, category);
            // 多走几帧让进出场动画落定；期间不滚动。
            assertTrue(SkijaGfx.renderTo(canvas, () -> {
                for (int frame = 0; frame < 90; frame++) {
                    canvas.clear(0xFF101014);
                    sheet.renderWidget(-1e6, -1e6, 0);
                }
            }), "renderTo rejected the canvas");

            assertRowsDoNotOverlap(sheet);
            assertDialogProportion(sheet);
            write(surface, output.resolve(String.format("category-%02d.png", category)));
        }
    }

    /**
     * 滑条右侧常驻数值框（本项目需求）：点进去能编辑，回车/失焦提交，Esc 回滚，
     * 非法输入回退到当前值，越界值被夹到滑条范围。
     *
     * <p>拿真实的 {@code CURRENT_LINE_SCALE}（0.95..1.16，显示为 {@code 1.05×}）做对象，
     * 所以同时验证了「带 × 后缀的值能正确去掉后缀再解析回来」。</p>
     */
    @Test
    void sliderValueFieldEditsCommitsAndRollsBack() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/splayer-settings-probe/slider");
        Files.createDirectories(output);
        long[] nanos = {0L};
        SPlayerSettingsMotion.clock(() -> nanos[0]);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            int lyricCategory = -1;
            HudSettingsModel.Category[] categories = HudSettingsModel.categories();
            for (int i = 0; i < categories.length; i++) {
                for (HudSettingsModel.Group group : categories[i].groups) {
                    for (HudSettingsModel.Entry entry : group.entries) {
                        if (entry.setting == HudSetting.CURRENT_LINE_SCALE) lyricCategory = i;
                    }
                }
            }
            assertTrue(lyricCategory >= 0, "找不到 CURRENT_LINE_SCALE 所在的分类");
            selectCategory(sheet, lyricCategory);
            for (int ms = 0; ms <= 900; ms += 16) renderAt(canvas, sheet, nanos, ms);
            write(surface, output.resolve("slider-idle.png"));

            // 找到那张卡和它的滑条控件。
            Object sliderRow = null;
            for (Object child : (Iterable<?>) invoke(field(sheet, "body"), "getChildren")) {
                // 右栏里还有分区标题和间距，它们没有 entry 字段。
                if (!child.getClass().getSimpleName().equals("SettingRow")) continue;
                Object entry = field(child, "entry");
                if (entry != null && ((HudSettingsModel.Entry) entry).setting == HudSetting.CURRENT_LINE_SCALE) {
                    sliderRow = child;
                }
            }
            assertTrue(sliderRow != null, "右栏里没找到 CURRENT_LINE_SCALE 的卡片");
            Object slider = null;
            for (Object child : (Iterable<?>) invoke(sliderRow, "getChildren")) {
                if (child.getClass().getSimpleName().equals("SliderControl")) slider = child;
            }
            assertTrue(slider != null, "卡片里没有 SliderControl");

            // CURRENT_LINE_SCALE 存的是 0.95..1.16，但显示为 95%..116%：正好验证「显示值 ↔ 存储值」的换算。
            HudSetting setting = HudSetting.CURRENT_LINE_SCALE;
            float original = setting.getValue();
            TextFieldWidget valueField = (TextFieldWidget) field(slider, "field");
            try {
                // ── 点数值框右半侧 → 进入编辑，输入框里是用户看到的那个数（不带 %）──
                double w = (Double) invoke(slider, "getWidth");
                assertTrue((Boolean) invoke(slider, "onMouseClicked", double.class, double.class, int.class,
                        w - 4.0, 4.0, 0), "点数值框应被本控件消费");
                assertTrue((Boolean) field(slider, "editing"), "点数值框后应进入编辑态");
                assertTrue(valueField.isFocused(), "进入编辑态时输入框应聚焦");
                String draft = valueField.getText();
                assertTrue(draft.matches("[0-9.]+"), "编辑框里应是纯数字，实际「" + draft + "」");
                float draftValue = Float.parseFloat(draft);
                assertEquals(original * 100f, draftValue, .51f, "编辑框应是显示值（原值 ×100 取整），与旁边的 % 一致");

                // ── 非法输入 → 不改动 ──
                valueField.setText("abc");
                invoke(slider, "commitEdit");
                assertFalse((Boolean) field(slider, "editing"), "提交后应退出编辑态");
                assertEquals(original, setting.getValue(), 1e-5f, "非法输入不应改动值");

                // ── 合法输入（显示值 108 → 存 1.08）→ 写入 ──
                invoke(slider, "onMouseClicked", double.class, double.class, int.class, w - 4.0, 4.0, 0);
                valueField.setText("108");
                invoke(slider, "commitEdit");
                assertEquals(1.08f, setting.getValue(), 1e-5f, "合法输入应按显示值 ÷100 写入");

                // ── 越界输入 → 夹到范围上限（1.16 = 116%）──
                invoke(slider, "onMouseClicked", double.class, double.class, int.class, w - 4.0, 4.0, 0);
                valueField.setText("900");
                invoke(slider, "commitEdit");
                assertEquals(setting.getMax(), setting.getValue(), 1e-5f, "越界值应被夹到上限");

                // ── Esc 回滚：进入编辑、改成别的数、取消 → 值不变 ──
                float before = setting.getValue();
                invoke(slider, "onMouseClicked", double.class, double.class, int.class, w - 4.0, 4.0, 0);
                valueField.setText("97");
                invoke(slider, "cancelEdit");
                assertFalse((Boolean) field(slider, "editing"), "取消后应退出编辑态");
                assertEquals(before, setting.getValue(), 1e-5f, "Esc 取消不应改动值");

                // ── 带 % 的输入也接受（用户可能顺手把 % 一起敲进去）──
                invoke(slider, "onMouseClicked", double.class, double.class, int.class, w - 4.0, 4.0, 0);
                valueField.setText("102%");
                invoke(slider, "commitEdit");
                assertEquals(1.02f, setting.getValue(), 1e-5f, "带 % 的输入应能解析并换算");

                renderAt(canvas, sheet, nanos, 1_000);
                write(surface, output.resolve("slider-after-edit.png"));
            } finally {
                setting.setValue(original);
            }
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    /**
     * 数值框在「没人碰它」的时候也要像个数值框：框里显示着当前的值，而且从弹层的真实点击入口
     * （{@code onMouseClickReceived}）点下去能进入编辑。
     *
     * <p>为什么单独钉这个：上面的用例直接调 {@code slider.onMouseClicked}，绕过了控件树的派发，
     * 于是「点击根本到不了滑块」「平时框里是空的」这两种坏法它都发现不了 —— 而这两样恰恰都出过。
     * 这里一律走弹层入口，坐标取控件渲染后的真实位置。</p>
     *
     * <p>离屏环境里鼠标并没有真的按着，所以「按下期间会不会被输入框自己的失焦逻辑打断」这一段
     * 不在它的验证范围内；那一条由 SPlayerSettingsSheetStaticTest 的焦点守卫负责。</p>
     */
    @Test
    void sliderValueFieldShowsItsValueAndOpensEditingThroughTheRealClickPath() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        long[] nanos = {0L};
        SPlayerSettingsMotion.clock(() -> nanos[0]);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            // 常规设置页的第一节就是两条滑条（界面淡入淡出速度 / 界面切换动画速度）。
            selectCategory(sheet, 0);
            for (int ms = 0; ms <= 900; ms += 16) renderAt(canvas, sheet, nanos, ms);

            Object slider = null;
            HudSetting setting = null;
            for (Object row : (Iterable<?>) invoke(field(sheet, "body"), "getChildren")) {
                if (!row.getClass().getSimpleName().equals("SettingRow")) continue;
                HudSettingsModel.Entry entry = (HudSettingsModel.Entry) field(row, "entry");
                if (entry == null || entry.kind != HudSettingsModel.Kind.SLIDER || !entry.isVisible()) continue;
                for (Object child : (Iterable<?>) invoke(row, "getChildren")) {
                    if (child.getClass().getSimpleName().equals("SliderControl")) {
                        slider = child;
                        setting = entry.setting;
                    }
                }
                if (slider != null) break;
            }
            assertNotNull(slider, "常规设置页里没找到滑条");
            assertFalse((Boolean) invoke(slider, "isHidden"), "滑条控件不应是隐藏的");

            // ── 平时：框里显示带后缀的当前值（不是空的）──
            TextFieldWidget valueField = (TextFieldWidget) field(slider, "field");
            String shown = valueField.getText();
            assertEquals(HudSettingsModel.formatValue(setting, setting.getValue()), shown,
                    "没进入编辑时，数值框里应显示当前的值");
            assertFalse((Boolean) invoke(valueField, "isHidden"), "数值框平时也要显示");
            assertFalse((Boolean) field(slider, "editing"), "还没点，不该是编辑态");

            // ── 从弹层的真实入口点数值框：按真实的时序走 —— 按下、派发点击、按住期间渲染几帧、松开 ──
            // 「按住期间渲染」这一步不能省：输入框自己的失焦逻辑、拖动逻辑都是在渲染时看鼠标状态的，
            // 只派发点击不渲染的话，那些路径根本不会跑。26.3 的 Mouse 读的是一块可投喂的位图，不查硬件。
            double x = (Double) invoke(valueField, "getX") + (Double) invoke(valueField, "getWidth") * .5;
            double y = (Double) invoke(valueField, "getY") + (Double) invoke(valueField, "getHeight") * .5;
            // 先把鼠标挪过去渲染一帧：悬停状态是上一帧算出来的，真实使用时也是如此。
            sheet.renderWidget(x, y, 0);
            try {
                Mouse.setButtonPressed(0, true);
                sheet.onMouseClickReceived(x, y, 0);
                assertTrue((Boolean) field(slider, "editing"),
                        "从弹层入口点数值框应进入编辑态（滑条位置 [" + invoke(slider, "getX") + ", "
                                + (Double) invoke(slider, "getX") + (Double) invoke(slider, "getWidth") + "]，点在 x=" + x + "）");
                // 鼠标还按着：这一帧是「点进去之后」的第一帧，也是最容易被打断的一帧。
                for (int frame = 0; frame < 5; frame++) {
                    nanos[0] += 16_000_000L;
                    sheet.renderWidget(x, y, 0);
                }
                assertTrue(valueField.isFocused(), "鼠标还按着的那几帧里，输入框不应失去焦点");
                assertTrue((Boolean) field(slider, "editing"), "鼠标还按着的那几帧里，不应退出编辑态");
            } finally {
                Mouse.setButtonPressed(0, false);
            }
            // 松开后再渲染：退出了编辑、或者被拖动了滑条，都是坏的。
            for (int frame = 0; frame < 5; frame++) {
                nanos[0] += 16_000_000L;
                sheet.renderWidget(x, y, 0);
            }
            assertTrue((Boolean) field(slider, "editing"), "松开鼠标后应仍在编辑态");
            assertTrue(valueField.isFocused(), "进入编辑态时输入框应聚焦");
            assertFalse((Boolean) field(slider, "dragging"), "点的是数值框，不是轨道：滑条不应进入拖动");
            assertEquals(trimUnit(HudSettingsModel.formatValue(setting, setting.getValue())), valueField.getText(),
                    "进入编辑时框里应是去掉后缀的数值");
            assertSame(slider, field(sheet, "editingSlider"), "弹层应登记正在编辑的滑条");

            // ── 点到卡片外面（右栏第一张卡片上方的空白：分区标题以下、卡片以上没有可点的东西）
            // = 点到框外，提交并退出编辑 ──
            float before = setting.getValue();
            valueField.setText(trimUnit(HudSettingsModel.formatValue(setting, setting.getValue())));
            double unit = (Double) field(sheet, "unit");
            double dialogX = (Double) invoke(field(sheet, "dialog"), "getX");
            double dialogY = (Double) invoke(field(sheet, "dialog"), "getY");
            double outsideX = dialogX + unit * (SPlayerSettingsGeometry.SIDEBAR + SPlayerSettingsGeometry.CONTENT_X + 4);
            double outsideY = dialogY + unit * 6;
            sheet.renderWidget(outsideX, outsideY, 0);
            sheet.onMouseClickReceived(outsideX, outsideY, 0);
            assertFalse((Boolean) field(slider, "editing"), "点到别处应退出编辑态");
            assertNull(field(sheet, "editingSlider"), "退出后弹层不该再记着它");
            assertEquals(before, setting.getValue(), 1e-5f, "没改数值就点到别处，值不应变");

            // ── 点滑条轨道：拖动，而不是进入编辑 ──
            double trackX = (Double) invoke(slider, "getX") + (Double) invoke(slider, "getWidth") * .25;
            double midY = (Double) invoke(slider, "getY") + (Double) invoke(slider, "getHeight") * .5;
            sheet.renderWidget(trackX, midY, 0);
            try {
                sheet.onMouseClickReceived(trackX, midY, 0);
                assertFalse((Boolean) field(slider, "editing"), "点轨道不应进入编辑态");
                assertTrue((Boolean) field(slider, "dragging"), "点轨道应开始拖动滑条");
            } finally {
                // 轨道按下立即写入全局设置，同一 JVM 中的后续用例必须看到原值。
                setting.setValue(before);
            }
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    /** 把格式化值末尾的非数字后缀去掉（{@code 1.25×} → {@code 1.25}），与控件进编辑时填的内容同口径。 */
    private static String trimUnit(String formatted) {
        int end = formatted.length();
        while (end > 0 && !Character.isDigit(formatted.charAt(end - 1)) && formatted.charAt(end - 1) != '.') end--;
        return formatted.substring(0, end);
    }

    /**
     * 取色器按 SColor 的弹层重做：SV 饱和度/明度面板 + 色相条 + 可输入的 HEX 框。
     * 验证拖 SV 改饱和度与明度、拖色相条改色相、HEX 合法输入写入、非法输入回退、Esc 取消。
     */
    @Test
    void colorEditorHasSvPanelHueBarAndHexField() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/splayer-settings-probe/color");
        Files.createDirectories(output);
        long[] nanos = {0L};
        SPlayerSettingsMotion.clock(() -> nanos[0]);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            int colorCategory = -1;
            HudSettingsModel.Entry colorEntry = null;
            HudSettingsModel.Category[] categories = HudSettingsModel.categories();
            for (int i = 0; i < categories.length && colorEntry == null; i++) {
                for (HudSettingsModel.Group group : categories[i].groups) {
                    for (HudSettingsModel.Entry entry : group.entries) {
                        // CURRENT / NORMAL 的颜色挂在歌词控件上，离屏时 lyrics() 为 null，读写都会被兜底灰拦住。
                        // 只挑直写 HudConfig 的目标，探针里才能真正验证写入。
                        if (entry.kind == HudSettingsModel.Kind.COLOR && entry.isVisible()
                                && entry.colorTarget.name().startsWith("WORLD_LYRICS")) {
                            colorCategory = i;
                            colorEntry = entry;
                            break;
                        }
                    }
                }
            }
            assertTrue(colorEntry != null, "找不到可见的 COLOR 条目");
            // 3D 歌词的取色条目在「3D 歌词」关着时是锁死的（点不开）。HudConfig 的默认值是关，
            // 所以探针要自己把它打开，否则「点色块应打开取色弹层」永远不成立。测完还原，不动用户配置。
            boolean originalWorldLyrics = com.muoniumplayer.core.settings.HudConfig.worldLyricsEnabled;
            com.muoniumplayer.core.settings.HudConfig.worldLyricsEnabled = true;
            // Entry.getColor() 先查 lyrics() 再看目标：离屏时歌词控件为 null，读出来永远是兜底灰 9AA6B8。
            // 所以断言直接读真正的存储位置 HudConfig.worldLyricsGlowColorRgb。
            int original = com.muoniumplayer.core.settings.HudConfig.worldLyricsGlowColorRgb;
            java.util.function.IntSupplier stored = () -> com.muoniumplayer.core.settings.HudConfig.worldLyricsGlowColorRgb & 0xFFFFFF;
            selectCategory(sheet, colorCategory);
            for (int ms = 0; ms <= 900; ms += 16) renderAt(canvas, sheet, nanos, ms);

            // 找到 ColorControl 并点开弹层。
            Object colorControl = null;
            for (Object child : (Iterable<?>) invoke(field(sheet, "body"), "getChildren")) {
                if (!child.getClass().getSimpleName().equals("SettingRow")) continue;
                if (field(child, "entry") != colorEntry) continue;
                for (Object c : (Iterable<?>) invoke(child, "getChildren")) {
                    if (c.getClass().getSimpleName().equals("ColorControl")) colorControl = c;
                }
            }
            assertTrue(colorControl != null, "卡片里没有 ColorControl");
            invoke(colorControl, "onMouseClicked", double.class, double.class, int.class, 4.0, 4.0, 0);
            assertTrue(field(sheet, "editingColor") == colorEntry, "点色块应打开取色弹层");
            renderAt(canvas, sheet, nanos, 916);
            Object layoutObj = field(sheet, "colorLayout");
            assertTrue(layoutObj != null, "弹层打开后应有几何缓存");
            Object dialogObj = field(sheet, "dialog");
            System.out.printf("[SPlayer settings probe] color layout: x=%.1f y=%.1f w=%.1f h=%.1f sv=(%.1f,%.1f,%.1f) hue=(%.1f,%.1f,%.1f,%.1f) hex=(%.1f,%.1f,%.1f,%.1f) | dialog x=%.1f y=%.1f w=%.1f h=%.1f alpha=%.2f%n",
                    (Double) field(layoutObj, "x"), (Double) field(layoutObj, "y"),
                    (Double) field(layoutObj, "w"), (Double) field(layoutObj, "h"),
                    (Double) field(layoutObj, "svX"), (Double) field(layoutObj, "svY"), (Double) field(layoutObj, "svSize"),
                    (Double) field(layoutObj, "hueX"), (Double) field(layoutObj, "hueY"),
                    (Double) field(layoutObj, "hueW"), (Double) field(layoutObj, "hueH"),
                    (Double) field(layoutObj, "hexX"), (Double) field(layoutObj, "hexY"),
                    (Double) field(layoutObj, "hexW"), (Double) field(layoutObj, "hexH"),
                    (Double) invoke(dialogObj, "getX"), (Double) invoke(dialogObj, "getY"),
                    (Double) invoke(dialogObj, "getWidth"), (Double) invoke(dialogObj, "getHeight"),
                    (Float) invoke(dialogObj, "getAlpha"));
            write(surface, output.resolve("color-open.png"));

            double svX = (Double) field(layoutObj, "svX"), svY = (Double) field(layoutObj, "svY");
            double svSize = (Double) field(layoutObj, "svSize");
            double hueX = (Double) field(layoutObj, "hueX"), hueY = (Double) field(layoutObj, "hueY");
            double hueW = (Double) field(layoutObj, "hueW"), hueH = (Double) field(layoutObj, "hueH");

            try {
                // ── 按在 SV 面板右上角（饱和度 1、明度 1）→ 得到色相的纯色 ──
                assertTrue((Boolean) invoke(sheet, "handleColorClick", double.class, double.class, boolean.class,
                        svX + svSize - 1, svY + 1, true), "SV 面板应消费点击");
                assertEquals(0, (Integer) field(sheet, "colorDragChannel"), "应记为正在拖 SV 面板");
                System.out.printf("[SPlayer settings probe] after SV click: S=%.3f V=%.3f H=%.3f rgb=%06X (clicked %.1f,%.1f ; sv=%.1f,%.1f,%.1f)%n",
                        (Float) field(sheet, "colorSaturation"), (Float) field(sheet, "colorBrightness"),
                        (Float) field(sheet, "colorHue"), colorEntry.getColor().getRGB() & 0xFFFFFF,
                        svX + svSize - 1, svY + 1, svX, svY, svSize);
                Object editing = field(sheet, "editingColor");
                System.out.printf("[SPlayer settings probe] editing=%s target=%s sameEntry=%s HudConfig.worldLyricsColorRgb=%06X%n",
                        editing == null ? "null" : editing.getClass().getSimpleName(),
                        editing == null ? "-" : String.valueOf(((HudSettingsModel.Entry) editing).colorTarget),
                        editing == colorEntry, com.muoniumplayer.core.settings.HudConfig.worldLyricsColorRgb);
                java.awt.Color pure = new java.awt.Color(stored.getAsInt());
                float[] pureHsb = java.awt.Color.RGBtoHSB(pure.getRed(), pure.getGreen(), pure.getBlue(), null);
                assertEquals(1f, pureHsb[1], .02f, "SV 右上角的饱和度应为 1");
                assertEquals(1f, pureHsb[2], .02f, "SV 右上角的明度应为 1");

                // ── 拖到左下角 → 黑 ──
                invoke(sheet, "applyColorFromMouse", double.class, double.class, svX, svY + svSize);
                int dark = stored.getAsInt();
                assertTrue((dark >> 16 & 0xFF) <= 2 && (dark >> 8 & 0xFF) <= 2 && (dark & 0xFF) <= 2,
                        "SV 左下角应为黑，实际 " + String.format("%06X", dark));

                // ── 拖色相条到约 1/3 处（绿）→ 色相 ≈ 120°，明度恢复 ──
                assertTrue((Boolean) invoke(sheet, "handleColorClick", double.class, double.class, boolean.class,
                        hueX + hueW / 3, hueY + hueH * .5, true), "色相条应消费点击");
                assertEquals(1, (Integer) field(sheet, "colorDragChannel"), "应记为正在拖色相条");
                invoke(sheet, "applyColorFromMouse", double.class, double.class,
                        hueX + hueW / 3, hueY + hueH * .5);
                float hue = (Float) field(sheet, "colorHue");
                assertEquals(1f / 3, hue, .02, "色相应落在 1/3 处");

                // ── HEX：合法输入写入 ──
                double hexX = (Double) field(layoutObj, "hexX"), hexY = (Double) field(layoutObj, "hexY");
                double hexW = (Double) field(layoutObj, "hexW"), hexH = (Double) field(layoutObj, "hexH");
                assertTrue((Boolean) invoke(sheet, "handleColorClick", double.class, double.class, boolean.class,
                        hexX + hexW * .5, hexY + hexH * .5, true), "HEX 框应消费点击");
                assertTrue((Boolean) field(sheet, "hexEditing"), "点 HEX 框应进入编辑");
                TextFieldWidget hexField = (TextFieldWidget) field(sheet, "hexField");
                hexField.setText("#3366CC");
                invoke(sheet, "commitHex");
                assertEquals(0x3366CC, stored.getAsInt(), "合法 HEX 应写入");
                assertFalse((Boolean) field(sheet, "hexEditing"), "提交后应退出编辑");

                // ── HEX：非法输入不改动 ──
                assertTrue((Boolean) invoke(sheet, "handleColorClick", double.class, double.class, boolean.class,
                        hexX + hexW * .5, hexY + hexH * .5, true), "HEX 框应再次消费点击");
                hexField.setText("zzzzzz");
                invoke(sheet, "commitHex");
                assertEquals(0x3366CC, stored.getAsInt(), "非法 HEX 不应改动");

                // ── 点弹层外关闭 ──
                assertFalse((Boolean) invoke(sheet, "handleColorClick", double.class, double.class, boolean.class,
                        2.0, 2.0, true), "点弹层外不应被弹层消费");
                renderAt(canvas, sheet, nanos, 932);
                write(surface, output.resolve("color-after.png"));
            } finally {
                com.muoniumplayer.core.settings.HudConfig.worldLyricsGlowColorRgb = original;
                com.muoniumplayer.core.settings.HudConfig.worldLyricsEnabled = originalWorldLyrics;
            }
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    /**
     * 把「切页签」的过渡逐帧导出，供人眼对照原作：公式核对只能证明两条曲线相等，
     * 证明不了观感——闪一帧、行高先塌再撑、侧栏高亮不同步，这些都只在帧里看得见。
     *
     * <p>不做断言：这是给审查用的采样，不是守卫。真实缺陷由读图发现后再单独写断言。</p>
     */
    @Test
    void exportCategorySwitchFrames() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/splayer-settings-probe/switch");
        Files.createDirectories(output);
        long[] nanos = {0L};
        SPlayerSettingsMotion.clock(() -> nanos[0]);
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            // 对话框的入场按「帧间时间差」累加，单帧推不动：先用 16ms 步长跑满 600ms 让它完全落定，
            // 否则 before 帧是黑的、切换后的前几帧看起来像「整个窗口重新入场」——那是探针的假象。
            for (int ms = 0; ms <= 600; ms += 16) renderAt(canvas, sheet, nanos, ms);
            write(surface, output.resolve("before.png"));

            selectCategory(sheet, 1);
            renderAt(canvas, sheet, nanos, 616);
            long pageStart = (Long) field(sheet, "pageEnteredAt") / 1_000_000L;
            assertTrue(((Double) field(sheet, "presentation")) > .999,
                    "切换前对话框应已完全落定，presentation="
                            + field(sheet, "presentation"));
            for (int ms : new int[] {0, 16, 33, 50, 75, 100, 150, 200, 250, 300, 400, 500, 700}) {
                // 采样点之间也按 16ms 步长推进，保持和真实播放一致的帧节奏。
                for (long step = pageStart + 16; step < pageStart + ms; step += 16) {
                    renderAt(canvas, sheet, nanos, step);
                }
                renderAt(canvas, sheet, nanos, pageStart + ms);
                write(surface, output.resolve(String.format("after-%03dms.png", ms)));
            }
            System.out.println("[SPlayer settings probe] switch frames written to " + output.toAbsolutePath());
        } finally {
            SPlayerSettingsMotion.clock(null);
        }
    }

    /**
     * 对话框不该盖满播放器：SPlayer 在 1440 窗口里是 1024（71%）。折到播放器的逻辑坐标后，
     * 宽应落在宿主的 60%~75%、高不超过 85%。
     */
    private static void assertDialogProportion(SPlayerSettingsSheet sheet) throws Exception {
        Object dialog = field(sheet, "dialog");
        double width = (Double) invoke(dialog, "getWidth");
        double height = (Double) invoke(dialog, "getHeight");
        double widthRatio = width / WIDTH, heightRatio = height / HEIGHT;
        System.out.printf("[SPlayer settings probe] dialog %.0fx%.0f = %.1f%% x %.1f%% of host%n",
                width, height, widthRatio * 100, heightRatio * 100);
        assertTrue(widthRatio >= .60 && widthRatio <= .75,
                "对话框宽度应占宿主 60%~75%，实际 " + widthRatio);
        assertTrue(heightRatio <= .85, "对话框高度不应超过宿主的 85%，实际 " + heightRatio);
    }

    /** 不滚动时，右栏每一行的下沿不得越过下一行的上沿。 */
    private static void assertRowsDoNotOverlap(SPlayerSettingsSheet sheet) throws Exception {
        List<double[]> bounds = rowBounds(sheet);
        assertTrue(bounds.size() >= 2, "右栏应当有至少两行可比较，实际 " + bounds.size());
        StringBuilder dump = new StringBuilder();
        for (double[] b : bounds) {
            dump.append(String.format("[y=%.1f h=%.1f] ", b[1], b[3] - b[1]));
        }
        System.out.println("[SPlayer settings probe] rows: " + dump);
        for (int i = 1; i < bounds.size(); i++) {
            // 只比较视口内的行：滚动区会把视口外的子项挪到 OUTSIDE_VIEWPORT_Y。
            if (bounds.get(i)[1] < 0 || bounds.get(i - 1)[1] < 0) continue;
            assertTrue(bounds.get(i)[1] >= bounds.get(i - 1)[3] - .5,
                    "第 " + i + " 行与上一行重叠：上一行底 " + bounds.get(i - 1)[3]
                            + "，本行顶 " + bounds.get(i)[1] + "；全部行：" + dump);
        }
        // 行也不能全是 0 高（那正是「叠在一起」的成因）。
        for (double[] b : bounds) {
            assertTrue(b[3] - b[1] > 4 || b[1] < 0, "有一行高度接近 0：" + b[3] + " - " + b[1]
                    + "；全部行：" + dump);
        }
    }

    /** 右栏滚动区里每个子项的屏幕矩形。 */
    private static List<double[]> rowBounds(SPlayerSettingsSheet sheet) throws Exception {
        Object body = field(sheet, "body");
        Object children = invoke(body, "getChildren");
        List<double[]> out = new ArrayList<>();
        for (Object child : (Iterable<?>) children) {
            double y = (Double) invoke(child, "getY");
            double h = (Double) invoke(child, "getHeight");
            // {x, y, w, bottom}：第 4 位存下沿，方便「上一行底 <= 本行顶」的比较。
            out.add(new double[] {
                    (Double) invoke(child, "getX"), y, (Double) invoke(child, "getWidth"), y + h});
        }
        return out;
    }

    private static void selectCategory(SPlayerSettingsSheet sheet, int index) throws Exception {
        Field active = SPlayerSettingsSheet.class.getDeclaredField("activeCategory");
        active.setAccessible(true);
        active.set(sheet, HudSettingsModel.categories()[index].title);
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = null;
        for (Class<?> type = target.getClass(); type != null && field == null; type = type.getSuperclass()) {
            try {
                field = type.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找：presentation 这类字段声明在 NcmSheet 上。
            }
        }
        assertTrue(field != null, "找不到字段：" + target.getClass().getSimpleName() + "." + name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static Object invoke(Object target, String name) throws Exception {
        // getMethod 只找 public，getDeclaredMethod 只查本类；这里沿继承链找（public 或私有），
        // 因为 getChildren()/getWidth() 声明在父类，而 commitEdit() 这类是本类的私有方法。
        Method method = null;
        for (Class<?> type = target.getClass(); type != null && method == null; type = type.getSuperclass()) {
            try {
                method = type.getDeclaredMethod(name);
            } catch (NoSuchMethodException ignored) {
                // 继续往父类找。
            }
        }
        assertTrue(method != null, "找不到方法：" + target.getClass().getSimpleName() + "." + name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    /**
     * 调一个带参方法：先给全部参数类型，再给全部实参，
     * 例如 {@code invoke(target, "onMouseClicked", double.class, double.class, int.class, 1.0, 2.0, 0)}。
     */
    private static Object invoke(Object target, String name, Object... args) throws Exception {
        if (args.length % 2 != 0) throw new IllegalArgumentException("need as many values as types");
        int count = args.length / 2;
        Class<?>[] types = new Class<?>[count];
        Object[] values = new Object[count];
        for (int i = 0; i < count; i++) {
            if (!(args[i] instanceof Class<?>)) throw new IllegalArgumentException("arg " + i + " must be a Class");
            types[i] = (Class<?>) args[i];
            values[i] = args[count + i];
        }
        Method method = null;
        for (Class<?> type = target.getClass(); type != null && method == null; type = type.getSuperclass()) {
            try {
                method = type.getDeclaredMethod(name, types);
            } catch (NoSuchMethodException ignored) {
                // 继续往父类找。
            }
        }
        assertTrue(method != null, "找不到方法：" + target.getClass().getSimpleName() + "." + name);
        method.setAccessible(true);
        return method.invoke(target, values);
    }

    private static void write(Surface surface, Path file) throws Exception {
        try (Image image = surface.makeImageSnapshot(); Data png = EncoderPNG.encode(image)) {
            // 阈值按画布面积走：动画采样里有一帧几乎全黑（进场起点），固定 4KB 会误报。
            int floor = Math.max(512, WIDTH * HEIGHT / 200);
            assertTrue(png != null && png.getBytes().length > floor, "PNG 输出为空");
            Files.write(file, png.getBytes());
        }
        System.out.println("[SPlayer settings probe] " + file.toAbsolutePath());
    }

    private static OpenAPI previousApi;
    private static boolean apiSeeded;

    /** 最小宿主：矩阵栈转给 Skija，其余能力这个探针用不到。 */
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

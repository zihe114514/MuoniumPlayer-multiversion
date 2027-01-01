package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.queue.PlayNextLedger;
import java.util.List;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.testsupport.ApiHost;
import com.muoniumplayer.testsupport.ProjectPaths;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.EncoderPNG;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SPlayer 播放栏两个浮层的离屏渲染探针：音量悬停浮层与播放列表弹层。
 *
 * <p>核对悬停锚点、菜单与队列几何并出图复查。宿主尺寸沿用设置弹层探针的那一档
 * （1920×1080、GUI scale 2）。</p>
 */
@RequiresSkijaNative
@EnabledOnOs(OS.WINDOWS)
class ControlsBarRenderProbeTest {

    private static final int WIDTH = 928;
    private static final int HEIGHT = 473;
    private static Field minecraftSingleton;
    private static Object previousMinecraft;
    private static OpenAPI previousApi;
    private static boolean apiSeeded;

    @BeforeAll
    static void seedHost() throws Exception {
        Unsafe unsafe = unsafe();
        for (Field field : Minecraft.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == Minecraft.class) {
                minecraftSingleton = field;
                break;
            }
        }
        assertNotNull(minecraftSingleton, "Minecraft singleton field was not found");
        previousMinecraft = unsafe.getObject(unsafe.staticFieldBase(minecraftSingleton),
                unsafe.staticFieldOffset(minecraftSingleton));
        Minecraft fake = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        Field font = Minecraft.class.getDeclaredField("font");
        unsafe.putObject(fake, unsafe.objectFieldOffset(font), unsafe.allocateInstance(font.getType()));
        unsafe.putObject(unsafe.staticFieldBase(minecraftSingleton),
                unsafe.staticFieldOffset(minecraftSingleton), fake);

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
        previousApi = OpenAPI.getInstance();
        apiSeeded = true;
        ApiHost.install(stub);
    }

    @AfterAll
    static void restoreHost() throws Exception {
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
    void rendersBarVolumePopoverAndQueuePopover() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        FontManager.loadFonts();

        Path output = ProjectPaths.versionRoot().resolve("build/controls-bar-probe");
        Files.createDirectories(output);

        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            ControlsBar bar = new ControlsBar();
            bar.onInit();
            // 播放栏贴在宿主底部，高 80 CSS 像素。
            double barHeight = com.muoniumplayer.core.screens.ncm.SPlayerStyle.px(80);
            bar.setBounds(0, HEIGHT - barHeight, WIDTH, barHeight);

            double[] mouseX = {-1e6}, mouseY = {-1e6};
            render(canvas, bar, 40, mouseX, mouseY);
            write(surface, output.resolve("bar.png"));

            // 底栏进度条和音量板绘制在按钮之后，提示的下沿须避开它们。
            Object face = field(bar, "face");
            Object tooltips = field(face, "tooltipLayer");
            var top = face.getClass().getDeclaredMethod("tooltipAnchorTop", AbstractWidget.class);
            top.setAccessible(true);
            mouseX[0] = WIDTH * .5;
            mouseY[0] = HEIGHT - barHeight * .5;
            render(canvas, bar, 2, mouseX, mouseY);
            Object transport = field(tooltips, "anchor");
            assertNotNull(transport);
            assertEquals(bar.getY(), (double) top.invoke(face, transport), 1e-6);

            // 音量键悬停：指针放到那颗键的中心，多走几帧等浮层展开。
            AbstractWidget<?> anchor = (AbstractWidget<?>) field(field(bar, "volumePopover"), "anchor");
            double anchorX = anchor.getX() + anchor.getWidth() * .5;
            double anchorY = anchor.getY() + anchor.getHeight() * .5;
            mouseX[0] = anchorX;
            mouseY[0] = anchorY;
            render(canvas, bar, 40, mouseX, mouseY);
            AbstractWidget<?> popover = (AbstractWidget<?>) field(bar, "volumePopover");
            assertSame(anchor, field(tooltips, "anchor"));
            assertEquals(popover.getY(), (double) top.invoke(face, anchor), 1e-6);
            assertTrue(popover.getY() < bar.getY());
            System.out.printf("[controls-bar probe] volume popover x=%.1f y=%.1f w=%.1f h=%.1f anchor=(%.1f, %.1f)%n",
                    popover.getX(), popover.getY(), popover.getWidth(), popover.getHeight(), anchorX, anchorY);
            write(surface, output.resolve("volume-open.png"));
            mouseY[0] = popover.getY() + popover.getHeight() * .5;
            render(canvas, bar, 2, mouseX, mouseY);
            assertNull(field(tooltips, "anchor"), "滑杆正在操作时不应继续遮住它的提示");

            mouseX[0] = mouseY[0] = -1e6;
            bar.reopenQualityMenu();
            render(canvas, bar, 32, mouseX, mouseY);
            AbstractWidget<?> page = (AbstractWidget<?>) field(bar, "qualityPage");
            assertTrue(page.isClickable() && !page.isHidden());
            boolean initial = (boolean) field(bar, "extendedQuality");
            write(surface, output.resolve(initial ? "quality-more.png" : "quality-common.png"));
            mouseX[0] = page.getX() + page.getWidth() * .5;
            mouseY[0] = page.getY() + page.getHeight() * .5;
            render(canvas, bar, 2, mouseX, mouseY);
            assertTrue(bar.consumeQualityMenuClick(mouseX[0], mouseY[0], 0));
            render(canvas, bar, 28, mouseX, mouseY);
            assertTrue(bar.isQualityMenuOpen() && initial != (boolean) field(bar, "extendedQuality"));
            write(surface, output.resolve(initial ? "quality-common.png" : "quality-more.png"));
        }

        // 播放列表弹层：与宿主同框，右缘贴「待播」键。
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            QueuePopover queue = new QueuePopover();
            queue.onInit();
            queue.setBounds(0, 0, WIDTH, HEIGHT);
            queue.setAnchorRight(WIDTH - com.muoniumplayer.core.screens.ncm.SPlayerStyle.px(12)
                    - com.muoniumplayer.core.screens.ncm.SPlayerStyle.px(40));
            queue.setOpen(true);
            double[] mouseX = {-1e6}, mouseY = {-1e6};
            render(canvas, queue, 40, mouseX, mouseY);
            AbstractWidget<?> surfaceWidget = (AbstractWidget<?>) field(queue, "surface");
            System.out.printf("[controls-bar probe] queue popover x=%.1f y=%.1f w=%.1f h=%.1f%n",
                    surfaceWidget.getX(), surfaceWidget.getY(), surfaceWidget.getWidth(), surfaceWidget.getHeight());
            write(surface, output.resolve("queue-open.png"));

            Field ledgerField = CloudMusic.class.getDeclaredField("playNextLedger");
            ledgerField.setAccessible(true);
            PlayNextLedger ledger = (PlayNextLedger) ledgerField.get(null);
            List<Music> previous = CloudMusic.playList;
            int previousIndex = CloudMusic.curIdx;
            List<Music> songs = new java.util.ArrayList<>();
            try {
                String[] titles = {"爱词", "我们俩", "月牙湾", "只对你有感觉 (Live)", "前前前世 (movie ver.)",
                        "Ivory Tower Deep (Remix) · Extended Live Version"};
                String[] artists = {"ZaZaZsu", "郭顶", "F.I.R.", "李佳薇, 马思惠, 张清", "RADWIMPS", "小聪"};
                for (int i = 0; i <= 29; i++) {
                    int j = (i + titles.length - 1) % titles.length;
                    Music song = new Music(titles[j], titles[j], "", 90000L + i, List.of(), List.of(),
                            null, 1000L, 0L, 0L, List.of());
                    song.setArtistsName(artists[j]);
                    songs.add(song);
                    if (i > 0) ledger.remember(song);
                }
                CloudMusic.playList = songs;
                CloudMusic.curIdx = 0;
                renderQueueFrames(output);
            } finally {
                CloudMusic.playList = previous;
                CloudMusic.curIdx = previousIndex;
                songs.forEach(ledger::forget);
            }
        }
    }

    private static void renderQueueFrames(Path output) throws Exception {
        var begin = SPlayerStyle.class.getDeclaredMethod("beginFrame", long.class);
        var end = SPlayerStyle.class.getDeclaredMethod("endFrame");
        begin.setAccessible(true);
        end.setAccessible(true);
        QueuePopover queue = new QueuePopover();
        queue.onInit();
        queue.setBounds(0, 0, 240, HEIGHT);
        queue.setAnchorRight(226);
        queue.setOpen(true);
        long start = System.nanoTime();
        try (Surface surface = Surface.makeRasterN32Premul(480, 680)) {
            Canvas canvas = surface.getCanvas();
            canvas.scale(2, 2);
            canvas.translate(0, 340 - HEIGHT);
            for (int frame = 0; frame <= 34; frame++) {
                begin.invoke(null, start + frame * 16_000_000L);
                try {
                    if (frame == 26) {
                        Object list = field(field(queue, "content"), "list");
                        for (String key : List.of("scrollTarget", "scrollActual")) {
                            Field offset = list.getClass().getDeclaredField(key);
                            offset.setAccessible(true);
                            offset.setDouble(list, 29 * PlayQueuePanel.SLOT_HEIGHT);
                        }
                    }
                    if (frame == 27) queue.setOpen(false);
                    render(canvas, queue, 1, new double[]{85}, new double[]{HEIGHT - 7 - 5.5 * PlayQueuePanel.SLOT_HEIGHT});
                    if (frame == 6 || frame == 26 || frame == 29 || frame == 31) write(surface, output.resolve("queue-frame-" + frame + ".png"));
                    if (frame == 25) {
                        org.junit.jupiter.api.Assertions.assertEquals(29, queue.getItemCount());
                        write(surface, output.resolve("queue-filled.png"));
                    }
                } finally {
                    end.invoke(null);
                }
            }
        }
    }

    private static void render(Canvas canvas, AbstractWidget<?> widget, int frames,
                               double[] mouseX, double[] mouseY) {
        assertTrue(SkijaGfx.renderTo(canvas, () -> {
            for (int frame = 0; frame < frames; frame++) {
                canvas.clear(0xFF101014);
                widget.renderWidget(mouseX[0], mouseY[0], 0);
            }
        }), "renderTo rejected the canvas");
    }

    private static void write(Surface surface, Path path) throws Exception {
        try (Data data = EncoderPNG.encode(surface.makeImageSnapshot());
             java.io.OutputStream out = Files.newOutputStream(path)) {
            out.write(data.getBytes());
        }
        System.out.println("[controls-bar probe] wrote " + path);
    }

    private static Object field(Object target, String name) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name + " on " + target.getClass());
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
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

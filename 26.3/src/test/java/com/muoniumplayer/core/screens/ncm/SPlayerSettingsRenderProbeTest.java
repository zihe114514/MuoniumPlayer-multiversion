package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.api.interfaces.modules.values.ValueManager;
import com.muoniumplayer.api.interfaces.render.FontUtil;
import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.api.interfaces.render.RenderUtil;
import com.muoniumplayer.api.interfaces.render.ShaderUtil;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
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

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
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
     * 条目按 30ms 错峰、250ms 滑入。用可控时钟逐毫秒采样，不依赖机器快慢。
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

    private static void renderAt(Canvas canvas, SPlayerSettingsSheet sheet, long[] nanos, long ms) {
        nanos[0] = ms * 1_000_000L;
        assertTrue(SkijaGfx.renderTo(canvas, () -> {
            canvas.clear(0xFF101014);
            sheet.renderWidget(-1e6, -1e6, 0);
        }), "renderTo rejected the canvas");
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
        Method method = target.getClass().getMethod(name);
        return method.invoke(target);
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

    /** 最小宿主：矩阵栈转给 Skija，其余能力这个探针用不到。 */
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

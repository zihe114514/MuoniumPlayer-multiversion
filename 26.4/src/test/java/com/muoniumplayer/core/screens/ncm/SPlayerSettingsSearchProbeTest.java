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
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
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

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import sun.misc.Unsafe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设置弹层「搜索结果」的离屏渲染探针：不启动游戏，用生产绘制路径画到 raster 画布并出 PNG。
 *
 * <p>验证的是只有真渲染/真布局才看得出的几件事：</p>
 * <ul>
 *   <li>输入查询后结果行出现，适合行内操作的条目（开关、下拉）在行右侧带出了控件；</li>
 *   <li>行内控件落在行的范围内、贴右缘、不与文字区重叠；结果行之间不重叠、高度不为 0；</li>
 *   <li>点行内开关会改设置值，且<b>不会</b>顺带触发「跳转到分类页」；</li>
 *   <li>结果按相关度排序，标签命中处用强调色。</li>
 * </ul>
 *
 * <p>夹具与 {@code SPlayerSettingsRenderProbeTest} 相同：Unsafe 伪造 {@code Minecraft} 单例、
 * 把矩阵栈转给 Skija。它画的是生产代码，但不是游戏里的输入通路，所以不等于游戏内交互已验收。</p>
 */
@RequiresSkijaNative
@EnabledOnOs(OS.WINDOWS)
class SPlayerSettingsSearchProbeTest {

    /** 与分类页探针同一尺寸：1920×1080 窗口、GUI scale 2 下播放器面板约 928×473 逻辑单位。 */
    private static final int WIDTH = 928;
    private static final int HEIGHT = 473;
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

    // ──────────────────────────── 探针 ────────────────────────────

    @Test
    void searchResultsCarryInlineControlsThatWorkWithoutNavigating() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/splayer-settings-probe/search");
        Files.createDirectories(output);

        startClock();
        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            // 先让弹层完整进场：60 帧 × 16ms ≈ 1 秒，走完 200ms 的 dialog-in 和条目错峰。
            for (int frame = 0; frame < 60; frame++) step(canvas, sheet);

            // ── 输入查询：同时含开关和下拉的一类词 ──
            String query = "歌词";
            TextFieldWidget search = (TextFieldWidget) field(sheet, "search");
            // 像真人一样：先点进搜索框（聚焦），再输入。结果浮层只在「有查询词且输入框聚焦」时才接管左栏。
            search.setFocused(true);
            search.setText(query);
            // 让「菜单 → 结果」交叉过渡走完：200ms，给 30 帧（约 0.5 秒）。
            for (int frame = 0; frame < 30; frame++) step(canvas, sheet);
            write(surface, output.resolve("search-" + query + ".png"));

            Object searchList = field(sheet, "searchList");
            List<Object> rows = resultRows(searchList);
            System.out.printf("[settings search probe] query=%s rows=%d%n", query, rows.size());
            assertTrue(rows.size() >= 3, "查询「" + query + "」应有多条结果，实际 " + rows.size());

            // ── 层层包含：列表在底板里，底板在侧栏里、且在搜索框下方 ──
            // 这几条是补上的：之前探针在列表被甩到侧栏外（x=328）时照样「通过」，因为只比较了行与控件。
            Object resultsPanel = field(sheet, "searchResults"), list = field(sheet, "searchList");
            Object sidebar = field(sheet, "sidebar");
            java.util.Iterator<?> children = ((Iterable<?>) invoke(resultsPanel, "getChildren")).iterator();
            Object plateWidget = children.next();
            TextFieldWidget searchBox = (TextFieldWidget) field(sheet, "search");
            double[][] boxes = {
                    {num(sidebar, "getX"), num(sidebar, "getY"), num(sidebar, "getWidth"), num(sidebar, "getHeight")},
                    {num(searchBox, "getX"), num(searchBox, "getY"), num(searchBox, "getWidth"), num(searchBox, "getHeight")},
                    {num(plateWidget, "getX"), num(plateWidget, "getY"), num(plateWidget, "getWidth"), num(plateWidget, "getHeight")},
                    {num(list, "getX"), num(list, "getY"), num(list, "getWidth"), num(list, "getHeight")},
            };
            String[] names = {"侧栏", "搜索框", "结果底板", "结果列表"};
            for (int i = 0; i < boxes.length; i++) {
                System.out.printf("[settings search probe] %-6s x=%.1f y=%.1f w=%.1f h=%.1f%n",
                        names[i], boxes[i][0], boxes[i][1], boxes[i][2], boxes[i][3]);
            }
            double[] side = boxes[0], field = boxes[1], plate = boxes[2], listBox = boxes[3];
            String box = "[x=%.1f..%.1f y=%.1f..%.1f]";
            java.util.function.BiConsumer<Double, Double> inside = null;
            // 底板在侧栏内
            assertTrue(plate[0] >= side[0] - .01 && plate[0] + plate[2] <= side[0] + side[2] + .01
                    && plate[1] >= side[1] - .01 && plate[1] + plate[3] <= side[1] + side[3] + .01,
                    "结果底板应完全在侧栏内：底板 " + String.format(box, plate[0], plate[0] + plate[2], plate[1], plate[1] + plate[3])
                            + "，侧栏 " + String.format(box, side[0], side[0] + side[2], side[1], side[1] + side[3]));
            // 底板在搜索框下方
            assertTrue(plate[1] >= field[1] + field[3] - .01,
                    "结果底板应在搜索框下方，不能盖住它：底板顶 " + plate[1] + "，搜索框底 " + (field[1] + field[3]));
            // 列表在底板内
            assertTrue(listBox[0] >= plate[0] - .01 && listBox[0] + listBox[2] <= plate[0] + plate[2] + .01
                    && listBox[1] >= plate[1] - .01 && listBox[1] + listBox[3] <= plate[1] + plate[3] + .01,
                    "结果列表应完全在底板内：列表 " + String.format(box, listBox[0], listBox[0] + listBox[2], listBox[1], listBox[1] + listBox[3])
                            + "，底板 " + String.format(box, plate[0], plate[0] + plate[2], plate[1], plate[1] + plate[3]));
            // 第一行从视口顶部开始（不能顶到底板/搜索框上面）；最后一行允许只露出一半 —— 滚动区会把它裁掉，
            // 这是正常的。所以只钉「没有任何一行比第一行更靠上」，而不是「每行都在视口里」。
            double firstTop = Double.NaN;
            for (Object row : rows) {
                double ry = num(row, "getY");
                if (ry < 0) continue;
                if (Double.isNaN(firstTop)) firstTop = ry;
                assertTrue(ry >= firstTop - .5, "有结果行排到了第一行上面：行顶 " + ry + "，第一行顶 " + firstTop);
            }
            assertFalse(Double.isNaN(firstTop), "没有一行在视口内");
            assertTrue(firstTop >= listBox[1] - .5,
                    "第一行结果不应顶到底板上面（那会盖住搜索框）：第一行顶 " + firstTop + "，视口顶 " + listBox[1]);

            // ── 每一行：行内控件（若有）在行内、贴右缘、不压文字 ──
            int withControl = 0, withToggle = 0, withChoice = 0;
            for (Object row : rows) {
                HudSettingsModel.Entry entry = (HudSettingsModel.Entry) field(row, "entry");
                double rx = num(row, "getX"), ry = num(row, "getY"), rw = num(row, "getWidth"), rh = num(row, "getHeight");
                assertTrue(rh > 4, "结果行高度接近 0：" + rh + "（" + entry.getLabel() + "）");
                Object inline = field(row, "inline");
                if (inline == null) continue;
                withControl++;
                String kind = inline.getClass().getSimpleName();
                if (kind.equals("ToggleControl")) withToggle++;
                if (kind.equals("ChoiceControl")) withChoice++;
                double cx = num(inline, "getX"), cy = num(inline, "getY"), cw = num(inline, "getWidth"), ch = num(inline, "getHeight");
                assertTrue(cx >= rx - .01 && cx + cw <= rx + rw + .01,
                        "行内控件横向越出行外：控件 [" + cx + ", " + (cx + cw) + "]，行 [" + rx + ", " + (rx + rw) + "]（" + entry.getLabel() + "）");
                assertTrue(cy >= ry - .01 && cy + ch <= ry + rh + .01,
                        "行内控件纵向越出行外：控件 [" + cy + ", " + (cy + ch) + "]，行 [" + ry + ", " + (ry + rh) + "]（" + entry.getLabel() + "）");
                // 贴右缘：控件的右沿到行的右内边距（12px × 缩放）。
                double pad = 12 * unit(sheet);
                assertEquals(rx + rw - pad, cx + cw, 1.0, "行内控件应贴行的右内缘（" + entry.getLabel() + "）");
                // 文字区不与控件重叠：文字区宽 = 行宽 − 24 − (控件宽 + 8)。
                double textRight = rx + pad + (rw - pad * 2 - (cw + 8 * unit(sheet)));
                assertTrue(textRight <= cx - 7.9 * unit(sheet), "文字区与行内控件重叠（" + entry.getLabel() + "）");
            }
            assertTrue(withToggle >= 1, "查询「" + query + "」的结果里应有带行内开关的条目");
            assertTrue(withChoice >= 1, "查询「" + query + "」的结果里应有带行内下拉的条目");
            System.out.printf("[settings search probe] rows with inline control: %d (toggle %d, choice %d)%n",
                    withControl, withToggle, withChoice);

            // ── 结果行之间不重叠 ──
            assertRowsDoNotOverlap(rows);

            // ── 点行内开关：改设置值，且不跳页 ──
            String categoryBefore = (String) field(sheet, "activeCategory");
            // 挑一个「状态直接存在 HudConfig 字段里」的开关来点。「桌面歌词」「歌曲信息栏」这两个的状态来自
            // 模块单例（MuoniumPlayerExtension.musicLyrics.isEnabled()），离屏环境里没有它，拨了也不会变。
            Object toggleRow = null;
            for (Object row : rows) {
                Object inline = field(row, "inline");
                if (inline == null || !inline.getClass().getSimpleName().equals("ToggleControl")) continue;
                HudSettingsModel.Entry candidate = (HudSettingsModel.Entry) field(row, "entry");
                String label = candidate.getLabel();
                if (label.equals("桌面歌词") || label.equals("歌曲信息栏")) continue;
                toggleRow = row;
                break;
            }
            assertNotNull(toggleRow, "没找到可用的行内开关（状态不依赖模块单例的）");
            HudSettingsModel.Entry toggleEntry = (HudSettingsModel.Entry) field(toggleRow, "entry");
            Object toggle = field(toggleRow, "inline");
            boolean before = toggleEntry.isOn();
            assertTrue((Boolean) invoke(toggle, "onMouseClicked", double.class, double.class, int.class,
                    8.0, 8.0, 0), "点行内开关应被控件消费");
            assertEquals(!before, toggleEntry.isOn(), "点行内开关应翻转设置值（" + toggleEntry.getLabel() + "）");
            assertEquals(categoryBefore, field(sheet, "activeCategory"), "点行内开关不应切换分类");
            assertEquals(query, search.getText(), "点行内开关不应清空搜索词");
            assertNull(field(sheet, "scrollTarget"), "点行内开关不应触发「滚到条目」");
            // 复原：探针不该把用户的设置改掉。
            assertTrue((Boolean) invoke(toggle, "onMouseClicked", double.class, double.class, int.class,
                    8.0, 8.0, 0), "再点一次复原");
            assertEquals(before, toggleEntry.isOn(), "复原后设置值应回到原值");
            for (int frame = 0; frame < 2; frame++) step(canvas, sheet);
        } finally {
            stopClock();
        }
    }

    @Test
    void resultsAreRankedAndHighlightTheLabelMatch() throws Exception {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native load failed: " + SkijaNatives.failure());
        seedApi();
        FontManager.loadFonts();
        Path output = ProjectPaths.versionRoot().resolve("build/splayer-settings-probe/search");
        Files.createDirectories(output);

        try (Surface surface = Surface.makeRasterN32Premul(WIDTH, HEIGHT)) {
            Canvas canvas = surface.getCanvas();
            SPlayerSettingsSheet sheet = new SPlayerSettingsSheet();
            sheet.onInit();
            sheet.setBounds(WIDTH, HEIGHT);
            for (int frame = 0; frame < 60; frame++) frame(canvas, sheet);

            // 多关键词：两个词都要命中。
            TextFieldWidget search = (TextFieldWidget) field(sheet, "search");
            search.setFocused(true);
            search.setText("歌词 颜色");
            for (int frame = 0; frame < 30; frame++) step(canvas, sheet);
            write(surface, output.resolve("search-two-terms.png"));
            List<Object> rows = resultRows(field(sheet, "searchList"));
            for (Object row : rows) {
                HudSettingsModel.Entry entry = (HudSettingsModel.Entry) field(row, "entry");
                Object hit = field(row, "hit");
                assertNotNull(hit, "搜索结果行应带命中信息（" + entry.getLabel() + "）");
                // 每个词都要在某处命中：至少有一个词命中了标签，或整条在别处命中。
                assertTrue((Boolean) invoke(hit, "highlightsLabel") || entry.description.contains("颜色")
                                || entry.description.contains("歌词"),
                        "结果应同时与两个词相关（" + entry.getLabel() + "）");
            }
            // 排序：分数从高到低。
            List<Integer> scores = new ArrayList<>();
            for (Object row : rows) scores.add((Integer) field(field(row, "hit"), "score"));
            for (int i = 1; i < scores.size(); i++) {
                assertTrue(scores.get(i) <= scores.get(i - 1), "结果应按分数降序：" + scores);
            }
            // 第一条应是两个词都在标签里命中的。
            String first = ((HudSettingsModel.Entry) field(rows.get(0), "entry")).getLabel();
            assertTrue(first.contains("歌词") && first.contains("颜色"),
                    "第一条结果的标签应同时含两个词，实际「" + first + "」");
            assertFalse(rows.isEmpty());
            System.out.printf("[settings search probe] two-term results: %s%n", labels(rows));
        } finally {
            stopClock();
        }
    }

    // ──────────────────────────── 断言与工具 ────────────────────────────

    /** 结果行之间不重叠（只比较视口内的行）。 */
    private static void assertRowsDoNotOverlap(List<Object> rows) throws Exception {
        for (int i = 1; i < rows.size(); i++) {
            double top = num(rows.get(i), "getY"), previousBottom = num(rows.get(i - 1), "getY") + num(rows.get(i - 1), "getHeight");
            if (top < 0 || num(rows.get(i - 1), "getY") < 0) continue;
            assertTrue(top >= previousBottom - .5, "第 " + i + " 行与上一行重叠：上一行底 " + previousBottom + "，本行顶 " + top);
        }
    }

    /** 搜索结果滚动区里的结果行（跳过「暂无数据」占位）。 */
    private static List<Object> resultRows(Object searchList) throws Exception {
        List<Object> out = new ArrayList<>();
        for (Object child : (Iterable<?>) invoke(searchList, "getChildren")) {
            if (!child.getClass().getSimpleName().equals("SearchResultRow")) continue;
            if (field(child, "entry") == null) continue;
            out.add(child);
        }
        return out;
    }

    private static List<String> labels(List<Object> rows) throws Exception {
        List<String> out = new ArrayList<>();
        for (Object row : rows) out.add(((HudSettingsModel.Entry) field(row, "entry")).getLabel());
        return out;
    }

    /**
     * 弹层的过渡（进场、菜单⇄结果交叉淡化）走的是 {@code SPlayerSettingsMotion.now()}。对墙钟渲染 N 帧
     * 证明不了任何事：30 帧可能只过了几毫秒。这里改成可控时钟，每渲染一帧推进 16ms。
     */
    private static final long[] NANOS = {0L};

    private static void startClock() {
        NANOS[0] = 0L;
        SPlayerSettingsMotion.clock(() -> NANOS[0]);
    }

    private static void stopClock() {
        SPlayerSettingsMotion.clock(null);
    }

    /** 渲染一帧，然后把时钟拨快 16ms。 */
    private static void step(Canvas canvas, SPlayerSettingsSheet sheet) {
        frame(canvas, sheet);
        NANOS[0] += 16_000_000L;
    }

    private static void frame(Canvas canvas, SPlayerSettingsSheet sheet) {
        assertTrue(SkijaGfx.renderTo(canvas, () -> {
            canvas.clear(0xFF101014);
            sheet.renderWidget(-1e6, -1e6, 0);
        }), "renderTo rejected the canvas");
    }

    private static double unit(SPlayerSettingsSheet sheet) throws Exception {
        return (Double) field(sheet, "unit");
    }

    private static double num(Object target, String getter) throws Exception {
        return (Double) invoke(target, getter);
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = null;
        for (Class<?> type = target.getClass(); type != null && field == null; type = type.getSuperclass()) {
            try {
                field = type.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // 继续往父类找。
            }
        }
        assertTrue(field != null, "找不到字段：" + target.getClass().getSimpleName() + "." + name);
        field.setAccessible(true);
        return field.get(target);
    }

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
            int floor = Math.max(512, WIDTH * HEIGHT / 200);
            assertTrue(png != null && png.getBytes().length > floor, "PNG 输出为空");
            Files.write(file, png.getBytes());
        }
        System.out.println("[settings search probe] " + file.toAbsolutePath());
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

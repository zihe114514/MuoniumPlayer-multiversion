package com.muoniumplayer;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 1.21.8 版本工程的结构性不变量。纯文本扫描，不需要 GL、不需要启动客户端。
 *
 * <p>钉的都是「改回去也照样编译通过、但运行期才出问题」的地方：
 * <ol>
 *   <li>版本声明四处一致（minecraft / fabric-api / Java 21）
 *       —— 只改一半会得到「能编译但装不上」；</li>
 *   <li>共享源码里不许出现任何加载器 API —— 一旦出现，另一个加载器就编不过，
 *       多加载器结构立刻退化成两份代码；</li>
 *   <li>映射统一在 Mojang 官方名（mojmap）：Fabric 侧必须显式
 *       {@code loom.officialMojangMappings()}，且 gradle.properties 里不许再出现 yarn；</li>
 *   <li>1.21.8 的形状不许被「顺手升格」成 1.21.9/1.21.10 写法（编译期就炸，运行期更炸）；</li>
 *   <li>access widener 保持无条目；</li>
 *   <li>SkijaHost 依赖的渲染入口不许被「顺手降级」掉。</li>
 * </ol>
 *
 * <p>1.21.8 在代际上比 1.21.10 早一格，两边形状都<b>不能互相照抄</b>：
 * <ul>
 *   <li>输入还是散装形参（{@code keyPressed(int,int,int)}、{@code charTyped(char,int)}、
 *       {@code mouseClicked(double,double,int)}），{@code net.minecraft.client.input} 包在 1.21.8
 *       根本不存在（1.21.9 才有 {@code KeyEvent} 等记录）；</li>
 *   <li>鼠标/键盘回调还是 GLFW 原始形状（{@code onPress(JIII)V} / {@code keyPress(JIIII)V}），
 *       1.21.9 才有 {@code onButton(JL…MouseButtonInfo;I)V}；窗口句柄是
 *       {@code Window#getWindow()}，1.21.9 才改名 {@code handle()}；</li>
 *   <li>实体渲染是「extract 内联 + 落笔」单段式：状态生成在
 *       {@code EntityRenderer#createRenderState(Entity,float)} 里，
 *       {@code EntityRenderDispatcher} 没有 {@code extractEntity}、
 *       也没有 {@code CameraRenderState}/{@code SubmitNodeCollector}（都是 1.21.9 以后才拆出来的）；</li>
 *   <li>{@code LevelRenderer#renderLevel} 只有两个 {@code Matrix4f}（视锥 + 投影），
 *       第三个是 1.21.9 才加的；</li>
 *   <li>按键分类还是字符串（{@code KeyMapping(String,int,String)}），
 *       {@code KeyMapping.Category} 记录是 1.21.9 才进来的，分类标题键是复数
 *       {@code key.categories.muonium}。</li>
 * </ul>
 */
class Port1218StaticTest {

    private static final Path ROOT = ProjectPaths.versionRoot();
    private static final Path FABRIC_RESOURCES =
            ProjectPaths.fabric().resolve(Paths.get("src", "main", "resources"));
    private static final Path MIXIN_DIR = Paths.get("com", "muoniumplayer", "mixin");
    private static final Path GUI_SCREEN =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "compat", "mc", "GuiScreen.java"));
    private static final Path GUI_TEXT_FIELD =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "compat", "mc", "GuiTextField.java"));
    private static final Path CLIENT =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "MuoniumPlayerClient.java"));
    private static final Path LWJGL_DISPLAY =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "compat", "lwjgl2", "Display.java"));
    private static final Path LWJGL_KEYBOARD =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "compat", "lwjgl2", "Keyboard.java"));
    private static final Path UPDATE_NOTICE =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "core", "screens", "GuiUpdateNotice.java"));
    private static final Path SKIJA_HOST =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "render", "skija", "SkijaHost.java"));
    private static final Path ATLAS_BRIDGE =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "compat", "mc", "LyricGlyphAtlasBridge.java"));

    @Test
    @DisplayName("版本声明一致：1.21.8 / fabric-api +1.21.8 / Java 21")
    void 版本声明一致() throws IOException {
        String props = read(ROOT.resolve("gradle.properties"));
        assertTrue(props.contains("minecraft_version=1.21.8"), "gradle.properties 的 minecraft_version 不是 1.21.8");
        assertTrue(props.contains("+1.21.8"), "fabric_version 必须是 <ver>+1.21.8");

        for (String loader : List.of("fabric")) {
            assertTrue(read(ROOT.resolve(loader).resolve("build.gradle")).contains("def targetJavaVersion = 21"),
                    loader + " 侧的目标运行时必须是 Java 21");
        }
        assertTrue(read(FABRIC_RESOURCES.resolve("fabric.mod.json")).contains("\">=21\""),
                "fabric.mod.json 的 java 依赖必须是 >=21");
        // fabric.mod.json 是模板：minecraft 版本写的是占位符，由 processResources 用
        // gradle.properties 的 minecraft_version 实例化（上面已钉住它是 1.21.8）。
        assertTrue(read(FABRIC_RESOURCES.resolve("fabric.mod.json")).contains("\"minecraft\": \"${minecraft_version}\""),
                "fabric.mod.json 的 minecraft 依赖必须引用 ${minecraft_version}，不许写死别的版本");
        assertTrue(read(FABRIC_RESOURCES.resolve("muonium.mixins.json")).contains("JAVA_21"),
                "mixin compatibilityLevel 必须是 JAVA_21");

        // 客户端的版本常量同时喂给更新检查与公告分桶，和 gradle.properties 不一致会
        // 去查一条不存在的 channel（症状：更新提示永远说「已是最新」或者报 404）。
        assertTrue(stripComments(read(CLIENT)).contains("MC_VERSION = \"1.21.8\""),
                "MuoniumPlayerClient.MC_VERSION 必须与工程版本一致（1.21.8）");
    }

    @Test
    @DisplayName("共享源码里没有任何加载器 API")
    void 共享源码与加载器无关() throws IOException {
        Stream<Path> files = ProjectPaths.allSourceFiles().stream();
        List<Path> offenders = files
                .filter(ProjectPaths::isSourceFile)
                .filter(Port1218StaticTest::mentionsLoaderApi)
                .toList();
        assertTrue(offenders.isEmpty(),
                "共享源码引用了加载器 API，另一个加载器会编不过：" + offenders);
    }

    @Test
    @DisplayName("Fabric 外壳在，且 modId 一致")
    void 加载器外壳齐全() throws IOException {
        String fabricMeta = read(FABRIC_RESOURCES.resolve("fabric.mod.json"));
        assertTrue(fabricMeta.contains("\"id\": \"muonium\""), "fabric.mod.json 的 modId 必须是 muonium");
        assertTrue(fabricMeta.contains("com.muoniumplayer.MuoniumPlayerMod"),
                "fabric.mod.json 的 client entrypoint 必须指向 Fabric 外壳类");
        assertTrue(Files.exists(ProjectPaths.fabric().resolve(Paths.get(
                        "src", "main", "java", "com", "muoniumplayer", "MuoniumPlayerMod.java"))),
                "Fabric 入口类不存在");

        // 本工作树只出 Fabric 产物：settings.gradle 不许再把 neoforge 拉进构建
        //（1.21.8 线没有上游 NeoForge 构建，且 maven.neoforged.net 在本机不可达）。
        String settings = stripComments(read(ROOT.resolve("settings.gradle")));
        assertFalse(settings.contains("include 'neoforge'"),
                "1.21.8 工作树是 Fabric-only，settings.gradle 不该 include neoforge");
    }

    @Test
    @DisplayName("映射统一在 Mojang 官方名，yarn 不再参与构建")
    void 映射统一mojmap() throws IOException {
        assertTrue(read(ProjectPaths.fabric().resolve("build.gradle")).contains("loom.officialMojangMappings()"),
                "Fabric 侧必须显式用官方名映射，否则共享源码在另一加载器侧编不过");
        assertFalse(read(ROOT.resolve("gradle.properties")).contains("yarn_mappings="),
                "gradle.properties 里不该再有 yarn_mappings（已统一 mojmap）");
        assertFalse(read(ProjectPaths.fabric().resolve("build.gradle")).contains("net.fabricmc:yarn"),
                "fabric/build.gradle 里不该再依赖 yarn");
    }

    @Test
    @DisplayName("1.21.8 的输入形状不许被顺手升格成 1.21.9/1.21.10 的记录类型")
    void 输入形状保持1218() throws IOException {
        String guiScreen = stripComments(read(GUI_SCREEN));
        // 1.21.8 的 Screen 还是散装形参（javap 核对）：
        //   keyPressed(int,int,int) / charTyped(char,int) /
        //   mouseClicked(double,double,int) / mouseReleased(double,double,int)
        assertTrue(guiScreen.contains("public boolean keyPressed(int keyCode, int scanCode, int modifiers)"),
                "1.21.8 的 Screen#keyPressed 是 (int,int,int)，不是 KeyEvent 记录");
        assertTrue(guiScreen.contains("public boolean charTyped(char typedChar, int modifiers)"),
                "1.21.8 的 charTyped 是 (char,int)");
        assertTrue(guiScreen.contains("public boolean mouseClicked(double mouseX, double mouseY, int button)"),
                "1.21.8 的 mouseClicked 是 (double,double,int)");
        assertTrue(guiScreen.contains("public boolean mouseReleased(double mouseX, double mouseY, int button)"),
                "1.21.8 的 mouseReleased 是 (double,double,int)");
        // 滚轮仍带水平/垂直两个分量（1.21.8 就是四参，这一条两代相同）。
        assertTrue(guiScreen.contains("mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount)"),
                "GuiEventListener#mouseScrolled 是水平/垂直两分量的四参");
        assertFalse(guiScreen.contains("net.minecraft.client.input."),
                "net.minecraft.client.input 包在 1.21.8 不存在（1.21.9 才有 KeyEvent 等记录）");

        String textField = stripComments(read(GUI_TEXT_FIELD));
        assertFalse(textField.contains("net.minecraft.client.input."),
                "GuiTextField 也不许引用 1.21.8 不存在的 client.input 包");
        assertTrue(textField.contains("keyPressed(glfwKey, 0, 0)"),
                "文本框转发键盘必须是 1.21.8 的 (key, scanCode, modifiers) 三参");
    }

    @Test
    @DisplayName("mixin 目标保持 1.21.8 形状：原始回调 / 单段渲染 / 两矩阵 renderLevel")
    void mixin目标保持1218() throws IOException {
        String keyboard = stripComments(read(ProjectPaths.sourceFile(
                MIXIN_DIR.resolve("CineKeyboardMixin.java"))));
        assertTrue(keyboard.contains("\"keyPress(JIIII)V\""),
                "1.21.8 的 KeyboardHandler#keyPress 是 (JIIII)V（1.21.9 才收成 (JIKeyEvent)V）");
        assertTrue(keyboard.contains("getWindow().getWindow()"),
                "1.21.8 的窗口句柄是 Window#getWindow()（1.21.9 起才改名 handle()）");

        String mouse = stripComments(read(ProjectPaths.sourceFile(
                MIXIN_DIR.resolve("CineMouseMixin.java"))));
        assertTrue(mouse.contains("\"onPress(JIII)V\""),
                "1.21.8 的 MouseHandler#onPress 是 (JIII)V（1.21.9 才有 onButton + MouseButtonInfo）");
        assertFalse(mouse.contains("MouseButtonInfo"), "MouseButtonInfo 是 1.21.9 才有的类型");

        String chat = stripComments(read(ProjectPaths.sourceFile(
                MIXIN_DIR.resolve("ChatIslandMouseMixin.java"))));
        assertTrue(chat.contains("\"onPress(JIII)V\""),
                "聊天灵动岛的鼠标消费必须挂在 1.21.8 的 onPress(JIII)V 上");

        String transparent = stripComments(read(ProjectPaths.sourceFile(
                MIXIN_DIR.resolve("TransparentEntityMixin.java"))));
        assertTrue(transparent.contains("EntityRenderState;DDD"),
                "通透模式必须注入状态落笔段（1.21.8 的 8 参 render）");
        assertFalse(transparent.contains("SubmitNodeCollector") || transparent.contains("CameraRenderState"),
                "SubmitNodeCollector / CameraRenderState 是 1.21.9+ 的形状，1.21.8 没有");

        String spin = stripComments(read(ProjectPaths.sourceFile(
                MIXIN_DIR.resolve("SpinEntityMixin.java"))));
        assertTrue(spin.contains("createRenderState(Lnet/minecraft/world/entity/Entity;F)"),
                "陀螺模式必须挂在 EntityRenderer#createRenderState(Entity,float) 上");
        assertFalse(spin.contains("extractEntity"),
                "1.21.8 的 EntityRenderDispatcher 没有 extractEntity（1.21.9 才拆出来）");

        String lyricsTail = stripComments(read(ProjectPaths.fabric().resolve(Paths.get(
                "src", "main", "java", "com", "muoniumplayer", "mixin", "WorldLyricsRenderTailMixin.java"))));
        int matrices = countOccurrences(lyricsTail, "Lorg/joml/Matrix4f;");
        assertTrue(matrices == 2,
                "1.21.8 的 renderLevel 只有两个 Matrix4f（视锥 + 投影），实际出现 " + matrices + " 个");
    }

    @Test
    @DisplayName("窗口句柄与按键查询保持 1.21.8 签名：getWindow() / isKeyDown(long,int)")
    void 底层句柄与按键查询保持1218() throws IOException {
        String display = stripComments(read(LWJGL_DISPLAY));
        assertTrue(display.contains("window.getWindow()"),
                "1.21.8 的窗口句柄取值是 Window#getWindow()");
        assertFalse(display.contains(".handle()"),
                "handle() 是 1.21.9 起的名字，1.21.8 没有");

        String keyboard = stripComments(read(LWJGL_KEYBOARD));
        assertTrue(keyboard.contains("InputConstants.isKeyDown(win.getWindow(), glfw)"),
                "1.21.8 的 InputConstants.isKeyDown 吃 (long,int)，1.21.10 才是 (Window,int)");
    }

    @Test
    @DisplayName("按键分类是字符串 + 复数翻译键（1.21.8 还没有 KeyMapping.Category）")
    void 按键分类保持1218() throws IOException {
        String client = stripComments(read(CLIENT));
        assertFalse(client.contains("KeyMapping.Category"),
                "KeyMapping.Category 是 1.21.9 才有的记录类型，1.21.8 的分类是 String");
        assertTrue(client.contains("KEY_CATEGORY = \"key.categories.muonium\""),
                "1.21.8 的分类标题键是复数 key.categories.muonium");

        for (String locale : List.of("en_us.json", "zh_cn.json")) {
            String lang = read(ROOT.resolve(Paths.get(
                    "src", "main", "resources", "assets", "muonium", "lang", locale)));
            assertTrue(lang.contains("\"key.categories.muonium\""),
                    locale + " 缺 key.categories.muonium（1.21.8 原版直接拿这串去翻译）");
            assertFalse(lang.contains("\"key.category.muonium."),
                    locale + " 还留着单数 key.category.<ns>.<path>（那是 1.21.9+ 的推导形式）");
        }
    }

    @Test
    @DisplayName("access widener 保持无条目")
    void accessWidener保持无条目() throws IOException {
        for (String line : read(FABRIC_RESOURCES.resolve("muoniumplayer.accesswidener")).split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("accessWidener")) {
                continue;
            }
            throw new AssertionError("access widener 又有条目了: " + trimmed
                    + "（Skija 渲染层不碰 MC 的纹理对象内部字段；能不加就别加）");
        }
    }

    @Test
    @DisplayName("SkijaHost 依赖的渲染入口不许被顺手降级")
    void 宿主层依赖项未被降级() throws IOException {
        String host = stripComments(read(SKIJA_HOST));
        // 1.21.9 起 GlStateManager 从 blaze3d.platform 搬去了 blaze3d.opengl
        //（1.21.1 还在 platform 包下；1.21.8 与 1.21.10 同包，退回旧包名编不过）。
        assertTrue(host.contains("com.mojang.blaze3d.opengl.GlStateManager"),
                "1.21.8 的 GlStateManager 在 blaze3d.opengl 包下（1.21.1 才在 platform）");
        // unpack 布局复位仍是字形图集不错位的前提（症状：文字缺大半字符）。
        assertTrue(host.contains("GL_UNPACK_ROW_LENGTH") && host.contains("GL_UNPACK_SKIP_ROWS"),
                "NativeImage 上传改了 unpack 布局且不还原，不复位会让 Skia 字形图集错位");
    }

    @Test
    @DisplayName("字形图集走 1.21.8 的过渡形状：setFilter 过滤 + writeToTexture 上传")
    void 图集桥保持过渡形状() throws IOException {
        String bridge = stripComments(read(ATLAS_BRIDGE));
        // 过滤：1.21.8 还没有 GpuSampler/SamplerCache，AbstractTexture.setFilter 仍在。
        assertFalse(bridge.contains("getSamplerCache"),
                "1.21.8 没有 SamplerCache（26.x 才有）");
        assertTrue(bridge.contains("setFilter"),
                "1.21.8 的过滤仍走 AbstractTexture.setFilter，必须重写拦下 NEAREST");
        // 上传：1.21.1 的 NativeImage.upload 已删，必须走 CommandEncoder 的子矩形口。
        assertFalse(bridge.contains(".upload("),
                "1.21.8 已无 NativeImage.upload（javap 核对），子矩形上传必须走 writeToTexture");
        assertTrue(bridge.contains("writeToTexture"),
                "子矩形上传必须走 GlCommandEncoder.writeToTexture");
    }

    @Test
    @DisplayName("pack.mcmeta 按当前版本的规则声明格式号")
    void 资源包元数据符合当前版本规则() throws IOException {
        // 1.21.9 起原版不再接受「只写一个 pack_format」，缺格式区间声明会被判定成
        // 「元数据读不出来」。这段规则两代相同，仍然钉住。
        Path meta = ROOT.resolve(Paths.get("neoforge", "src", "main", "resources", "pack.mcmeta"));
        if (!Files.exists(meta)) {
            return; // 本工作树不构建 neoforge 侧时无需检查
        }
        String text = read(meta);
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("\"(?:pack_format|min_format)\"\\s*:\\s*[\\[\\s]*\"?(\\d+)").matcher(text);
        assertTrue(matcher.find(), "pack.mcmeta 里必须有 pack_format 或 min_format");
        int packFormat = Integer.parseInt(matcher.group(1));
        if (packFormat > 64) {
            assertTrue(text.contains("\"min_format\"") && text.contains("\"max_format\""),
                    "格式号高于 64 时 min_format / max_format 是必填的");
            assertFalse(text.contains("\"supported_formats\""),
                    "格式号 65 起 supported_formats 已被弃用，写了会让原版直接拒读这份元数据");
        }
    }

    @Test
    @DisplayName("产物名带 Minecraft 版本，且 buildAll 会汇总到 dist/")
    void 产物名带版本且汇总到统一目录() throws IOException {
        // 每棵版本树是独立的 Gradle 构建，全部 jar 平铺进同一个 dist/ 才不撞名的前提，
        // 就是 archivesName 里带了 Minecraft 版本：MuoniumPlayer-<mc>-<loader>-<modver>.jar。
        String build = read(ROOT.resolve("fabric").resolve("build.gradle"));
        assertTrue(build.contains(
                        "archivesName = \"${project.archives_base_name}-${project.minecraft_version}-fabric\""),
                "fabric 侧的 archivesName 必须是 <base>-<minecraft_version>-fabric");

        // collectDist 只挑「能直接丢进 mods/ 的成品」：通配全收会把源码包和改名前的旧 jar 一起发出去。
        String aggregate = read(ROOT.resolve("build.gradle"));
        assertTrue(aggregate.contains("tasks.register('collectDist', Copy)"),
                "聚合工程里必须有 collectDist 任务，负责把产物汇总到仓库根的 dist/");
        assertTrue(aggregate.contains("rootProject.file('../dist')"),
                "dist/ 必须落在仓库根，各版本共用一个目录");
        assertTrue(aggregate.contains("'collectDist'"), "buildAll 必须带上 collectDist");
        // 聚合工程的注释里刻意写着「刻意不写 include '*.jar'」这句移植说明，扫描前必须先去注释。
        assertFalse(stripComments(aggregate).contains("include '*.jar'"),
                "collectDist 不能用 include '*.jar' 全收，会把源码包与旧名产物一起发出去");
    }

    @Test
    @DisplayName("剪贴板走原版通道，不许用 AWT")
    void 剪贴板不走AWT() throws IOException {
        // Minecraft 在 net.minecraft.client.main.Main 的静态初始化里写死了
        // System.setProperty("java.awt.headless", "true")，headless 下
        // Toolkit#getSystemClipboard() 必抛 HeadlessException，复制/粘贴会静默退化成空操作。
        // 正确通道是原版自己的 Minecraft#keyboardHandler（内部是 GLFW 剪贴板函数）。
        Path keyboardUtils = ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "utils", "KeyboardUtils.java"));
        String body = stripComments(read(keyboardUtils));
        assertTrue(body.contains("keyboardHandler.setClipboard("),
                "写剪贴板必须走原版的 KeyboardHandler#setClipboard");
        assertTrue(body.contains("keyboardHandler.getClipboard()"),
                "读剪贴板必须走原版的 KeyboardHandler#getClipboard");
        assertTrue(body.contains("isSameThread()"),
                "GLFW 剪贴板函数只能在渲染线程调用，必须先判线程");

        Stream<Path> files = ProjectPaths.allSourceFiles().stream();
        List<Path> offenders = files
                .filter(ProjectPaths::isSourceFile)
                .filter(Port1218StaticTest::usesAwtClipboard)
                .toList();
        assertTrue(offenders.isEmpty(),
                "共享源码里还有地方在用 AWT 剪贴板，headless 下必然是空操作：" + offenders);
    }

    private static boolean usesAwtClipboard(Path file) {
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            String body = file.toString().endsWith(".java") ? stripComments(text) : text;
            return body.contains("getSystemClipboard") || body.contains("StringSelection");
        } catch (IOException e) {
            throw new AssertionError("读不了 " + file, e);
        }
    }

    private static boolean mentionsLoaderApi(Path file) {
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            String body = file.toString().endsWith(".java") ? stripComments(text) : text;
            return body.contains("net.fabricmc") || body.contains("net.neoforged");
        } catch (IOException e) {
            throw new AssertionError("读不了 " + file, e);
        }
    }

    private static int countOccurrences(String haystack, String needle) {
        int n = 0;
        int i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    private static String read(Path path) throws IOException {
        assertTrue(Files.exists(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 注释里刻意保留了旧写法作为移植说明，扫描前先去掉。 */
    private static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }
}
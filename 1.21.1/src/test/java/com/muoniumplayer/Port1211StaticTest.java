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
 * 1.21.1 版本工程的结构性不变量。纯文本扫描，不需要 GL、不需要启动客户端。
 *
 * <p>钉的都是「改回去也照样编译通过、但运行期才出问题」的地方：
 * <ol>
 *   <li>版本声明四处一致（minecraft / fabric-api / neoforge / Java 21）
 *       —— 只改一半会得到「能编译但装不上」；</li>
 *   <li>共享源码里不许出现任何加载器 API —— 一旦出现，另一个加载器就编不过，
 *       多加载器结构立刻退化成两份代码；</li>
 *   <li>映射统一在 Mojang 官方名（mojmap）：Fabric 侧必须显式
 *       {@code loom.officialMojangMappings()}，且 gradle.properties 里不许再出现 yarn；</li>
 *   <li>1.21.1 改了签名的调用点不允许退回 1.20.1 写法；</li>
 *   <li>access widener 保持无条目；</li>
 *   <li>SkijaHost 依赖的三样东西不许被「顺手现代化」掉。</li>
 * </ol>
 */
class Port1211StaticTest {

    private static final Path ROOT = ProjectPaths.versionRoot();
    private static final Path SHARED_JAVA = ProjectPaths.sharedJava();
    private static final Path FABRIC_RESOURCES =
            ProjectPaths.fabric().resolve(Paths.get("src", "main", "resources"));
    private static final Path GUI_SCREEN =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "compat", "mc", "GuiScreen.java"));
    private static final Path UPDATE_NOTICE =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "core", "screens", "GuiUpdateNotice.java"));
    private static final Path SKIJA_HOST =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "render", "skija", "SkijaHost.java"));
    private static final Path WORLD_BILLBOARD =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "compat", "mc", "WorldBillboard.java"));

    @Test
    @DisplayName("版本声明一致：1.21.1 / fabric-api / neoforge 21.1 / Java 21")
    void 版本声明一致() throws IOException {
        String props = read(ROOT.resolve("gradle.properties"));
        assertTrue(props.contains("minecraft_version=1.21.1"), "gradle.properties 的 minecraft_version 不是 1.21.1");
        assertTrue(props.contains("+1.21.1"), "fabric_version 必须是 <ver>+1.21.1");
        assertTrue(props.contains("neoforge_version=21.1."), "neoforge_version 必须是 1.21.1 线的 21.1.x");

        for (String loader : List.of("fabric", "neoforge")) {
            assertTrue(read(ROOT.resolve(loader).resolve("build.gradle")).contains("def targetJavaVersion = 21"),
                    loader + " 侧的目标运行时必须是 Java 21");
        }
        assertTrue(read(FABRIC_RESOURCES.resolve("fabric.mod.json")).contains("\">=21\""),
                "fabric.mod.json 的 java 依赖必须是 >=21");
        assertTrue(read(FABRIC_RESOURCES.resolve("muonium.mixins.json")).contains("JAVA_21"),
                "mixin compatibilityLevel 必须是 JAVA_21");
    }

    @Test
    @DisplayName("共享源码里没有任何加载器 API")
    void 共享源码与加载器无关() throws IOException {
        { Stream<Path> files = ProjectPaths.allSourceFiles().stream();
            List<Path> offenders = files
                    .filter(ProjectPaths::isSourceFile)
                    .filter(Port1211StaticTest::mentionsLoaderApi)
                    .toList();
            assertTrue(offenders.isEmpty(),
                    "共享源码引用了加载器 API，另一个加载器会编不过：" + offenders);
        }
    }

    @Test
    @DisplayName("两个加载器外壳都在，且 modId 一致")
    void 两个加载器外壳齐全() throws IOException {
        String fabricMeta = read(FABRIC_RESOURCES.resolve("fabric.mod.json"));
        assertTrue(fabricMeta.contains("\"id\": \"muonium\""), "fabric.mod.json 的 modId 必须是 muonium");
        assertTrue(fabricMeta.contains("com.muoniumplayer.MuoniumPlayerMod"),
                "fabric.mod.json 的 client entrypoint 必须指向 Fabric 外壳类");
        assertTrue(Files.exists(ProjectPaths.fabric().resolve(Paths.get(
                        "src", "main", "java", "com", "muoniumplayer", "MuoniumPlayerMod.java"))),
                "Fabric 入口类不存在");

        String neoMeta = read(ProjectPaths.neoforge()
                .resolve(Paths.get("src", "main", "resources", "META-INF", "neoforge.mods.toml")));
        assertTrue(neoMeta.contains("modId = \"muonium\""), "neoforge.mods.toml 的 modId 必须是 muonium");
        assertTrue(neoMeta.contains("side = \"CLIENT\""), "NeoForge 侧必须声明客户端专用");
        assertTrue(Files.exists(ProjectPaths.neoforge().resolve(Paths.get(
                        "src", "main", "java", "com", "muoniumplayer", "loader", "neoforge",
                        "MuoniumPlayerNeoForge.java"))),
                "NeoForge 入口类不存在");
    }

    @Test
    @DisplayName("映射统一在 Mojang 官方名，yarn 不再参与构建")
    void 映射统一mojmap() throws IOException {
        assertTrue(read(ProjectPaths.fabric().resolve("build.gradle")).contains("loom.officialMojangMappings()"),
                "Fabric 侧必须显式用官方名映射，否则共享源码在 NeoForge 侧编不过");
        assertFalse(read(ROOT.resolve("gradle.properties")).contains("yarn_mappings="),
                "gradle.properties 里不该再有 yarn_mappings（已统一 mojmap）");
        assertFalse(read(ProjectPaths.fabric().resolve("build.gradle")).contains("net.fabricmc:yarn"),
                "fabric/build.gradle 里不该再依赖 yarn");
    }

    @Test
    @DisplayName("1.21.1 改过签名的调用点不许退回旧写法，GUI 文字不许再用模型视图栈")
    void 新签名不许回退() throws IOException {
        String guiScreen = stripComments(read(GUI_SCREEN));
        assertTrue(guiScreen.contains("renderBackground(currentDrawContext, 0, 0, 0.0F)"),
                "Screen#renderBackground 在 1.21.1 是四参（GuiGraphics, int, int, float）");
        assertTrue(guiScreen.contains("mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount)"),
                "GuiEventListener#mouseScrolled 在 1.21.1 拆成了水平/垂直两个分量");

        String notice = stripComments(read(UPDATE_NOTICE));
        // 这个提示整套界面在 Skija 上（UpdateNoticeOverlay），宿主只开帧、转发输入、关闭时返回。
        assertTrue(notice.contains("UpdateNoticeOverlay"),
                "提示界面必须由 Skija 浮层渲染（UpdateNoticeOverlay），不要退回原版控件自绘");
        // 曾经这里用 RenderSystem.getModelViewStack() 缩放标题。那是给 3D 世界用的 Matrix4fStack，
        // 而 GUI 文字由 GuiGraphics 自己的 pose 栈（1.21.11 起是 org.joml.Matrix3x2fStack）定位，
        // 两者不相干——于是标题按未变换坐标画到屏幕左上角、左半被裁掉，一直没被发现。
        assertFalse(notice.contains("getModelViewStack()"),
                "GUI 文字的变换只能压到 GuiGraphics 的 pose 栈上，模型视图栈对它无效");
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
                    + "（1.21.1 的 Framebuffer 附件字段本来就是 public，Skija 渲染层也不碰它们；"
                    + "NeoForge 侧还得再写一份 AT，能不加就别加）");
        }
    }

    @Test
    @DisplayName("SkijaHost 仍然依赖 1.21.1 里确实存在的那三样东西")
    void 宿主层依赖项未被现代化() throws IOException {
        String host = stripComments(read(SKIJA_HOST));
        assertTrue(host.contains("com.mojang.blaze3d.platform.GlStateManager"),
                "1.21.1 的 GlStateManager 仍在 blaze3d.platform 包下（1.21.11 才搬去 blaze3d.opengl）");
        assertTrue(host.contains("BufferUploader.invalidate()") && !host.contains("BufferUploader.reset()"),
                "BufferUploader 的缓存仍需失效，但不能解绑刚恢复的 VAO");
        assertTrue(host.contains("GL_UNPACK_ROW_LENGTH") && host.contains("GL_UNPACK_SKIP_ROWS"),
                "NativeImage#upload 改了 unpack 布局且不还原，不复位会让 Skia 字形图集错位（症状：文字缺大半字符）");
    }

    @Test
    @DisplayName("第三方库压平了 Multi-Release jar：不能让 skija 落回 Java 8 实现")
    void 第三方库压平了多版本jar() throws IOException {
        // skija-shared / types / gson 都是 Multi-Release jar：根目录那份类是
        // Java 8 实现，META-INF/versions/9/ 下才是 Java 9+ 实现，靠清单里的 Multi-Release: true
        // 选择。shadow 合并时 exclude 掉了输入 jar 的 MANIFEST.MF，属性随之丢失，
        // 运行期只剩 Java 8 那份 —— skija 的 Cleanable 基线实现要 sun.misc.Cleaner
        // （JDK 9 起已删除），静态初始化必抛 NoClassDefFoundError，
        // SkijaHost 于是停用整个渲染层：不崩溃、无报错、游戏内一个像素都不显示。
        // Fabric 侧不受影响（Loom 的 include() 是整 jar 嵌入，清单还在），所以这条只管加载器侧。
        String build = read(ProjectPaths.neoforge().resolve("build.gradle"));
        assertTrue(build.contains("tasks.register('flattenEmbeddedLibs'"),
                "必须有 flattenEmbeddedLibs 把 META-INF/versions/N 里的类提到根目录");
        assertFalse(build.contains("files(shadeEmbeddedLibs.map"),
                "编译期与开发期运行时的类路径都要用压平后的 jar，不能直接用 shadow 的产物");
        assertTrue(build.contains("files(flattenEmbeddedLibs.map"),
                "编译期与开发期运行时的类路径必须指向压平后的 jar");
        // 这里只能查「有没有用压平后的」，不能查「有没有出现 shadeEmbeddedLibs」——
        // flattenEmbeddedLibs 任务自己就要读 shadow 的产物。
        assertTrue(build.contains("zipTree(flattenEmbeddedLibs.get()"),
                "打进 mod jar 的必须是压平后的 jar");
    }

    @Test
    @DisplayName("pack.mcmeta 按当前版本的规则声明格式号")
    void 资源包元数据符合当前版本规则() throws IOException {
        // 1.21.9 起原版不再接受「只写一个 pack_format」，缺格式区间声明会被判定成
        // 「元数据读不出来」（1.21.11 报 ERROR，26.2 报 WARN 后走兜底类型），
        // mod 自己的 assets 只能靠兜底路径加载。
        //
        // 规则是从 PackFormat$IntermediaryFormat.validateNewFormat 的字节码 + 实测报错原文
        // 反推出来的：mod 的这一份 pack.mcmeta 会被按资源包和数据包各读一次，
        // 两次的「旧格式窗口上界」不同（资源 64、数据 81）。落在 (64, 81] 里的格式号
        // 会同时撞上「按资源包读不许有 supported_formats」和「按数据包读必须有
        // supported_formats」两条互斥要求，根本写不出能同时过的文件。
        // 所以两版的取值都在 81 以上：26.2 用资源格式 88，
        // 1.21.11 用数据格式 94（这也是 NeoForge 自己 jar 里那份 pack.mcmeta 的写法）。
        String meta = read(ProjectPaths.neoforge().resolve(
                Paths.get("src", "main", "resources", "pack.mcmeta")));
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("\"pack_format\"\\s*:\\s*(\\d+)").matcher(meta);
        // 不写 pack_format 也是合法写法（1.21.11 就是），此时一定走新格式那条路。
        int packFormat = matcher.find() ? Integer.parseInt(matcher.group(1)) : Integer.MAX_VALUE;
        if (packFormat > 64) {
            assertTrue(meta.contains("\"min_format\"") && meta.contains("\"max_format\""),
                    "格式号高于 64 时 min_format / max_format 是必填的");
            assertFalse(meta.contains("\"supported_formats\""),
                    "格式号 65 起 supported_formats 已被弃用，写了会让原版直接拒读这份元数据");
        }
    }

    @Test
    @DisplayName("不重复打包 Minecraft 自带的库：否则开发期 JPMS 解析就崩")
    void 不重复打包原版自带的库() throws IOException {
        // 1.20.1（BootstrapLauncher 1.1.2）与 1.21.1（2.0.2）的开发期运行会把
        // legacyClassPath 里每个 jar 变成 JPMS 自动模块，两个模块导出同一个包时 JVM 在
        // 解析阶段直接抛 ResolutionException，游戏一行日志都打不出来：
        //   Modules com.google.gson and MuoniumPlayer.<loader>.embedded.libs
        //   export package com.google.gson to module org.lz4.java
        // 用「shadow 产物的包名集合 ∩ clientLegacyClasspath.txt 里各 jar 的包名集合」实测过，
        // 重合的只有这四个，全部由 Minecraft 提供。1.21.11 / 26.2 的开发期不走模块路径，
        // 原本不暴露，但发布 jar 里同样不该塞重复库，四个版本统一排除。
        String build = read(ProjectPaths.neoforge().resolve("build.gradle"));
        for (String provided : List.of(
                "exclude group: 'com.google.code.gson', module: 'gson'",
                "exclude group: 'net.java.dev.jna', module: 'jna'",
                "exclude group: 'net.java.dev.jna', module: 'jna-platform'",
                "exclude group: 'com.google.errorprone', module: 'error_prone_annotations'")) {
            assertTrue(build.contains(provided), "embeddedLibs 缺少排除：" + provided);
        }
        assertFalse(build.contains("embeddedLibs 'com.google.code.gson:gson"),
                "gson 由 Minecraft 提供，不能再自带一份");
        assertFalse(build.contains("embeddedLibs 'net.java.dev.jna:"),
                "jna / jna-platform 由 Minecraft 提供，不能再自带一份");
    }

    @Test
    @DisplayName("产物名带 Minecraft 版本，且 buildAll 会汇总到 dist/")
    void 产物名带版本且汇总到统一目录() throws IOException {
        // 四个版本工程是四个独立的 Gradle 构建，8 个 jar 平铺进同一个 dist/ 才不撞名的前提，
        // 就是 archivesName 里带了 Minecraft 版本：MuoniumPlayer-<mc>-<loader>-<modver>.jar。
        // 少了这一段，1.21.1 与 1.21.11 的 fabric 产物会同名互相覆盖。
        for (String loader : List.of("fabric", "neoforge")) {
            String build = read(ROOT.resolve(loader).resolve("build.gradle"));
            assertTrue(build.contains(
                            "archivesName = \"${project.archives_base_name}-${project.minecraft_version}-" + loader + "\""),
                    loader + " 侧的 archivesName 必须是 <base>-<minecraft_version>-<loader>");
        }

        // collectDist 只挑「能直接丢进 mods/ 的成品」：通配全收会把源码包和改名前的旧 jar 一起发出去。
        String aggregate = read(ROOT.resolve("build.gradle"));
        assertTrue(aggregate.contains("tasks.register('collectDist', Copy)"),
                "聚合工程里必须有 collectDist 任务，负责把产物汇总到仓库根的 dist/");
        assertTrue(aggregate.contains("rootProject.file('../dist')"),
                "dist/ 必须落在仓库根，四个版本共用一个目录");
        assertTrue(aggregate.contains("'collectDist'"), "buildAll 必须带上 collectDist");
        // 聚合工程的注释里刻意写着「刻意不写 include '*.jar'」这句移植说明，扫描前必须先去注释，
        // 否则这条断言会被那句说明本身钉红。
        assertFalse(stripComments(aggregate).contains("include '*.jar'"),
                "collectDist 不能用 include '*.jar' 全收，会把源码包与旧名产物一起发出去");
    }

    @Test
    @DisplayName("剪贴板走原版通道，不许用 AWT")
    void 剪贴板不走AWT() throws IOException {
        // Minecraft 在 net.minecraft.client.main.Main 的静态初始化里写死了
        // System.setProperty("java.awt.headless", "true")（四个版本的 Main.class 都能反编译出来）。
        // headless 下 Toolkit#getSystemClipboard() 必抛 HeadlessException，
        // 复制 / 粘贴会静默退化成空操作 —— 「一起听」里复制链接、复制邀请码两个按钮
        // 就是这么坏的：按钮照样亮「已复制」，剪贴板里什么都没有。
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

        { Stream<Path> files = ProjectPaths.allSourceFiles().stream();
            List<Path> offenders = files
                    .filter(ProjectPaths::isSourceFile)
                    .filter(Port1211StaticTest::usesAwtClipboard)
                    .toList();
            assertTrue(offenders.isEmpty(),
                    "共享源码里还有地方在用 AWT 剪贴板，headless 下必然是空操作：" + offenders);
        }
    }

    @Test
    @DisplayName("HUD 现代歌词持有独立立即提交缓冲，并在恢复世界矩阵前全量收批")
    void hudLyricsOwnTheirBuffers() throws IOException {
        String bridge = stripComments(read(ProjectPaths.versionJava().resolve(
                "com/muoniumplayer/compat/mc/WorldLyricsBridge.java")));
        int hud = bridge.indexOf("public static void hudPhaseDraw()");
        int storage = bridge.indexOf("try (ByteBufferBuilder storage = new ByteBufferBuilder(1536))", hud);
        int source = bridge.indexOf("MultiBufferSource.immediate(storage)", storage);
        int draw = bridge.indexOf("renderInner(hudBasePose, mc, mc.gameRenderer.getMainCamera(), lyricBuffers)", source);
        int flush = bridge.indexOf("lyricBuffers.endBatch()", draw);
        int reset = bridge.indexOf("WorldBillboard.forceVanillaType = false", draw);
        int restore = bridge.indexOf("RenderSystem.getModelViewStack().popMatrix()", reset);
        assertTrue(hud >= 0 && storage > hud && source > storage && draw > source
                        && flush > draw && reset > flush && restore > reset,
                "HUD 直画必须独立拥有并关闭原生缓冲；全量收批不能跑到恢复矩阵之后");
        assertFalse(bridge.substring(hud, reset).contains("mc.renderBuffers().bufferSource()"),
                "HUD 歌词不得与宿主共享文字/实体挂起批次");
        assertTrue(bridge.contains("WorldBillboard.INSTANCE.begin(poseStack,\n                lyricBuffers,"),
                "专用缓冲必须实际传给公告牌，不能只建不用");
    }

    @Test
    @DisplayName("世界阶段歌词拥有独立立即缓冲，并在恢复矩阵前收完所有批次")
    void worldLyricsOwnTheirBuffers() throws IOException {
        String bridge = stripComments(read(ProjectPaths.versionJava().resolve(
                "com/muoniumplayer/compat/mc/WorldLyricsBridge.java")));
        int world = bridge.indexOf("public static void worldRenderEnd()");
        int identity = bridge.indexOf("RenderSystem.getModelViewStack().identity()", world);
        int draw = bridge.indexOf("renderInner(basePose, mc, camera)", identity);
        int restore = bridge.indexOf("RenderSystem.getModelViewStack().popMatrix()", draw);
        int wrapper = bridge.indexOf("private static void renderInner(Matrix4f basePose, Minecraft mc, Camera camera)");
        int storage = bridge.indexOf("try (ByteBufferBuilder lyricStorage = new ByteBufferBuilder(1536))", wrapper);
        int immediate = bridge.indexOf("MultiBufferSource.immediate(lyricStorage)", storage);
        int bodyDraw = bridge.indexOf("renderInner(basePose, mc, camera, lyricBuffers)", immediate);
        int flush = bridge.indexOf("lyricBuffers.endBatch()", bodyDraw);
        assertTrue(world >= 0 && identity > world && draw > identity && restore > draw
                        && wrapper > restore && storage > wrapper && immediate > storage
                        && bodyDraw > immediate && flush > bodyDraw,
                "世界渲染先同步调用独立缓冲包装器，包装器返回前必须全量收批");
        assertFalse(bridge.substring(wrapper, bodyDraw).contains("mc.renderBuffers().bufferSource()"),
                "世界歌词不能沿用 Iris 世界阶段禁止显式按类型收批的宿主 bufferSource");
        assertTrue(bridge.contains("WorldBillboard.INSTANCE.begin(poseStack,\n                lyricBuffers,"),
                "世界阶段隔离缓冲必须实际传给公告牌");
    }

    @Test
    @DisplayName("现代字形及特效不依赖可被改写的矩阵顶点重载")
    void modernLyricsUseExplicitPositionTransform() throws IOException {
        String billboard = stripComments(read(ProjectPaths.versionJava().resolve(
                "com/muoniumplayer/compat/mc/WorldBillboard.java")));
        assertFalse(billboard.contains("vc.addVertex(mat,"),
                "所有现代 quad 必须经本树显式变换后提交，不能只修墨格遗漏光晕/拖尾");
        assertTrue(billboard.contains("return vc.addVertex(tx, ty, tz)"),
                "公告牌视图变换只能施加一次，提交的是变换后位置");
    }

    @Test
    @DisplayName("现代字形在各个 yaw/pitch 下与原版顶点变换一致，且不调用矩阵重载")
    void modernGlyphVerticesFollowCamera() throws Exception {
        java.lang.reflect.Method putGlyph = Class.forName("com.muoniumplayer.compat.mc.WorldBillboard")
                .getDeclaredMethod("putGlyphVertex", com.mojang.blaze3d.vertex.VertexConsumer.class,
                        org.joml.Matrix4f.class, float.class, float.class, float.class, float.class,
                        float.class, float.class, float.class, int.class, float.class, float.class);
        putGlyph.setAccessible(true);
        float[] actual = new float[3];
        int[] writes = new int[1];
        com.mojang.blaze3d.vertex.VertexConsumer sink = (com.mojang.blaze3d.vertex.VertexConsumer)
                java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[] {com.mojang.blaze3d.vertex.VertexConsumer.class}, (proxy, method, args) -> {
                            if (method.getName().equals("addVertex")) {
                                assertTrue(args.length == 3 && args[0] instanceof Float,
                                        "矩阵重载被渲染模组替换也不能影响本树现代顶点");
                                for (int i = 0; i < 3; i++) actual[i] = (Float) args[i];
                                writes[0]++;
                            }
                            return proxy;
                        });
        java.lang.reflect.Method cameraBasePose = com.muoniumplayer.compat.mc.WorldLyricsBridge.class
                .getDeclaredMethod("cameraBasePose", org.joml.Matrix4f.class, float.class, float.class);
        cameraBasePose.setAccessible(true);
        java.lang.reflect.Field poseField = com.muoniumplayer.compat.mc.WorldBillboard.class
                .getDeclaredField("poseStack");
        poseField.setAccessible(true);
        com.muoniumplayer.compat.mc.WorldBillboard billboard =
                com.muoniumplayer.compat.mc.WorldBillboard.INSTANCE;
        Object previousPoseStack = poseField.get(billboard);
        java.lang.reflect.Method facePlayerYaw = com.muoniumplayer.core.lyrics3d.WorldLyricsState.class
                .getDeclaredMethod("facePlayerYaw", com.muoniumplayer.core.lyrics3d.WorldLyricsState.CameraView.class);
        java.lang.reflect.Method facePlayerPitch = com.muoniumplayer.core.lyrics3d.WorldLyricsState.class
                .getDeclaredMethod("facePlayerPitch", com.muoniumplayer.core.lyrics3d.WorldLyricsState.CameraView.class);
        facePlayerYaw.setAccessible(true);
        facePlayerPitch.setAccessible(true);
        java.lang.reflect.Constructor<com.muoniumplayer.compat.mc.CameraAccess> cameraAccessConstructor =
                com.muoniumplayer.compat.mc.CameraAccess.class.getDeclaredConstructor(
                        net.minecraft.client.Camera.class, float.class);
        cameraAccessConstructor.setAccessible(true);
        java.lang.reflect.Method setRotation = net.minecraft.client.Camera.class
                .getDeclaredMethod("setRotation", float.class, float.class);
        setRotation.setAccessible(true);
        float[] yaws = {0f, 45f, 90f, 135f, 180f, 225f, 270f, 315f, -145f};
        float[] pitches = {-70f, -35f, -20f, 0f, 35f, 70f};
        try {
            for (float yaw : yaws) {
                for (float pitch : pitches) {
                    net.minecraft.client.Camera camera = new net.minecraft.client.Camera();
                    setRotation.invoke(camera, yaw, pitch);
                    com.muoniumplayer.compat.mc.CameraAccess cameraAccess =
                            cameraAccessConstructor.newInstance(camera, 0f);
                    float faceYaw = ((Double) facePlayerYaw.invoke(null, cameraAccess)).floatValue();
                    float facePitch = ((Double) facePlayerPitch.invoke(null, cameraAccess)).floatValue();
                    org.joml.Matrix4f base = (org.joml.Matrix4f) cameraBasePose.invoke(null,
                            new org.joml.Matrix4f(), camera.getXRot(), camera.getYRot());
                    // 回屏保持把世界锚点拉到新视线前；相机逆旋转后应仍在同一屏内位置。
                    org.joml.Vector3f anchor = new org.joml.Vector3f(1f, 0.5f, -12f);
                    new org.joml.Matrix4f(base).invert().transformPosition(anchor);
                    com.mojang.blaze3d.vertex.PoseStack poses = new com.mojang.blaze3d.vertex.PoseStack();
                    poses.last().pose().set(base);
                    poseField.set(billboard, poses);
                    billboard.pushBillboard(anchor.x, anchor.y, anchor.z, faceYaw, facePitch, 1f);
                    org.joml.Matrix4f mat = new org.joml.Matrix4f(poses.last().pose());
                    billboard.popBillboard();

                    org.joml.Vector3f center = mat.transformPosition(0f, 0f, 0f, new org.joml.Vector3f());
                    org.junit.jupiter.api.Assertions.assertEquals(1f, center.x, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(0.5f, center.y, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(-12f, center.z, 0.0001f);
                    org.joml.Vector3f xAxis = mat.transformDirection(1f, 0f, 0f, new org.joml.Vector3f());
                    org.joml.Vector3f yAxis = mat.transformDirection(0f, 1f, 0f, new org.joml.Vector3f());
                    org.joml.Vector3f zAxis = mat.transformDirection(0f, 0f, 1f, new org.joml.Vector3f());
                    org.junit.jupiter.api.Assertions.assertEquals(1f, xAxis.x, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(0f, xAxis.y, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(0f, xAxis.z, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(0f, yAxis.x, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(-1f, yAxis.y, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(0f, yAxis.z, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(0f, zAxis.x, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(0f, zAxis.y, 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(-1f, zAxis.z, 0.0001f);
                    org.joml.Vector3f expected = mat.transformPosition(3f, 4f, 0f, new org.joml.Vector3f());
                    putGlyph.invoke(null, sink, mat, 3f, 4f, 0f, 0f, 1f, 0f, 1f,
                            0xFFFFFFFF, 0.2f, 0.3f);
                    org.junit.jupiter.api.Assertions.assertEquals(expected.x, actual[0], 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(expected.y, actual[1], 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(expected.z, actual[2], 0.0001f);
                    float cos = (float) Math.cos(Math.toRadians(35f));
                    float sin = (float) Math.sin(Math.toRadians(35f));
                    expected = mat.transformPosition(1f + (2f * cos - 2f * sin) * 1.3f,
                            2f + (2f * sin + 2f * cos) * 1.3f, 0f, new org.joml.Vector3f());
                    putGlyph.invoke(null, sink, mat, 3f, 4f, 1f, 2f, cos, sin, 1.3f,
                            0xFFFFFFFF, 0.2f, 0.3f);
                    org.junit.jupiter.api.Assertions.assertEquals(expected.x, actual[0], 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(expected.y, actual[1], 0.0001f);
                    org.junit.jupiter.api.Assertions.assertEquals(expected.z, actual[2], 0.0001f);
                }
            }
        } finally {
            poseField.set(billboard, previousPoseStack);
        }
        org.junit.jupiter.api.Assertions.assertEquals(yaws.length * pitches.length * 2, writes[0]);
    }

    @Test
    @DisplayName("1.21.1 的朝向玩家角与烘进根姿态的相机角一致")
    void facePlayerAnglesMatchCameraRootPose() throws Exception {
        java.lang.reflect.Method facePlayerYaw = com.muoniumplayer.core.lyrics3d.WorldLyricsState.class
                .getDeclaredMethod("facePlayerYaw", com.muoniumplayer.core.lyrics3d.WorldLyricsState.CameraView.class);
        java.lang.reflect.Method facePlayerPitch = com.muoniumplayer.core.lyrics3d.WorldLyricsState.class
                .getDeclaredMethod("facePlayerPitch", com.muoniumplayer.core.lyrics3d.WorldLyricsState.CameraView.class);
        facePlayerYaw.setAccessible(true);
        facePlayerPitch.setAccessible(true);
        java.lang.reflect.Constructor<com.muoniumplayer.compat.mc.CameraAccess> constructor =
                com.muoniumplayer.compat.mc.CameraAccess.class.getDeclaredConstructor(
                        net.minecraft.client.Camera.class, float.class);
        constructor.setAccessible(true);
        for (float yaw : new float[] {0f, 45f, 90f, 135f, 180f, 270f, 315f}) {
            for (float pitch : new float[] {-70f, -35f, 0f, 35f, 70f}) {
                net.minecraft.client.Camera camera = new net.minecraft.client.Camera();
                java.lang.reflect.Method setRotation = net.minecraft.client.Camera.class
                        .getDeclaredMethod("setRotation", float.class, float.class);
                setRotation.setAccessible(true);
                setRotation.invoke(camera, yaw, pitch);
                com.muoniumplayer.compat.mc.CameraAccess access = constructor.newInstance(camera, 0f);
                org.junit.jupiter.api.Assertions.assertEquals(camera.getYRot(),
                        (double) facePlayerYaw.invoke(null, access), 1e-6);
                org.junit.jupiter.api.Assertions.assertEquals(camera.getXRot(),
                        (double) facePlayerPitch.invoke(null, access), 1e-6);
            }
        }
    }

    @Test
    @DisplayName("标题界面可用播放器键，且按键改由原始按键分派而不是 tick 轮询")
    void musicPlayerCanOpenAndReturnFromTitleScreen() throws IOException {
        // 2026-12：快捷键不再靠 tick 轮询 consumeClick —— 原版只在没有界面打开时喂点击计数，
        // 标题界面里的按键永远拿不到。本树改为 MusicKeybindMixin 消费 KeyboardHandler#keyPress，
        // 经共享 MusicKeybindDispatch 分派；播放器入口在 ANY 范围，标题界面同样生效。
        String client = stripComments(read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "MuoniumPlayerClient.java"))));
        assertFalse(client.contains("consumeClick()"),
                "tick 轮询拿不到菜单里的按键，播放快捷键必须走 MusicKeybindMixin");
        int openPlayer = client.indexOf("MusicKeybindDispatch.Action.OPEN_PLAYER");
        assertTrue(openPlayer >= 0 && client.contains("MusicKeybindDispatch.Scope.ANY"),
                "播放器入口必须注册为任意界面可用，否则标题界面按不开");

        String mixin = read(ROOT.resolve("src/main/java/com/muoniumplayer/mixin/MusicKeybindMixin.java"));
        assertTrue(mixin.contains("@Mixin(KeyboardHandler.class)")
                        && mixin.contains("keyPress(JIIII)V")
                        && mixin.contains("at = @At(\"HEAD\"), require = 1"),
                "本树必须挂在已核实的 keyPress(JIIII)V 入口，注入缺失必须失败");
        assertTrue(mixin.contains("MusicKeybindDispatch.onKeyPressed("),
                "原始按键必须交给共享分派表");

        String api = stripComments(read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "api", "impl", "OpenAPIImpl.java"))));
        assertTrue(api.contains("screen.setReturnScreen(returnScreen)"),
                "从标题界面进入的 ExtensionScreen 必须记住主菜单返回目标");
        assertTrue(api.contains("mc.setScreen(returnScreen)"),
                "关闭播放器时应恢复标题界面，而不是清成空屏");
    }

    @Test
    void trailStateIsRestoredBeforeImmediateWorldDraws() throws IOException {
        String host = stripComments(read(SKIJA_HOST));
        String billboard = stripComments(read(WORLD_BILLBOARD));
        assertFalse(billboard.contains("beginOffscreenBatch("), "世界收批不能发生在离屏状态内");
        int start = host.indexOf("static boolean renderOffscreen(Runnable draw)");
        String method = host.substring(start, host.indexOf("static DirectContext context()", start));
        int capture = method.indexOf("SNAPSHOT.capture()");
        int draw = method.indexOf("draw.run()");
        int cleanup = method.indexOf("finally");
        assertTrue(capture >= 0 && capture < method.indexOf("try {") && method.indexOf("try {") < draw
                && draw == method.lastIndexOf("draw.run()") && draw < cleanup
                && cleanup < method.indexOf("restoreMinecraftState()"));
        String snapshot = host.substring(host.indexOf("void capture()"), host.indexOf("void restore()"));
        assertTrue(snapshot.contains("GL_VIEWPORT, viewport") && host.contains("SNAPSHOT.viewport"));
        assertTrue(host.contains("GlStateManager._viewport(vp[0], vp[1], vp[2], vp[3])")
                && host.contains("GL11.glViewport(vp[0], vp[1], vp[2], vp[3])"),
                "Sodium 会跳过缓存命中的 _viewport，必须写回真实视口");
    }

    @Test
    @DisplayName("动态缓冲失效名与行辉光批次都有防线")
    void 缓冲恢复与辉光刷新不会留下幽灵顶点() throws IOException {
        String host = stripComments(read(SKIJA_HOST));
        assertTrue(host.contains("glIsVertexArray(vertexArray)")
                        && host.contains("glIsBuffer(buffer)")
                        && host.contains("restoreArrayBuffer(arrayBuffer)")
                        && host.contains("GL_DRAW_FRAMEBUFFER_BINDING")
                        && host.contains("restoreFramebuffer(SNAPSHOT.drawFramebuffer)"),
                "1.21.1 的瞬时 buffer 可能在快照后失效；恢复前必须验证 VAO/ARRAY_BUFFER 名字");
        String billboard = stripComments(read(WORLD_BILLBOARD));
        int upload = billboard.indexOf("glowTex.upload();");
        int match = billboard.lastIndexOf("glowRl.equals(pendingEffectRl)", upload);
        int flush = billboard.indexOf("buffers.endBatch(currentGlyphType(glowRl))", match);
        int release = billboard.indexOf("release(glowRl)", flush);
        assertTrue(match > billboard.indexOf("void drawGlowBackdrop(") && match < flush
                        && flush < release && release < upload,
                "行级辉光刷新纹理前必须先收掉引用旧像素的挂起批次");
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

    private static String read(Path path) throws IOException {
        assertTrue(Files.exists(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 注释里刻意保留了旧写法作为移植说明，扫描前先去掉。 */
    private static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }
}

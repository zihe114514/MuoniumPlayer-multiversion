package com.muoniumplayer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.muoniumplayer.testsupport.ProjectPaths;

/**
 * 共享层的形状守卫（这份在七棵树各跑一遍）。
 *
 * <p>{@code muonium-common/} 是七棵树的同一份编译输入。「版本差异只留各树的 compat/ 与
 * mixin/」这条规矩能不能守住，取决于三件事有没有人半夜偷偷破：
 *
 * <ol>
 *   <li>同一个类在共享根和本树根各放一份 —— javac 会报重复类，但那要等到有人构建才发现，
 *       而且报错只说「类重复」，看不出是谁把文件搬回来的；</li>
 *   <li>共享层里出现 {@code net.fabricmc} / {@code net.neoforged} 这类加载器符号 ——
 *       那一刻起这份源码不再中立，另一棵树的另一个加载器编不过；</li>
 *   <li>留守清单悄悄长胖 —— 多一个留守文件就多一份手工同步的负担，必须是有意识地加，
 *       不能是「先复制一份出去，以后再收」。</li>
 * </ol>
 *
 * <p>名单来自 {@code tools/share-trees.py} 的分类结果：那个脚本负责搬，本测试负责事后不走样。
 * 要动这张表，须在目录/子系统规范与脚本的 REASONS 中说明为什么不能共享。
 * 脚本当前被 Git 忽略，交付时须说明；{@code SHARE-MANIFEST.md} 仅为历史迁移记录，不手改或重跑迁移。
 */
class SharedLayoutStaticTest {

    /** 七棵树都必须各自持有的版本差异层。 */
    private static final Set<String> REQUIRED_MAIN_JAVA = new LinkedHashSet<String>(Arrays.asList(
            // --- Minecraft / LWJGL 的 API 差异，本就该各树一份 ---
            "com/muoniumplayer/compat/gl/GL11.java",
            "com/muoniumplayer/compat/gl/GL14.java",
            "com/muoniumplayer/compat/lwjgl2/Display.java",
            "com/muoniumplayer/compat/lwjgl2/Keyboard.java",
            "com/muoniumplayer/compat/lwjgl2/Mouse.java",
            "com/muoniumplayer/compat/lwjgl2/Sys.java",
            "com/muoniumplayer/compat/mc/FontRenderer.java",
            "com/muoniumplayer/compat/mc/GuiButton.java",
            "com/muoniumplayer/compat/mc/GuiScreen.java",
            "com/muoniumplayer/compat/mc/GuiTextField.java",
            "com/muoniumplayer/compat/mc/ScaledResolution.java",
            "com/muoniumplayer/compat/mc/ScreenCapture.java",
            // --- 设置模型的三处 MC 触点：窗口像素高 / 打开模板预设 / 打开公告。
            //     「取当前界面」「打开界面」从 26.2 起改了名（26.3、26.2 用 gui.screen()/gui.setScreen，
            //     26.1.2 及更早用 screen/setScreen）。共享的 HudSettingsModel 只调这里的三个名字，七树各一份 ---
            "com/muoniumplayer/compat/mc/SettingsHostAccess.java",
            // Screen、主目标提交和窗口关闭的版本接口。会话与主包解析只在共享运行期源根保留一份。
            "com/muoniumplayer/compat/mc/RuntimeHost.java",
            // --- 3D 世界歌词：相机/公告牌/桥全是 MC 触点，各树一份（共享层只放语义）---
            "com/muoniumplayer/compat/mc/CameraAccess.java",
            "com/muoniumplayer/compat/mc/WorldBillboard.java",
            "com/muoniumplayer/compat/mc/WorldLyricsBridge.java",
            "com/muoniumplayer/compat/mc/LyricGlyphAtlasBridge.java",
            // --- 场景声学：玩家环境采样是 MC 触点（水下/天光/降水/方块射线），各树一份 ---
            "com/muoniumplayer/compat/mc/ListenerProbe.java",
            // --- 世界声源：放置交互/状态判定与世界线框标记,MC 触点各树一份(七树) ---
            "com/muoniumplayer/compat/mc/SpeakerManager.java",
            "com/muoniumplayer/compat/mc/SpeakerRenderBridge.java",
            // --- 环境选曲：环境采样是 MC 触点（群系 tag/方块调色板/实体盒/天光），各树一份 ---
            "com/muoniumplayer/compat/mc/AmbientProbe.java",
            // --- 光影包适配：各树 RenderState/Shader API 差异大，探测器各树一份 ---
            "com/muoniumplayer/compat/mc/ShaderPackProbe.java",
            "com/muoniumplayer/MuoniumPlayerClient.java",
            "com/muoniumplayer/render/skija/SkijaHost.java",
            "com/muoniumplayer/api/impl/GLStateManagerImpl.java",
            "com/muoniumplayer/api/impl/OpenAPIImpl.java",
            // --- 26.x 改了取当前屏幕的方法名 ---
            "com/muoniumplayer/core/rendering/IslandAmbientStatus.java",
            "com/muoniumplayer/core/rendering/IslandVisibilityGate.java",
            // --- 聊天音乐卡：onPress/onButton 描述符与 26.3 SDL 按键状态桥各树适配 ---
            "com/muoniumplayer/mixin/ChatIslandMouseMixin.java",
            "com/muoniumplayer/core/screens/GuiAnnouncements.java",
            "com/muoniumplayer/core/screens/GuiUpdateNotice.java",
            "com/muoniumplayer/core/screens/StartupScreen.java",
            "com/muoniumplayer/mixin/StartupGateMixin.java",
            "com/muoniumplayer/core/screens/RenderLayerNotice.java",
            "com/muoniumplayer/core/screens/TitleMenuAnnouncementButton.java"));

    /** 只在部分树存在的（mixin 注入点、各树网络通道、光影期直画通路）。 */
    private static final Set<String> OPTIONAL_MAIN_JAVA = new LinkedHashSet<String>(Arrays.asList(
            // 1.20.1 两端保留 MusicKeyPolling，不能同时启用 MusicKeybindMixin。
            "com/muoniumplayer/mixin/MusicKeybindMixin.java",
            "com/muoniumplayer/compat/mc/MusicKeyPolling.java",
            "com/muoniumplayer/mixin/FramebufferMixin.java",
            "com/muoniumplayer/mixin/GgtuPresentMixin.java",
            "com/muoniumplayer/mixin/HudFrameMixin.java",
            "com/muoniumplayer/mixin/DxWindowMixin.java",
            "com/muoniumplayer/mixin/GlSurfaceMixin.java",
            "com/muoniumplayer/mixin/FrontendDeviceAccessor.java",
            "com/muoniumplayer/mixin/GlDeviceAccessor.java",
            "com/muoniumplayer/mixin/GlTextureAccessor.java",
            // 26.2 Blaze3D / 26.3 RenderPearl window, command encoder and texture APIs.
            "com/muoniumplayer/mixin/VulkanSurfaceMixin.java",
            "com/muoniumplayer/compat/vulkan/SkijaVulkanLayer.java",
            "com/muoniumplayer/compat/vulkan/VulkanLyricCanvas.java",
            "com/muoniumplayer/compat/mc/LyricTexture.java",
            "com/muoniumplayer/compat/vulkan/VulkanProbe.java",
            "com/muoniumplayer/mixin/RenderTargetPresentMixin.java",
            "com/muoniumplayer/mixin/MouseScrollMixin.java",
            "com/muoniumplayer/mixin/MouseButtonStateMixin.java",
            "com/muoniumplayer/mixin/MusicManagerAccessor.java",
            "com/muoniumplayer/mixin/MusicManagerDuckMixin.java",
            // --- 26.x 光影期直画：renderpearl 类路径 + GameRenderer 注入点，仅 26.2/26.3 ---
            "com/muoniumplayer/compat/mc/LyricPresentRenderer.java",
            "com/muoniumplayer/compat/mc/LyricDevice.java",
            "com/muoniumplayer/compat/mc/LyricBlaze3DRenderer.java",
            "com/muoniumplayer/compat/mc/WorldLyricsHudDraw.java",
            // --- 场景声学调试：声场射线可视化，MC 渲染 API 触点各树一份（暂仅 26.3）---
            "com/muoniumplayer/compat/mc/AcousticsDebugLoader.java",
            "com/muoniumplayer/compat/mc/AcousticsRayDebugRenderer.java",
            "com/muoniumplayer/mixin/GameRendererRenderLevelMixin.java",
            "com/muoniumplayer/mixin/GameRendererAccessor.java",
            // --- 3D 歌词晕格加色：RenderType.create 包私有 accessor（仅 26.2/26.3）---
            "com/muoniumplayer/mixin/RenderTypeAccessors.java",
            // --- 同上的 1.21.10 世代形态：四参 create(String,int,RenderPipeline,
            //     CompositeState) 在 1.21.10 起也包私有，签名与 26.x 的
            //     create(String,RenderSetup) 不同形，无法与上一行共用一份（仅 1.21.10）---
            "com/muoniumplayer/mixin/RenderTypeCreateAccessor.java",
            "com/muoniumplayer/mixin/ProjectionMatrixBufferMixin.java",
            // 26.1.2 / 26.2 的视图矩阵局部复用，26.3 / 26.4 的区块命令缓存。
            "com/muoniumplayer/mixin/SectionDrawMixin.java",
            "com/muoniumplayer/mixin/SectionMeshMixin.java",
            "com/muoniumplayer/compat/mc/SectionDrawCache.java",
            // 26.3 uses RenderPearl's single-key cache. 26.4+ also keys by subpass.
            "com/muoniumplayer/compat/mc/RuntimePipelines.java",
            // --- 通透模式：果冻压缩注入点两代不同形 —— 26.x extract/submit 状态架构，
            //     1.20.1~1.21.11 的 EntityRenderDispatcher.render(...)（暂仅 26.3）---
            "com/muoniumplayer/mixin/TransparentEntityMixin.java",
            "com/muoniumplayer/mixin/TransparentCameraMixin.java",
            // --- 卡点运镜：相机接管、FOV、输入与 HUD 描述符各树维护；场景触点留 compat ---
            "com/muoniumplayer/mixin/CineKeyboardMixin.java",
            "com/muoniumplayer/mixin/CineMouseMixin.java",
            "com/muoniumplayer/mixin/CineCameraMixin.java",
            "com/muoniumplayer/mixin/CineFovMixin.java",
            "com/muoniumplayer/mixin/CineHudMixin.java",
            "com/muoniumplayer/compat/mc/CineProbe.java",
            // --- 陀螺模式：节拍步进的人物旋转。双段式树在 extract 给
            //     LivingEntityRenderState.bodyRot 加差值（名牌挂点纯 Y 偏移、名牌朝向
            //     另由相机四元数决定，都不吃这字段）；单段式树走 pose 括号，两代不同形 ---
            "com/muoniumplayer/mixin/SpinEntityMixin.java",
            // --- 陀螺模式·发包静默档：sendPosition 内 getYRot 读取替换，注入点逐树
            //     反汇编确认过形状（4~5 处读取点），七树同文 ---
            "com/muoniumplayer/mixin/SpinPacketMixin.java",
            // --- 陀螺模式·头乱晃（单段式）：包住 setupAnim 给头部件叠 yaw/pitch；
            //     双段式树不需要（头部差值直接进渲染态 yRot/xRot，见 SpinEntityMixin）---
            "com/muoniumplayer/mixin/SpinHeadMixin.java",
            // --- 3D 歌词「永远最上层」：renderLevel RETURN 注入点各代一份。
            //     1.20.1 的 Fabric LAST 落在 renderChunkDebugInfo（renderLevel 内部、
            //     Fabulous 半透明合成之前），水/玻璃会盖住歌词；这颗 mixin 把绘制
            //     挪到 renderLevel 真正返回之后（仅 1.20.1）---
            "com/muoniumplayer/mixin/LevelRendererLateStageMixin.java",
            // --- 边下边播：26.x（Java 25）的 Arena 映射后端。共享层回落 MappedProgressivePcmStorage，
            //     所以这里只是「这两棵树用确定性 unmap」的版本差异，不是功能开关（仅 26.2/26.3）---
            "repackage/com/jsyn/data/Java25ProgressivePcmStorage.java",
            "com/muoniumplayer/party/net/MpPayloads.java"));

    /** 七棵树各自的版本差异测试（ProjectPaths 例外，它已经收进共享层）。 */
    private static final Set<String> REQUIRED_TEST_JAVA = new LinkedHashSet<String>(Arrays.asList(
            "com/muoniumplayer/compat/lwjgl2/Lwjgl2KeycodeProbeTest.java",
            "com/muoniumplayer/core/update/UpdateCheckStaticTest.java",
            "com/muoniumplayer/render/skija/RenderLayerStaticTest.java"));

    /** 只在该版本才有的移植/探针测试。 */
    private static final Set<String> OPTIONAL_TEST_JAVA = new LinkedHashSet<String>(Arrays.asList(
            "com/muoniumplayer/LoaderDependencyStaticTest.java",
            "com/muoniumplayer/MultiLoaderStaticTest.java",
            "com/muoniumplayer/Port1211StaticTest.java",
            "com/muoniumplayer/Port12110StaticTest.java",
            "com/muoniumplayer/render/skija/Port2612StaticTest.java",
            "com/muoniumplayer/render/skija/Port121StaticTest.java",
            "com/muoniumplayer/render/skija/Port262StaticTest.java",
            "com/muoniumplayer/render/skija/Port263StaticTest.java",
            "com/muoniumplayer/render/skija/Port264StaticTest.java",
            // 26.x present/NativeImage 接口不同于旧树，仅主开发树运行真实版本探针。
            "com/muoniumplayer/compat/mc/LyricPresentRendererUploadTest.java",
            "com/muoniumplayer/compat/d3d12/DxInteropTest.java",
            "com/muoniumplayer/compat/mc/WorldBillboardCanvasPixelsTest.java",
            // 26.3 的按区块记录和 26.4 的按层记录需要分别核对 DynamicGpuData。
            "com/muoniumplayer/compat/mc/SectionDrawCacheTest.java",
            // 26.3 树内字形图集页的像素/上传守卫：直接构造原版 NativeImage，并钉住 26.x
            // writeToTexture 子矩形重载的调用形态；NativeImage 接口与各树的 Bridge 实现都不同，
            // 只在主开发树运行。2026-12-11 文件已入库但漏登记，守卫一直红；2026-12-12 补登。
            "com/muoniumplayer/compat/mc/LyricGlyphAtlasBridgePixelsTest.java",
            // 并行用户测试：只依赖 26.3 树内包可见的 WorldBillboard.CanvasPictureCache；
            // 其余六树未定义该内部 API。检查 Picture/纹理身份、像素尺寸及失效契约。
            // 仅登记版本归属，不代表本次已运行，也不属于设置中心验证成果。
            "com/muoniumplayer/compat/mc/WorldBillboardCanvasPictureCacheTest.java",
            "com/muoniumplayer/render/skija/SkijaTrailGpuTest.java",
            // 26.3 SDL3 上对照原分块笔画和世界网格，两路都包含最终纹理采样。
            "com/muoniumplayer/render/skija/HuiguangRibbonGpuTest.java",
            "com/muoniumplayer/core/lyrics3d/SonnetGpuProbeTest.java",
            // SPlayer 全局设置弹层的 raster 探针：同样依赖本树 Minecraft/Screen 夹具与 Windows 原生 Skija。
            // 只验证首帧行布局与版式，登记不代表游戏内交互已验收。
            "com/muoniumplayer/core/screens/ncm/SPlayerSettingsRenderProbeTest.java",
            // 设置弹层「搜索结果」的 raster 探针：同一夹具；验证结果行带行内控件、不重叠、
            // 点行内开关不触发跳转，并出图。登记不代表游戏内交互已验收。
            "com/muoniumplayer/core/screens/ncm/SPlayerSettingsSearchProbeTest.java",
            // 搜索弹窗的 raster 探针：同样依赖本树 Minecraft/Screen 夹具与 Windows 原生 Skija。
            // 只验证历史标签流与热搜双列的版式，登记不代表游戏内交互已验收。
            "com/muoniumplayer/core/screens/ncm/MusicSearchOverlayRenderProbeTest.java",
            // SPlayer 播放栏两个浮层（音量悬停浮层、播放列表弹层）的 raster 探针：
            // 同样依赖本树 Minecraft/Screen 夹具与 Windows 原生 Skija，只出图供人眼核对几何，
            // 不做像素断言。登记不代表游戏内交互已验收。
            "com/muoniumplayer/core/screens/ncm/panels/ControlsBarRenderProbeTest.java",
            // 搜索结果页的 raster 探针：同样依赖本树 Minecraft/Screen 夹具与 Windows 原生 Skija。
            // 只验证 STabs 页签几何与 SongList 序号列居中，登记不代表游戏内交互已验收。
            "com/muoniumplayer/core/screens/ncm/panels/MusicSearchResultsPanelRenderProbeTest.java",
            // 歌单页「批量管理」的 raster 探针：同样依赖本树夹具与 Windows 原生 Skija。进批量模式后
            // 真渲染、真点击（勾选 / 全选 / 反选 / 退出），登记不代表游戏内交互已验收。
            "com/muoniumplayer/core/screens/ncm/panels/PlaylistBatchRenderProbeTest.java",
            "com/muoniumplayer/render/skija/RasterFrames.java"));

    private static final List<String> LOADER_SYMBOLS = Arrays.asList(
            "net.fabricmc.", "net.neoforged.", "net.minecraftforge.", "cpw.mods.");

    @Test
    @DisplayName("Coverflow 界面、专辑分组和淡入速度契约由七树共享")
    void coverflowAndAnimationTestsAreShared() {
        for (String name : List.of("CoverflowOverlay.java", "CoverflowAlbums.java")) {
            Path relative = Paths.get("com/muoniumplayer/core/screens/ncm", name);
            assertTrue(Files.isRegularFile(ProjectPaths.sharedJava().resolve(relative)), name);
            assertFalse(Files.exists(ProjectPaths.versionJava().resolve(relative)), name);
        }
        for (String name : List.of("settings/PlayerFadeSpeedProbeTest.java",
                "rendering/animation/AnimationSpeedStaticTest.java", "screens/ncm/CoverflowAlbumsTest.java")) {
            Path relative = Paths.get("com/muoniumplayer/core", name);
            assertTrue(Files.isRegularFile(commonTestJava().resolve(relative)), name);
            assertFalse(Files.exists(testJavaRoot().resolve(relative)), name);
        }
    }

    @Test
    @DisplayName("共享根与本树根没有同名文件 —— 类重复不该等到编译才发现")
    void noClassExistsInBothRoots() throws IOException {
        Set<Path> common = filesUnder(ProjectPaths.sharedJava());
        List<String> both = new ArrayList<String>();
        for (Path treeFile : filesUnder(ProjectPaths.versionJava())) {
            Path relative = ProjectPaths.versionJava().relativize(treeFile);
            if (common.contains(ProjectPaths.sharedJava().resolve(relative))) {
                both.add(relative.toString().replace('\\', '/'));
            }
        }
        assertTrue(both.isEmpty(), "这些类在共享层和本树各有一份，javac 会报重复类。"
                + "要么删掉本树那份回到共享层，要么整族搬回本树：\n" + String.join("\n", both));
    }

    @Test
    @DisplayName("本树构建与元数据不接入 Kotlin 编译、前置或源根")
    void kotlinPrerequisiteIsRemovedFromBuildAndMetadata() throws IOException {
        String toml = ProjectPaths.loaderDir().getFileName().toString().equals("forge")
                ? "mods.toml" : "neoforge.mods.toml";
        List<Path> files = Arrays.asList(
                ProjectPaths.versionRoot().resolve("settings.gradle"),
                ProjectPaths.versionRoot().resolve("build.gradle"),
                ProjectPaths.versionRoot().resolve("gradle.properties"),
                ProjectPaths.fabric().resolve("build.gradle"),
                ProjectPaths.loaderDir().resolve("build.gradle"),
                ProjectPaths.fabric().resolve("src/main/resources/fabric.mod.json"),
                ProjectPaths.loaderDir().resolve("src/main/resources/META-INF").resolve(toml));
        List<String> offenders = new ArrayList<String>();
        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            if (text.contains("kotlin")) {
                offenders.add(file.toString());
            }
        }
        assertTrue(offenders.isEmpty(), "这些构建或元数据文件仍在声明 Kotlin：\n"
                + String.join("\n", offenders));
        assertFalse(Files.exists(ProjectPaths.repoRoot().resolve("gradle/kotlin-support.gradle")),
                "共享 Kotlin 构建脚本已移除，不得加回");
        Path smokeDir = ProjectPaths.repoRoot().resolve("gradle/kotlin-smoke");
        assertFalse(Files.isDirectory(smokeDir) && !filesUnder(smokeDir).isEmpty(),
                "Kotlin smoke 源集已移除，不得加回");
    }

    @Test
    @DisplayName("生产源码里没有 Kotlin 文件或 Kotlin 源根")
    void productionSourcesAreJavaOnly() throws IOException {
        List<String> offenders = new ArrayList<String>();
        for (Path root : ProjectPaths.javaRoots()) {
            for (Path file : filesUnder(root)) {
                if (file.getFileName().toString().endsWith(".kt")) {
                    offenders.add(file.toString());
                }
            }
        }
        List<Path> kotlinRoots = Arrays.asList(
                ProjectPaths.repoRoot().resolve("muonium-common/src/main/kotlin"),
                ProjectPaths.repoRoot().resolve("muonium-common/src/test/kotlin"),
                ProjectPaths.repoRoot().resolve("mpparty-common/src/main/kotlin"),
                ProjectPaths.repoRoot().resolve("mpserver-core/src/main/kotlin"),
                ProjectPaths.versionRoot().resolve("src/main/kotlin"),
                ProjectPaths.versionRoot().resolve("src/test/kotlin"),
                ProjectPaths.fabric().resolve("src/main/kotlin"),
                ProjectPaths.loaderDir().resolve("src/main/kotlin"));
        for (Path root : kotlinRoots) {
            if (Files.isDirectory(root) && !filesUnder(root).isEmpty()) {
                offenders.add(root.toString());
            }
        }
        assertTrue(offenders.isEmpty(), "七树已移除 Kotlin 前置，生产源码不得再放 .kt：\n"
                + String.join("\n", offenders));
    }

    @Test
    @DisplayName("源码枚举只认 .java，.kt 不再算构建输入")
    void sourceEnumerationIsJavaOnly() throws IOException {
        List<Path> files = ProjectPaths.allSourceFiles();
        assertTrue(files.containsAll(ProjectPaths.allJavaFiles()));
        assertEquals(ProjectPaths.javaRoots(), ProjectPaths.sourceRoots());
        assertFalse(ProjectPaths.isSourceFile(Paths.get("Example.kt")));
        assertFalse(ProjectPaths.isSourceFile(Paths.get("build.gradle.kts")));
    }

    @Test
    @DisplayName("本树 src/main/java 只许放版本差异层 —— 别把共享文件复制回来")
    void versionMainRootOnlyHoldsRetainedFiles() throws IOException {
        checkOnlyExpected(ProjectPaths.versionJava(), "src/main/java",
                union(REQUIRED_MAIN_JAVA, OPTIONAL_MAIN_JAVA));
    }

    @Test
    @DisplayName("单键管线缓存的运行期适配只属于 26.3")
    void runtimePipelineAdapterBelongsToItsRenderPearlVersion() {
        Path adapter = ProjectPaths.versionJava().resolve("com/muoniumplayer/compat/mc/RuntimePipelines.java");
        assertEquals("26.3".equals(ProjectPaths.versionRoot().getFileName().toString()),
                Files.isRegularFile(adapter), adapter.toString());
    }

    @Test
    @DisplayName("本树 src/test/java 只许放版本差异测试")
    void versionTestRootOnlyHoldsRetainedTests() throws IOException {
        checkOnlyExpected(testJavaRoot(), "src/test/java",
                union(REQUIRED_TEST_JAVA, OPTIONAL_TEST_JAVA));
    }

    @Test
    @DisplayName("清单里标「七树都要」的文件，本树确实有一份")
    void requiredRetainedFilesArePresent() throws IOException {
        List<String> missing = new ArrayList<String>();
        for (String rel : REQUIRED_MAIN_JAVA) {
            if (!Files.isRegularFile(ProjectPaths.versionJava().resolve(Paths.get(rel)))) {
                missing.add(rel);
            }
        }
        for (String rel : REQUIRED_TEST_JAVA) {
            if (!Files.isRegularFile(testJavaRoot().resolve(Paths.get(rel)))) {
                missing.add(rel);
            }
        }
        assertTrue(missing.isEmpty(), "留守清单说这些文件各树都有一份，本树却没有 —— "
                + "是被搬进共享层了吗？那这张表要一起删：\n" + String.join("\n", missing));
    }

    @Test
    @DisplayName("共享层保持版本中立：不许出现加载器符号")
    void sharedLayerHasNoLoaderSymbols() throws IOException {
        List<String> offenders = new ArrayList<String>();
        for (Path file : filesUnder(ProjectPaths.sharedJava())) {
            String code = Files.readString(file, StandardCharsets.UTF_8);
            for (String symbol : LOADER_SYMBOLS) {
                if (code.contains("import " + symbol)) {
                    offenders.add(ProjectPaths.sharedJava().relativize(file) + " -> " + symbol);
                }
            }
        }
        assertTrue(offenders.isEmpty(), "共享层一旦 import 加载器的类，另一个加载器那侧就编不过；"
                + "这类代码属于各树的 fabric/ 与 neoforge/ 外壳：\n" + String.join("\n", offenders));
    }

    @Test
    @DisplayName("共享层扛着大头，本树只剩差异层 —— 搬反了会立刻红")
    void sharedRootsCarryTheBulk() throws IOException {
        int sharedMain = filesUnder(ProjectPaths.sharedJava()).size();
        int treeMain = filesUnder(ProjectPaths.versionJava()).size();
        int sharedTest = filesUnder(commonTestJava()).size();
        assertTrue(sharedMain > 700, "共享层只有 " + sharedMain
                + " 个主源码文件，与「中立部分全部进共享」不符");
        assertTrue(treeMain <= REQUIRED_MAIN_JAVA.size() + OPTIONAL_MAIN_JAVA.size(),
                "本树版本差异层有 " + treeMain + " 个文件，超出留守清单");
        assertTrue(sharedTest > 90, "共享测试根只有 " + sharedTest + " 个文件，七树共用的断言不该这么少");
    }

    @Test
    @DisplayName("两个加载器都把共享根挂进了 sourceSets")
    void bothLoadersWireSharedRoots() throws IOException {
        List<String> loaders = new ArrayList<String>();
        loaders.add("fabric");
        loaders.add(ProjectPaths.loaderDir().getFileName().toString());
        for (String loader : loaders) {
            String build = Files.readString(ProjectPaths.versionRoot().resolve(loader)
                    .resolve("build.gradle"), StandardCharsets.UTF_8);
            assertTrue(build.contains("rootProject.file('../muonium-common/src/main/java')"),
                    loader + "/build.gradle 没挂共享主体根：版本差异层会被单独编译，共享代码根本不参与");
            assertTrue(build.contains("rootProject.file('../muonium-common/src/main/resources')"),
                    loader + "/build.gradle 没挂共享资源根：字体与纹理会找不到");
            if (loader.equals("fabric")) {
                assertTrue(build.contains("rootProject.file('../muonium-common/src/test/java')"),
                        "fabric/build.gradle 没挂共享测试根：七树共用的断言一条都不会跑");
            }
        }
    }

    @Test
    @DisplayName("字体只存在于共享层 —— 主包图标字体 3 份 + 测试夹具 4 份")
    void fontsLiveOnlyInSharedLayer() throws IOException {
        long inTree = filesUnder(ProjectPaths.versionResources()).stream()
                .filter(p -> p.toString().replace('\\', '/').contains("muonium/fonts/"))
                .count();
        assertEquals(0, inTree, "各树 src/main/resources 里还留着字体，共享层那份就没生效");
        long inShared = filesUnder(ProjectPaths.sharedResources()).stream()
                .filter(p -> p.toString().replace('\\', '/').contains("muonium/fonts/"))
                .count();
        // 2026-12-08 文本字体（苹方/SF Pro）移到 src/test/resources 做测试夹具、正文改走
        // 系统字体栈后，主包只剩三个图标字体（icomoon / music / 合并的 muonium-icons）。
        assertEquals(3, inShared, "共享层主资源的字体应为 3 份图标字体，多了少了都说明资源漂移");
        long inTestShared = filesUnder(ProjectPaths.repoRoot().resolve(
                java.nio.file.Paths.get("muonium-common", "src", "test", "resources"))).stream()
                .filter(p -> p.toString().replace('\\', '/').contains("muonium/fonts/"))
                .count();
        assertEquals(4, inTestShared, "共享层测试资源应带 4 份文本字体夹具（苹方两份 + SF Pro 两份）");
    }

    private static void checkOnlyExpected(Path root, String label, Set<String> allowed)
            throws IOException {
        List<String> unexpected = new ArrayList<String>();
        for (Path file : filesUnder(root)) {
            String rel = root.relativize(file).toString().replace('\\', '/');
            if (!allowed.contains(rel)) {
                unexpected.add(rel);
            }
        }
        assertTrue(unexpected.isEmpty(), label + " 里出现了不在留守清单中的文件："
                + String.join(", ", unexpected)
                + " —— 它要么本该进 muonium-common（复制回来的旧副本，删掉），"
                + "要么先登记进 SharedLayoutStaticTest 与 tools/share-trees.py 的 REASONS 并写明为什么不能共享");
    }

    private static Path testJavaRoot() {
        return ProjectPaths.versionRoot().resolve(Paths.get("src", "test", "java"));
    }

    private static Path commonTestJava() {
        return ProjectPaths.repoRoot().resolve("muonium-common")
                .resolve(Paths.get("src", "test", "java"));
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> all = new LinkedHashSet<String>(a);
        all.addAll(b);
        return all;
    }

    @Test
    @DisplayName("运行期的共享入口、资源清单和两个宿主必须同时接入")
    void runtimeEntryFollowsTheMainJar() throws IOException {
        Path version = ProjectPaths.versionRoot();
        Path repo = ProjectPaths.repoRoot();
        Path runtime = repo.resolve("muonium-common/src/runtime/java");
        assertTrue(Files.readString(version.resolve("build.gradle")).contains("../gradle/player-runtime.gradle"));
        String build = Files.readString(repo.resolve("gradle/player-runtime.gradle"));
        for (String required : List.of("muonium-common/src/runtime/java", "Muonium-Minecraft",
                "Muonium-Loader", "Agent-Class", "META-INF/muonium/runtime-resources.json")) {
            assertTrue(build.contains(required), required);
        }
        for (String name : List.of("live/PlayerAgent", "live/WindowEvents", "live/WorldEvents", "live/ControlEvents",
                "live/CameraEvents", "live/EntityEvents", "compat/mc/RuntimeCamera", "compat/mc/RuntimePlayer",
                "compat/mc/RuntimeControls", "compat/mc/RuntimeAssets")) {
            String path = "com/muoniumplayer/" + name + ".java";
            assertTrue(Files.isRegularFile(runtime.resolve(path)), path);
            assertFalse(Files.exists(ProjectPaths.sharedJava().resolve(path)), path);
            assertFalse(Files.exists(ProjectPaths.versionJava().resolve(path)), path);
        }
        for (Path source : filesUnder(runtime)) {
            if (!source.toString().endsWith(".java")) continue;
            String code = Files.readString(source);
            for (String symbol : LOADER_SYMBOLS) assertFalse(code.contains(symbol), source + " -> " + symbol);
        }
        for (Path platform : List.of(ProjectPaths.fabric(), ProjectPaths.loaderDir())) {
            String entry = switch (platform.getFileName().toString()) {
                case "fabric" -> "FabricLivePlayer";
                case "neoforge" -> "NeoForgeLivePlayer";
                case "forge" -> "ForgeLivePlayer";
                default -> throw new AssertionError(platform);
            };
            Path file = platform.resolve("src/main/java/com/muoniumplayer/live/" + entry + ".java");
            String code = Files.readString(file);
            assertTrue(code.contains("RuntimePlayer.prepare("), file.toString());
            assertTrue(code.contains("RuntimePlayer.control("), file.toString());
        }
    }

    private static Set<Path> filesUnder(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return new LinkedHashSet<Path>();
        }
        List<Path> all = new ArrayList<Path>();
        Files.walkFileTree(root, new java.nio.file.SimpleFileVisitor<Path>() {
            @Override
            public java.nio.file.FileVisitResult visitFile(Path file,
                    java.nio.file.attribute.BasicFileAttributes attrs) {
                all.add(file);
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
        return all.stream().collect(Collectors.toCollection(LinkedHashSet::new));
    }
}

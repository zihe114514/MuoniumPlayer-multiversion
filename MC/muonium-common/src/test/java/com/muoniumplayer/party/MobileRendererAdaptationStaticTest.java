package com.muoniumplayer.party;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 钉住「移动端渲染器适配」在七棵树上的接线。
 *
 * <p>共享层（识别器 / 三档玻璃 / 提示路由 / Door B）只写一份。各树留一份的只剩
 * {@code RenderLayerNotice}——哪棵树忘了委托文案，这里红。</p>
 *
 * <p>{@code HudConfig} / {@code HudSettingsModel} 自 2026-11-28 起也是共享根的一份，
 * 所以「实验开关的字段、load/save、条目」只需在那一处核对：它对七棵树同时生效。</p>
 */
class MobileRendererAdaptationStaticTest {

    private static final List<String> TREES = List.of(
            "1.20.1 recode", "1.21.1", "1.21.10", "1.21.11 recode", "26.1.2", "26.2", "26.3", "26.4", "26.4.1");

    private static String read(String first, String... more) throws Exception {
        Path p = ProjectPaths.repoRoot();
        for (String segment : Paths.get(first, more).toString().replace('\\', '/').split("/")) {
            p = p.resolve(segment);
        }
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    /** 共享根里的一份源码；找不到就直接失败，别让后面的断言报成别的错。 */
    private static String shared(String... path) throws Exception {
        Path file = ProjectPaths.sharedJava();
        for (String segment : path) file = file.resolve(segment);
        assertTrue(Files.isRegularFile(file), "共享根缺少 " + file);
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    @Test
    void sharedConfigCarriesExperimentalGlassKey() throws Exception {
        String cfg = shared("com", "muoniumplayer", "core", "settings", "HudConfig.java");
        assertTrue(cfg.contains("public static boolean glassMobileExperimental"),
                "HudConfig 缺 glassMobileExperimental 键");
        assertTrue(cfg.contains("glassMobileExperimental = getBoolean(o, \"glassMobileExperimental\""),
                "HudConfig load 缺 glassMobileExperimental");
        assertTrue(cfg.contains("o.addProperty(\"glassMobileExperimental\", glassMobileExperimental);"),
                "HudConfig save 缺 glassMobileExperimental");
        assertTrue(cfg.contains("GlassMobileTier.setUserOptIn(glassMobileExperimental);"),
                "HudConfig load 后必须把 opt-in 推给 GlassMobileTier");
    }

    @Test
    void sharedModelExposesExperimentalToggleAndLockByHardDisabled() throws Exception {
        String model = shared("com", "muoniumplayer", "core", "screens", "hud", "HudSettingsModel.java");
        model += shared("com", "muoniumplayer", "core", "screens", "hud", "AppearanceHudSection.java");
        assertTrue(model.contains("HudConfig.glassMobileExperimental"),
                "HudSettingsModel 缺「真玻璃（实验）」开关条目");
        assertTrue(model.contains("GlassMobileTier.hardDisabled()"),
                "材质组锁死必须用 hardDisabled()——"
                            + "用 active() 会把实验开关一起锁死，用户永远点不到");
    }

    @Test
    void fiveTreesDelegateRendererAdviceToSharedLayer() throws Exception {
        for (String tree : TREES) {
            String notice = read(tree, "src", "main", "java", "com", "muoniumplayer",
                    "core", "screens", "RenderLayerNotice.java");
            assertTrue(notice.contains("RendererAdviceLines.of("),
                    tree + " RenderLayerNotice 必须委托共享文案构建器（防五份文案漂移）");
            assertTrue(notice.contains("MobileRendererEnv.current().kind().id"),
                    tree + " RenderLayerNotice 必须把识别到的渲染器传给共享层");
        }
        // 旧的一刀切文案不应再硬编码在树里。
        for (String tree : TREES) {
            String notice = read(tree, "src", "main", "java", "com", "muoniumplayer",
                    "core", "screens", "RenderLayerNotice.java");
            assertTrue(!notice.contains("渲染器请选 MobileGlues"),
                    tree + " 不应再硬编码 MobileGlues 文案（交给 RendererAdviceLines 路由）");
        }
    }

    @Test
    void sharedLayerPins() throws Exception {
        String tier = read("muonium-common", "src", "main", "java", "com", "muoniumplayer",
                "core", "rendering", "GlassMobileTier.java");
        assertTrue(tier.contains("hardDisabled()") && tier.contains("setUserOptIn("),
                "GlassMobileTier 必须提供 hardDisabled 与 setUserOptIn");
        assertTrue(tier.contains("active()"),
                "active() 语义必须保留（GlassLook/GlassBackdrop 等调用点零改动的前提）");
        String env = read("muonium-common", "src", "main", "java", "com", "muoniumplayer",
                "core", "rendering", "MobileRendererEnv.java");
        for (String lib : new String[]{"libmobileglues.so", "libMobileGL.so", "libng_gl4es.so",
                "libgl4es_114.so", "libglxshim.so", "libOSMesa"}) {
            assertTrue(env.contains(lib), "识别器缺判据 " + lib);
        }
        assertTrue(env.contains("muonium.renderer.override"),
                "识别器必须留 JVM 属性逃生门");
    }
}

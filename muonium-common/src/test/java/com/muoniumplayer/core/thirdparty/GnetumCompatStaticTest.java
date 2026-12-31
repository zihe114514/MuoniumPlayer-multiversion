package com.muoniumplayer.core.thirdparty;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GnetumCompatStaticTest {

    /** 26.3 从原版 HUD 外层驱动，其余现代树在播放器 HUD 回调内接入。 */
    private static final String[] TREES = {
            "1.20.1 recode", "1.21.1", "1.21.10", "1.21.11 recode", "26.1.2", "26.2", "26.3", "26.4", "26.4.1"};

    public static final class FakeGnetum {
        public static boolean rendering;
        public static Object currentElement;
        static Object disabled;
        static int calls;

        public static void disableCachingForCurrentElement(String reason) {
            assertFalse(reason.isBlank());
            disabled = currentElement;
            calls++;
        }
    }

    @Test
    void followsCurrentElementOnlyDuringGnetumRendering() throws ReflectiveOperationException {
        GnetumCompat.Hook hook = new GnetumCompat.Hook(FakeGnetum.class);
        FakeGnetum.calls = 0;
        FakeGnetum.rendering = false;
        FakeGnetum.currentElement = "unrelated";
        hook.disableCurrent();
        FakeGnetum.rendering = true;
        FakeGnetum.currentElement = null;
        hook.disableCurrent();
        assertEquals(0, FakeGnetum.calls);

        // 旧版的监听器键、新版的元素对象，以及重载后新建的对象。
        for (Object element : new Object[] {"muonium", new Object(), new Object()}) {
            FakeGnetum.currentElement = element;
            hook.disableCurrent();
            assertEquals(element, FakeGnetum.disabled);
        }
        assertEquals(3, FakeGnetum.calls);
    }

    @Test
    void noLoaderSymbolsOrConfigurationWrites() throws IOException {
        String src = read(ProjectPaths.sourceFile(
                Paths.get("com", "muoniumplayer", "core", "thirdparty", "GnetumCompat.java")));
        for (String forbidden : new String[] {"net.fabricmc", "net.neoforged", "net.minecraftforge",
                "cpw.mods", "ModList", "FabricLoader", "java.nio.file", "java.io.", "gnetum.json",
                "GnetumConfig", "_unknown_listeners_", "gnetum_unknown", "printMessage"}) {
            assertFalse(src.contains(forbidden), forbidden);
        }
        assertTrue(src.contains("Class.forName(\"me.decce.gnetum.Gnetum\""));
        assertTrue(src.contains("catch (ClassNotFoundException"));
        assertTrue(src.contains("if (hook == null) return;"));
        assertTrue(src.contains("hook = null;"));
        assertEquals(1, countOf(src, "getMethod("));
    }

    @Test
    @DisplayName("26.3 只在外层提取一次，其余车道只在播放器 HUD 回调内请求退出缓存")
    void wiringIsInPlaceOnEveryTree() throws IOException {
        for (String tree : TREES) {
            Path client = ProjectPaths.repoRoot().resolve(Paths.get(
                    tree, "src", "main", "java", "com", "muoniumplayer", "MuoniumPlayerClient.java"));
            assertTrue(Files.isRegularFile(client), "树缺 MuoniumPlayerClient: " + client);
            String text = new String(Files.readAllBytes(client), StandardCharsets.UTF_8);
            if (tree.equals("26.3")) {
                assertFalse(text.contains("GnetumCompat"));
                Path java = client.getParent();
                String frame = Files.readString(java.resolve("mixin/HudFrameMixin.java"));
                assertTrue(frame.contains("At.Shift.AFTER"));
                String startup = Files.readString(java.resolve("mixin/StartupGateMixin.java"));
                assertTrue(startup.contains("cookie.quickPlayData().isEnabled()"));
                assertTrue(startup.contains(".schedule(next)") && startup.contains("StartupRecovery.required()"));
                String gate = Files.readString(ProjectPaths.repoRoot().resolve(
                        "26.3/neoforge/src/main/java/com/muoniumplayer/mixin/HudLayerGateMixin.java"));
                assertTrue(gate.contains("renderInner") && gate.contains("setHudLayersCanceled(true)")
                        && gate.contains("setHudLayersCanceled(false)"));
                assertTrue(text.contains("hudLayersCanceled ||") && text.contains("hud.isHidden()"));
                assertEquals(2, frame.split("\\.onHudRender\\(", -1).length);
                for (String loader : new String[] {"fabric", "neoforge"}) {
                    Path root = ProjectPaths.repoRoot().resolve(tree).resolve(loader).resolve("src/main");
                    String config = Files.readString(root.resolve("resources/muonium.mixins.json"));
                    assertTrue(config.contains("HudFrameMixin"));
                    assertEquals(loader.equals("neoforge"), config.contains("HudLayerGateMixin"));
                    String entry = Files.readString(root.resolve("java/com/muoniumplayer").resolve(
                            loader.equals("fabric") ? "MuoniumPlayerMod.java" : "loader/neoforge/MuoniumPlayerNeoForge.java"));
                    assertFalse(entry.contains(".onHudRender(") || entry.contains("GnetumCompat"));
                    assertTrue(entry.contains(".onRenderLayerNotice("));
                    assertTrue(entry.contains("setDeferQuickPlay(") && entry.contains("\"gnetum\""));
                }
                continue;
            }
            assertFalse(text.contains("GnetumCompat.clientTick("), tree);
            String hook = "GnetumCompat.onHudRender();";
            assertEquals(1, countOf(text, hook), tree);
            int hud = text.indexOf("public void onHudRender() {");
            int call = text.indexOf(hook);
            assertTrue(hud >= 0 && call > hud && call < text.indexOf("\n    }", hud), tree);
            assertTrue(text.substring(hud, call).contains("if (hudRenderDisabled) return;"), tree);
        }
    }

    private static int countOf(String text, String needle) {
        int count = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
    }

    private static String read(Path path) throws IOException {
        assertTrue(Files.exists(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}

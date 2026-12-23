package com.muoniumplayer.core.input;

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

/**
 * 播放快捷键跨菜单生效的接线守卫（issue #57）。
 *
 * <p>原版只在<b>没有任何界面打开</b>时调用 {@code KeyMapping.click}，tick 里轮询
 * {@code consumeClick()} 在主菜单 / 暂停菜单 / 设置页永远拿不到按键。现在的形状是：
 * 六棵树各一枚 {@code MusicKeybindMixin} 挂 {@code KeyboardHandler#keyPress} 的 HEAD,
 * 把原始按键的键名交给共享 {@link MusicKeybindDispatch}；1.20.1 例外 —— Forge 47 不读
 * {@code mods.toml} 的 {@code [[mixins]]}、发布 jar 也没有 {@code MixinConfigs} 清单属性，
 * 整树 mixin 在 Forge 生产环境不加载（用户实测主菜单按键无反应，Forge {@code debug.log}
 * 里本 mod 的容器没有注册任何 mixin 配置），所以那里改由树内 {@code MusicKeyPolling}
 * 每 tick 读硬件键态、取按下沿。绑定注册在各树 {@code MuoniumPlayerClient.createKeyMappings()}。
 * 这里钉住三件容易在移植时丢掉的事：各树触发路径正确、九条动作每树都注册、旧 tick 轮询不再残留。</p>
 */
class MusicKeybindStaticTest {

    private static final String[] TREES = {
            "1.20.1 recode", "1.21.1", "1.21.10", "1.21.11 recode", "26.1.2", "26.2", "26.3", "26.4"
    };

    /** 1.20.1 是唯一不用 mixin 的树（Forge 侧 mixin 不加载），其余六树走 keyPress 注入。 */
    private static boolean usesMixin(String tree) {
        return !tree.equals("1.20.1 recode");
    }

    private static String read(Path file) throws IOException {
        assertTrue(Files.isRegularFile(file), "文件不存在: " + file);
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 注释里刻意保留旧写法作说明（例如「不再靠 tick 轮询 consumeClick」），扫描前先去掉。 */
    private static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    private static Path treeFile(String tree, String relative) {
        return ProjectPaths.repoRoot().resolve(tree).resolve(relative);
    }

    @Test
    @DisplayName("九树接入快捷键提示，轮询车道也监听 IRC 按下沿")
    void shortcutGuideHasHudAndInput() throws IOException {
        for (String tree : TREES) {
            checkGuide(tree, "src/main/java/com/muoniumplayer/", usesMixin(tree));
        }
        checkGuide("1.7.10-lwjgl3ify", "client/src/main/java/com/muoniumplayer/", false);
    }

    private static void checkGuide(String tree, String root, boolean mixin) throws IOException {
        String client = stripComments(read(treeFile(tree, root + "MuoniumPlayerClient.java")));
        assertTrue(client.contains("shortcuts.tick(") && client.contains("shortcuts.draw()"), tree);
        assertTrue(client.contains("shortcuts.press(name)"), tree);
        String handler = mixin ? "mixin/MusicKeybindMixin.java" : "compat/mc/MusicKeyPolling.java";
        String input = stripComments(read(treeFile(tree, root + handler)));
        assertTrue(input.contains("onShortcutPress(name)"), tree);
        if (!mixin) assertTrue(input.contains("watched.add(chat)"), tree);
    }

    @Test
    @DisplayName("每棵树都注册九条动作，且先 reset 再注册")
    void everyTreeRegistersEveryAction() throws IOException {
        for (String tree : TREES) {
            String client = stripComments(read(treeFile(tree,
                    "src/main/java/com/muoniumplayer/MuoniumPlayerClient.java")));
            int reset = client.indexOf("MusicKeybindDispatch.reset();");
            int first = client.indexOf("MusicKeybindDispatch.register(");
            assertTrue(reset >= 0 && first > reset,
                    tree + " 必须先 reset 再注册，重复建键时不能叠加");
            for (String action : new String[]{"OPEN_PLAYER", "PREVIOUS", "NEXT", "VOLUME_UP",
                    "VOLUME_DOWN", "TOGGLE_PAUSE", "QUICK_SEARCH", "AMBIENT_NOW", "SPEAKER_PLACE"}) {
                assertEquals(1, client.split("MusicKeybindDispatch.Action." + action, -1).length - 1,
                        tree + " 的 " + action + " 必须且只能注册一次");
            }
            assertFalse(client.contains("consumeClick()"),
                    tree + " 仍在 tick 里轮询 consumeClick：菜单里的按键永远拿不到");
            assertFalse(client.contains("if (keyOpenMusic == null)"),
                    tree + " 仍留着旧的按键闸：它会在世界外提前 return，跳过后续 tick");
            assertTrue(client.contains("MusicKeybindDispatch.drain();"),
                    tree + " 的 tick 必须执行入队的换屏动作（触发源只入队）");
            if (!usesMixin(tree)) {
                assertTrue(client.contains("MusicKeyPolling.poll("),
                        tree + " 必须每 tick 轮询硬件键态（本树不使用 mixin）");
            }
        }
    }

    @Test
    @DisplayName("范围语义：菜单可用的六条为 ANY，搜索/环境/声源不放到主菜单")
    void scopeMatchesMenuIntent() throws IOException {
        for (String tree : TREES) {
            String client = stripComments(read(treeFile(tree,
                    "src/main/java/com/muoniumplayer/MuoniumPlayerClient.java")));
            for (String action : new String[]{"OPEN_PLAYER", "PREVIOUS", "NEXT",
                    "VOLUME_UP", "VOLUME_DOWN", "TOGGLE_PAUSE"}) {
                int at = client.indexOf("Action." + action);
                assertTrue(at >= 0, tree + " 缺 " + action);
                int end = client.indexOf(";", at);
                String call = client.substring(at, end);
                assertTrue(call.contains("Scope.ANY"),
                        tree + " 的 " + action + " 必须在任意界面可用（issue #57 的诉求）");
            }
            int search = client.indexOf("Action.QUICK_SEARCH");
            assertTrue(client.substring(search, client.indexOf(";", search))
                            .contains("Scope.IN_WORLD_NO_SCREEN"),
                    tree + " 的快捷搜索需要岛的表面，只在世界内无界面时触发");
            for (String action : new String[]{"AMBIENT_NOW", "SPEAKER_PLACE"}) {
                int at = client.indexOf("Action." + action);
                assertTrue(client.substring(at, client.indexOf(";", at)).contains("Scope.IN_WORLD"),
                        tree + " 的 " + action + " 需要世界环境，主菜单不触发");
            }
        }
    }

    @Test
    @DisplayName("六树两加载器都注册 mixin 且描述符按代际正确；1.20.1 两侧都不注册")
    void mixinRegisteredWithVerifiedDescriptor() throws IOException {
        for (String tree : TREES) {
            String otherLoader = tree.startsWith("1.20.1") ? "forge" : "neoforge";
            for (String loader : new String[]{"fabric", otherLoader}) {
                String json = read(treeFile(tree,
                        loader + "/src/main/resources/muonium.mixins.json"));
                int registrations = json.split("\"MusicKeybindMixin\"", -1).length - 1;
                if (usesMixin(tree)) {
                    assertEquals(1, registrations,
                            tree + "/" + loader + " 的 mixin 配置必须且只能注册一次 MusicKeybindMixin");
                } else {
                    assertEquals(0, registrations,
                            tree + "/" + loader + " 不能用 mixin：Forge 47 不读 mods.toml 的 [[mixins]]，"
                                    + "注册了在 Forge 生产环境也不会加载（用户实测主菜单按键无反应）");
                }
            }

            if (!usesMixin(tree)) {
                continue;
            }
            String mixin = read(treeFile(tree,
                    "src/main/java/com/muoniumplayer/mixin/MusicKeybindMixin.java"));
            assertTrue(mixin.contains("@Mixin(KeyboardHandler.class)"),
                    tree + " 必须挂在 KeyboardHandler");
            boolean legacy = tree.equals("1.21.1");
            if (legacy) {
                assertTrue(mixin.contains("keyPress(JIIII)V") && mixin.contains("getKey(key, scancode)"),
                        tree + " 是五参 keyPress + getKey(int,int) 一代");
                assertTrue(mixin.contains("mc.getWindow().getWindow()"),
                        tree + " 的窗口句柄在 1.21.1 及更早是 getWindow()");
                assertTrue(mixin.contains("mc.screen"),
                        tree + " 的当前界面在 1.21.1 及更早是 mc.screen 字段");
                assertTrue(mixin.contains("canConsumeInput()"),
                        tree + " 必须用可接收输入的 EditBox 挡住打字");
            } else {
                assertTrue(mixin.contains("keyPress(JILnet/minecraft/client/input/KeyEvent;)V")
                                && mixin.contains("getKey(event)"),
                        tree + " 是 KeyEvent 一代");
                assertTrue(mixin.contains("mc.getWindow().handle()"),
                        tree + " 的窗口句柄从 1.21.10 起是 handle()");
            }
            if ((tree.equals("26.3") || tree.equals("26.4"))) {
                assertTrue(mixin.contains("isInputCaptured()"),
                        "26.3 有 Screen#isInputCaptured，直接复用原版判断");
            } else if (tree.equals("26.2")) {
                // Gui.screen()/gui.setScreen 从 26.2 起才存在；26.1.2 及更早仍是 mc.screen 字段。
                assertTrue(mixin.contains("mc.gui.screen()"),
                        "26.2 的当前界面在 Gui 上（mc.gui.screen()）");
                assertTrue(mixin.contains("canConsumeInput()"),
                        tree + " 必须用可接收输入的 EditBox 挡住打字");
            } else if (!legacy) {
                assertTrue(mixin.contains("mc.screen"),
                        tree + " 的 Gui.screen() 要到 26.2 才有，当前界面仍是 mc.screen 字段");
                assertTrue(mixin.contains("canConsumeInput()"),
                        tree + " 必须用可接收输入的 EditBox 挡住打字");
            }
            assertTrue(mixin.contains("action != 1"),
                    tree + " 只认首次按下，长按不能连续切歌");
            assertTrue(mixin.contains("MusicKeybindDispatch.onKeyPressed("),
                    tree + " 原始按键必须交给共享分派表");
        }
    }

    @Test
    @DisplayName("1.20.1 用键态轮询替代 mixin：按下沿触发、不连发、不干扰打字")
    void legacyTreePollsHardwareKeyState() throws IOException {
        // 这棵树是唯一不用 mixin 的：Forge 47 不读 mods.toml 的 [[mixins]]，发布 jar 没有
        // MixinConfigs 清单属性，mixin 在 Forge 生产环境不加载。轮询直接问 GLFW 当前键态，
        // 两个加载器都成立。守卫钉住「按下沿」与「文字框抑制」两处容易写丢的语义。
        assertFalse(Files.exists(treeFile("1.20.1 recode",
                        "src/main/java/com/muoniumplayer/mixin/MusicKeybindMixin.java")),
                "1.20.1 不应再有 MusicKeybindMixin：它在 Forge 生产环境是死代码");
        String poll = stripComments(read(treeFile("1.20.1 recode",
                "src/main/java/com/muoniumplayer/compat/mc/MusicKeyPolling.java")));
        assertTrue(poll.contains("InputConstants.isKeyDown("),
                "键态必须走 InputConstants.isKeyDown（glfwGetKey），不能用点击计数");
        assertTrue(poll.contains("InputConstants.getKey(mapping.saveString())"),
                "键名必须从 saveString() 走 getKey(String)，与注册侧同一个注册表");
        assertTrue(poll.contains("GLFW.glfwGetMouseButton("),
                "玩家可以把快捷键绑到鼠标键，旧 tick 轮询同样吃这一类绑定");
        assertTrue(poll.contains("LAST_DOWN"),
                "没有上一 tick 的键态就变成了按住连发；旧实现的边沿语义必须保留");
        assertTrue(poll.contains("canConsumeInput()"),
                "聚焦的原版 EditBox 必须挡住打字时的快捷键");
        assertTrue(poll.contains("MusicKeybindDispatch.onKeyPressed("),
                "轮询到的按下沿必须交给共享分派表");
        assertFalse(poll.contains("consumeClick()"),
                "菜单里的按键不会喂点击计数，轮询 consumeClick 等于什么都没做");
    }

    @Test
    @DisplayName("共享层不引用 MC 类型：界面识别只用类名字符串")
    void dispatchStaysVersionNeutral() throws IOException {
        String dispatch = read(ProjectPaths.sharedJava().resolve(Paths.get(
                "com", "muoniumplayer", "core", "input", "MusicKeybindDispatch.java")));
        assertFalse(dispatch.contains("import net.minecraft"),
                "共享分派表只能把宿主 Screen 当 Object；MC 类型属于树内 mixin");
        assertTrue(dispatch.contains("suppressesHotkeys"), "文字界面抑制必须在共享层");
        for (String screen : new String[]{"ChatScreen", "SignEditScreen", "BookEditScreen",
                "CommandBlockEditScreen", "StructureBlockEditScreen", "JigsawBlockEditScreen",
                "KeyBindsScreen"}) {
            assertTrue(dispatch.contains(screen), "抑制名单缺 " + screen);
        }
        String focus = read(ProjectPaths.sharedJava().resolve(Paths.get(
                "com", "muoniumplayer", "core", "input", "TextInputFocus.java")));
        assertTrue(focus.contains("STALE_NANOS"),
                "自绘输入框焦点必须带过期窗口：界面被直接换掉时不会永久挡住快捷键");
    }
}

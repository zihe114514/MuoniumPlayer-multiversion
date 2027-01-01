package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 工作室的接线守卫：设置页那个按钮真的存在、真的打开工作室；七棵树都放行工作室下的真实 HUD、
 * 都用自己那套 MC 写法把工作室摆上屏。
 *
 * <p>这三件事缺一件，症状都不是报错而是「点进去什么都没有」：按钮不接线则点不动；不放进
 * {@code isHudEditorScreen} 名单则进去是一片空白（真实 HUD 被 HUD 回调挡掉了）；compat 写错版本
 * 的界面 API 则那棵树编不过 —— 但前两条只在运行时才看得出来。</p>
 */
class HudStudioWiringStaticTest {

    private static final List<String> VERSIONS = Arrays.asList(
            "1.20.1 recode", "1.21.1", "1.21.10", "1.21.11 recode", "26.1.2", "26.2", "26.3", "26.4", "26.4.1");
    /** 26.2 起界面访问换成 client.gui.screen() / client.gui.setScreen()。 */
    private static final List<String> NEW_API = Arrays.asList("26.2", "26.3", "26.4", "26.4.1");

    private static String codeOnly(String text) {
        StringBuilder kept = new StringBuilder(text.length());
        int i = 0, n = text.length();
        while (i < n) {
            if (text.startsWith("/*", i)) {
                int j = text.indexOf("*/", i + 2);
                i = j < 0 ? n : j + 2;
            } else if (text.startsWith("//", i)) {
                int j = text.indexOf(10, i);
                i = j < 0 ? n : j;
            } else {
                kept.append(text.charAt(i++));
            }
        }
        return kept.toString();
    }

    @Test
    void theEditButtonIsARealClickTarget() throws IOException {
        // 上一版的标题块是 1×1 且 setClickable(false)：按钮画得出来，但永远收不到点击。
        // 这两条是那次缺陷的回归守卫 —— 缺任何一条，按钮都只是块画上去的图。
        Path sheet = ProjectPaths.sourceFile(Path.of(
                "com/muoniumplayer/core/screens/ncm/SPlayerSettingsSheet.java"));
        String code = codeOnly(Files.readString(sheet));
        assertTrue(code.contains("heading.setClickable(true)"), "标题块必须可点，否则点击到不了按钮");
        assertFalse(code.contains("heading.setClickable(false)"), "标题块不能设成不可点");
        assertTrue(code.contains("TITLE_HIT_HEIGHT"), "标题块要有一块真实的命中区，不能是 1×1");
        // 命中用相对坐标、绘制用屏幕坐标：混用会让按钮的点击区偏出一个对话框原点的距离。
        assertTrue(code.contains("buttonLocal"), "命中判定要读相对本组件原点的那份矩形");
        assertTrue(code.contains("dialog.getX() + localX"), "绘制位置要由本地矩形加上对话框原点");
    }

    @Test
    void settingsSheetHasTheEditButtonWiredToTheStudio() throws IOException {
        Path sheet = ProjectPaths.sourceFile(Path.of(
                "com/muoniumplayer/core/screens/ncm/SPlayerSettingsSheet.java"));
        String code = codeOnly(Files.readString(sheet));
        assertTrue(code.contains("openHudStudio()"), "设置页的「编辑 HUD」按钮必须调 openHudStudio");
        assertTrue(code.contains("编辑 HUD"), "按钮文案丢了吗");
        // 按钮只在点在按钮矩形里时才生效：整条标题行都能点会误触。
        assertTrue(code.contains("buttonLocal"), "按钮的命中矩形应当和绘制同源（本地矩形 + 对话框原点）");
    }

    @Test
    void everyTreeLetsTheStudioSeeTheRealHud() throws IOException {
        for (String version : VERSIONS) {
            Path client = ProjectPaths.repoRoot().resolve(version)
                    .resolve("src/main/java/com/muoniumplayer/MuoniumPlayerClient.java");
            assertTrue(Files.isRegularFile(client), version + " 缺 MuoniumPlayerClient");
            String code = codeOnly(Files.readString(client));
            assertTrue(code.contains("HudStudioScreen"),
                    version + " 的 isHudEditorScreen 没放行 HudStudioScreen：进了工作室就看不到真实 HUD");
        }
    }

    @Test
    void everyCompatOpensTheStudioWithItsOwnScreenSpelling() throws IOException {
        for (String version : VERSIONS) {
            Path shim = ProjectPaths.repoRoot().resolve(version)
                    .resolve("src/main/java/com/muoniumplayer/compat/mc/SettingsHostAccess.java");
            assertTrue(Files.isRegularFile(shim), version + " 缺 SettingsHostAccess");
            String code = codeOnly(Files.readString(shim));
            assertTrue(code.contains("openHudStudio"), version + " 没有 openHudStudio");
            if (NEW_API.contains(version)) {
                assertTrue(code.contains("client.gui.screen()") && code.contains("client.gui.setScreen("),
                        version + " 应当用 client.gui 那套界面写法");
            } else {
                assertTrue(code.contains("client.screen") && code.contains("client.setScreen("),
                        version + " 应当用 client.screen 那套界面写法");
            }
            // 回到打开它之前那一屏：工作室关闭时用回调把 parent 摆回去。
            assertTrue(code.contains("() -> ") && code.contains("parent"),
                    version + " 的工作室关闭时没有回到打开它的那一屏");
        }
    }

    @Test
    void studioNeverTouchesMinecraftDirectly() throws IOException {
        // 共享层不许出现加载器/原版符号：工作室要的界面操作全部走 compat。
        // 扫整个包而不是写死文件名单：工作室拆成了二十来个类，名单漏一个就是一个没人守的口子。
        List<Path> files = ProjectPaths.sourceFilesIn("com/muoniumplayer/core/screens/hudstudio");
        assertTrue(files.size() >= 20, "只找到 " + files.size() + " 个源文件，目录是不是拼错了");
        for (Path file : files) {
            String code = codeOnly(Files.readString(file));
            String name = file.getFileName().toString();
            assertFalse(code.contains("net.minecraft."), name + " 直接用了 Minecraft 类型");
            assertFalse(code.contains("net.fabricmc.") || code.contains("net.neoforged.")
                            || code.contains("net.minecraftforge.") || code.contains("cpw.mods."),
                    name + " 出现了加载器符号");
        }
    }
}

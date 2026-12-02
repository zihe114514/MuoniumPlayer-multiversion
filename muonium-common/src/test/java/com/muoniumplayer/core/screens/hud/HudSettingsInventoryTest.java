package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设置模型的条目清单守卫：重新分类时，一条都不能丢、不能多、不能无故重复。
 *
 * <p>为什么要有它：分类只是呈现层的分组，条目读的是 {@code HudConfig} 的字段。所以「重新分类」
 * 在功能上应当零风险，而它最容易出的事故恰恰是搬运时漏掉一条，或者把同一条塞进两个组——
 * 这两件事都不会让任何一套界面报错，只会让玩家某天发现某个滑块不见了。条数守卫
 * （{@link HudSettingsTaxonomyStaticTest}）只数个数：漏一条再多一条，总数照样对得上；
 * 这里逐条比对，躲不过去。</p>
 *
 * <p>每条的身份是「类型 + 标签 + 滑条名 / 取色目标 + 说明」，<b>不含</b>它属于哪个分类、哪个组——
 * 所以挪动位置不会让这里红，只有条目本身增减或被改写才会。标签随运行状态变的条目
 * （见 {@code Entry#hasDynamicLabel()}）身份里用固定占位代替标签，基线因此不取决于跑测试时的环境。</p>
 *
 * <p>基线是仓库里的一份文本（{@link #BASELINE}）。增删或改写条目是有意为之的时候，重新生成它，
 * 把新文件覆盖过去；两个版本之间的 diff 就是那次改动增删了什么，评审时看的就是它。重新生成：</p>
 * <pre>
 * JAVA_TOOL_OPTIONS="-Dmuonium.settings.baseline=&lt;输出文件的绝对路径&gt;" \
 *     gradlew.bat :fabric:test --tests "com.muoniumplayer.core.screens.hud.HudSettingsInventoryTest" --rerun-tasks
 * </pre>
 * <p>两个容易扑空的地方：属性要用 {@code JAVA_TOOL_OPTIONS} 传，命令行上的 {@code -D} 只到 Gradle 自己那层，
 * 进不了测试 JVM；要带 {@code --rerun-tasks}，否则 Gradle 认为测试没变、直接跳过，文件根本不会写出来。</p>
 */
class HudSettingsInventoryTest {

    static final String BASELINE = "muonium-common/src/test/resources/settings/hud-settings-inventory.txt";

    /** 重新生成基线：给这个系统属性一个输出路径。测试本身照样通过。 */
    private static final String REGENERATE = System.getProperty("muonium.settings.baseline");

    @Test
    void everyEntryIsAccountedFor() throws IOException {
        List<String> actual = inventory();
        Path baseline = ProjectPaths.repoRoot().resolve(BASELINE);
        if (REGENERATE != null && !REGENERATE.isEmpty()) {
            Path output = Path.of(REGENERATE);
            Files.createDirectories(output.getParent());
            Files.write(output, actual, StandardCharsets.UTF_8);
        }
        assertTrue(Files.isRegularFile(baseline), "找不到基线清单：" + baseline + "（重新分类后请重新生成）");
        List<String> expected = Files.readAllLines(baseline, StandardCharsets.UTF_8);
        assertEquals(expected, actual, () -> diff(expected, actual));
    }

    /** 模型里每一条的身份，按字典序排好：同一份模型在任何机器上输出都一样。 */
    static List<String> inventory() {
        TreeMap<String, Integer> counts = new TreeMap<String, Integer>();
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            for (HudSettingsModel.Group group : category.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    counts.merge(identity(entry), 1, Integer::sum);
                }
            }
        }
        List<String> lines = new ArrayList<String>();
        // Map.Entry 而不是 TreeMap.Entry：后者是包私有的内部类，JDK 25 的编译器放行、JDK 21 拒绝，
        // 共享测试要在 1.21.x 那几棵 JDK 21 的树上也能编译。
        for (Map.Entry<String, Integer> line : counts.entrySet()) {
            lines.add(line.getValue() + " × " + line.getKey());
        }
        return lines;
    }

    private static String identity(HudSettingsModel.Entry entry) {
        StringBuilder id = new StringBuilder(entry.kind.name());
        // 标签随运行状态变的条目（「立即清理 · 当前 12 MB」「有新版本 2.7.0」）不拿标签当身份：
        // 那样基线会取决于跑测试时更新检查处于什么状态、磁盘上有多少缓存。说明是稳定的，足以区分它们。
        id.append(" | ").append(entry.hasDynamicLabel() ? "<动态标签>" : entry.getLabel());
        if (entry.setting != null) {
            id.append(" | setting=").append(entry.setting.name());
        } else {
            id.append(" | setting=-");
        }
        if (entry.colorTarget != null && entry.colorTarget != HudSettingsModel.ColorTarget.NONE) {
            id.append(" | color=").append(entry.colorTarget.name());
        }
        if (entry.inlineButton) id.append(" | inline");
        id.append(" | ").append(entry.description == null ? "" : entry.description);
        return id.toString().stripTrailing();
    }

    /** 只报不一样的地方：少了什么、多了什么，各是哪几条。 */
    private static String diff(List<String> expected, List<String> actual) {
        TreeMap<String, Integer> before = tally(expected);
        TreeMap<String, Integer> after = tally(actual);
        List<String> missing = new ArrayList<String>();
        List<String> added = new ArrayList<String>();
        for (String key : before.keySet()) {
            int was = before.get(key);
            int now = after.getOrDefault(key, 0);
            if (now < was) missing.add(key + "   （基线 " + was + " 条，现在 " + now + " 条）");
        }
        for (String key : after.keySet()) {
            int now = after.get(key);
            int was = before.getOrDefault(key, 0);
            if (now > was) added.add(key + "   （基线 " + was + " 条，现在 " + now + " 条）");
        }
        return "设置条目与基线清单不一致。"
                + "\n丢失或减少 " + missing.size() + " 条：" + System.lineSeparator() + String.join(System.lineSeparator(), missing)
                + "\n新增或增多 " + added.size() + " 条：" + System.lineSeparator() + String.join(System.lineSeparator(), added)
                + "\n（有意增删条目时：用 -Dmuonium.settings.baseline=<输出文件> 重新生成并覆盖 " + BASELINE + "）";
    }

    private static TreeMap<String, Integer> tally(List<String> lines) {
        TreeMap<String, Integer> counts = new TreeMap<String, Integer>();
        for (String line : lines) {
            String text = line.trim();
            if (text.isEmpty()) continue;
            int separator = text.indexOf(" × ");
            assertTrue(separator > 0, "基线清单的行格式不对（应为「数量 × 身份」）：" + line);
            int count;
            try {
                count = Integer.parseInt(text.substring(0, separator).trim());
            } catch (NumberFormatException badlyFormatted) {
                throw new AssertionError("基线清单的数量不是整数：" + line, badlyFormatted);
            }
            counts.merge(text.substring(separator + 3), count, Integer::sum);
        }
        return counts;
    }
}

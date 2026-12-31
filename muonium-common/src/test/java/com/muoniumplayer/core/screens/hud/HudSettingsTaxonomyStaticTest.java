package com.muoniumplayer.core.screens.hud;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * HUD 设置分类结构的不变量。
 *
 * <p>为什么单独钉这个：分类只是呈现层的分组，条目本身读的是 {@code HudConfig} 的字段，
 * 所以「重新分类」在功能上应该是零风险的 —— 而它最容易出的事故恰恰是搬运时漏掉一条、
 * 或者把同一条塞进两个组。这两件事都不会让任何一套界面报错，只会让用户某天发现某个滑块不见了。</p>
 *
 * <p><b>分工</b>：这里数的是「有几页、每页几条、总共多少条」；至于<b>具体是哪几条</b>，
 * 由 {@link HudSettingsInventoryTest} 拿仓库里的基线清单逐条比对。条数对得上但内容被换掉，
 * 这里发现不了，那边会发现。</p>
 *
 * <p>2026-11-28 按 SPlayer 的设置页重排：取消「常用」页，总开关各回自己的分类；同一分类里重复出现的
 * 样式选择器、以及重复的「进阶模式」收成一处；「场景声学」「音乐频谱」「歌曲信息卡」各自独立成页；
 * 新增「关于」（2 条）与「备份与重置」（3 条）。重排前 206 条引用里有 10 条是重复，去重后 199 条。</p>
 *
 * <p>2026-12-01 「3D 歌词 / 位置与形态」加入「出现位置」一档（中心 / 左上 / 右上 / 左下 / 右下），
 * 3D 歌词页 33 → 34 条，总数 199 → 200 条。</p>
 *
 * <p>2026-12-02 同一节加入「随机距离」开关与「最近距离」「最远距离」两个滑条（issue #45），
 * 3D 歌词页 34 → 37 条，总数 200 → 203 条；滑条 60 → 62。</p>
 *
 * <p>同日再加入「距离步长」滑条（随机距离的单次最大变化量），3D 歌词页 37 → 38 条，
 * 总数 203 → 204 条；滑条 62 → 63。</p>
 */
class HudSettingsTaxonomyStaticTest {

    /** 预期的分类标题与顺序：七树相同（模型是共享根的一份），与模型的 CATEGORY_ORDER 一致。 */
    private static final List<String> TITLES = Arrays.asList(
            "常规设置", "播放设置", "歌词设置", "3D 歌词", "灵动岛", "歌曲信息卡",
            "音乐频谱", "外观设置", "渲染方式", "娱乐", "场景声学", "模板与缓存", "账号与音源", "关于");

    /** 预期的每页条目数，与 {@link #TITLES} 同序。 */
    private static final List<Integer> COUNTS = Arrays.asList(
            8, 27, 51, 42, 31, 5, 10, 18, 5, 23, 5, 41, 19, 3);

    private static final int TOTAL = 288;

    @Test
    @DisplayName("分类顺序、每页条目数不许悄悄变")
    void categoriesAndCountsArePinned() {
        HudSettingsModel.Category[] categories = HudSettingsModel.categories();
        List<String> titles = new ArrayList<String>();
        List<Integer> counts = new ArrayList<Integer>();
        for (HudSettingsModel.Category category : categories) {
            titles.add(category.title);
            counts.add(count(category));
        }
        assertEquals(TITLES, titles, "分类名或顺序变了：改结构可以，但要连同本测试的预期一起改，"
                + "并确认 HudSettingsInventoryTest 的基线也重新生成过");
        assertEquals(COUNTS, counts, "某一页的条目数变了");
        assertEquals(TOTAL, sum(counts), "条目总数不再是 " + TOTAL + " 条");
    }

    @Test
    void environmentStrengthSubmitsTheChosenPercentExactlyOnce() {
        var page = EnvironmentHudSection.create();
        var entry = page.groups[0].entries[1];
        assertEquals("声场强度", entry.getLabel());
        List<Integer> writes = new ArrayList<>();
        for (String choice : entry.getChoices()) EnvironmentHudSection.selectStrength(choice, writes::add);
        EnvironmentHudSection.selectStrength("未知", writes::add);
        assertEquals(List.of(25, 50, 75, 100), writes);
    }

    @Test
    void lyricSourcesSeparateInGameControlsFromFullscreenControls() {
        var page = Arrays.stream(HudSettingsModel.categories()).filter(c -> "歌词设置".equals(c.title))
                .findFirst().orElseThrow();
        var groups = Arrays.stream(page.groups).map(g -> g.title).toList();
        assertEquals("样式与大小", groups.get(0));
        assertEquals(List.of("歌词来源", "全屏歌词", "全屏背景"), groups.subList(groups.size() - 3, groups.size()));
        var orders = Arrays.stream(page.groups[groups.size() - 3].entries).filter(e -> e.priority() != null).toList();
        assertEquals(2, orders.size());
        assertEquals(5, orders.get(0).priority().labels.size());
        assertEquals(3, orders.get(1).priority().labels.size());
    }

    @Test
    void fullscreenStyleSharesTheQuickPanelValueAndRevealsOnlyItsControls() {
        int before = HudConfig.fullscreenLyricStyle;
        try {
            var entries = Arrays.stream(HudSettingsModel.categories())
                    .flatMap(page -> Arrays.stream(page.groups))
                    .flatMap(group -> Arrays.stream(group.entries)).toList();
            var style = entries.stream().filter(e -> "全屏歌词样式".equals(e.getLabel())).findFirst().orElseThrow();
            var gear = entries.stream().filter(e -> "齿轮装饰".equals(e.getLabel())).findFirst().orElseThrow();
            style.setChoice("时计");
            assertEquals("时计", com.muoniumplayer.core.screens.ncm.FullscreenLyricStyle.current().getDisplayName());
            assertTrue(gear.isVisible());
            HudConfig.fullscreenLyricStyle = 0;
            assertEquals("逐行滚动", style.getValueText());
            assertFalse(gear.isVisible());
        } finally {
            HudConfig.fullscreenLyricStyle = before;
        }
    }

    @Test
    @DisplayName("卡点运镜恰有一条追踪柔度选择")
    void cineTrackingSoftnessAppearsOnce() {
        HudSettingsModel.Category cine = Arrays.stream(HudSettingsModel.categories())
                .filter(category -> "娱乐".equals(category.title)).findFirst().orElseThrow();
        List<HudSettingsModel.Entry> matches = new ArrayList<HudSettingsModel.Entry>();
        for (HudSettingsModel.Group group : cine.groups) {
            if (!"卡点运镜".equals(group.title)) continue;
            for (HudSettingsModel.Entry entry : group.entries) {
                if (entry.getLabel().contains("追踪柔度")) matches.add(entry);
            }
        }
        assertEquals(1, matches.size());
        assertEquals(HudSettingsModel.Kind.CHOICE, matches.get(0).kind);
        assertArrayEquals(new String[]{"0.3 秒", "0.5 秒", "0.8 秒", "1.2 秒", "2 秒"},
                matches.get(0).getChoices());
    }

    @Test
    @DisplayName("分类总数封顶：分类条是竖排列表，页太多要滚很久才见底")
    void categoryCountStaysWithinSidebarBudget() {
        int cap = 14;
        assertTrue(HudSettingsModel.categories().length <= cap,
                "分类页超过 " + cap + " 个就又开始「侧栏一半是空页」了；再加页先确认各界面分类条放得下");
    }

    @Test
    @DisplayName("每个分类至少两节，没有空的分节，也没有「基础」这种不知道在说什么的节名")
    void groupsAreNamedAndNotEmpty() {
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            assertTrue(category.groups.length >= 2, category.title + " 只剩一节，那这一节就不必存在");
            Set<String> seen = new HashSet<String>();
            for (HudSettingsModel.Group group : category.groups) {
                assertTrue(group.entries.length > 0, category.title + " / " + group.title + " 是空节");
                assertFalse(group.title.equals(category.title),
                        category.title + " 里有一节的节名与分类名相同：" + group.title + "（节名要说明这一节是什么）");
                assertFalse("基础".equals(group.title),
                        category.title + " 里又有叫「基础」的节：几个分类各有一个「基础」就是之前要收掉的东西");
                assertTrue(seen.add(group.title), category.title + " 里节名重复：" + group.title);
            }
        }
    }

    @Test
    @DisplayName("滑块条目恰好各出现一次，覆盖 65 个生效设置，不暴露退役的毛玻璃 Bloom / Fusion")
    void slidersAppearExactlyOnce() {
        List<String> settings = new ArrayList<String>();
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            for (HudSettingsModel.Group group : category.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    if (entry.kind == HudSettingsModel.Kind.SLIDER && entry.setting != null) {
                        settings.add(entry.setting.name());
                    }
                }
            }
        }
        assertEquals(65, settings.size(), "滑块条目数变了：生效设置应恰好出现一次；旧 GLASS_BLOOM / GLASS_FUSION 仅保留读档兼容");
        assertFalse(settings.contains("GLASS_BLOOM"), "退役的磨砂 bloom 不能作为无效设置暴露");
        assertFalse(settings.contains("GLASS_FUSION"), "参考透镜不使用旧融合描边");
        assertEquals(settings.size(), new HashSet<String>(settings).size(),
                "同一个 HudSetting 被塞进了两个节：" + duplicates(settings));
    }

    @Test
    @DisplayName("桌面歌词取色两项在歌词页、3D 歌词取色在 3D 页、主题色卡在外观页")
    void specialEntriesStayOnTheirPage() {
        List<String> colorPages = new ArrayList<String>();
        List<String> gridPages = new ArrayList<String>();
        Set<HudSettingsModel.ColorTarget> targets = new HashSet<HudSettingsModel.ColorTarget>();
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            for (HudSettingsModel.Group group : category.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    if (entry.kind == HudSettingsModel.Kind.COLOR) {
                        colorPages.add(category.title);
                        targets.add(entry.colorTarget);
                    }
                    if (entry.kind == HudSettingsModel.Kind.THEME_GRID) {
                        gridPages.add(category.title);
                    }
                }
            }
        }
        // 3D 页的取色：文字色 + 发光色 + 「封面代表色」手动色板 4 色（封面渐变端点）—— 共 6 条
        //（发光颜色的 choice 条目不是 COLOR kind，不计入）。
        List<String> expectedColorPages = new ArrayList<String>(
                Arrays.asList("歌词设置", "歌词设置",
                        "3D 歌词", "3D 歌词", "3D 歌词", "3D 歌词", "3D 歌词", "3D 歌词"));
        assertEquals(expectedColorPages, colorPages,
                "桌面歌词的两个取色条目同页（一个地方配完），3D 歌词的文字色/发光色/手动色板取色在自己那一页");
        assertTrue(targets.contains(HudSettingsModel.ColorTarget.CURRENT)
                        && targets.contains(HudSettingsModel.ColorTarget.NORMAL),
                "当前行与普通行的颜色入口少了一个");
        assertTrue(targets.contains(HudSettingsModel.ColorTarget.WORLD_LYRICS),
                "3D 歌词的文字颜色取色入口缺失");
        assertEquals(Arrays.asList("外观设置"), gridPages, "主题色卡的位置决定侧栏要不要为它单开一页");
    }

    @Test
    void globalColorSourceLivesBetweenThemeAndSwatches() {
        var appearance = Arrays.stream(HudSettingsModel.categories())
                .filter(c -> "外观设置".equals(c.title)).findFirst().orElseThrow();
        var group = appearance.groups[0];
        assertEquals("主题与颜色", group.title);
        assertEquals("播放器主题", group.entries[0].getLabel());
        var source = group.entries[1];
        assertEquals("全局配色", source.getLabel());
        assertEquals(HudSettingsModel.Kind.CHOICE, source.kind);
        assertArrayEquals(new String[]{"当前主题", "跟随封面"}, source.getChoices());
        assertTrue(source.isVisible());
        assertFalse(source.isLocked());
        assertEquals(HudSettingsModel.Kind.THEME_GRID, group.entries[2].kind);
    }

    @Test
    @DisplayName("全宽频谱柱数提供多档预设，并仅在自定义时展示精细滑块")
    void spectrumBarCountPresetsExposeConditionalCustomSlider() {
        HudSettingsModel.Entry preset = null;
        HudSettingsModel.Entry custom = null;
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            for (HudSettingsModel.Group group : category.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    if ("全宽频谱柱数".equals(entry.getLabel())) preset = entry;
                    if (entry.setting == HudSetting.SPECTRUM_BAR_COUNT_CUSTOM) custom = entry;
                }
            }
        }
        assertTrue(preset != null, "缺少全宽频谱柱数快捷档");
        assertArrayEquals(new String[]{"64 根", "96 根", "128 根", "160 根", "192 根", "自定义"},
                preset.getChoices());
        assertTrue(custom != null, "缺少自定义柱数滑块");
        int previousPreset = HudConfig.spectrumBarCountPreset;
        try {
            HudConfig.spectrumBarCountPreset = 0;
            assertFalse(custom.isVisible(), "预设档位下不应显示无效的自定义滑块");
            HudConfig.spectrumBarCountPreset = 5;
            assertTrue(custom.isVisible(), "切到自定义后必须立即显示精细调节滑块");
            int previousCount = HudConfig.spectrumCustomBarCount;
            try {
                HudSetting.SPECTRUM_BAR_COUNT_CUSTOM.setValue(999f);
                assertEquals(256, HudConfig.spectrumCustomBarCount, "自定义上限必须限制在可读且可批量绘制的范围");
                HudSetting.SPECTRUM_BAR_COUNT_CUSTOM.setValue(48f);
                assertEquals(48, HudConfig.spectrumCustomBarCount, "自定义下限应保持合理的柱间距");
            } finally {
                HudConfig.spectrumCustomBarCount = previousCount;
            }
        } finally {
            HudConfig.spectrumBarCountPreset = previousPreset;
        }
    }

    @Test
    @DisplayName("同一个总开关只出现一次：不再有「常用」页那种一处设置两个入口")
    void masterSwitchesAppearOnce() {
        List<String> switches = new ArrayList<String>();
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            for (HudSettingsModel.Group group : category.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    // 这几个标签各是一个功能的总开关，整个模型里只该有一条。
                    if (MASTER_SWITCH_LABELS.contains(entry.getLabel())
                            && (entry.kind == HudSettingsModel.Kind.TOGGLE
                            || entry.kind == HudSettingsModel.Kind.CHOICE)) {
                        switches.add(entry.getLabel());
                    }
                }
            }
        }
        assertEquals(switches.size(), new HashSet<String>(switches).size(),
                "同一个总开关出现在了两个地方：" + duplicates(switches));
    }

    /**
     * 各功能的总开关与样式选择器：取消「常用」页后各只剩一处。
     *
     * <p>同一页里也不该有别的条目借用这些名字：「真玻璃材质」那节的四个「哪一面用真玻璃」开关
     * 曾经就叫「灵动岛」「桌面歌词」，在那儿看到会以为是在关掉灵动岛本身。</p>
     */
    private static final Set<String> MASTER_SWITCH_LABELS = new HashSet<String>(Arrays.asList(
            "桌面歌词", "歌曲信息栏", "灵动岛", "音乐频谱", "3D 歌词", "场景声学",
            "桌面歌词样式", "灵动岛样式", "信息卡背景", "动效风格", "播放器主题", "全局配色", "频谱配色", "进阶模式"));

    @Test
    @DisplayName("「哪一面用真玻璃」的四个开关不借用功能总开关的名字")
    void glassSurfaceSwitchesAreNamedAfterTheirSurface() {
        // 四个「面」：标签必须说明是哪一面。它们曾经就叫「灵动岛」「桌面歌词」，
        // 在外观页看到会以为是在关掉灵动岛本身。
        Set<String> surfaces = new HashSet<String>(Arrays.asList(
                "播放器面板用真玻璃", "灵动岛用真玻璃", "桌面歌词用真玻璃", "设置界面用真玻璃"));
        // 这一组里另外两个开关不是「面」：一个是采集参数，一个是手机档的实验档。
        Set<String> notSurfaces = new HashSet<String>(Arrays.asList(
                "实时背景采集", "真玻璃（实验·Mesa 渲染器）"));
        Set<String> toggles = new HashSet<String>();
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            for (HudSettingsModel.Group group : category.groups) {
                if (!"真玻璃材质".equals(group.title)) continue;
                for (HudSettingsModel.Entry entry : group.entries) {
                    if (entry.kind == HudSettingsModel.Kind.TOGGLE) toggles.add(entry.getLabel());
                }
            }
        }
        for (String label : toggles) {
            if (surfaces.contains(label) || notSurfaces.contains(label)) continue;
            fail("真玻璃材质里多了一个不知道属于哪一类的开关：「" + label + "」"
                    + " —— 是新加的「面」就叫「某某用真玻璃」并登记进 surfaces；不是就登记进 notSurfaces");
        }
        Set<String> expected = new HashSet<String>(surfaces);
        expected.addAll(notSurfaces);
        assertEquals(expected, toggles, "真玻璃材质里的开关增减了");
    }

    private static int count(HudSettingsModel.Category category) {
        int total = 0;
        for (HudSettingsModel.Group group : category.groups) total += group.entries.length;
        return total;
    }

    private static int sum(List<Integer> values) {
        int total = 0;
        for (int value : values) total += value;
        return total;
    }

    private static Set<String> duplicates(List<String> values) {
        Set<String> seen = new HashSet<String>();
        Set<String> dup = new HashSet<String>();
        for (String value : values) {
            if (!seen.add(value)) dup.add(value);
        }
        return dup;
    }
}

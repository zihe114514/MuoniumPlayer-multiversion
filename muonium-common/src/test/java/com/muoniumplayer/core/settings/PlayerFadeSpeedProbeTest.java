package com.muoniumplayer.core.settings;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「播放器开关动画速度」这一个配置项的不变量。
 *
 * <p>需求是<b>只调播放器界面打开/关闭的淡入淡出</b>，其它动画一律不动。这件事没有任何编译期
 * 约束：谁把 {@code HudConfig.playerFadeSpeed} 顺手乘到页面切换、歌词页或灵动岛的逼近系数上，
 * 代码照样编译通过，只有肉眼盯着动画才可能发现。因此按路径检查全部使用点，并在动画测试中逐条检查整屏 alpha。</p>
 *
 * <p>纯文本 + 配置层，不加载任何渲染类，因此不需要 GL、不需要客户端。</p>
 */
class PlayerFadeSpeedProbeTest {

    private static final Path NCM_SCREEN =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "core", "screens", "ncm", "NCMScreen.java"));
    private static final Path SETTINGS_MODEL =
            ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "core", "screens", "hud", "HudSettingsModel.java"));

    @Test
    @DisplayName("配置项：默认 3.00×，区间 0.30×~3.00×，越界被夹住")
    void 配置项的区间与默认值() {
        assertEquals(3.0f, HudConfig.playerFadeSpeed, 1.0e-6f, "默认必须是 3.00×，即当前发行版的个性化默认值");
        assertEquals(0.30f, HudSetting.PLAYER_FADE_SPEED.getMin(), 1.0e-6f);
        assertEquals(3.00f, HudSetting.PLAYER_FADE_SPEED.getMax(), 1.0e-6f);

        float original = HudConfig.playerFadeSpeed;
        try {
            HudSetting.PLAYER_FADE_SPEED.setValue(99.0f);
            assertEquals(3.00f, HudSetting.PLAYER_FADE_SPEED.getValue(), 1.0e-6f, "上界必须夹住");
            HudSetting.PLAYER_FADE_SPEED.setValue(-5.0f);
            assertEquals(0.30f, HudSetting.PLAYER_FADE_SPEED.getValue(), 1.0e-6f, "下界必须夹住");
            HudSetting.PLAYER_FADE_SPEED.setValue(1.75f);
            assertEquals(1.75f, HudConfig.playerFadeSpeed, 1.0e-6f, "区间内必须原样写入 HudConfig");
        } finally {
            HudConfig.playerFadeSpeed = original;
        }
    }

    @Test
    @DisplayName("恢复默认会把它写回 3.00×")
    void 恢复默认覆盖这一项() {
        float original = HudConfig.playerFadeSpeed;
        float originalSwitch = HudConfig.playerUiSwitchSpeed;
        try {
            HudConfig.playerFadeSpeed = 2.5f;
            HudConfig.resetPlayerAnimation();
            assertEquals(3.0f, HudConfig.playerFadeSpeed, 1.0e-6f);
        } finally {
            HudConfig.playerFadeSpeed = original;
            HudConfig.playerUiSwitchSpeed = originalSwitch;
        }
    }

    @Test
    @DisplayName("淡入倍率只用于主播放器和 Coverflow 的整屏转场")
    void onlyTheTwoScreenTransitionsReadFadeSpeed() throws IOException {
        Path core = ProjectPaths.sharedJava().resolve("com/muoniumplayer/core");
        Set<Path> expected = Set.of(
                core.resolve("settings/HudConfig.java"), core.resolve("settings/HudSetting.java"),
                core.resolve("screens/hud/HudSettingsModel.java"), core.resolve("preset/domain/HudPresetDomain.java"),
                core.resolve("screens/ncm/NCMScreen.java"), core.resolve("screens/ncm/CoverflowOverlay.java"));
        Set<Path> referencing = new HashSet<>();
        for (Path file : ProjectPaths.allJavaFiles()) {
            String source = stripComments(read(file));
            if (source.contains("playerFadeSpeed") || source.contains("PLAYER_FADE_SPEED")) {
                referencing.add(file);
            }
        }
        assertEquals(expected, referencing);
    }

    @Test
    @DisplayName("NCMScreen：开关动画交给灵动岛转场，页面切换仍走 playerUiSwitchSpeed")
    void 消费点与非消费点() throws IOException {
        String screen = stripComments(read(NCM_SCREEN));
        String transition = stripComments(read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "screens", "ncm", "PlayerIslandTransition.java"))));

        assertTrue(screen.contains("PlayerIslandTransition.open(HudConfig.playerFadeSpeed)"),
                "打开播放器时必须把开关动画速度交给 PlayerIslandTransition");
        assertTrue(screen.contains("alpha = (float) PlayerIslandTransition.contentAlpha()"),
                "整屏 alpha 必须由时间驱动的转场曲线驱动，而不是旧的指数逼近");
        assertTrue(transition.contains("clampSpeed(speedMultiplier)"),
                "转场必须把用户倍率夹在安全区间内，避免极端配置把动画变成一帧跳变");
        assertTrue(transition.contains("OPEN_MS / speed"),
                "展开时长必须按用户倍率缩放，倍率越大动画越快");
        assertTrue(screen.contains("PANEL_TRANSITION_MS / Math.max(.30, HudConfig.playerUiSwitchSpeed)"),
                "页面切换的交叉淡入必须继续走 playerUiSwitchSpeed，而不是播放器开关动画速度。"
                        + "它现在的作用是给转场总时长分档（基准毫秒 / 倍率），不再是指数逼近的插值系数 —— "
                        + "那个系数在默认倍率下被钳到 .95，两三帧就吃光，等于没有动画。");
        assertTrue(screen.contains("interpolate(this.animatedPanelScale, targetScale, .18f)"),
                "窗口尺寸档位的动画必须仍是写死的 .18，不受这个配置影响");
    }

    @Test
    @DisplayName("设置界面能调到它")
    void 设置界面有入口() throws IOException {
        assertTrue(stripComments(read(SETTINGS_MODEL)).contains("slider(HudSetting.PLAYER_FADE_SPEED"),
                "设置界面（HudSettingsModel 的声明）里没有这一项");
    }

    private static String read(Path path) throws IOException {
        assertTrue(Files.exists(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 注释里会提到别的动画参数作为说明，扫描前先去掉，免得把说明当成引用。 */
    private static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }
}

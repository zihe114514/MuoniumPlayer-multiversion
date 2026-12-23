package com.muoniumplayer.core.ncm.music.cover;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 封面色板快照的发布语义：{@code set} 换值、{@code clear} 明确回到底色。
 *
 * <p>钉住的是「换歌不能继承上一首」的合同：快照只有这三条出口（set/clear/snapshot），
 * 消费方（3D 歌词渐变、频谱、主题）按 version 变更重算。没有 clear 时，一首还没有
 * 代表色的曲目只能把上一首的颜色一直留着 —— 这正是 2.7.1 里那一类「主动切歌后第一首
 * 跟着上一首变色」的成因。</p>
 */
class CoverColorSnapshotTest {

    @Test
    void gradientSnapshotPublishesAndClearsWithAVersionBump() {
        int[] first = new int[]{0x112233, 0x445566};
        int before = CoverGradientColors.version();
        CoverGradientColors.set(first);
        assertEquals(before + 1, CoverGradientColors.version(), "发布一次只递增一次版本");
        assertArrayEquals(first, CoverGradientColors.snapshot(), "快照就是刚发布的色板");

        int published = CoverGradientColors.version();
        CoverGradientColors.clear();
        assertEquals(published + 1, CoverGradientColors.version(), "清空同样是一次发布，消费方必须能察觉");
        assertEquals(0, CoverGradientColors.snapshot().length, "清空后没有任何色可用，消费方落回底色");
    }

    @Test
    void snapshotIsAnImmutableClone() {
        CoverGradientColors.set(new int[]{0x0A0B0C, 0x0D0E0F});
        int[] taken = CoverGradientColors.snapshot();
        taken[0] = 0xFFFFFF;
        assertNotEquals(0xFFFFFF, CoverGradientColors.snapshot()[0], "渲染线程改不到快照里的数组");
    }

    @Test
    void emptyPaletteNeverErasesAPublishedOne() {
        CoverGradientColors.set(new int[]{0x223344, 0x556677});
        int version = CoverGradientColors.version();
        CoverGradientColors.set(new int[0]);
        CoverGradientColors.set(null);
        assertEquals(version, CoverGradientColors.version(), "空色板不构成一次发布，不能把已有快照冲掉");
        assertTrue(CoverGradientColors.snapshot().length > 0);

        CoverThemePalette.set(new int[]{0x223344, 0x556677, 0x8899AA});
        int themeVersion = CoverThemePalette.version();
        CoverThemePalette.set(new int[0]);
        assertEquals(themeVersion, CoverThemePalette.version(), "主题色板同款：只有真色板才算发布");
        assertEquals(3, CoverThemePalette.snapshot().length);
    }
}

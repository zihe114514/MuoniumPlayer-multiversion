package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.screens.ncm.panels.CssTransition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SPlayerButton} 三段动效的曲线口径。按钮本体要 GL 画布，跑不起来；这里钉的是它们
 * 共用的那条曲线与缩放插值——正是「播放/暂停图标交换」「涟漪」看起来像不像 SPlayer 的全部。
 */
class SPlayerButtonMotionTest {

    @Test
    void menuCanReverseAcrossZeroWithoutRestartingOrJumping() {
        CssTransition reveal = new CssTransition(200, TransitionCurveCache.MOTION);
        reveal.setTarget(1, -100_000_000L);
        double shown = reveal.advance(0);
        assertTrue(shown > 0 && shown < 1);
        reveal.setTarget(0, 0);
        assertEquals(shown, reveal.advance(0));
        assertEquals(0, reveal.advance(200_000_000L));
        assertTrue(reveal.isSettled());
    }

    @Test
    void reversingPlaybackKeepsTheLastDrawnFrame() {
        boolean[] playing = {true};
        SPlayerButton button = SPlayerButton.icon("play", SPlayerButton.Variant.SECONDARY)
                .iconSwap("pause", () -> playing[0]);
        long start = 1_000_000_000L;
        button.advanceIconSwap(start);
        button.advanceIconSwap(start + 40_000_000L);
        double midway = button.swapProgressForTest();
        assertTrue(midway > 0 && midway < 1);
        playing[0] = false;
        button.advanceIconSwap(start + 50_000_000L);
        assertEquals(midway, button.swapProgressForTest());
        button.advanceIconSwap(start + 80_000_000L);
        assertTrue(button.swapProgressForTest() < midway);
        button.advanceIconSwap(start + 1_200_000_000L);
        assertEquals(0.0, button.swapProgressForTest());
    }

    @Test
    @DisplayName("图标交换与涟漪用的是 SPlayer 的 cubic-bezier(0.2, 0, 0, 1)")
    void iconSwapAndRippleShareTheReferenceCurve() {
        TransitionCurveCache.CachedBezier curve = TransitionCurveCache.MOTION;
        assertEquals(0.0, curve.at(0.0), 1.0e-6);
        assertEquals(1.0, curve.at(1.0), 1.0e-6);
        // 这条曲线前段快后段慢：四分之一时间已经走过一半以上，四分之三时间基本到位。
        assertTrue(curve.at(.25) > .5, "四分之一时间的进度应为 " + curve.at(.25));
        assertTrue(curve.at(.75) > .95, "四分之三时间的进度应为 " + curve.at(.75));
        assertTrue(curve.at(.5) > curve.at(.25) && curve.at(1.0) > curve.at(.5), "曲线必须单调");
    }

    @Test
    @DisplayName("SIconSwap：隐藏的那一枚缩到 0.25，两枚的透明度互补")
    void iconSwapScalesTheHiddenIconToAQuarter() {
        for (double swap : new double[]{0.0, .25, .5, .75, 1.0}) {
            double[] frame = SPlayerButton.iconSwapFrame(swap);
            double offAlpha = frame[0];
            double offScale = frame[1];
            double onAlpha = frame[2];
            double onScale = frame[3];
            assertEquals(1.0, offAlpha + onAlpha, 1.0e-9, "两枚图标的透明度必须互补");
            assertTrue(offScale > 0.0 && offScale <= 1.0 + 1.0e-9, "off 缩放越界：" + offScale);
            assertTrue(onScale >= .25 - 1.0e-9 && onScale <= 1.0 + 1.0e-9, "on 缩放越界：" + onScale);
        }
    }

    @Test
    @DisplayName("图标交换的端点：完全 off 时缩放为 1，完全 on 时 on 槽缩放为 1")
    void iconSwapEndpoints() {
        double[] off = SPlayerButton.iconSwapFrame(0.0);
        assertEquals(1.0, off[0], 1.0e-9, "完全 off 时 off 槽不透明");
        assertEquals(1.0, off[1], 1.0e-9, "完全 off 时 off 槽原尺寸");
        assertEquals(0.0, off[2], 1.0e-9, "完全 off 时 on 槽透明");
        assertEquals(.25, off[3], 1.0e-9, "完全 off 时 on 槽缩到 0.25");

        double[] on = SPlayerButton.iconSwapFrame(1.0);
        assertEquals(0.0, on[0], 1.0e-9, "完全 on 时 off 槽透明");
        assertEquals(.25, on[1], 1.0e-9, "完全 on 时 off 槽缩到 0.25");
        assertEquals(1.0, on[2], 1.0e-9, "完全 on 时 on 槽不透明");
        assertEquals(1.0, on[3], 1.0e-9, "完全 on 时 on 槽原尺寸");

        // 越界进度必须被钳住，不能画出负缩放。
        double[] below = SPlayerButton.iconSwapFrame(-.5);
        double[] above = SPlayerButton.iconSwapFrame(1.5);
        assertEquals(off[1], below[1], 1.0e-9);
        assertEquals(on[3], above[3], 1.0e-9);
    }
}

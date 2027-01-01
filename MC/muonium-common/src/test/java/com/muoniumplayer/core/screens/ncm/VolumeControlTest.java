package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 音量滑块「位置 <-> 增益」的纯数值契约，对照 SPlayer-Next 的
 * {@code utils/volume.ts} 与 {@code Toolbar.vue}（{@code VOLUME_STEP = 0.05}、
 * {@code LOUDNESS_EXPONENT = 1.66}、位置按 1% 取整）。
 *
 * <p>只测静态纯函数，不实例化控件、不碰 GL / 音频引擎。</p>
 */
class VolumeControlTest {

    @Test
    void verticalSliderRequiresANewPressInsideTheTrack() {
        VolumeControl control = new VolumeControl();
        assertFalse(control.beginVerticalPress(true, true));
        assertFalse(control.beginVerticalPress(false, false));
        assertFalse(control.beginVerticalPress(true, false));
        assertFalse(control.beginVerticalPress(true, true));
        assertFalse(control.beginVerticalPress(false, true));
        assertTrue(control.beginVerticalPress(true, true));
        assertFalse(control.beginVerticalPress(true, true));
        control.hideVertical();
        assertFalse(control.beginVerticalPress(true, true));
    }

    private static final double EXPONENT = 1.66;
    /** 增益入参是 float（约 7 位十进制有效数字），位置换回来落在 1% 刻度 ±3e-8 的范围内。 */
    private static final double GRID_EPSILON = 1e-6;
    private static final double EPSILON = 1e-9;

    @Test
    @DisplayName("位置换增益与参考公式一致：p=0 -> 0、p=1 -> 1、p=0.5 -> 0.5^1.66")
    void positionToGainMatchesReferenceFormula() {
        assertEquals(0f, VolumeControl.positionToGain(0.0), 0f);
        assertEquals(1f, VolumeControl.positionToGain(1.0), 0f);
        assertEquals(Math.pow(0.5, EXPONENT), VolumeControl.positionToGain(0.5), 1e-6);
        // 半程位置约 -10 dB：20·log10(0.5^1.66) ≈ -10.0
        assertEquals(-10.0, 20.0 * Math.log10(VolumeControl.positionToGain(0.5)), .02);
    }

    @Test
    @DisplayName("增益换位置是位置换增益的逆运算：增益 = 位置^(1/1.66)")
    void gainToPositionInvertsPositionToGain() {
        for (double position = 0.0; position <= 1.0001; position += 0.01) {
            float gain = VolumeControl.positionToGain(position);
            assertEquals(Math.round(position * 100.0) / 100.0, VolumeControl.gainToPosition(gain), GRID_EPSILON,
                    "位置 " + position + " 换成增益后应还原到同一个 1% 刻度");
        }
    }

    @Test
    @DisplayName("往返稳定：位置 -> 增益 -> 位置 -> 增益 不漂移")
    void roundTripIsStable() {
        double[] samples = {0.0, 0.01, 0.05, 0.31, 0.5, 0.62, 0.75, 0.99, 1.0};
        for (double sample : samples) {
            float firstGain = VolumeControl.positionToGain(sample);
            double backToPosition = VolumeControl.gainToPosition(firstGain);
            float secondGain = VolumeControl.positionToGain(backToPosition);
            assertEquals(Math.round(sample * 100.0) / 100.0, backToPosition, GRID_EPSILON,
                    "位置 " + sample + " 往返后应回到同一个 1% 刻度");
            assertEquals(firstGain, secondGain, 0f,
                    "位置 " + sample + " 往返后的增益不应漂移");
        }
    }

    @Test
    @DisplayName("端点：位置钳到 0..1，增益 0 与 1 互为端点")
    void endpointsAreClamped() {
        assertEquals(0f, VolumeControl.positionToGain(-0.25), 0f);
        assertEquals(1f, VolumeControl.positionToGain(1.75), 0f);
        assertEquals(0.0, VolumeControl.gainToPosition(-0.5f), 0.0);
        assertEquals(1.0, VolumeControl.gainToPosition(1.5f), 0.0);
        assertEquals(0.0, VolumeControl.gainToPosition(0f), 0.0);
        assertEquals(1.0, VolumeControl.gainToPosition(1f), 0.0);
    }

    @Test
    @DisplayName("曲线单调：位置越大增益越大，且中点增益明显低于 0.5")
    void curveIsMonotonicAndConcave() {
        float previous = VolumeControl.positionToGain(0.0);
        for (int percent = 1; percent <= 100; percent++) {
            float current = VolumeControl.positionToGain(percent / 100.0);
            assertTrue(current > previous, "位置 " + percent + "% 的增益应大于前一格");
            previous = current;
        }
        assertTrue(VolumeControl.positionToGain(0.5) < .5f,
                "响度曲线下，半程位置的线性增益应低于 0.5（半程约 -10 dB）");
    }

    @Test
    @DisplayName("位置按 1% 取整：输入的浮点尾差不会漏进增益")
    void positionIsRoundedToOnePercent() {
        assertEquals(VolumeControl.positionToGain(0.5), VolumeControl.positionToGain(0.5 + 4e-9), 0f);
        assertEquals(VolumeControl.positionToGain(0.37), VolumeControl.positionToGain(0.3700000001), 0f);
        // 静音附近不留极小增益：四舍五入到 0 的位置增益必须是严格的 0。
        assertEquals(0f, VolumeControl.positionToGain(0.004), 0f);
    }

    @Test
    @DisplayName("滚轮步进：每格 ±0.05 并按 1% 取整，多次步进不累积浮点尾差")
    void wheelStepIsFivePercentAndRounded() {
        assertEquals(0.42, VolumeControl.steppedPosition(0.42, 0), 0.0, "滚轮量为 0 时位置不变");
        assertEquals(.30, VolumeControl.steppedPosition(0.25, 120), EPSILON);
        assertEquals(.20, VolumeControl.steppedPosition(0.25, -120), EPSILON);

        // 只取符号：滚轮量的绝对值不改变步长。
        assertEquals(VolumeControl.steppedPosition(0.40, 1), VolumeControl.steppedPosition(0.40, 600), 0.0);

        double position = 0.0;
        for (int notch = 0; notch < 7; notch++) {
            position = VolumeControl.steppedPosition(position, 1);
        }
        assertEquals(.35, position, 0.0, "七格向上后应恰好落在 35%");

        // 每一格写回增益再读回来（CloudMusic 的持久化路径就是这个往返），位置不应漂移。
        double roundTripped = 0.0;
        for (int notch = 0; notch < 20; notch++) {
            roundTripped = VolumeControl.steppedPosition(roundTripped, 1);
            roundTripped = VolumeControl.gainToPosition(VolumeControl.positionToGain(roundTripped));
            assertEquals(Math.round(roundTripped * 100.0) / 100.0, roundTripped, GRID_EPSILON,
                    "第 " + (notch + 1) + " 格之后位置仍应落在 1% 刻度上");
        }
        assertEquals(1.0, roundTripped, 0.0, "从 0 起二十格向上应恰好到 100%");
    }

    @Test
    @DisplayName("滚轮步进钳在 0..1：两端继续滚不越界")
    void wheelStepIsClampedAtBothEnds() {
        assertEquals(0.05, VolumeControl.steppedPosition(0.0, 1), 0.0);
        assertEquals(0.0, VolumeControl.steppedPosition(0.0, -1), 0.0);
        assertEquals(0.0, VolumeControl.steppedPosition(0.02, -1), 0.0, "0.02 向下一格钳到 0");
        assertEquals(1.0, VolumeControl.steppedPosition(1.0, 1), 0.0);
        assertEquals(0.95, VolumeControl.steppedPosition(1.0, -1), 0.0);
        assertEquals(1.0, VolumeControl.steppedPosition(0.98, 1), 0.0, "0.98 向上一格钳到 1");
    }

    @Test
    @DisplayName("异常输入不产生 NaN/无穷：非法位置按 0、非法滚轮量按「没滚」处理")
    void degenerateInputsStayFinite() {
        assertEquals(0f, VolumeControl.positionToGain(Double.NaN), 0f);
        assertEquals(0.0, VolumeControl.gainToPosition(Float.NaN), 0.0);
        assertEquals(0.4, VolumeControl.steppedPosition(0.4 + 4e-9, Double.NaN), 0.0,
                "滚轮量为 NaN 等同没滚：位置不变，绝不能把音量清零");
        assertEquals(0.05, VolumeControl.steppedPosition(Double.NaN, 1), 0.0, "非法位置按 0 起步再向上一步");
        assertEquals(0.0, VolumeControl.steppedPosition(Double.NaN, -1), 0.0);

        float infinitePositionGain = VolumeControl.positionToGain(Double.POSITIVE_INFINITY);
        assertEquals(1f, infinitePositionGain, 0f, "正无穷位置钳到 1");

        float negativeInfiniteGainPosition = (float) VolumeControl.gainToPosition(Float.NEGATIVE_INFINITY);
        assertEquals(0f, negativeInfiniteGainPosition, 0f);
    }

    // ---- 竖向拖动中拇指的平滑（纯函数，不碰 GL）----

    private static final long NANOS_60_FPS = 16_666_667L;
    private static final long NANOS_144_FPS = 6_944_445L;

    @Test
    @DisplayName("起手帧直接落到目标：按下即落位，没有「追」的过程")
    void thumbFirstFrameLandsOnTarget() {
        assertEquals(0.73, VolumeControl.followThumb(-1.0, 0.73, 0L), 0.0);
        assertEquals(0.73, VolumeControl.followThumb(-1.0, 0.73, NANOS_60_FPS), 0.0);
    }

    @Test
    @DisplayName("拖动平滑按帧率无关的时间收敛：60fps 约 4 帧、144fps 约 8 帧贴上目标")
    void thumbFollowConvergesInWallClockTimeAcrossFrameRates() {
        double next = VolumeControl.followThumb(0.20, 0.80, NANOS_60_FPS);
        // 剩余 0.60，60fps 每帧走掉约 74%：落在 0.62~0.68
        assertTrue(next > 0.62 && next < 0.68, "60fps 一帧后应在 0.62~0.68 之间，实际 " + next);

        // 60fps：4 帧（约 67ms）内进入目标的 1% 以内；第 3 帧还没到，说明平滑是可见的。
        double position = 0.20;
        for (int frame = 0; frame < 3; frame++) {
            position = VolumeControl.followThumb(position, 0.80, NANOS_60_FPS);
        }
        assertTrue(position < 0.80 - 0.01, "三帧后不应已经贴上，否则就没有平滑感了，实际 " + position);
        position = VolumeControl.followThumb(position, 0.80, NANOS_60_FPS);
        assertEquals(0.80, position, 0.01, "四帧内应追到目标的 1% 以内");

        // 144fps：每帧走得更少，但 8 帧（约 56ms）同样贴上 —— 收敛看的是时间，不是帧数。
        position = 0.20;
        for (int frame = 0; frame < 7; frame++) {
            position = VolumeControl.followThumb(position, 0.80, NANOS_144_FPS);
        }
        assertTrue(position < 0.80 - 0.01, "144fps 七帧后还应留一点距离，实际 " + position);
        for (int frame = 7; frame < 8; frame++) {
            position = VolumeControl.followThumb(position, 0.80, NANOS_144_FPS);
        }
        assertEquals(0.80, position, 0.01, "八帧内应追到目标的 1% 以内");
    }

    @Test
    @DisplayName("逼近永不越过目标，且始终朝着目标单调前进")
    void thumbFollowNeverOvershootsAndAlwaysApproaches() {
        long[] elapsed = {0L, 1L, NANOS_144_FPS, NANOS_60_FPS, 500_000_000L, Long.MAX_VALUE / 4};
        for (long step : elapsed) {
            double up = VolumeControl.followThumb(0.20, 0.80, step);
            assertTrue(up >= 0.20 && up <= 0.80, "向上逼近不得越界 [" + step + "ns] -> " + up);
            double down = VolumeControl.followThumb(0.80, 0.20, step);
            assertTrue(down <= 0.80 && down >= 0.20, "向下逼近不得越界 [" + step + "ns] -> " + down);
            assertEquals(0.80 - up, down - 0.20, 1e-12, "上下应关于中点对称 [" + step + "ns]");
        }
        // 帧间隔越长追得越多（或相等，到钳位后），绝不倒退
        double shortStep = VolumeControl.followThumb(0.20, 0.80, NANOS_144_FPS);
        double longStep = VolumeControl.followThumb(0.20, 0.80, NANOS_60_FPS);
        double cappedStep = VolumeControl.followThumb(0.20, 0.80, Long.MAX_VALUE / 4);
        assertTrue(shortStep < longStep && longStep < cappedStep,
                "帧间隔越长不得追得更少：" + shortStep + " < " + longStep + " < " + cappedStep);
    }

    @Test
    @DisplayName("帧间隔钳在 250ms、时钟倒退按 0 算：极端输入下平滑值仍然有限且不越界")
    void thumbFollowClampsFrameTime() {
        double capped = VolumeControl.followThumb(0.20, 0.80, 250_000_000L);
        double huge = VolumeControl.followThumb(0.20, 0.80, 60_000_000_000L);
        assertEquals(capped, huge, 0.0, "超过 250ms 的帧间隔与 250ms 走得一样多");
        assertEquals(0.80, capped, 1e-4, "250ms 一帧基本追平目标");
        assertTrue(capped <= 0.80, "钳位后不得越过目标，实际 " + capped);
        assertFalse(Double.isNaN(capped), "不得为 NaN");

        assertEquals(0.20, VolumeControl.followThumb(0.20, 0.80, -5_000_000L), 0.0, "时钟倒退时不动");
        assertEquals(0.20, VolumeControl.followThumb(0.20, 0.80, 0L), 0.0, "零帧间隔时不动");
        assertEquals(0.20, VolumeControl.followThumb(0.20, 0.80, Long.MIN_VALUE), 0.0, "最负的纳秒数也不动");
    }

    @Test
    @DisplayName("平滑值写回增益后按 1% 取整：拖动中的增益始终落在刻度上")
    void smoothedThumbAlwaysWritesWholePercent() {
        double position = 0.0;
        for (int frame = 0; frame < 40; frame++) {
            position = VolumeControl.followThumb(position, 1.0, NANOS_60_FPS);
            float gain = VolumeControl.positionToGain(position);
            double back = VolumeControl.gainToPosition(gain);
            assertEquals(Math.round(back * 100.0) / 100.0, back, GRID_EPSILON,
                    "第 " + (frame + 1) + " 帧的增益换回位置应在 1% 刻度上");
            assertFalse(Float.isNaN(gain), "增益不得为 NaN");
        }
    }

    @Test
    void wheelMeterRetargetsButDragAndReleaseStayExact() {
        VolumeControl control = new VolumeControl();
        assertEquals(.3, control.sampleMeter(.3, 0, false));
        double middle = control.sampleMeter(.9, 30_000_000, false);
        assertTrue(middle > .3 && middle < .9);
        assertEquals(middle, control.sampleMeter(.1, 30_000_000, false));
        assertTrue(control.sampleMeter(.1, 60_000_000, false) < middle);
        assertEquals(.82, control.sampleMeter(.82, 80_000_000, true));
        control.hideVertical();
        assertEquals(.25, control.sampleMeter(.25, 90_000_000, false));
    }
}

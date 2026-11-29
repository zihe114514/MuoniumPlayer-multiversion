package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.Engine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.compose;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.formatPreset;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.formatSemitones;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.formatSpeed;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.isIdentity;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.isNaturalSpeed;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.sameSpeed;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.semitonesToRatio;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.sanitizeSemitones;
import static com.muoniumplayer.core.ncm.music.PlaybackSpeedMath.sanitizeSpeed;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 参考 SPlayer 的播放速度换算与合成逻辑的测试。全部纯计算，不启动 Minecraft。 */
class PlaybackSpeedMathTest {

    private static final float MIN = .94f;
    private static final float MAX = 1.06f;

    private static boolean same(float a, float b) {
        return Float.floatToIntBits(a) == Float.floatToIntBits(b);
    }

    private static boolean near(float a, float b) {
        return Math.abs(a - b) < 2e-5f;
    }

    @Test
    @DisplayName("速度夹取与步进对齐")
    void speedSanitization() {
        assertEquals(1.0f, sanitizeSpeed(Float.NaN));
        assertEquals(1.0f, sanitizeSpeed(Float.POSITIVE_INFINITY));
        assertEquals(2.0f, sanitizeSpeed(7f));
        assertEquals(0.5f, sanitizeSpeed(0.01f));
        assertEquals(1.15f, sanitizeSpeed(1.152f));
        assertEquals(1.15f, sanitizeSpeed(1.1499999f));
        assertTrue(sameSpeed(1.0f, 1.0004f));
        assertFalse(sameSpeed(1.0f, 1.05f));
        assertTrue(isNaturalSpeed(1.0f));
        assertFalse(isNaturalSpeed(1.2f));
    }

    @Test
    @DisplayName("半音与倍率的换算")
    void semitoneConversion() {
        assertEquals(2.0f, semitonesToRatio(12), 1e-6);
        assertEquals(0.5f, semitonesToRatio(-12), 1e-6);
        assertEquals(12, sanitizeSemitones(99));
        assertEquals(-12, sanitizeSemitones(-99));
        assertEquals(0, sanitizeSemitones(Double.NaN));
        assertTrue(near(semitonesToRatio(7), 1.498307f));
    }

    @Test
    @DisplayName("显示文本的格式")
    void formatText() {
        assertEquals("1.00x", formatSpeed(1.0f));
        assertEquals("1.25x", formatSpeed(1.25f));
        assertEquals("0.5x", formatPreset(0.5f));
        assertEquals("0.75x", formatPreset(0.75f));
        assertEquals("1x", formatPreset(1.0f));
        assertEquals("1.25x", formatPreset(1.25f));
        assertEquals("2x", formatPreset(2.0f));
        assertEquals("1.15x", formatPreset(1.15f));
        assertEquals("+3 半音", formatSemitones(3));
        assertEquals("-5 半音", formatSemitones(-5));
        assertEquals("0 半音", formatSemitones(0));
    }

    @Test
    @DisplayName("默认状态与预设定位")
    void identityAndPresets() {
        assertTrue(isIdentity(1f, 0, true));
        assertFalse(isIdentity(1f, 3, true));
        assertTrue(isIdentity(1f, 3, false));
        assertEquals(3, PlaybackSpeedMath.presetIndex(1.25f));
        assertEquals(-1, PlaybackSpeedMath.presetIndex(1.15f));
    }

    @Test
    @DisplayName("合成：用户值与交接曲线相乘，有伸缩层时音高独立")
    void composeWithStretch() {
        Engine e = compose(1.5f, 0, true, 1f, 1f, true, MIN, MAX);
        assertEquals(1.0f, e.readRate, 1e-6);
        assertEquals(1.5f, e.stretch, 1e-6);
        assertTrue(e.pitchPreserved);

        e = compose(1.0f, 3, true, 1f, 1f, true, MIN, MAX);
        assertTrue(near(e.readRate, 1.189207f));
        assertTrue(near(e.stretch, 1f / 1.189207f));

        e = compose(1.5f, 0, true, 1.06f, 1f, true, MIN, MAX);
        assertTrue(near(e.speed, 1.59f));
        assertTrue(near(e.stretch, 1.59f));
    }

    @Test
    @DisplayName("合成：同步关闭走磁带式，无伸缩层退回重采样")
    void composeFallback() {
        Engine e = compose(1.5f, 0, false, 1f, 1f, true, MIN, MAX);
        assertTrue(near(e.readRate, 1.5f));
        assertEquals(1.0f, e.stretch, 1e-6);
        assertFalse(e.pitchPreserved);

        e = compose(1.5f, 0, true, 1f, 1f, false, MIN, MAX);
        assertTrue(near(e.readRate, 1.5f));
        assertFalse(e.pitchPreserved);

        e = compose(1.5f, 0, true, 1.12f, 1f, false, MIN, MAX);
        assertTrue(near(e.readRate, 1.5f * MAX));
    }

    /**
     * 交接曲线（用户值为默认）的合成结果，必须与接入用户速度之前的 {@code setSpeedAndPitch} <b>逐位</b>相同。
     *
     * <p>旧公式抄在这里当金标准：有伸缩层且 {@code tempo / pitch} 落在 [0.5, 2.0] 时读头=pitch、伸缩=tempo/pitch；
     * 否则读头=clamp(tempo × pitch, mixMin, mixMax)、伸缩不碰。</p>
     *
     * <p>枚举范围故意拉到能越过伸缩层的边界。以前只测 {@code tempo ∈ [.8, 1.2] × pitch ∈ [.94, 1.06]}，
     * 那一片的伸缩因子全落在 [.75, 1.28]，回退路径一次都没被走到——而它正是两个合成入口出现分歧的地方。</p>
     */
    @Test
    @DisplayName("交接曲线的合成与旧的 automix 公式逐位等价（含伸缩越界的回退路径）")
    void composeMatchesOldAutomixFormula() {
        for (float tempo = .40f; tempo <= 2.60f + 1e-4f; tempo += .011f) {
            for (float pitch = .40f; pitch <= 2.60f + 1e-4f; pitch += .013f) {
                Engine e = PlaybackSpeedMath.composeForMix(tempo, pitch, true, MIN, MAX);
                // 旧公式在入口处先各夹到 [.5, 2]。
                float safeTempo = Math.max(.5f, Math.min(2f, tempo));
                float safePitch = Math.max(.5f, Math.min(2f, pitch));
                float oldStretch = safeTempo / safePitch;
                if (oldStretch >= PlaybackSpeedMath.MIN_SPEED && oldStretch <= PlaybackSpeedMath.MAX_SPEED) {
                    assertTrue(e.pitchPreserved, "应当保住音高 " + tempo + "/" + pitch);
                    assertTrue(same(e.readRate, safePitch), "readRate 不符 " + tempo + "/" + pitch);
                    assertTrue(same(e.stretch, oldStretch), "stretch 不符 " + tempo + "/" + pitch);
                } else {
                    // 回退：读头 = clamp(safeTempo × safePitch) 夹进 automix 预算，伸缩不参与。
                    assertFalse(e.pitchPreserved, "不该保住音高 " + tempo + "/" + pitch);
                    assertFalse(e.pitchApproximated, "交接曲线不走「音高取最近值」那条路 " + tempo + "/" + pitch);
                    float oldCombined = Math.max(MIN, Math.min(MAX, safeTempo * safePitch));
                    assertTrue(same(e.readRate, oldCombined), "回退读头不符 " + tempo + "/" + pitch);
                    assertEquals(1.0f, e.stretch, 0f, "回退时伸缩必须归 1 " + tempo + "/" + pitch);
                }
                Engine f = PlaybackSpeedMath.composeForMix(tempo, pitch, false, MIN, MAX);
                float oldCombined = Math.max(MIN, Math.min(MAX, safeTempo * safePitch));
                assertTrue(same(f.readRate, oldCombined), "回退读头不符 " + tempo + "/" + pitch);
            }
        }
    }

    /**
     * 「音调同步」开着、也有伸缩层时，用户选的音调<b>不能反向</b>。
     *
     * <p>伸缩层只到 [0.5, 2.0]，所以给定音调后只有一段速度能精确保音高。够不着的那 212 种组合
     * （合法范围 775 种）以前直接退回磁带式，音高完全由速度决定：「2× + 降 12 半音」听成「2× + 升 12 半音」，
     * 「2× + 降 1 半音」听成升 12 半音。现在让读头落在离目标最近的可达音高上：速度精确，音高只会
     * 比目标<b>更靠近 0</b>，绝不会越过 0 到另一头去。</p>
     */
    @Test
    @DisplayName("同步开着时，任何速度 × 音调组合都不会把音调弄反")
    void syncedPitchNeverFlipsSign() {
        int approximated = 0;
        for (int step = 10; step <= 40; step++) {
            float speed = step * PlaybackSpeedMath.SPEED_STEP;
            for (int semis = PlaybackSpeedMath.MIN_SEMITONES; semis <= PlaybackSpeedMath.MAX_SEMITONES; semis++) {
                Engine e = compose(speed, semis, true, 1f, 1f, true, MIN, MAX);
                // 速度必须精确：这是用户最直接能感知的量，任何情况下都不能被偷改。
                assertTrue(near(e.speed, PlaybackSpeedMath.snapToStep(speed)), "速度不精确 " + speed + "/" + semis);
                assertTrue(near(e.readRate * e.stretch, e.speed), "读头 × 伸缩 ≠ 速度 " + speed + "/" + semis);
                // 伸缩因子必须落在伸缩层的真实范围内，否则引擎会自己夹回去，速度就不准了。
                assertTrue(e.stretch >= PlaybackSpeedMath.MIN_SPEED - 1e-5f && e.stretch <= PlaybackSpeedMath.MAX_SPEED + 1e-5f,
                        "伸缩越界 " + speed + "/" + semis + " stretch=" + e.stretch);

                double actualSemis = PlaybackSpeedMath.ratioToSemitones(e.pitchRatio);
                if (e.pitchPreserved) {
                    assertEquals(semis, actualSemis, "保住音高时必须精确 " + speed + "/" + semis);
                    assertFalse(e.pitchApproximated);
                } else {
                    // 只能近似：实际音高与目标同号（或为 0），且幅度不超过目标。
                    assertTrue(e.pitchApproximated, "应当标记为近似 " + speed + "/" + semis);
                    assertTrue(actualSemis * semis >= 0, "音调被弄反了 " + speed + "/" + semis + " 实际 " + actualSemis);
                    assertTrue(Math.abs(actualSemis) <= Math.abs(semis),
                            "近似后的偏移比目标还远 " + speed + "/" + semis + " 实际 " + actualSemis);
                    approximated++;
                }
            }
        }
        // 两个方向的最坏情况各钉一个，免得以后有人把「近似」改没了却不自知。
        Engine low = compose(2.0f, -12, true, 1f, 1f, true, MIN, MAX);
        assertEquals(0, PlaybackSpeedMath.ratioToSemitones(low.pitchRatio), "2× + 降 12：最近可达是 0 半音");
        assertTrue(low.pitchApproximated);
        Engine one = compose(2.0f, -1, true, 1f, 1f, true, MIN, MAX);
        assertEquals(0, PlaybackSpeedMath.ratioToSemitones(one.pitchRatio), "2× + 降 1：最近可达是 0 半音");
        assertEquals(212, approximated, "合法范围内只能近似的组合数变了——伸缩范围或公式动过了");
    }

    /** 同步关掉（磁带式）或这首歌没有伸缩层：只剩读头一个旋钮，音高跟着速度走是预期效果，不算近似。 */
    @Test
    @DisplayName("磁带式与无伸缩层：不标记为近似")
    void tapeAndNoStretchAreNotApproximated() {
        Engine tape = compose(2.0f, -12, false, 1f, 1f, true, MIN, MAX);
        assertFalse(tape.pitchApproximated);
        assertFalse(tape.pitchPreserved);
        assertTrue(near(tape.readRate, 2.0f), "磁带式音高只跟速度走");

        Engine bare = compose(2.0f, -12, true, 1f, 1f, false, MIN, MAX);
        assertFalse(bare.pitchApproximated, "没有伸缩层时无从近似");
        assertFalse(bare.pitchPreserved);
    }

    /** 界面提示用的判定：与 compose 的结果必须一致。 */
    @Test
    @DisplayName("isExact 与 compose 的结果一致")
    void isExactAgreesWithCompose() {
        for (int step = 10; step <= 40; step++) {
            float speed = step * PlaybackSpeedMath.SPEED_STEP;
            for (int semis = PlaybackSpeedMath.MIN_SEMITONES; semis <= PlaybackSpeedMath.MAX_SEMITONES; semis++) {
                Engine e = compose(speed, semis, true, 1f, 1f, true, MIN, MAX);
                assertEquals(e.pitchPreserved, PlaybackSpeedMath.isExact(speed, semis, true, true),
                        "isExact 与 compose 不一致 " + speed + "/" + semis);
            }
        }
        assertFalse(PlaybackSpeedMath.isExact(1.0f, 0, false, true), "同步关着不算精确保音调");
        assertFalse(PlaybackSpeedMath.isExact(1.0f, 0, true, false), "没有伸缩层不算精确保音调");
    }

    /** 交接曲线的连续速度不能被吸附到 0.05 步进，否则节拍对齐失准。 */
    @Test
    @DisplayName("交接曲线的连续速度不被吸附到步进")
    void composeKeepsContinuousMixSpeed() {
        for (float mix : new float[] {.94f, .973f, 1.017f, 1.06f, 1.119f}) {
            Engine e = compose(1f, 0, true, mix, 1f, true, MIN, MAX);
            assertTrue(near(e.stretch, mix), "stretch 被吸附 " + mix);
        }
    }
}

package com.muoniumplayer.core.viper;

import com.muoniumplayer.core.viper.dsp.DiffSurround;
import com.muoniumplayer.core.viper.dsp.FETCompressor;
import com.muoniumplayer.core.viper.dsp.IIRFilter;
import com.muoniumplayer.core.viper.dsp.MatrixConvolver;
import com.muoniumplayer.core.viper.dsp.StereoImager;
import com.muoniumplayer.core.viper.dsp.ViPER;
import com.muoniumplayer.core.viper.dsp.ViPERParams;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ViPER} 引擎冒烟：Process 链（输出段顺序：scale → pan → 逐样本限幅）、
 * 复位请求、核装载/卸载、GainReduction 读数。深层 DSP 的正确性由逐模块移植细节保证，
 * 这里钉的是「链的接线与语义边界」。
 */
class ViPEREngineTest {
    @Test void compressorReadsPresetUnitsAndRatioWithBothKneeModes() {
        for (boolean auto : new boolean[]{false, true}) {
            var compressor = new FETCompressor();
            compressor.setThreshold((float) Math.log(.125));
            compressor.setKneeAuto(auto);
            compressor.setGainAuto(false);
            compressor.setAttackAuto(false);
            compressor.setAttack(.001f);
            compressor.setRatio(-1);
            compressor.reset();
            float[] block = constant(2048, .5f);
            compressor.process(block, 2048);
            assertEquals(.25, block[4095], .0001);
            assertEquals(6.02, compressor.getGainReductionDb(), .01);
            compressor.setRatio(0);
            compressor.reset();
            block = constant(2048, .5f);
            compressor.process(block, 2048);
            assertArrayEquals(constant(2048, .5f), block);
        }
    }

    @Test void differentialDelayKeepsDryChannelAndCrossesCallbackBoundaries() {
        var delay = new DiffSurround();
        delay.setSampleRate(48000);
        delay.setDelayTime(5);
        delay.setEnable(true);
        for (boolean reverse : new boolean[]{false, true}) {
            delay.setReverse(reverse);
            int side = reverse ? 0 : 1;
            float[] impulse = new float[128];
            impulse[side] = .7f;
            impulse[1 - side] = .3f;
            delay.process(impulse, 64);
            assertEquals(.3f, impulse[1 - side]);
            assertEquals(0f, impulse[side]);
            float[] rest = new float[512];
            delay.process(rest, 256);
            float[] expected = new float[512];
            expected[(240 - 64) * 2 + side] = .7f;
            assertArrayEquals(expected, rest);
        }
        delay.setWetDryMix(0);
        float[] dry = {.3f, -.2f};
        delay.process(dry, 1);
        assertArrayEquals(new float[]{.3f, -.2f}, dry);
    }

    @Test void flatEqAndNeutralWidthsPreserveWaveformAndWidthKeepsTheCenter() {
        float[] input = new float[8192];
        for (int i = 0; i < input.length; i += 2) input[i] = (float) Math.sin(i * Math.PI / 48);
        var imager = new StereoImager();
        imager.setEnable(true);
        for (int bands : new int[]{10, 15, 25, 31}) {
            var eq = new IIRFilter(bands);
            eq.setSampleRate(48000);
            eq.setEnable(true);
            float[] copy = input.clone();
            eq.process(copy, 4096);
            imager.process(copy, 4096);
            assertArrayEquals(input, copy);
            if (bands == 10) {
                eq.setBandLevel(5, 6);
                eq.process(copy, 4096);
                assertTrue(copy[96 * 40 + 24] > 1.5f);
            }
        }
        imager.setMidWidth(150);
        float[] wide = input.clone();
        imager.process(wide, 4096);
        assertFalse(Arrays.equals(input, wide));
        for (int i = 0; i < wide.length; i += 2) assertEquals(input[i], wide[i] + wide[i+1], 1e-6);
    }

    private static double[] renderTone(String effect, int hz, int blockSize) {
        var processor = new ViperMasterProcessor();
        processor.configure(true, ViperPresetParser.parse("{\"schemaVersion\":2.1," + effect + "}", "tone"));
        double[] result = new double[16384 * 2];
        for (int start = 0; start < result.length; start += blockSize * 2) {
            double[] block = new double[Math.min(blockSize * 2, result.length - start)];
            for (int i = 0; i < block.length; i += 2) {
                block[i] = .32 * Math.sin(Math.PI * hz * (start + i) / 48000);
                block[i + 1] = block[i] * .8;
            }
            processor.process(block, 2, 48000);
            System.arraycopy(block, 0, result, start, block.length);
        }
        return result;
    }

    private static double tailRms(double[] samples) {
        double power = 0;
        for (int i = samples.length / 2; i < samples.length; i++) power += samples[i] * samples[i];
        return Math.sqrt(2 * power / samples.length);
    }

    @Test void defaultCompressorPresetsRemainAudibleInTheMasterChain() {
        for (String group : new String[]{"fetCompressor", "multibandCompressor"}) {
            double rms = tailRms(renderTone("\"" + group + "\":{\"enable\":true}", 440, 64));
            assertTrue(rms > .08 && rms < .21, group + " RMS " + rms);
        }
    }

    @Test void bassAndHeadphoneSurroundAreIndependentOfCallbackSize() {
        for (String key : new String[]{"bass", "bassMono", "headphoneSurround"}) {
            boolean headphone = key.equals("headphoneSurround");
            String effect = "\"" + key + "\":{\"enable\":true" + (headphone ? "}" : ",\"mode\":1}");
            double[] reference = renderTone(effect, 60, 4096);
            for (int size : new int[]{64, 127}) assertArrayEquals(reference, renderTone(effect, 60, size), 1e-6);
            if (headphone) {
                assertArrayEquals(new double[4352 * 2], Arrays.copyOf(reference, 4352 * 2));
                assertTrue(tailRms(reference) > .01);
            } else {
                assertTrue(tailRms(reference) > .24);
                assertEquals(.205, tailRms(renderTone(effect, 4000, 64)), .004);
            }
        }
    }

    @Test void sharedSpectraMatchExpandedMatrixAcrossBlocksAndReloads() {
        var compact = new MatrixConvolver();
        var expanded = new MatrixConvolver();
        var mix = new MatrixConvolver.MatrixConvolverMix();
        mix.wet = .8f;
        mix.outputGain = .9f;
        mix.crossDelayFrames = 17;
        var random = new java.util.Random(57);
        for (int channels : new int[]{1, 2, 4, 1}) {
            int frames = 2137;
            float[] ir = new float[frames * channels];
            float[] matrix = new float[frames * 4];
            for (int i = 0; i < ir.length; i++) ir[i] = (random.nextFloat() - .5f) * .01f;
            for (int i = 0; i < matrix.length; i++) {
                matrix[i] = ir[i / 4 * channels + i % channels];
            }
            assertTrue(compact.loadInterleaved(ir, frames, channels, 48000));
            assertTrue(expanded.loadInterleaved(matrix, frames, 4, 48000));
            assertFalse(compact.loadInterleaved(ir, frames + 1, channels, 48000));
            for (var route : MatrixConvolver.MatrixRouting.values()) {
                mix.routing = route;
                compact.reset();
                expanded.reset();
                for (int block = 0; block < 50; block++) {
                    mix.cross = block < 13 ? 0f : .6f;
                    float[] data = new float[254];
                    for (int i = 0; i < data.length; i++) data[i] = random.nextFloat() - .5f;
                    float[] reference = data.clone();
                    expanded.process(reference, reference, 127, mix);
                    compact.process(data, data, 127, mix);
                    assertArrayEquals(reference, data);
                }
            }
        }
    }

    @Test void limiterReleaseTracksTheNewProcessingRateAfterReset() {
        var engine = new ViPER();
        engine.setSampleRate(48000);
        engine.requestEffectsReset();
        float[] audio = new float[4096 * 2];
        Arrays.fill(audio, .5f);
        audio[0] = 2;
        engine.process(audio, 4096);
        assertEquals(.5 * (1 - .5 * Math.exp(-3839.0 / 3840)), audio[8190], .0002);
        assertEquals(.5, audio[8191], .00001);
    }


    private static float[] constant(int frames, float value) {
        float[] buffer = new float[frames * 2];
        Arrays.fill(buffer, value);
        return buffer;
    }

    @Test
    @DisplayName("静音进、静音出（全默认参数）")
    void silenceInSilenceOut() {
        ViPER engine = new ViPER();
        float[] buffer = new float[1024];
        engine.process(buffer, 512);
        for (float v : buffer) {
            assertEquals(0.0f, v, 0.0f);
        }
    }

    @Test
    @DisplayName("主链输出段：音量缩放 → 限幅器逐样本 256 前瞻（与旧实现一致）")
    void masterChainScaleAndLimiter() {
        ViPER engine = new ViPER();
        ViPERParams params = new ViPERParams();
        params.masterLimiter.threshold = 1.0f;
        params.masterLimiter.outputVolume = 0.5f;
        params.masterLimiter.channelPan = 0.0f;
        engine.applyParams(params);

        float[] buffer = constant(512, 1.0f);
        engine.process(buffer, 512);
        assertEquals(0.0f, buffer[0], 0.0f, "前 256 帧在前瞻窗口内");
        assertEquals(0.0f, buffer[255 * 2], 0.0f);
        assertEquals(0.5f, buffer[256 * 2], 1e-6f, "第 256 帧起 = 缩放后的延迟样本");
        assertEquals(0.5f, buffer[511 * 2 + 1], 1e-6f);
    }

    @Test
    @DisplayName("复位请求在下一缓冲开头被消费（限幅器延迟线清空）")
    void resetRequestConsumedOnNextProcess() {
        ViPER engine = new ViPER();
        ViPERParams params = new ViPERParams();
        params.masterLimiter.outputVolume = 1.0f;
        engine.applyParams(params);

        float[] warm = constant(600, 0.5f);
        engine.process(warm, 600);
        assertEquals(0.5f, warm[512 * 2], 1e-6f);

        engine.requestEffectsReset();
        float[] again = constant(600, 0.5f);
        engine.process(again, 600);
        assertEquals(0.0f, again[0], 0.0f, "复位后第一个样本仍在窗口里");
        assertEquals(0.5f, again[256 * 2], 1e-6f);
        assertEquals(1200L, engine.getProcessedFrames(), "帧计数覆盖两次处理");
    }

    @Test
    @DisplayName("卷积核装载/卸载：成功返回 kernelId，卸载后归零")
    void kernelLoadAndUnload() {
        ViPER engine = new ViPER();
        float[] kernel = new float[64];
        kernel[0] = 1.0f;
        Integer id = engine.loadConvolverKernel(kernel, 64, 1, 77);
        assertEquals(Integer.valueOf(77), id);
        assertEquals(77, engine.getConvolverKernelID());

        engine.unloadConvolverKernel();
        assertEquals(0, engine.getConvolverKernelID());
    }

    @Test
    @DisplayName("非法核参数被拒绝（null / 帧数不足 / 声道非法）")
    void kernelRejectsInvalid() {
        ViPER engine = new ViPER();
        assertNull(engine.loadConvolverKernel(null, 64, 1, 1));
        assertNull(engine.loadConvolverKernel(new float[8], 8, 1, 1));
        assertNull(engine.loadConvolverKernel(new float[64], 64, 3, 1));
    }

    @Test
    @DisplayName("压缩器增益缩减读数：6 项（5 段 MBC + FET）")
    void gainReductionReadout() {
        ViPER engine = new ViPER();
        float[] values = engine.getCompressorGainReductionDb();
        assertEquals(6, values.length);
        for (float v : values) {
            assertTrue(Float.isFinite(v));
        }
    }

    @Test
    @DisplayName("参数变化检测：相同参数重复下发不重复触发重逻辑（applyParams 幂等）")
    void applyParamsIdempotent() {
        ViPER engine = new ViPER();
        ViPERParams params = new ViPERParams();
        params.masterLimiter.outputVolume = 0.8f;
        engine.applyParams(params);
        float[] first = constant(600, 1.0f);
        engine.process(first, 600);

        // 同一份参数再次 apply：masterLimiter 相等 → 跳过下发；处理结果只受状态影响。
        engine.applyParams(params);
        float[] second = constant(600, 1.0f);
        engine.process(second, 600);
        assertEquals(first[256 * 2], second[256 * 2], 0.0f);

        // 参数变化 → 下发（音量变化在下一缓冲生效，链序不变）。
        ViPERParams changed = new ViPERParams();
        changed.masterLimiter.outputVolume = 0.4f;
        engine.applyParams(changed);
        assertNotEquals(params.masterLimiter.outputVolume, changed.masterLimiter.outputVolume);
        float[] third = constant(600, 1.0f);
        engine.process(third, 600);
        assertEquals(0.4f, third[256 * 2], 1e-6f);
    }

    @Test
    @DisplayName("48 kHz 主处理域：ViPERDDC 命中 48k 系数表，混响与电子管随采样率缩放")
    void sampleRate48kDdcAndTimeConstantEffectsWork() {
        ViPER engine = new ViPER();
        engine.setSampleRate(48_000);
        engine.requestEffectsReset();
        engine.loadDdcCoefficients(
                new float[]{1.0f, 0.0f, 0.0f, 0.0f, 0.0f},
                new float[]{0.25f, 0.0f, 0.0f, 0.0f, 0.0f},
                1);

        ViPERParams params = new ViPERParams();
        params.ddc.enable = true;
        engine.applyParams(params);

        float[] ddcBuf = constant(512, 0.8f);
        engine.process(ddcBuf, 512);
        // 第 256 帧之后跨过限幅器 256 帧前瞻窗口，应得到 0.8 * 0.25 = 0.2。
        assertEquals(0.2f, ddcBuf[300 * 2], 1e-5f);

        // 启用 48 kHz 混响、电子管与自然清晰度，确认输出保持有限且存在混响尾音。
        // 注意 applyParams 保存入参引用做差分，需构造新 ViPERParams 快照而不是原地修改。
        ViPERParams reverbParams = new ViPERParams();
        reverbParams.reverb.enable = true;
        reverbParams.reverb.roomSize = 0.7f;
        reverbParams.reverb.width = 0.8f;
        reverbParams.reverb.damp = 0.4f;
        reverbParams.reverb.wet = 0.5f;
        reverbParams.reverb.dry = 0.5f;
        reverbParams.tubeSimulator.enable = true;
        reverbParams.clarity.enable = true;
        reverbParams.clarity.mode = 0;
        reverbParams.clarity.gain = 0.5f;
        engine.applyParams(reverbParams);
        engine.requestEffectsReset();

        float[] impulse = new float[4096 * 2];
        for (int i = 0; i < 64 * 2; i++) {
            impulse[i] = 0.5f;
        }
        engine.process(impulse, 4096);

        float tailEnergy = 0.0f;
        for (int i = 1024 * 2; i < impulse.length; i++) {
            assertTrue(Float.isFinite(impulse[i]), "样本应保持有限值");
            tailEnergy += Math.abs(impulse[i]);
        }
        assertTrue(tailEnergy > 0.01f, "48 kHz 混响应产生非零尾音");
    }
}

package com.muoniumplayer.core.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioResamplerTest {

    @Test
    void constantSignalKeepsItsLevelAcrossUpsampling() {
        int frames = 4_410;
        float[] input = new float[frames * 2];
        for (int i = 0; i < input.length; i++) input[i] = .25f;

        AudioResampler.Result result = AudioResampler.resampleInterleaved(
                input, frames, 2, 44_100, 96_000);
        assertEquals(9_600, result.frames());
        for (float sample : result.samples()) {
            assertEquals(.25f, sample, .004f);
        }
    }

    @Test
    void passbandToneRetainsDurationAndEnergy() {
        int sourceRate = 44_100;
        int frames = sourceRate / 2;
        float[] input = mono(frames, sourceRate, 1_000.0);
        AudioResampler.Result result = AudioResampler.resampleInterleaved(
                input, frames, 1, sourceRate, 96_000);

        assertEquals(48_000, result.frames());
        double rms = rms(result.samples(), 256, result.frames() - 256);
        assertEquals(.707106 * .5, rms, .025);
    }

    @Test
    void downsamplingRejectsToneAboveDestinationNyquist() {
        int sourceRate = 96_000;
        int frames = sourceRate / 2;
        float[] input = mono(frames, sourceRate, 30_000.0);
        AudioResampler.Result result = AudioResampler.resampleInterleaved(
                input, frames, 1, sourceRate, 48_000);

        assertEquals(24_000, result.frames());
        double rms = rms(result.samples(), 256, result.frames() - 256);
        assertTrue(rms < .01, "alias RMS=" + rms);
    }

    @Test
    void upsamplingDoesNotLeaveASpectralImageAboveTheSourceNyquist() {
        int sourceRate = 44_100;
        int frames = sourceRate * 2;
        AudioResampler.Result result = AudioResampler.resampleInterleaved(
                mono(frames, sourceRate, 18_000.0), frames, 1, sourceRate, 96_000);

        // The 18 kHz tone and its 96 kHz image at 78 kHz must both stay well below
        // the passband level; the image is what a linear interpolator would leak.
        double passband = bandEnergy(result.samples(), 96_000, 18_000.0, 400.0);
        double image = bandEnergy(result.samples(), 96_000, 78_000.0, 400.0);
        assertTrue(image < passband * 1.0e-4, "image=" + image + " passband=" + passband);
    }

    @Test
    void downsamplingKeepsPassbandToneAndRejectsMirror() {
        int sourceRate = 96_000;
        int frames = sourceRate * 2;
        AudioResampler.Result result = AudioResampler.resampleInterleaved(
                mono(frames, sourceRate, 10_000.0), frames, 1, sourceRate, 48_000);
        assertEquals(96_000, result.frames(), "two seconds of audio stays two seconds after 2:1 decimation");
        double passband = bandEnergy(result.samples(), 48_000, 10_000.0, 400.0);
        double mirror = bandEnergy(result.samples(), 48_000, 38_000.0, 400.0);
        assertTrue(passband > 1.0e-3, "passband=" + passband);
        assertTrue(mirror < passband * 1.0e-4, "mirror=" + mirror + " passband=" + passband);
    }

    private static float[] mono(int frames, int sampleRate, double frequency) {
        float[] samples = new float[frames];
        for (int frame = 0; frame < frames; frame++) {
            samples[frame] = (float) (.5 * Math.sin(2.0 * Math.PI * frequency * frame / sampleRate));
        }
        return samples;
    }

    private static double rms(float[] samples, int start, int end) {
        double sum = 0.0;
        int count = 0;
        for (int i = Math.max(0, start); i < Math.min(samples.length, end); i++) {
            sum += samples[i] * samples[i];
            count++;
        }
        return count == 0 ? 0.0 : Math.sqrt(sum / count);
    }

    /** Energy of a narrow band around {@code frequency}, measured with a sliding DFT. */
    private static double bandEnergy(float[] samples, int sampleRate, double frequency, double bandwidth) {
        int length = 1 << 14;
        int start = 512;
        double sum = 0.0;
        int count = 0;
        for (int bin = -2; bin <= 2; bin++) {
            double probe = frequency + bin * bandwidth / 2.0;
            if (probe <= 0 || probe >= sampleRate / 2.0) continue;
            double re = 0.0, im = 0.0;
            for (int i = 0; i < length; i++) {
                double angle = 2.0 * Math.PI * probe * i / sampleRate;
                re += samples[start + i] * Math.cos(angle);
                im -= samples[start + i] * Math.sin(angle);
            }
            sum += re * re + im * im;
            count++;
        }
        return count == 0 ? 0.0 : sum / count / (length * length);
    }
}

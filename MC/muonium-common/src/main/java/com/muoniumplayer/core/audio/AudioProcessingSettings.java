package com.muoniumplayer.core.audio;

/**
 * Single processing-rate contract for the main music graph.
 *
 * <p>The source decoder, JSyn synthesis engine, ViPER, acoustics and OpenAL
 * output all use this rate. Keeping one constant here prevents a source file
 * rate from leaking into only one stage and silently reintroducing a linear
 * interpolation path.</p>
 */
public final class AudioProcessingSettings {
    /**
     * Internal high-fidelity rate. Matches modern OS/OpenAL/WASAPI/SVC hardware mixers and
     * ViPER4Android's native 48 kHz DSP tables (DDC/VHE/reverb/FIR) while eliminating JSyn's
     * real-time linear interpolation by resampling 44.1 kHz / Hi-Res sources once via libswresample.
     */
    public static final int SAMPLE_RATE = 48_000;
    /** The main music graph is stereo throughout. */
    public static final int CHANNELS = 2;

    private AudioProcessingSettings() {
    }
}

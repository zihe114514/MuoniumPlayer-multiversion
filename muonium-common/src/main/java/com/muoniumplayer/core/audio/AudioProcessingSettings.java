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
    /** Internal high-fidelity rate. Source material is resampled once during file preparation. */
    public static final int SAMPLE_RATE = 96_000;
    /** The main music graph is stereo throughout. */
    public static final int CHANNELS = 2;

    private AudioProcessingSettings() {
    }
}

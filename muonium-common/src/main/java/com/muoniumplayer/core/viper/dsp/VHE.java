package com.muoniumplayer.core.viper.dsp;

import com.muoniumplayer.core.audio.AudioResampler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * VHE — Virtual Headphone / Virtual Surround (耳机环绕 / 虚拟声场).
 *
 * Line-by-line Java port of NEURAX-FX/ViPERDSP {@code viper/effects/VHE.{h,cpp}}.
 *
 * Mirror notes vs. upstream:
 *  - Upstream stores the 5x2x2 impulse-response tables as C {@code static const float[]}
 *    arrays compiled into the binary. Here those tables are extracted (see
 *    .workbuddy/tmp/viper/extract_vhe_tables.py) into little-endian float32 resources
 *    under {@code /com/muoniumplayer/viper/vhe/} and loaded at reset() time instead.
 *  - The scalar *gain* constants are not arrays, so they are kept here (mirroring
 *    VHE.cpp) rather than emitted as resources.
 *  - {@code PConvSingle} (the partitioned convolver) and {@code WaveBuffer} are provided
 *    by sibling agents; this class calls them with the exact upstream method names in
 *    first-letter-lowercase Java form. If either class is absent the compile step will
 *    report a "cannot find symbol" — that residual error is expected and tolerated.
 *  - Resource-missing or unsupported (level/rate) paths mirror the upstream "do not load
 *    kernel" behaviour: the convolver stays unusable and {@link #process} bypasses
 *    (returns the input frame count). No exceptions are thrown and {@link #process} does
 *    no allocation and emits no logs.
 */
public final class VHE {

    /** Upstream {@code VIPER_DEFAULT_SAMPLING_RATE}. */
    private static final int DEFAULT_SAMPLING_RATE = 44100;
    /** Upstream {@code conv_size_} / segment size passed to LoadKernel. */
    static final int CONV_SIZE = 4096;
    /** Resource table directory on the classpath. */
    private static final String RES_DIR = "/com/muoniumplayer/viper/vhe/";

    private boolean enable_;

    private int samplingRate_;
    private int effectLevel_;
    private int convSize_;

    private final PConvSingle convLeft_ = new PConvSingle();
    private final PConvSingle convRight_ = new PConvSingle();
    private final WaveBuffer bufA_;
    private final WaveBuffer bufB_;

    public VHE() {
        enable_ = false;
        samplingRate_ = DEFAULT_SAMPLING_RATE;
        effectLevel_ = 0;
        convSize_ = 0;
        // The partition loop needs strictly more than one segment before consuming it.
        bufA_ = new WaveBuffer(2, CONV_SIZE * 2);
        bufB_ = new WaveBuffer(2, 0x1000);
        reset();
    }

    /**
     * Mirror of {@code uint32_t VHE::Process(const float*, float*, uint32_t)}.
     *
     * @return number of frames written into {@code dest} (equals {@code frameSize} on the
     *         bypass / disabled path).
     */
    public int process(final float[] source, final float[] dest, final int frameSize) {
        if (enable_ && convLeft_.instanceUsable() && convRight_.instanceUsable()) {
            if (bufA_.pushSamples(source, frameSize) != 0) {
                while (bufA_.getBufferOffset() > convSize_) {
                    final float[] buffer = bufA_.getBuffer();
                    convLeft_.convolveInterleaved(buffer, 0);
                    convRight_.convolveInterleaved(buffer, 1);
                    bufB_.pushSamples(buffer, convSize_);
                    bufA_.popSamples(convSize_, true);
                }
                return bufB_.popSamples(dest, frameSize, false);
            }
        }
        return frameSize;
    }

    /** Mirror of {@code void VHE::Reset()}. */
    public void reset() {
        bufA_.reset();
        bufB_.reset();

        convLeft_.reset();
        convLeft_.unloadKernel();
        convRight_.reset();
        convRight_.unloadKernel();
        // Enabling always calls reset. Disabled effects need no HRIR reads or FFT preparation.
        if (!enable_) return;

        if (effectLevel_ > 4) {
            // Unsupported effect level: do not load a kernel (mirror upstream LOGD + return).
            return;
        }

        // The extracted resources only ship at 44.1/48 kHz. For the unified
        // high-fidelity domain use the 48 kHz table and resample it before the
        // partitioned convolver is built, preserving the IR's real duration.
        final int sourceRate = samplingRate_ == 44100 ? 44100 : 48000;
        final String resourceRate = sourceRate == 44100 ? "44100" : "48000";
        final float[] arrLeft = loadF32("L" + effectLevel_ + "_" + resourceRate + "_L.f32");
        final float[] arrRight = loadF32("L" + effectLevel_ + "_" + resourceRate + "_R.f32");
        final float gain = switch (effectLevel_) {
            case 0 -> 2.94595f;
            case 1 -> 0.944061f;
            case 2 -> sourceRate == 44100 ? 1.544582f : 1.531516f;
            case 3 -> sourceRate == 44100 ? 1.584257f : 1.567789f;
            case 4 -> sourceRate == 44100 ? 1.466681f : 1.487227f;
            default -> 0.0f;
        };

        // If either channel resource is missing/unreadable, mirror the upstream
        // "do not load kernel" path: leave the convolvers unusable (bypass).
        if (arrLeft == null || arrRight == null) {
            return;
        }

        if (samplingRate_ == sourceRate) {
            convLeft_.loadKernel(arrLeft, gain, arrLeft.length, CONV_SIZE);
            convRight_.loadKernel(arrRight, gain, arrRight.length, CONV_SIZE);
        } else {
            final AudioResampler.Result preparedLeft;
            final AudioResampler.Result preparedRight;
            try {
                preparedLeft = AudioResampler.resampleInterleaved(
                        arrLeft, arrLeft.length, 1, sourceRate, samplingRate_);
                preparedRight = AudioResampler.resampleInterleaved(
                        arrRight, arrRight.length, 1, sourceRate, samplingRate_);
            } catch (RuntimeException invalidKernel) {
                return;
            }
            convLeft_.loadKernel(preparedLeft.samples(), gain, preparedLeft.frames(), CONV_SIZE);
            convRight_.loadKernel(preparedRight.samples(), gain, preparedRight.frames(), CONV_SIZE);
        }
        convSize_ = CONV_SIZE;
    }

    /** Mirror of {@code bool VHE::GetEnable() const}. */
    public boolean getEnable() {
        return enable_;
    }

    /** Mirror of {@code void VHE::SetEnable(bool)}. */
    public void setEnable(final boolean enable) {
        if (enable_ != enable) {
            enable_ = enable;
            if (enable_) {
                reset();
            }
        }
    }

    /** Mirror of {@code void VHE::SetEffectLevel(uint32_t)}. */
    public void setEffectLevel(final int value) {
        if (effectLevel_ != value) {
            if (value < 5) {
                effectLevel_ = value;
                reset();
            }
        }
    }

    /** Mirror of {@code void VHE::SetSamplingRate(uint32_t)}. */
    public void setSampleRate(final int samplingRate) {
        if (samplingRate_ != samplingRate) {
            samplingRate_ = samplingRate;
            reset();
        }
    }

    /**
     * Loads a little-endian float32 resource from the classpath.
     *
     * @return the float array, or {@code null} if the resource is missing or unreadable.
     *         Callers treat {@code null} as "do not load kernel" (bypass path); this
     *         method never throws.
     */
    private float[] loadF32(final String name) {
        try (InputStream in = VHE.class.getResourceAsStream(RES_DIR + name)) {
            if (in == null) {
                return null;
            }
            final ByteArrayOutputStream bos = new ByteArrayOutputStream();
            final byte[] tmp = new byte[8192];
            int r;
            while ((r = in.read(tmp)) != -1) {
                bos.write(tmp, 0, r);
            }
            final byte[] bytes = bos.toByteArray();
            if ((bytes.length % 4) != 0) {
                return null;
            }
            final ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            final float[] out = new float[bytes.length / 4];
            bb.asFloatBuffer().get(out);
            return out;
        } catch (final IOException ignored) {
            return null;
        }
    }
}

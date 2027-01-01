package com.muoniumplayer.core.viper;

import com.muoniumplayer.core.audio.AudioProcessingSettings;
import com.muoniumplayer.core.audio.AudioResampler;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.viper.dsp.ViPER;
import com.muoniumplayer.core.viper.dsp.WavReader;

import repackage.com.jsyn.engine.SynthesisEngine;

import java.io.File;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 控制侧构造完整的独立引擎，包括资源解析、FFT 和延迟线。发布后只有音频线程
 * 使用它。每次发布自包含，尚未消费的请求可以被下一次编辑安全覆盖。
 */
public final class ViperMasterProcessor implements SynthesisEngine.OutputProcessor {
    private static final int RATE = AudioProcessingSettings.SAMPLE_RATE;
    private static final int FADE_FRAMES = RATE / 50;
    private static final int BLOCK = 4096;
    private final float[] buffer = new float[BLOCK * 2];
    private final float[] previous = new float[BLOCK * 2];
    /** 与引擎一起交接的装载结果。只说明文件是否装入，不表示已经播放到该缓冲。 */
    public record Resources(String kernel, boolean kernelLoaded, String device, boolean deviceLoaded) {
        private static final Resources NONE = new Resources("", false, "", false);
    }
    private record Change(ViPER engine, boolean live, int warmup, Resources resources) {}
    private final AtomicReference<Change> pending = new AtomicReference<>();
    private volatile Change current;
    private ViPER outgoing;
    private boolean transitioning;
    private int progress;
    private boolean hasRendered;

    /** 明确重置处理器，包括限幅前瞻历史。 */
    public void configure(boolean enabled, ViperPreset preset) {
        prepare(enabled, preset, false);
    }

    /** 播放期间的编辑、启停与切换。旧链处理到新链前瞻/分块延迟填满才开始淡出。 */
    public void configureLive(boolean enabled, ViperPreset preset) {
        prepare(enabled, preset, true);
    }

    private void prepare(boolean enabled, ViperPreset preset, boolean live) {
        if (!enabled || preset == null) {
            pending.set(new Change(null, live, 0, Resources.NONE));
            return;
        }
        ViperParamMapper.Mapped next = ViperParamMapper.map(preset);
        ViPER engine = new ViPER();
        engine.setSampleRate(RATE);
        engine.resetAllEffects();
        String kernel = next.params.convolver.enable ? next.convolverKernelFile.trim() : "";
        String device = next.params.ddc.enable ? next.ddcDevice.trim() : "";
        boolean loaded = !kernel.isEmpty() && loadKernel(engine, kernel);
        ViperDdcFile.Vdc data = device.isEmpty() ? null : ViperDdcFile.parse(resolveDdcFile(device));
        if (data != null) {
            engine.loadDdcCoefficients(data.sections44100, data.sections48000, data.sectionCount());
        }
        // 只改映射副本。失效的卷积核不占用分块缓冲，也不增加切换前的预热时长。
        next.params.convolver.enable = loaded;
        next.params.ddc.enable = data != null;
        engine.applySnapshot(next.params);
        Resources resources = new Resources(kernel, loaded, device, data != null);
        pending.set(new Change(engine, live, engine.startupFrames(), resources));
    }

    private static boolean loadKernel(ViPER engine, String kernel) {
        File file = resolveKernelFile(kernel);
        WavReader.WavData wav = new WavReader.WavData();
        if (file == null || !WavReader.readWavFile(file.getAbsolutePath(), wav) || wav.frameCount < 16) {
            return false;
        }
        try {
            AudioResampler.Result prepared = AudioResampler.resampleInterleaved(
                    wav.samples, wav.frameCount, wav.channels, wav.sampleRate, RATE);
            int id = kernel.hashCode();
            return engine.loadConvolverKernel(prepared.samples(), prepared.frames(),
                    wav.channels, id == 0 ? 1 : id) != null;
        } catch (IllegalArgumentException invalidKernel) {
            return false;
        }
    }

    public boolean isActive() {
        Change state = latest();
        return state != null && state.engine != null;
    }

    private Change latest() {
        Change next = pending.get();
        return next == null ? current : next;
    }

    public Resources resources() {
        Change state = latest();
        return state == null ? Resources.NONE : state.resources;
    }

    @Override
    public void process(double[] interleaved, int channels, int sampleRate) {
        if (interleaved == null || channels <= 0 || sampleRate <= 0 || interleaved.length < channels) return;
        try {
            // 不打断已经在进行的交接。连续调节时只消费最后一个待办。
            Change next = transitioning || pending.get() == null ? null : pending.getAndSet(null);
            if (next != null) {
                transitioning = next.live && hasRendered && sampleRate == RATE
                        && (current != null || next.engine != null);
                outgoing = transitioning && current != null ? current.engine : null;
                current = next.engine == null ? null : next;
                progress = -next.warmup;
            }
            hasRendered = true;
            Change state = current;
            ViPER engine = state == null ? null : state.engine;
            if (engine == null && !transitioning) return;
            // 非标准宿主切换采样率时不可跨域混合历史。主播放链固定在 RATE。
            if (sampleRate != RATE || (engine != null && engine.getSampleRate() != sampleRate)) {
                outgoing = null;
                transitioning = false;
                if (engine == null) return;
                if (engine.getSampleRate() != sampleRate) {
                    engine.setSampleRate(sampleRate);
                    engine.requestEffectsReset();
                }
            }
            int remaining = interleaved.length / channels;
            for (int start = 0; remaining > 0; start += BLOCK * channels, remaining -= BLOCK) {
                int frames = Math.min(remaining, BLOCK);
                for (int i = 0, j = start; i < frames; i++, j += channels) {
                    buffer[2 * i] = (float) interleaved[j];
                    buffer[2 * i + 1] = (float) interleaved[channels > 1 ? j + 1 : j];
                }
                if (transitioning) {
                    System.arraycopy(buffer, 0, previous, 0, frames * 2);
                    if (outgoing != null) outgoing.process(previous, frames);
                }
                if (engine != null) engine.process(buffer, frames);
                for (int i = 0, j = start; i < frames; i++, j += channels) {
                    double left = buffer[2 * i], right = buffer[2 * i + 1];
                    if (transitioning) {
                        double blend = Math.max(0, ++progress) / (double) FADE_FRAMES;
                        left = previous[2 * i] * (1 - blend) + left * blend;
                        right = previous[2 * i + 1] * (1 - blend) + right * blend;
                        if (progress >= FADE_FRAMES) {
                            outgoing = null;
                            transitioning = false;
                        }
                    }
                    interleaved[j] = left;
                    if (channels > 1) interleaved[j + 1] = right;
                }
            }
        } catch (Throwable failure) {
            current = null;
            outgoing = null;
            transitioning = false;
            System.out.println("[MuoniumPlayer/ViPER] 处理链异常，已切换为直通：" + failure);
        }
    }

    public String statusLine() {
        Change state = current;
        ViPER engine = state == null ? null : state.engine;
        if (engine == null) return "engine=bypass";
        return "engine=active, rate=" + engine.getSampleRate()
                + ", frames=" + engine.getProcessedFrames()
                + ", kernel=" + (engine.getConvolverKernelID() != 0 ? "loaded" : "none");
    }

    // —— 资源路径解析（控制线程） ——

    /** 卷积核候选：绝对路径 → {@code viper/kernels/} → {@code viper/}。 */
    private static File resolveKernelFile(String name) {
        File direct = new File(name);
        if (direct.isAbsolute() && direct.isFile()) {
            return direct;
        }
        File inKernels = new File(new File(ConfigPaths.VIPER_DIR, "kernels"), name);
        if (inKernels.isFile()) {
            return inKernels;
        }
        File inViper = new File(ConfigPaths.VIPER_DIR, name);
        return inViper.isFile() ? inViper : null;
    }

    /** DDC 候选：绝对路径 → {@code viper/ddc/} → {@code viper/}（自动补 {@code .vdc}）。 */
    private static File resolveDdcFile(String name) {
        String fileName = name.endsWith(".vdc") ? name : name + ".vdc";
        File direct = new File(fileName);
        if (direct.isAbsolute() && direct.isFile()) {
            return direct;
        }
        File inDdc = new File(new File(ConfigPaths.VIPER_DIR, "ddc"), fileName);
        if (inDdc.isFile()) {
            return inDdc;
        }
        File inViper = new File(ConfigPaths.VIPER_DIR, fileName);
        return inViper.isFile() ? inViper : null;
    }
}

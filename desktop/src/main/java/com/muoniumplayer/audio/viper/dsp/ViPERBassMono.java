// 基于 ViPERDSP/viper/effects/ViPERBassMono（逆向重建的 ViPER4Android DSP；本仓库按用户「个人使用、非商用」前提移植）
package com.muoniumplayer.audio.viper.dsp;

public final class ViPERBassMono {
    public enum ProcessMode {
        NATURAL_BASS,
        PURE_BASS_PLUS,
        SUBWOOFER,
    }

    // 只对增强部分取中置，原曲的立体声与防爆音包络由同一处理器维护。
    private final ViPERBass bass = new ViPERBass(true);

    public void process(float[] samples, int frames) { bass.process(samples, frames); }
    public void reset() { bass.reset(); }
    public void setEnable(boolean enable) { bass.setEnable(enable); }
    public void setBassFactor(float value) { bass.setBassFactor(value); }
    public void setFrequency(int value) { bass.setFrequency(value); }
    public void setAntiPop(boolean enable) { bass.setAntiPop(enable); }
    public void setSampleRate(int rate) { bass.setSampleRate(rate); }

    public void setProcessMode(ProcessMode mode) {
        bass.setProcessMode(ViPERBass.ProcessMode.valueOf(mode.name()));
    }
}

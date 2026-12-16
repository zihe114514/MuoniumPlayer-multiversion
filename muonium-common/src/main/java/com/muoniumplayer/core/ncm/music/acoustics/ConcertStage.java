package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;
import com.muoniumplayer.core.viper.ViperRuntime;
import repackage.com.jsyn.unitgen.VariableRateStereoReader;
import repackage.processing.sound.SoundFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

/** 只绑定本曲和本世界的双箱。客户端管理生命周期，解码完成后才接入音频线程。 */
public final class ConcertStage {
    public enum Mode { ORIGINAL, FOUR, MAINS }
    public record Controls(Mode mode, int solo, int muted) {}
    private static final Controls DEFAULT = new Controls(Mode.FOUR, -1, 0);
    private static final String[] STEM_NAMES = {"贝斯", "其他", "人声", "鼓组"};
    private static final String[] CHANNEL_NAMES = {"前左", "前右", "环左", "环右"};
    private AudioPlayer deck;
    private SoundFile sound;
    private VariableRateStereoReader reader;
    private Import pending;
    private Playback active;
    private boolean observing;
    private String message = "";

    private static final class Import {
        final CancellationToken cancel = new CancellationToken();
        CompletableFuture<Void> job;
        volatile StageMaterial result;
        volatile String error;
    }

    static final class Playback {
        final LongSupplier clock;
        final StageMix mix;
        volatile Controls controls = DEFAULT;
        volatile String status = "等待同步";
        Playback(LongSupplier clock, StageMix mix) {
            this.clock = clock;
            this.mix = mix;
        }

        StageMix prepare(double[] pcm, int channels, int rate, int offset, int frames, StagePlan plan) {
            Controls c = controls;
            boolean spatial = plan != null && plan.rig() == mix.rig;
            long end = clock.getAsLong();
            if (channels != 2 || rate != StageMaterial.RATE || end < 0) {
                status = "原曲 · 需正常速度、关闭 ViPER 且无交接";
                mix.reset();
                return null;
            }
            boolean valid = mix.prepare(pcm, offset, frames, end, c, spatial);
            status = c.mode == Mode.ORIGINAL ? "原曲" : !valid ? "原曲 · 等待帧同步"
                    : c.mode == Mode.MAINS ? "双箱主扩" : spatial ? "四箱定位" : "双箱主扩 · 等待完整声路";
            return valid ? mix : null;
        }
    }

    public boolean occupied() { return active != null || pending != null; }
    public boolean loaded() { return active != null; }
    public String status() {
        return active == null ? message : active.mix.material.description + " · " + active.status;
    }
    public Controls controls() { return active == null ? DEFAULT : active.controls; }
    public String label(int i) { return active.mix.material.stems ? STEM_NAMES[i] : CHANNEL_NAMES[i]; }
    public void mode(Mode mode) {
        if (active != null) active.controls = new Controls(mode, controls().solo, controls().muted);
    }
    public void solo(int i) {
        if (active != null) active.controls = new Controls(controls().mode, controls().solo == i ? -1 : i, controls().muted);
    }
    public void mute(int i) {
        if (active != null) active.controls = new Controls(controls().mode, -1, controls().muted ^ (1 << i));
    }

    /** 对话框返回时必须仍是同一首歌、同一布局。 */
    public void load(Path file, AudioPlayer expected, SpeakerLayout boxes) {
        if (occupied()) return;
        if (expected == null || expected != CloudMusic.player || expected.getSourceFile() == null
                || expected.player == null || expected.player.sampleRate() != StageMaterial.RATE
                || !(expected.player.player instanceof VariableRateStereoReader stereo)) {
            message = "请先播放已完整解码的本地或缓存歌曲";
            return;
        }
        if (StagePlan.arrange(boxes, true) == null) {
            message = "请将主箱水平间距设为 1.6–24 格，高差不超过 3 格";
            return;
        }
        deck = expected;
        sound = expected.player;
        reader = stereo;
        int frames = sound.frames();
        Import task = new Import();
        pending = task;
        message = "正在后台解码 · 继续播放原曲";
        task.job = BackgroundWork.submit(() -> {
            try {
                task.result = StageMaterial.load(file, frames, task.cancel);
            } catch (IOException failure) {
                task.error = failure.getMessage() == null ? "无法读取音频素材" : failure.getMessage();
            }
        });
    }

    private static LongSupplier clock(AudioPlayer deck, SoundFile sound, VariableRateStereoReader reader) {
        return () -> deck.stageClockReady() && deck.player == sound && sound.player == reader
                && !sound.isTimeStretching() && !ViperRuntime.isEnabled() && reader.getSynthesisEngine() != null
                ? reader.getSynthesisEngine().getFrameCount() : -1;
    }

    Playback tick(SpeakerLayout layout, boolean enabled) {
        if (deck == null) return null;
        if (CloudMusic.player != deck || deck.player != sound || sound.player != reader) {
            clear();
            return null;
        }
        if (pending != null && pending.job.isDone()) {
            StageMaterial material = pending.result;
            String error = pending.error;
            pending = null;
            SpeakerLayout rig = material == null ? null : StagePlan.arrange(layout, material.stems);
            if (rig == null) {
                clear();
                message = error == null ? "素材解码失败或音箱位置无效" : error;
                return null;
            }
            active = new Playback(clock(deck, sound, reader), new StageMix(material, rig));
        }
        if (active == null) return null;
        if (!enabled) active.status = "请开启场景声学和世界音响";
        if (observing != enabled) {
            reader.setFrameObserver(enabled ? active.mix : null);
            observing = enabled;
        }
        return enabled ? active : null;
    }

    public void clear() {
        if (pending != null) {
            pending.cancel.cancel();
            pending.job.cancel(false);
            pending = null;
        }
        if (reader != null) reader.setFrameObserver(null);
        observing = false;
        reader = null;
        active = null;
        deck = null;
        sound = null;
        message = "";
    }
}

package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.PortablePlatform;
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
    private static final String[] STEM_NAMES = {"贝斯", "其他", "人声", "鼓组", "吉他", "钢琴"};
    private static final String[] CHANNEL_NAMES = {"前左", "前右", "环左", "环右"};
    private static final String[] STEREO_NAMES = {"左主", "右主", "左补", "右补"};
    private int armed = -1;
    private AudioPlayer deck;
    private SoundFile sound;
    private VariableRateStereoReader reader;
    private Import pending;
    private Playback active;
    private boolean observing, waitingSix, ownsRequest;
    private SpeakerLayout expectedLayout;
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
            StageRack rack = mix.rack;
            boolean spatial = plan != null && plan.rig() == rack.rig;
            long end = clock.getAsLong();
            if (channels != 2 || rate != StageMaterial.RATE || end < 0) {
                status = "原曲 · 需正常速度、关闭 ViPER 且无交接";
                mix.reset();
                return null;
            }
            boolean valid = mix.prepare(pcm, offset, frames, end, c, spatial, plan, rack);
            status = c.mode == Mode.ORIGINAL ? "原曲" : mix.buffering ? "原曲 · 等待当前位置分轨" : !valid ? "原曲 · 等待帧同步"
                    : c.mode == Mode.MAINS ? "双箱主扩" : !spatial ? "双箱主扩 · 等待完整声路"
                    : rack.six() ? mix.useFill && mix.useSub ? "六箱独立定位" : "部分侧箱不可用 · 已转到主箱"
                    : rack.fill != null && !mix.useFill ? "四箱定位 · 补声路径不可用"
                    : rack.sub != null && !mix.useSub ? "四箱定位 · 低音炮不可用，已恢复全频"
                    : mix.useFill && mix.useSub ? "四箱 + 补声 + 低音炮"
                    : mix.useFill ? "四箱 + 补声" : mix.useSub ? "四箱 + 低音炮" : "四箱定位";
            return valid ? mix : null;
        }
    }

    public boolean occupied() { return active != null || pending != null || waitingSix; }
    public boolean six() { return active != null && active.mix.rack.six(); }
    public String aiAction() {
        PortableTracks tracks = PortableTracks.INSTANCE;
        if (tracks.concertMaterial() != null) return "复用本曲六轨搭台";
        if (tracks.preparing()) return "接入正在准备的六轨";
        return tracks.needsModel() ? "下载六轨组件并搭台" : "用本地 AI 六轨搭台";
    }

    /** 世界和随身听共用唯一的整曲请求及只读样本。保留各自的混音状态和独立读头观察者。 */
    public void prepareSix(SpeakerLayout layout) {
        if (!PortablePlatform.SUPPORTED || occupied()) return;
        AudioPlayer player = CloudMusic.player;
        if (player == null || player.player == null || player.sampleRate() != StageMaterial.RATE
                || !(player.player.player instanceof VariableRateStereoReader stereo)) {
            message = "请先播放完整解码的本地或缓存歌曲";
            return;
        }
        if (StagePlan.arrange(layout, true) == null) {
            message = "请将主箱水平间距设为 1.6–24 格，高差不超过 3 格";
            return;
        }
        deck = player;
        sound = player.player;
        reader = stereo;
        expectedLayout = layout;
        PortableTracks tracks = PortableTracks.INSTANCE;
        ownsRequest = tracks.concertMaterial() == null && !tracks.preparing();
        waitingSix = true;
        if (ownsRequest) tracks.prepareConcert();
    }
    public boolean loaded() { return active != null; }
    public String status() {
        if (waitingSix) return PortableTracks.INSTANCE.detail();
        if (active == null) return message;
        if (six() && PortableTracks.INSTANCE.preparing()) return active.status + " · " + PortableTracks.INSTANCE.detail();
        return (active.mix.material == null ? "立体声 · 同侧补声" : active.mix.material.description) + " · " + active.status;
    }
    public Controls controls() { return active == null ? DEFAULT : active.controls; }
    public String label(int i) {
        return active.mix.material == null ? STEREO_NAMES[i] : (active.mix.material.stems || six()) ? STEM_NAMES[i] : CHANNEL_NAMES[i];
    }

    public StageRack rack() { return active == null ? null : active.mix.rack; }
    public int armed() { return armed; }
    void arm(int slot) { armed = slot; }

    void publish(StageRack next) {
        if (active != null) active.mix.rack = next;
    }

    public void adjust(int i, int db, double ms) {
        if (active != null) publish(rack().adjust(i, db, ms));
    }

    public void route(int i, int track) {
        if (active != null) publish(rack().route(i, track));
    }

    public void removeAux(int i) {
        if (active != null && !six() && (i == StageRack.FILL || i == StageRack.SUB)) {
            armed = -1;
            publish(rack().position(i, null).clearDelays());
        }
    }

    public void resetDelays() {
        if (active != null) publish(rack().clearDelays());
    }

    public void mode(Mode mode) {
        armed = -1;
        if (active != null) active.controls = new Controls(mode, controls().solo, controls().muted);
    }
    public void solo(int i) {
        if (active != null) active.controls = new Controls(controls().mode, controls().solo == i ? -1 : i, controls().muted);
    }
    public void mute(int i) {
        if (active != null) active.controls = new Controls(controls().mode, -1, controls().muted ^ (1 << i));
    }

    /** 直接使用现有后处理立体声。无需再开解码器、读头或 PCM 缓存。 */
    public void stereo(SpeakerLayout boxes) {
        if (occupied()) return;
        AudioPlayer selected = CloudMusic.player;
        if (selected == null || selected.player == null) {
            message = "请先播放歌曲";
            return;
        }
        SpeakerLayout rig = StagePlan.arrange(boxes, false);
        if (rig == null) {
            message = "请将主箱水平间距设为 1.6–24 格，高差不超过 3 格";
            return;
        }
        deck = selected;
        sound = selected.player;
        install(new Playback(() -> CloudMusic.player == selected ? 0 : -1, new StageMix(null, rig)));
    }

    void install(Playback playback) {
        active = playback;
        message = "";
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
        if (CloudMusic.player != deck || deck.player != sound || (reader != null && sound.player != reader)) {
            clear();
            return null;
        }
        if (waitingSix) {
            PortableTracks tracks = PortableTracks.INSTANCE;
            if (layout != expectedLayout) { clear(); return null; }
            StageMaterial six = tracks.concertMaterial();
            if (six == null && tracks.preparing()) return null;
            waitingSix = false;
            expectedLayout = null;
            StageRack rack = StageRack.concert(layout);
            if (six == null || rack == null) {
                clear();
                message = six == null ? tracks.detail() : "双箱布局已变更，请重新搭台";
                return null;
            }
            install(new Playback(clock(deck, sound, reader), new StageMix(six, rack, true)));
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
            install(new Playback(clock(deck, sound, reader), new StageMix(material, rig)));
        }
        if (active == null) return null;
        if (six() && active.mix.material.withdrawn) {
            clear();
            message = PortableTracks.INSTANCE.detail();
            return null;
        }
        if (!enabled) active.status = "请开启场景声学和世界音响";
        if (reader != null && observing != enabled) {
            if (enabled) reader.setFrameObserver(active.mix);
            else reader.clearFrameObserver(active.mix);
            observing = enabled;
        }
        return enabled ? active : null;
    }

    public void clear() {
        if (ownsRequest) PortableTracks.INSTANCE.cancelConcert();
        waitingSix = ownsRequest = false;
        expectedLayout = null;
        armed = -1;
        if (pending != null) {
            pending.cancel.cancel();
            pending.job.cancel(false);
            pending = null;
        }
        if (reader != null && active != null) reader.clearFrameObserver(active.mix);
        observing = false;
        reader = null;
        active = null;
        deck = null;
        sound = null;
        message = "";
    }
}

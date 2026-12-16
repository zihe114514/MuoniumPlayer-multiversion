package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator;
import com.muoniumplayer.automix.model.FoliaModelManager.Kind;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;
import repackage.com.jsyn.unitgen.VariableRateStereoReader;
import repackage.processing.sound.SoundFile;

import java.nio.file.Path;

/** 随身听。窗口只改控制快照，客户端 tick 交接读头，关闭窗口后本曲继续播放。 */
public final class PortableTracks {
    public static final PortableTracks INSTANCE = new PortableTracks();
    private PortableTracks() {}

    private static final class Playback {
        final AudioPlayer deck;
        final SoundFile sound;
        final VariableRateStereoReader reader;
        final int frames;
        final StemClock clock = new StemClock();
        final PortableMix mix = new PortableMix();
        final StageMaterial material;
        volatile boolean retiring, failed;

        Playback(AudioPlayer deck, SoundFile sound, VariableRateStereoReader reader, StageMaterial material) {
            this.deck = deck;
            this.sound = sound;
            this.reader = reader;
            frames = sound.frames();
            this.material = material;
        }

        boolean current() {
            return CloudMusic.player == deck && deck.player == sound && sound.player == reader;
        }
    }

    private static final class Request {
        final CancellationToken cancel = new CancellationToken();
        volatile String text = "等待本地处理";
        volatile StageMaterial result;
        volatile boolean missing, done;
        volatile Kind downloading;
    }

    private volatile Playback output;
    private Playback bound;
    private volatile boolean enabled;
    private boolean world;
    private volatile TrackField field = TrackField.initial(false);
    private Request pending;
    private boolean missing;
    private StageMaterial replacement;
    private int retireTicks;
    private String notice = "";

    public boolean enabled() { return enabled; }
    public void toggle() {
        enabled = !enabled;
        if (enabled && bound != null) bound.failed = false;
    }
    public TrackField field() { return field; }
    public void preset(TrackField.Preset preset) { field = field.preset(preset); }
    public void reset() { field = TrackField.initial(field.ai()); }
    public void move(int i, double x, double y) { field = field.move(i, x, y, phase()); }
    public void mute(int i) { field = field.mute(i); }
    public void solo(int i) { field = field.solo(i); }
    public void gain(int i, double db) { field = field.gain(i, db); }
    public double phase() { return bound == null ? 0 : bound.mix.phase; }
    public double meter(int i) { return enabled && output != null ? output.mix.meter(i) : 0; }

    public String status() {
        if (world) return "世界音响接管中 · 切回玩家声源即可试听";
        if (bound != null && bound.failed) return "多音轨已旁路 · 重新开启可重试";
        if (!enabled) return "原声 · 打开右上角开关试听";
        if (bound == null) return "等待可用的双声道歌曲";
        if (!bound.mix.synced) return "原声 · 等待原速播放与读头同步";
        return field.ai() ? "AI 四轨 · 本地播放" : "双声道预听 · 尚未分轨";
    }

    public String action() {
        if (retireTicks > 0) return "切换中";
        if (pending != null) return pending.downloading != null ? "正在安装" : "取消分轨";
        if (field.ai()) return "返回双声道";
        return missing ? "下载缺少的组件" : "准备本曲 AI 四轨";
    }

    public boolean available() { return retireTicks == 0 && !world && (pending == null || pending.downloading == null); }

    public String detail() {
        Request request = pending;
        if (request != null) {
            Kind kind = request.downloading;
            return kind == null ? request.text : "安装" + FoliaModelManager.kindLabel(kind)
                    + " · " + FoliaModelManager.progressPercent(kind) + "%";
        }
        if (!notice.isEmpty()) return notice;
        return field.ai() ? "人声、鼓组、贝斯与其余伴奏 · 已缓存" : "本地处理 · 可复用已生成的四轨";
    }

    private void detach() {
        if (output != null) {
            output.reader.clearFrameObserver(output.clock);
            output = null;
        }
    }

    private void transition(StageMaterial material) {
        replacement = material;
        retireTicks = 4;
        bound.retiring = true;
    }

    private void replace() {
        detach();
        bound = new Playback(bound.deck, bound.sound, bound.reader, replacement);
        field = TrackField.initial(replacement != null);
        replacement = null;
        retireTicks = 0;
    }

    private void cancel() {
        if (pending != null) pending.cancel.cancel();
        pending = null;
    }

    public void act() {
        if (!available()) return;
        if (pending != null) {
            cancel();
            notice = "已取消分轨";
            return;
        }
        bind();
        if (field.ai()) {
            transition(null);
            notice = "";
            return;
        }
        if (MediaStorage.memoryOnly()) {
            notice = "内存播放中 · 生成四轨需先开启本地缓存";
            return;
        }
        var file = bound == null ? null : bound.deck.getSourceFile();
        if (file == null || !bound.current() || bound.frames <= 0) {
            notice = "请先播放已完整缓存或本地解码的歌曲";
            return;
        }
        Path source = file.toPath();
        int frames = bound.frames;
        Request request = new Request();
        pending = request;
        if (missing) BackgroundWork.submit(() -> install(request, source, frames));
        else prepare(request, source, frames);
        missing = false;
    }

    /** 只在缺件提示后再次点下载时进入。已开始的共享组件安装独立完成，不替新曲发起推理。 */
    private static void install(Request request, Path source, int frames) {
        if (request.cancel.isCancelled()) return;
        Kind kind = !FoliaModelManager.runtimeReady() ? FoliaModelManager.runtimeKind()
                : !FoliaModelManager.verifiedStems() ? Kind.HTDEMUCS : null;
        if (kind == null) {
            request.downloading = null;
            prepare(request, source, frames);
            return;
        }
        if (FoliaModelManager.isDownloading(kind) || FoliaModelManager.isInstalling(kind)) {
            request.text = "组件正在安装，完成后请重试";
            request.done = true;
            return;
        }
        request.downloading = kind;
        FoliaModelManager.downloadAsync(kind, (ok, detail) -> {
            if (ok && (kind == Kind.HTDEMUCS ? FoliaModelManager.verifiedStems() : FoliaModelManager.runtimeReady())) {
                install(request, source, frames);
            } else {
                request.text = ok ? "组件不可用，请检查模型目录" : detail;
                request.done = true;
            }
        });
    }

    private static void prepare(Request request, Path source, int frames) {
        // 长任务不占用歌曲预解码池，单曲并发闸由缓存负责。
        Thread worker = new Thread(() -> {
            try {
                request.cancel.throwIfCancelled();
                request.result = PortableStemCache.prepare(source, frames, request.cancel, text -> request.text = text);
            } catch (Exception | LinkageError failure) {
                request.missing = failure instanceof FoliaMusicSeparator.Missing;
                request.text = failure.getMessage() == null ? "分轨失败，请检查运行组件" : failure.getMessage();
            } finally {
                request.done = true;
            }
        }, "Muonium-Portable-Tracks");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    private void bind() {
        if (bound != null && !bound.current()) {
            detach();
            cancel();
            bound = null;
            replacement = null;
            retireTicks = 0;
            if (field.ai()) field = TrackField.initial(false);
            missing = false;
            notice = "";
        }
        AudioPlayer deck = CloudMusic.player;
        SoundFile sound = deck == null ? null : deck.player;
        if (bound == null && sound != null && sound.player instanceof VariableRateStereoReader reader
                && deck.sampleRate() == StageMaterial.RATE) {
            bound = new Playback(deck, sound, reader, null);
            notice = "";
        }
    }

    void tick(boolean world) {
        this.world = world;
        if (bound == null && !enabled) return;
        bind();
        if (pending != null && pending.done) {
            StageMaterial ready = pending.result;
            missing = pending.missing;
            notice = ready == null ? pending.text : "";
            pending = null;
            if (ready != null) transition(ready);
        }
        if (retireTicks > 0 && (output == null || !output.mix.synced || --retireTicks == 0)) replace();
        if (world || bound != null && bound.failed || !enabled && (output == null || !output.mix.synced)) detach();
        else if (enabled && bound != null && output == null) {
            bound.reader.setFrameObserver(bound.clock);
            output = bound;
        }
    }

    /** 合成线程，在母线效果和场景混响之前检查原始帧。 */
    public void process(double[] pcm, int channels, int rate) {
        Playback p = output;
        if (p == null || p.failed) return;
        try {
            render(p, pcm, channels, rate);
        } catch (RuntimeException failure) {
            // 不在实时线程记录日志。只熔断当前随身声场，后面的母线和场景继续运行。
            p.failed = true;
        }
    }

    private void render(Playback p, double[] pcm, int channels, int rate) {
        TrackField controls = field;
        var engine = p.reader.getSynthesisEngine();
        if (!p.current() || !p.deck.stageClockReady() || p.sound.isTimeStretching()
                || engine == null || rate != StageMaterial.RATE || channels != 2
                || controls.ai() != (p.material != null)) {
            p.mix.reset();
            return;
        }
        p.mix.render(pcm, p.clock, engine.getFrameCount(), p.frames, p.material, controls, enabled && !p.retiring);
    }
}

package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.automix.inference.PortablePlatform;
import com.muoniumplayer.automix.model.FoliaModelManager.Kind;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegRuntime;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;
import com.muoniumplayer.core.utils.other.multithreading.LatestWork;
import repackage.com.jsyn.unitgen.VariableRateStereoReader;
import repackage.processing.sound.SoundFile;

import java.nio.file.Path;

/** 随身听。窗口只改控制快照，客户端 tick 交接读头，关闭窗口后本曲继续播放。 */
public final class PortableTracks {
    public static final PortableTracks INSTANCE = new PortableTracks();
    private static final LatestWork PREPARATION = new LatestWork("Muonium-Portable-Tracks", 1);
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
        boolean waitingForCache;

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
        final Profile profile;
        final boolean automatic;
        Request(Profile profile, boolean automatic) {
            this.profile = profile;
            this.automatic = automatic;
        }
        final CancellationToken cancel = new CancellationToken();
        volatile String text = "等待本地处理";
        volatile StageMaterial preview, result;
        volatile int cursor;
        volatile boolean playing;
        boolean attached;
        volatile boolean missing, done;
        volatile Kind downloading;
    }

    private volatile Playback output;
    private Playback bound;
    private volatile boolean enabled;
    private boolean world;
    private volatile TrackField field = TrackField.initial(2);
    private Request pending;
    private final StemLookahead lookahead = new StemLookahead();
    private final PortableTrackSettings settings = new PortableTrackSettings();
    private boolean configured;
    private boolean decoderRequested;
    private boolean automatic = true;
    // 与当前播放牌绑定，换混音器、暂停、取消、缺模型都不重复发起。
    private boolean attempted;
    private Profile portableProfile = Profile.SIX;
    private TrackField previousField;

    public boolean configured() { return configured; }
    public boolean automatic() { return enabled && automatic; }

    private void saveSettings() {
        settings.save(ConfigPaths.PORTABLE_TRACKS,
                new PortableTrackSettings.Options(enabled, automatic, lookahead.enabled, portableProfile));
    }

    public void toggleAutomatic() {
        if (!configured) return;
        automatic = !automatic();
        if (automatic) {
            attempted = false;
            if (!enabled) {
                toggle();
                return;
            }
        } else {
            stopAutomatic();
        }
        saveSettings();
    }

    private void stopAutomatic() {
        previousField = null;
        if (bound != null && bound.waitingForCache) {
            bound.waitingForCache = false;
            notice = "";
            lookahead.stop();
        } else lookahead.cancelNext();
        if (!world && pending != null && pending.automatic) cancel();
    }

    // 仅自动分轨已启用的 Windows x64 客户端提前加载内置 FFmpeg，不在此处启动模型。
    private void warmDecoder() {
        decoderRequested = true;
        if (FfmpegRuntime.isLoaded() || MediaStorage.memoryOnly()) return;
        BackgroundWork.submit(() -> {
            if (!enabled || FfmpegRuntime.isLoaded()) return;
            try {
                if ("windows-x86_64".equals(FfmpegRuntime.platform())) FfmpegRuntime.ensureLoaded();
            } catch (java.io.IOException | RuntimeException | LinkageError failure) {
                System.err.println("[Muonium/Tracks] 解码器预热失败 " + failure.getMessage());
            }
        });
    }

    public boolean prefetchNext() { return lookahead.enabled; }
    public void togglePrefetch() {
        if (!configured) return;
        lookahead.enabled = !lookahead.enabled;
        if (!lookahead.enabled) lookahead.cancelNext();
        saveSettings();
    }

    private Profile preferred = Profile.SIX;
    private Profile missingKind;
    private boolean missing;
    private volatile boolean legacyPresent;
    public boolean canClean() { return legacyPresent && canSelect(); }
    public void cleaned() { legacyPresent = false; notice = "已清理旧模型，四轨模式仍可使用"; }
    public void removeLegacy() throws java.io.IOException { FoliaModelManager.removeLegacyStems(); }
    public boolean stageDownload() { return needsModel() && !preparing() && concertMaterial() == null; }
    private StageMaterial replacement;
    private TrackField continuingField;
    private int retireTicks;
    private String notice = "";

    boolean preparing() { return pending != null || retireTicks > 0; }
    boolean needsModel() { return missing && missingKind == Profile.SIX; }

    StageMaterial concertMaterial() {
        return bound != null && bound.current() && bound.material != null && bound.material.channels == 6 && !bound.material.withdrawn
                ? bound.material : null;
    }

    void prepareConcert() {
        if (!configured || preparing()) return;
        bind();
        if (concertMaterial() != null) return;
        preferred = Profile.SIX;
        begin(false);
    }

    void cancelConcert() {
        if (pending != null && pending.downloading == null) {
            cancel();
            notice = "已暂停分轨 · 再次开始可续分";
        }
    }

    public boolean six() { return preferred == Profile.SIX; }
    public boolean canSelect() { return configured && !world && pending == null && retireTicks == 0; }
    public void select(boolean six) {
        Profile next = six ? Profile.SIX : Profile.FOUR;
        if (!canSelect() || next == preferred) return;
        lookahead.stop();
        portableProfile = preferred = next;
        attempted = false;
        if (bound != null) bound.waitingForCache = false;
        saveSettings();
        if (enabled && (bound == null || bound.material == null)
                && (!automatic || CloudMusic.player == null)) lookahead.warm(next);
        missing = false;
        notice = "";
        if (bound != null && bound.material != null && bound.material.channels == 6) transition(bound.material);
    }

    public boolean enabled() { return enabled; }
    public void toggle() {
        if (!configured) return;
        enabled = !enabled;
        saveSettings();
        if (enabled) {
            attempted = false;
            if (bound != null) bound.failed = false;
            if (pending == null && (bound == null || bound.material == null)
                    && (!automatic || CloudMusic.player == null)) lookahead.warm(preferred);
        } else {
            stopAutomatic();
            lookahead.stop();
            if (pending == null && !world) FoliaMusicSeparator.releaseIdle();
        }
    }
    public TrackField field() { return field; }
    public void preset(TrackField.Preset preset) { field = field.preset(preset); }
    public void reset() { field = TrackField.initial(field.count()); }
    public void move(int i, double x, double y) { field = field.move(i, x, y, phase()); }
    public void mute(int i) { field = field.mute(i); }
    public void solo(int i) { field = field.solo(i); }
    public void speed(double multiplier) { field = field.speed(multiplier); }
    public void gain(int i, double db) { field = field.gain(i, db); }
    public double phase() { return bound == null ? 0 : bound.mix.phase; }
    public double meter(int i) { return enabled && output != null ? output.mix.meter(i) : 0; }

    public String status() {
        if (world) return "世界音响接管中 · 切回玩家声源即可试听";
        if (bound != null && bound.failed) return "多音轨已旁路 · 重新开启可重试";
        if (!enabled) return "原声 · 打开右上角开关试听";
        if (bound == null) return "等待可用的双声道歌曲";
        if (bound.mix.buffering) return "原声 · 等待当前位置的分轨";
        if (!bound.mix.synced) return "原声 · 等待原速播放与读头同步";
        return field.ai() ? "AI " + (field.count() == 6 ? "六轨" : "四轨") + " · 本地播放" : "双声道预听 · 尚未分轨";
    }

    public String action() {
        if (retireTicks > 0) return "切换中";
        if (pending != null) return pending.downloading != null ? "正在安装" : "取消分轨";
        if (field.count() == preferred.channels) return "返回双声道";
        if (preferred == Profile.SIX && concertMaterial() != null) return "使用六轨";
        return missing ? "下载缺少的组件" : (enabled ? "边听边分 · " : "预制本曲 AI ") + preferred.label;
    }

    public boolean available() { return PortablePlatform.SUPPORTED && (pending == null ? canSelect() : pending.downloading == null); }

    public String detail() {
        if (!configured) return "正在读取多音轨设置";
        String error = settings.error();
        if (error != null) return error;
        Request request = pending;
        if (request != null) {
            Kind kind = request.downloading;
            return kind == null ? request.text : "安装" + FoliaModelManager.kindLabel(kind)
                    + " · " + FoliaModelManager.progressPercent(kind) + "%";
        }
        if (!notice.isEmpty()) return notice;
        String status = lookahead.status();
        if (status != null) return status;
        if (!field.ai() && enabled && (FoliaMusicSeparator.warm(preferred)
                || !six() && FoliaMusicSeparator.warm(Profile.SIX))) return "模型已预热 · 可开始分轨";
        if (field.count() == preferred.channels) return preferred.label + "已缓存 · 可随时切回原声";
        return six() ? "共用六轨模型约 130 MiB · 增加吉他、钢琴" : "兼容旧四轨 · 已装六轨时自动合并伴奏";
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
        if (bound.material != null && bound.material != replacement) bound.material.stopPaging();
        bound = new Playback(bound.deck, bound.sound, bound.reader, replacement);
        int channels = replacement == null ? 2 : preferred.channels;
        field = continuingField != null && continuingField.count() == channels
                ? continuingField : TrackField.initial(channels);
        continuingField = null;
        replacement = null;
        retireTicks = 0;
    }

    private void cancel() {
        continuingField = null;
        if (pending != null) {
            pending.cancel.cancel();
            withdraw(pending);
        }
        pending = null;
    }

    private void withdraw(Request request) {
        if (request.attached) {
            request.preview.withdrawn = true;
            transition(null);
        }
    }

    private void follow(Request request) {
        int frame = Math.round(bound.deck.getCurrentTimeMillis() * 48);
        // 给正在播放的曲目留半个步长的推理提前量。暂停预制则优先当前位置。
        request.playing = bound.deck.isPlaying();
        request.cursor = frame;
    }

    public void act() {
        if (!available()) return;
        if (pending != null) {
            cancel();
            notice = "已暂停分轨 · 再次开始可续分";
            return;
        }
        bind();
        if (field.count() == preferred.channels) {
            attempted = true;
            previousField = null;
            lookahead.cancelNext();
            transition(null);
            notice = "";
            return;
        }
        if (concertMaterial() != null) {
            transition(bound.material);
            return;
        }
        begin(false);
    }

    private void begin(boolean auto) {
        lookahead.cancelNext();
        if (MediaStorage.memoryOnly()) {
            notice = "内存播放中 · 生成分轨需先开启本地缓存";
            return;
        }
        var file = bound == null ? null : bound.deck.stemSource();
        if (file == null || !bound.current() || bound.sound.frames() <= 0) {
            notice = "请先播放已完整缓存或本地解码的歌曲";
            return;
        }
        Path source = file.toPath();
        // 初次绑定渐进歌曲时只有估计时长，发布后以解码完成的帧数为准。
        int frames = bound.sound.frames();
        bound.waitingForCache = false;
        notice = "";
        attempted = true;
        Request request = new Request(preferred, auto);
        follow(request);
        pending = request;
        if (!auto && missing && missingKind == preferred) BackgroundWork.submit(() -> install(request, source, frames));
        else prepare(request, source, frames);
        missing = false;
    }

    /** 只在缺件提示后再次点下载时进入。已开始的共享组件安装独立完成，不替新曲发起推理。 */
    private static void install(Request request, Path source, int frames) {
        if (request.cancel.isCancelled()) return;
        Kind kind = null;
        if (!FoliaModelManager.runtimeReady()) kind = FoliaModelManager.runtimeKind();
        else if (!FoliaModelManager.verifiedStems(Kind.HTDEMUCS_6S)
                && (request.profile == Profile.SIX || !FoliaModelManager.verifiedStems(Kind.HTDEMUCS)))
            kind = Kind.HTDEMUCS_6S;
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
        Kind installing = kind;
        FoliaModelManager.downloadAsync(installing, (ok, detail) -> {
            if (ok && (installing == Kind.HTDEMUCS_6S ? FoliaModelManager.verifiedStems(installing) : FoliaModelManager.runtimeReady())) {
                install(request, source, frames);
            } else {
                request.text = ok ? "组件不可用，请检查模型目录" : detail;
                request.done = true;
            }
        });
    }

    private static synchronized void prepare(Request request, Path source, int frames) {
        // 安装回调可能晚于切歌。过期回调不能挤掉新曲，快速连切也只保留最后一项。
        if (request.cancel.isCancelled()) return;
        PREPARATION.submit(ticket -> {
            try {
                request.cancel.throwIfCancelled();
                Profile actual = StemLookahead.actual(request.profile);
                request.result = PortableStemCache.prepare(actual, source, frames, request.cancel,
                        text -> request.text = text, () -> request.cursor, () -> request.playing, material -> request.preview = material);
                if (actual == Profile.SIX) INSTANCE.legacyPresent = FoliaModelManager.isInstalled(Kind.HTDEMUCS)
                        && FoliaModelManager.isInstalled(Kind.HTDEMUCS_6S);
            } catch (Exception | LinkageError failure) {
                request.missing = failure instanceof FoliaMusicSeparator.Missing;
                request.text = failure.getMessage() == null ? "分轨失败，请检查运行组件" : failure.getMessage();
            } finally {
                request.done = true;
            }
        });
    }

    private void bind() {
        boolean changed = bound != null && !bound.current();
        AudioPlayer deck = CloudMusic.player;
        if (changed) {
            lookahead.cancelNext();
            if (automatic() && !world && field.ai()) previousField = field;
            detach();
            if (bound.material != null) bound.material.stopPaging();
            cancel();
            bound = null;
            attempted = false;
            preferred = portableProfile;
            replacement = null;
            retireTicks = 0;
            if (field.ai()) field = TrackField.initial(2);
            missing = false;
            notice = "";
        }
        SoundFile sound = deck == null ? null : deck.player;
        if (bound == null && sound != null && sound.player instanceof VariableRateStereoReader reader
                && deck.sampleRate() == StageMaterial.RATE) {
            bound = new Playback(deck, sound, reader, null);
            notice = "";
        }
    }

    private void startOnPlayback() {
        if (!automatic() || world || attempted || bound == null || bound.failed || preparing()
                || !bound.current() || !bound.deck.isPlayRequested()) return;
        if (bound.material != null && bound.material.channels >= preferred.channels) return;
        if (bound.deck.awaitingStemSource() && !MediaStorage.memoryOnly()) {
            if (!bound.waitingForCache) {
                bound.waitingForCache = true;
                notice = "正在缓存本曲 · 完成后自动分轨";
                lookahead.warm(preferred);
            }
            return;
        }
        bound.waitingForCache = false;
        if (MediaStorage.memoryOnly() || bound.deck.stemSource() == null || bound.sound.frames() <= 0) {
            notice = "自动分轨需要本地歌曲或磁盘缓存";
            attempted = true;
            return;
        }
        begin(true);
        if (pending != null) continuingField = previousField;
        previousField = null;
    }

    void tick(boolean world) {
        if (!PortablePlatform.SUPPORTED) return;
        if (!configured) {
            var saved = settings.poll();
            if (saved == null) return;
            enabled = saved.enabled();
            automatic = saved.automatic();
            lookahead.enabled = saved.prefetch();
            preferred = portableProfile = saved.profile();
            configured = true;
        }
        this.world = world;
        if (!decoderRequested && automatic() && !world) warmDecoder();
        if (bound == null && !enabled && pending == null) return;
        bind();
        startOnPlayback();
        if (pending != null) follow(pending);
        if (pending != null && pending.done) {
            StageMaterial ready = pending.result;
            missing = pending.missing;
            missingKind = missing ? pending.profile : null;
            notice = ready == null ? pending.text : "";
            if (ready == null) {
                continuingField = null;
                withdraw(pending);
            } else if (!pending.attached) transition(ready);
            pending = null;
        } else if (pending != null && pending.preview != null && !pending.attached) {
            pending.attached = true;
            transition(pending.preview);
        }
        if (retireTicks > 0 && (output == null || !output.mix.synced || --retireTicks == 0)) replace();
        if (bound != null && bound.material != null && !bound.retiring) {
            String error = bound.material.maintain();
            if (error != null) {
                bound.material.withdrawn = true;
                notice = error;
                transition(null);
            }
        }
        if (lookahead.enabled && bound != null && !preparing() && (automatic() || world)
                && bound.material != null && bound.material.ai && !bound.failed) {
            lookahead.tick(bound.deck, preferred);
        } else if (lookahead.enabled) {
            lookahead.cancelNext();
        }
        if (world || bound != null && bound.failed || !enabled && (output == null || !output.mix.synced)) detach();
        else if (enabled && bound != null && output == null) {
            bound.reader.setFrameObserver(bound.clock);
            output = bound;
        }
    }

    /** 合成线程，在母线效果和场景混响之前检查原始帧。 */
    public void process(double[] pcm, int channels, int rate) {
        if (!PortablePlatform.SUPPORTED) return;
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
                || controls.ai() != (p.material != null) || p.material != null && controls.count() > p.material.channels) {
            p.mix.reset();
            return;
        }
        p.mix.render(pcm, p.clock, engine.getFrameCount(), p.frames, p.material, controls, enabled && !p.retiring);
    }
}

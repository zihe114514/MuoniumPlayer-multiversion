package com.muoniumplayer.automix.analysis;

import com.muoniumplayer.automix.inference.FoliaStemProfile;
import com.muoniumplayer.automix.inference.FoliaStemSeparator;
import com.muoniumplayer.automix.inference.FoliaBeatThis;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.AnalysisAudio;
import com.muoniumplayer.core.ncm.music.AnalysisAudioSource;

import com.google.gson.Gson;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.settings.ConfigPaths;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Arrays;

/** Folia 规划器的持久化 profile 服务。 */
public final class FoliaTrackProfiler {
    private static final long WINDOW_MILLIS = 30_000L;
    private static final Gson GSON = new Gson();
    private static final File DIR = new File(ConfigPaths.CACHE_DIR, "automix-profiles");
    /**
     * 人声素材缓存的总量上限。约 50 首歌的开头一段 —— 一次分析要跑 120–180 秒，
     * 所以这个数决定的是「往前听多少首不必再等模型」，而不是省磁盘。
     */
    private static final long MATERIAL_CACHE_BYTES = 256L * 1024 * 1024;

    private FoliaTrackProfiler() {}

    public static FoliaTrackProfile loadOrAnalyse(AudioPlayer player, boolean outgoing) {
        File source = player == null ? null : player.getSourceFile();
        if (source == null || !source.isFile()) return null;
        String key = cacheKey(source, outgoing);
        FoliaTrackProfile cached = read(key);
        if (cached != null && cached.isUsable()) return cached;
        // 同一份（文件 × 角色）的 profile 同时只算一次。节拍可视化、交接预备、房间预热
        // 是三条互不知情的入口。后来者不排队也不等待，直接按「这次没有 profile」继续：
        // 等待会把独占分析线程占住，而每条调用方本来就能处理没有 profile 的情况。
        if (!IN_FLIGHT.add(key)) return null;
        try (var lease = com.muoniumplayer.core.ncm.music.CacheGuard.tryWriter(ConfigPaths.CACHE_DIR.toPath(), key + ".json")) {
            if (lease == null) return null;
            cached = read(key);
            if (cached != null && cached.isUsable()) return cached;
            FoliaTrackProfile profile = analyse(player, source, key, outgoing);
            if (Thread.currentThread().isInterrupted()) return null;
            if (profile != null) write(key, profile);
            return profile;
        } catch (java.io.IOException unavailable) {
            return null;
        } finally {
            IN_FLIGHT.remove(key);
        }
    }

    /** 正在分析的（文件 × 角色）键；只去重，不排队。 */
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();

    /**
     * 这份 profile 的人声素材缓存。
     *
     * <p>键直接跟着 profile 走（同一份 {@link #cacheKey}），所以换模型、换文件、歌曲被替换掉
     * 都会让素材和它的时间戳一起失效 —— 素材单独搞一套键迟早会出现「时间戳是新的、减的人声是旧的」。</p>
     */
    public static File stemFile(String cacheKey) {
        return new File(DIR, cacheKey + ".voc.f32");
    }

    private static FoliaTrackProfile analyse(AudioPlayer player, File source, String profileKey,
                                             boolean outgoing) {
        AnalysisAudio audio = AnalysisAudioSource.open(source);
        if (audio == null) return null;
        InferenceStatus inference = null;
        try {
            int rate = audio.sampleRate();
            if (rate <= 0 || Thread.currentThread().isInterrupted()) return null;
            long duration = Math.max(0L, (long) player.getTotalTimeMillis());
            if (duration <= 0L) return null;
            long window = Math.min(WINDOW_MILLIS, duration);
            long start = outgoing ? duration - window : 0L;
            float[] mono = audio.readMono(start, window);
            if (mono.length == 0 || Thread.currentThread().isInterrupted()) return null;
            boolean beatModel = hasBeatModel();
            boolean stemModel = hasStemModel();
            // 三个前置（权重、运行组件、表现模式）任一不满足就静默退回信号处理——
            // 那种「什么都没发生」正是最难的排查现场，所以这里把快照打出来。
            if (!beatModel || !stemModel) {
                System.out.println("[Automix/Folia] 推理未全开（" + FoliaModelManager.inferenceReadiness()
                        + "），缺的那部分退回信号处理: " + source.getName());
            }
            inference = InferenceStatus.of(player, source, beatModel, stemModel);
            FoliaTrackProfile profile = new FoliaTrackProfile();
            profile.cacheKey = profileKey;
            profile.durationMillis = duration;
            profile.tailStartMillis = start;
            // 模型成功时不再先跑一遍同窗口的传统节拍分析；模型失败才退回信号处理，
            // 避免一次预备同时支付两套节拍算法的 CPU 和临时数组成本。
            AutomixAnalyzer.BeatGrid grid = null;
            if (beatModel) {
                inference.begin();
                grid = FoliaBeatThis.analyse(mono, rate, outgoing);
                if (grid != null) inference.success();
                else inference.failure();
            }
            if (Thread.currentThread().isInterrupted()) return null;
            if (grid == null) grid = AutomixAnalyzer.analyzeBeats(mono, rate);
            if (grid != null) {
                if (outgoing) {
                    profile.outroBpm = grid.bpm;
                    profile.outroBeatConfidence = grid.confidence;
                    profile.beatPhaseMillis = grid.phaseMillis;
                    profile.barPhaseMillis = grid.barPhaseMillis;
                } else {
                    profile.headBeatPhaseMillis = grid.phaseMillis;
                    profile.headBarPhaseMillis = grid.barPhaseMillis;
                }
                if (profile.bpm <= 0f) {
                    profile.bpm = grid.bpm;
                    profile.beatConfidence = grid.confidence;
                    profile.beatPhaseMillis = grid.phaseMillis;
                    profile.barPhaseMillis = grid.barPhaseMillis;
                }
            }
            AutomixAnalyzer.KeyEstimate key = AutomixAnalyzer.analyzeKey(mono, rate);
            if (key != null) {
                if (outgoing) { profile.outroKeyTonic=key.tonic; profile.outroKeyMajor=key.major; profile.outroKeyConfidence=key.confidence; }
                else { profile.introKeyTonic=key.tonic; profile.introKeyMajor=key.major; profile.introKeyConfidence=key.confidence; }
            }
            profile.leadInMillis = outgoing ? 0f : AutomixAnalyzer.detectIntroEnd(mono, rate);
            float landingMillis = outgoing ? AutomixAnalyzer.detectOutroLanding(mono, rate) : 0f;
            // detectOutroLanding 用 -1 表示「整段窗口没有可测电平」，不是「窗口起点」。
            // 直接做 start + landing 会把这个哨兵变成 start-1 这个正数，于是「测不到」
            // 在下游看起来像一个位于窗口开头的合法落点候选。
            profile.outroLandingMillis = outgoing && landingMillis < 0f ? -1f : start + landingMillis;
            int span = Math.min(mono.length, rate * 12);
            profile.headLufs = AutomixAnalyzer.kWeightedLoudness(mono, 0, span, rate);
            profile.tailLufs = span == mono.length ? profile.headLufs
                    : AutomixAnalyzer.kWeightedLoudness(mono, mono.length - span, mono.length, rate);
            float[] tone = bandShares(mono, rate);
            profile.toneLow = tone[0]; profile.toneMid = tone[1]; profile.toneHigh = tone[2];
            if (Thread.currentThread().isInterrupted()) return null;
            if (stemModel) {
                inference.begin();
                // 只有进场侧需要人声素材：交接期把进来的那首按位置减成「先出器乐、人声再长回来」，
                // 出场侧只吃时间戳。30 秒单声道 float32 是 5 MB，不值得在没人读它的分析里顺手写一份。
                profile.stems = FoliaStemSeparator.analyse(source, start, window, audio, mono, outgoing,
                        outgoing ? null : stemFile(profileKey));
                if (profile.stems != null) inference.success();
                else inference.failure();
            }
            if (Thread.currentThread().isInterrupted()) return null;
            profile.outroSlopeDbPerSecond = outgoing ? slopeDbPerSecond(mono, rate, 10) : 0f;
            profile.startsHot = profile.leadInMillis <= 350f;
            profile.endsHot = !outgoing || endsHot(mono, rate);
            profile.sectionMillis = sectionEdges(mono, rate, start);
            return profile;
        } catch (FoliaStemSeparator.Busy occupied) {
            // 不将此次未取得分离资源的画像写入缓存，后续交接仍可重新准备。
            return null;
        } catch (Throwable failure) {
            System.err.println("[Automix/Folia] profile failed for "+source.getName()+": "+failure.getMessage());
            return null;
        } finally {
            if (inference != null) inference.finish();
            audio.close();
        }
    }

    private static float[] sectionEdges(float[] mono, int rate, long originMillis) {
        if (mono == null || mono.length == 0 || rate <= 0) return new float[0];
        int step = Math.max(1, rate / 2);
        int cells = Math.max(1, mono.length / step);
        double[] rms = new double[cells];
        for (int c = 0; c < cells; c++) {
            int from = c * step;
            rms[c] = AutomixAnalyzer.rms(mono, from, Math.min(mono.length, from + step));
        }
        double mean=0.0; for(double v:rms) mean+=v; mean/=Math.max(1,rms.length);
        double variance=0.0; for(double v:rms) variance+=(v-mean)*(v-mean);
        double sigma=Math.sqrt(variance/Math.max(1,rms.length));
        float[] found=new float[cells]; int count=0;
        for(int c=2;c<cells-2;c++){
            double left=(rms[c-2]+rms[c-1])*.5, right=(rms[c]+rms[c+1])*.5;
            if(Math.abs(right-left)>sigma*1.25 && Math.abs(right-left)>mean*.18) found[count++]=originMillis+c*500f;
        }
        return Arrays.copyOf(found,count);
    }

    private static float slopeDbPerSecond(float[] mono, int rate, int seconds) {
        int length=Math.min(mono.length,rate*seconds); if(length<rate) return 0f;
        int half=length/2; int from=mono.length-length;
        float a=AutomixAnalyzer.rms(mono, from, from+half);
        float b=AutomixAnalyzer.rms(mono, from+half, mono.length);
        if(a<=1e-5f||b<=1e-5f) return 0f;
        return (float)(20.0*Math.log10(b/a)/(seconds/2.0));
    }

    private static boolean endsHot(float[] mono, int rate) {
        if(mono==null||mono.length==0||rate<=0) return true;
        int window=Math.min(mono.length,rate*2), previous=Math.min(mono.length-window,rate*6);
        if(previous<=0) return true;
        float a=AutomixAnalyzer.rms(mono, mono.length-window, mono.length);
        float b=AutomixAnalyzer.rms(mono, mono.length-window-previous, mono.length-window);
        return a>.003f && a>=b*.45f;
    }

    private static float[] bandShares(float[] input, int rate) {
        if (input == null || input.length == 0 || rate <= 0) return new float[] {1f/3f, 1f/3f, 1f/3f};
        double a250 = 1.0 - Math.exp(-2.0 * Math.PI * 250.0 / rate);
        double a4k = 1.0 - Math.exp(-2.0 * Math.PI * 4000.0 / rate);
        double lp = 0.0, mp = 0.0, lowEnergy = 0.0, midEnergy = 0.0, highEnergy = 0.0;
        for (float sample : input) {
            lp += a250 * (sample - lp);
            mp += a4k * (sample - mp);
            double low = lp, mid = mp - lp, high = sample - mp;
            lowEnergy += low * low; midEnergy += mid * mid; highEnergy += high * high;
        }
        double total = lowEnergy + midEnergy + highEnergy;
        if (total <= 1e-12) return new float[] {1f/3f, 1f/3f, 1f/3f};
        return new float[] {(float)(lowEnergy/total), (float)(midEnergy/total), (float)(highEnergy/total)};
    }


    /**
     * 只读一份已经存在的 profile；<b>绝不分析、绝不起 Python、绝不写盘</b>。
     *
     * <p>给「一键排列」这类要批量看很多首歌的地方用：那里在 UI 线程上，一次模型推理
     * 是 120–180 秒的事，读不到就必须立刻返回，让那一首歌留在原位。</p>
     */
    public static FoliaTrackProfile peek(File source) {
        return peek(source, false);
    }

    public static FoliaTrackProfile peek(File source, boolean outgoing) {
        if (source == null || !source.isFile()) return null;
        FoliaTrackProfile profile = read(cacheKey(source, outgoing));
        return profile != null && profile.isUsable() ? profile : null;
    }

    private static FoliaTrackProfile read(String key) {
        try {
            File file=new File(DIR,key+".json"); if(!file.isFile()) return null;
            String json=new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8);
            FoliaTrackProfile profile=GSON.fromJson(json,FoliaTrackProfile.class);
            return profile!=null && profile.version==FoliaTrackProfile.VERSION ? profile : null;
        } catch(Throwable ignored){return null;}
    }

    private static void write(String key, FoliaTrackProfile profile) {
        try {
            if(!DIR.exists()&&!DIR.mkdirs()&&!DIR.isDirectory()) return;
            File target=new File(DIR,key+".json"), part=new File(DIR,key+".json.part");
            Files.write(part.toPath(),GSON.toJson(profile).getBytes(StandardCharsets.UTF_8));
            Files.move(part.toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            trimVocalMaterial();
        } catch(Throwable ignored){}
    }

    /**
     * 把人声素材缓存压回上限。
     *
     * <p>素材是这份缓存里唯一<b>大</b>的东西：一份 profile JSON 几 KB，一首歌开头 30 秒的人声素材
     * 5 MB。不封顶的话「把播放列表听完一遍」等于往配置目录里塞几个 G，而它换不来 profile 换不来的
     * 东西 —— 大不了重新分离一次。所以按最旧的先删，删到总量回到上限。</p>
     *
     * <p>删素材<b>不</b>动对应的 profile：那些时间戳仍然有效，交接期发现素材不在就退回抵消器。
     * 淘汰只看落盘时间（读一次不续期），所以被删的可能是「很久以前分析过、最近正要播」的那首 ——
     * 代价是那一次接缝少一点精度，不是播放失败。</p>
     */
    private static void trimVocalMaterial() {
        File[] files = DIR.listFiles((dir, name) -> name.endsWith(".voc.f32"));
        if (files == null || files.length == 0) return;
        long total = 0L;
        for (File file : files) total += file.length();
        if (total <= MATERIAL_CACHE_BYTES) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File file : files) {
            if (total <= MATERIAL_CACHE_BYTES) return;
            long size = file.length();
            if (file.delete()) total -= size;
        }
    }

    private static boolean hasBeatModel() {
        return FoliaModelManager.isInstalled(FoliaModelManager.Kind.BEAT_THIS)
                && FoliaModelManager.runtimeReady();
    }

    private static boolean hasStemModel() {
        return AutomixSettings.isPerformanceModeEnabled()
                && FoliaModelManager.hasStemModel()
                && FoliaModelManager.runtimeReady();
    }

    private static final class InferenceStatus {
        private final boolean enabled;
        private final String trackName;
        private final String modelNames;
        private boolean started;
        private int attempts;
        private int successes;
        private long startedAt;

        private InferenceStatus(boolean enabled, String trackName, String modelNames) {
            this.enabled = enabled;
            this.trackName = trackName;
            this.modelNames = modelNames;
        }

        private static InferenceStatus of(AudioPlayer player, File source, boolean beatModel, boolean stemModel) {
            boolean enabled = (beatModel || stemModel) && AutomixSettings.isModelInferenceStatusEnabled();
            String names = beatModel && stemModel ? "Beat This! + HTDemucs"
                    : (beatModel ? "Beat This!" : "HTDemucs");
            String trackName = player == null ? null : player.getTrackName();
            if (trackName == null || trackName.trim().isEmpty()) {
                trackName = source == null ? "当前歌曲" : source.getName();
            }
            return new InferenceStatus(enabled, trackName, names);
        }

        private void begin() {
            if (!enabled || started) return;
            started = true;
            startedAt = System.currentTimeMillis();
            DownloadDynamicIsland.beginModelInference(trackName, modelNames);
        }

        private void success() {
            if (enabled) {
                attempts++;
                successes++;
            }
        }

        private void failure() {
            if (enabled) attempts++;
        }

        private void finish() {
            if (!enabled || !started) return;
            long elapsed = System.currentTimeMillis() - startedAt;
            if (attempts > 0 && successes == attempts) {
                DownloadDynamicIsland.finishModelInference(trackName, modelNames, elapsed);
            } else {
                DownloadDynamicIsland.failModelInference(trackName, modelNames);
            }
        }
    }

    static String cacheKey(File source) {
        return cacheKey(source, false);
    }

    static String cacheKey(File source, boolean outgoing) {
        String models = (FoliaModelManager.isInstalled(FoliaModelManager.Kind.BEAT_THIS) ? "B" : "-")
                + (AutomixSettings.isPerformanceModeEnabled()
                && FoliaModelManager.hasStemModel()
                && FoliaModelManager.runtimeReady() ? (FoliaModelManager.stemKind() == FoliaModelManager.Kind.HTDEMUCS_6S ? "6" : "S") : "-");
        String role = outgoing ? "outro" : "intro";
        String value=source.getAbsolutePath()+'|'+source.length()+'|'+source.lastModified()+'|'+models+'|'+role;
        long hash=0xcbf29ce484222325L;
        for(int i=0;i<value.length();i++){hash^=value.charAt(i);hash*=0x100000001b3L;}
        return Long.toUnsignedString(hash,16);
    }
}

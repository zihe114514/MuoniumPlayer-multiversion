package com.muoniumplayer.core.ncm.music.lyrics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioMusicService;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.NativeAudioPreparation;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeSessionStore;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.screens.ncm.LyricParser;
import com.muoniumplayer.core.ncm.music.library.LibraryAssets;
import com.muoniumplayer.core.ncm.music.library.LibraryAttachments;
import com.muoniumplayer.core.utils.json.JsonUtils;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 网络、内嵌标签和内置 YRC 的歌词解析。
 *
 * <p>结果刻意不在此处发布。LyricRequests 检查会话与请求代次，
 * 再交由 CloudMusic 在客户端应用时间线。</p>
 *
 * <p>Manual pins and fixed-source choices precede exact native lyrics. A platform's
 * line track is preserved unless a third-party word track passes recording validation.</p>
 */
final class LyricLoadService {

    /**
     * 副歌区间的内存缓存。
     *
     * <p>一首歌只有一份，且在一次会话里最多问一次。用 {@code Map} + 上限而不是无界缓存：
     * 偏移量与结果都很小，但长播几小时也会攒上千首歌。</p>
     */
    private static final Object CHORUS_LOCK = new Object();
    private static final java.util.LinkedHashMap<Long, List<long[]>> CHORUS_RANGES =
            new java.util.LinkedHashMap<Long, List<long[]>>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<Long, List<long[]>> eldest) {
                    return size() > 512;
                }
            };

    /**
     * 全部可选来源，供 {@link #invalidateAll(Music)} 把这首歌的每一种来源变体都清干净。
     *
     * <p>缓存键带来源偏好，所以「清缓存」必须按<b>所有</b>来源各清一次——只清当前那个的话，
     * 用户在 AMLL 与自动之间来回切一次，就会命中上一次留在盘上的另一份结果。</p>
     */
    private static final int[] ALL_SOURCES = {
            LyricSourceMemory.AUTO,
            LyricSourceMemory.AMLL,
            LyricSourceMemory.QQ,
            LyricSourceMemory.KUGOU,
            LyricSourceMemory.QISHUI,
            LyricSourceMemory.PLATFORM,
    };

    /** 上一轮实际服务了这首歌的来源，只用于界面把「当前用的是哪个源」显示出来。 */
    private static final Map<String, Integer> SERVED = new ConcurrentHashMap<String, Integer>();

    private static final String ALGORITHM = "|matcher2";
    private static final long SEARCH_BUDGET_MS = 2_800L;
    private static final int FETCH_LIMIT_PER_PROVIDER = 3;
    private static final AtomicInteger SEARCH_THREAD = new AtomicInteger();
    // Shared by playback and queue prefetch; neither slow requests nor skips can create unbounded workers.
    private static final ThreadPoolExecutor AUTO_SEARCH = new ThreadPoolExecutor(4, 4, 20L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(8), work -> {
                Thread thread = new Thread(work, "Muonium Lyric Match " + SEARCH_THREAD.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());

    enum Confidence { PINNED, EXACT, VERIFIED, STRONG_METADATA, FALLBACK }

    private final java.util.function.BooleanSupplier current;
    private final LyricPriority priority = com.muoniumplayer.core.settings.HudConfig.lyricPriority;

    private LyricLoadService(java.util.function.BooleanSupplier current) {
        this.current = current;
    }

    /**
     * 解析这首歌的歌词时间轴。
     *
     * <p>加了一层落盘缓存：命中就直接返回，整条网络链路都不用走。缓存键带上用户的音源偏好开关与
     * 这首歌指定的来源，否则关掉「优先 AMLL」、或手动把来源改到 QQ 之后，仍会命中上一次留下的旧结果。</p>
     */
    static LyricLoadResult load(Music music, long songId, long profileId, File embeddedLyricFile,
                                java.util.function.BooleanSupplier current) {
        final String trackKey = music.getStableKey();
        final int songSource = LyricSourceMemory.read(trackKey);
        final int preference = LyricSourceMemory.effective(songSource);
        var loader = new LyricLoadService(current);
        final String cacheKey = cacheKeyFor(trackKey, preference,
                manualSuffix(firstReadablePin(music, trackKey)), loader.priority);

        var file = LyricCacheStore.fileFor(cacheKey);
        try (var guard = com.muoniumplayer.core.ncm.music.CacheGuard.writer(
                file.toPath().toAbsolutePath().getParent().getParent(), file.getName())) {
            if (!current.getAsBoolean()) return LyricLoadResult.empty();
            return loader.resolveCached(music, songId, profileId, embeddedLyricFile, trackKey, cacheKey, songSource, preference);
        } catch (java.io.IOException unavailable) {
            if (!current.getAsBoolean() || Thread.currentThread().isInterrupted()) return LyricLoadResult.empty();
            return loader.resolveCached(music, songId, profileId, embeddedLyricFile, trackKey, cacheKey, songSource, preference);
        }
    }

    private LyricLoadResult resolveCached(Music music, long songId, long profileId, File embeddedLyricFile,
            String trackKey, String cacheKey,
            int songSource, int preference) {
        // Read the actual file before any online cache. A local sidecar can change
        // independently of both the audio tag and the last online match.
        if (music.isLocal() && embeddedLyricFile != null && firstReadablePin(music, trackKey) == null) {
            if (songSource == LyricSourceMemory.PLATFORM || (songSource == LyricSourceMemory.AUTO
                    && !(priority.onlineFirst() && priority.searchOthers()))) {
                LyricLoadResult local = localLyrics(embeddedLyricFile, trackKey, music.getSourceId());
                if (local != null) return current.getAsBoolean() ? local : LyricLoadResult.empty();
                embeddedLyricFile = null;
            }
        }
        LyricCacheStore.CachedLyrics cached = music.isLocal() ? null : LyricCacheStore.loadEntry(cacheKey);
        if (cached != null && !cached.lines.isEmpty()) {
            System.out.println("[Music/Cache] Loaded lyrics from disk cache for " + trackKey);
            return new LyricLoadResult(cached.rawJson, cached.lines, cached.source, cached.confidence);
        }

        if (!current.getAsBoolean()) return LyricLoadResult.empty();
        LyricLoadResult result = resolve(music, songId, profileId, embeddedLyricFile, preference);
        if (!current.getAsBoolean()) return LyricLoadResult.empty();
        if (result.lines != null && !result.lines.isEmpty()) {
            markChorus(music, songId, result.lines);
            if (!current.getAsBoolean()) return LyricLoadResult.empty();
            boolean missingPin = firstReadablePin(music, trackKey) != null && result.confidence != Confidence.PINNED;
            boolean missingFixedSource = preference != LyricSourceMemory.AUTO && preference != result.source
                    && result.confidence != Confidence.PINNED;
            if (!music.isLocal() && !missingPin && !missingFixedSource && !Thread.currentThread().isInterrupted()
                    && (!music.isCloudSong() || profileId > 0L)) {
                // An exact line or metadata-only selection may be upgraded after a transient outage.
                long ttl = result.confidence == Confidence.FALLBACK ? 0L
                        : result.confidence == Confidence.STRONG_METADATA ? 15 * 60_000L
                        : result.confidence == Confidence.EXACT && !LyricParser.hasWordByWordTiming(result.lines)
                        ? 15 * 60_000L : Long.MAX_VALUE;
                if (ttl > 0 && current.getAsBoolean()) LyricCacheStore.store(cacheKey, result.lines, result.source, ttl,
                        result.rawJson, result.confidence);
            }
        }
        return result;
    }

    /** 缓存键：歌曲稳定键 + 影响解析结果的用户开关 + 这首歌指定的来源 + 手动钉住的那一条。 */
    static String cacheKey(String trackKey) {
        return cacheKeyFor(trackKey, LyricSourceMemory.effective(LyricSourceMemory.read(trackKey)));
    }

    private static String cacheKeyFor(String trackKey, int source) {
        return cacheKeyFor(trackKey, source, manualSuffix(trackKey));
    }

    private static String cacheKeyFor(String trackKey, int source, String manualSuffix) {
        return cacheKeyFor(trackKey, source, manualSuffix, com.muoniumplayer.core.settings.HudConfig.lyricPriority);
    }

    private static String cacheKeyFor(String trackKey, int source, String manualSuffix, LyricPriority priority) {
        return trackKey + ALGORITHM + "|a" + (AmllTtmlLyricService.isEnabled() ? 1 : 0)
                + "q" + (QQQrcLyricService.isEnabled() ? 1 : 0)
                + "s" + source + manualSuffix + priority.cacheSuffix();
    }

    /**
     * 手动钉词那一档也要进缓存键。
     *
     * <p>{@link #load} 在 {@link #resolve} <b>之前</b>查盘，键里不带钉住的那一条时，用户保存完之后
     * 下一次播放命中的还是上一轮自动匹配留在盘上的结果——界面上看就是「改了没生效」。带上它之后，
     * 换一条候选就是一个新键，自动那份原样留在原地，取消钉住时不必重新联网。</p>
     */
    private static String manualSuffix(String trackKey) {
        return manualSuffix(LyricManualMemory.read(trackKey));
    }

    private static String manualSuffix(LyricManualMemory.Pin pin) {
        return pin == null ? "" : "|m" + pin.source.id + ':' + pin.platform + ':' + pin.trackId;
    }

    /**
     * 清掉这首歌<b>全部</b>来源的落盘缓存与各源的内存缓存。
     *
     * <p>手动「重取歌词」的第一步。只清这一首而不是整目录：用户要的是「这一首重新匹配」，
     * 顺手把几百首歌的缓存全删掉，只会让接下来半小时的播放都变慢。</p>
     *
     * <p>内存缓存也必须一起清，而且不能漏源。落盘缓存清干净、AMLL 却还留着上一次的命中时，
     * 重取会立刻拿回同一份结果——用户看到的就是「点了没反应」。所以这里逐个源清：</p>
     * <ul>
     *   <li>{@link AmllTtmlLyricService} / {@link QQQrcLyricService}：逐字源，各自有按曲内存缓存；</li>
     *   <li>{@link GdStudioMusicService}：统一提供方的歌词缓存，按小时计，漏掉它的话一次错误的
     *       兜底匹配会被缓存到用户重启为止；</li>
     *   <li>酷狗 / 汽水：本身不缓存歌词，无需处理。</li>
     * </ul>
     */
    static void invalidateAll(Music music) {
        if (music == null) return;
        final String trackKey = music.getStableKey();
        final String manual = manualSuffix(firstReadablePin(music, trackKey));
        for (int source : ALL_SOURCES) {
            // 钉住与未钉住两种键各清一遍:只清当前的那一种,取消钉住后就会命中另一份留在盘上的旧结果。
            LyricCacheStore.invalidate(cacheKeyFor(trackKey, source, ""));
            LyricCacheStore.invalidate(cacheKeyFor(trackKey, source, manual));
        }
        AmllTtmlLyricService.invalidate(music);
        QQQrcLyricService.invalidate(music);
        GdStudioMusicService.invalidateLyric(music.getGdPlatform(), music.getGdLyricId(), music.getName());
        // 这里刻意<b>不</b>清 {@link LyricManualMemory}：换来源、改偏好都不该把用户亲手挑中的那条结果
        // 抹掉。「重取」才是明确的丢弃动作，由 {@code CloudMusic.reloadLyrics} 自己清。
        SERVED.remove(trackKey);
    }

    /** 仅由当前会话的客户端提交更新。预取和延迟返回的请求不应改变显示来源。 */
    static void publishSource(String key, int source) {
        if (source < 0) SERVED.remove(key);
        else SERVED.put(key, source);
    }

    /**
     * 上一轮实际服务这首歌的来源。
     *
     * @return {@link LyricSourceMemory#AMLL} / {@code QQ} / {@code KUGOU} / {@code QISHUI} /
     *         {@link LyricSourceMemory#PLATFORM}；<b>未知返回 {@code -1}</b>。
     *         「未知」与「自动」必须是两个状态：自动只是一个没指定来源的偏好值，从来不会有人
     *         「用自动这个源」把歌放出来，所以拿它当未知会让界面把「这次没解析过」误报成别的意思。
     */
    static int servedSource(String trackKey) {
        Integer value = trackKey == null ? null : SERVED.get(trackKey);
        return value == null ? -1 : value;
    }

    /**
     * 手动搜索用的那四个源，映射到界面「这一首用的是什么来源」显示的那套编号。
     *
     * <p>网易云那一档就是平台自带的行级歌词，对应 {@link LyricSourceMemory#PLATFORM}；其余三个
     * 与自动链路的同名源是同一批数据，直接复用。两套编号迟早该合并成一套，但在合并之前
     * 这里必须显式写清楚，省得日后加源时漏掉一项。</p>
     */
    private static int servedSourceOf(LyricSearchSource source) {
        if (source == LyricSearchSource.AMLL) return LyricSourceMemory.AMLL;
        if (source == LyricSearchSource.QQ) return LyricSourceMemory.QQ;
        if (source == LyricSearchSource.KUGOU) return LyricSourceMemory.KUGOU;
        return LyricSourceMemory.PLATFORM;
    }

    /**
     * 标记副歌段。
     *
     * <p>先用<b>零成本</b>的文本频次启发式扫一遍；只有它真的找到了重复句，才去问网易云的精确区间。
     * 顺序上「精确优先」——区间一旦拿到就把文本结果覆盖掉——但网络请求被文本结果<b>把关</b>：
     * 一句都不重复的歌本来就没有高潮段可言，为它多打一次请求只是白白拖慢歌词上屏。</p>
     */
    private static void markChorus(Music music, long songId, List<LyricLine> lines) {
        try {
            if (LyricChorusMarker.markByText(lines) == 0) return;
            if (music == null || !music.isNetease() || songId <= 0L) return;

            List<long[]> ranges = chorusRanges(songId);
            if (ranges.isEmpty()) return;

            for (LyricLine line : lines) {
                line.isChorus = false;
                line.chorusIndex = -1;
                line.chorusEffect = -1;
            }
            LyricChorusMarker.markByRanges(lines, ranges);
        } catch (Throwable failure) {
            System.err.println("[Music/Chorus] 副歌标记失败: " + failure.getMessage());
        }
    }

    /** 网易云副歌区间，带内存缓存。任何失败都返回空列表——副歌只是装饰，不值得让歌词加载失败。 */
    private static List<long[]> chorusRanges(long songId) {
        synchronized (CHORUS_LOCK) {
            List<long[]> cached = CHORUS_RANGES.get(songId);
            if (cached != null) return cached;
        }

        List<long[]> ranges = new ArrayList<>();
        try {
            ranges = LyricChorusMarker.parseRanges(CloudMusicApi.chorus(songId).toJsonObject());
        } catch (Throwable failure) {
            System.err.println("[Music/Chorus] 副歌区间请求失败 " + songId + ": " + failure.getMessage());
        }

        synchronized (CHORUS_LOCK) {
            CHORUS_RANGES.put(songId, ranges);
        }
        return ranges;
    }

    /**
     * 读这首的钉词，换源场景沿配对键兜底。
     *
     * <p>正在播的是替身而用户当初从原曲行钉的词时，替身的 stableKey 查不到钉账；
     * 顺着换源配对键找到同格的原曲侧再读一次。钉词描述的是「这首歌的词选了哪条」，
     * 原曲与替身是同一格的同一首歌，钉词跟着格走而不是跟着平台键走。</p>
     */
    private static LyricManualMemory.Pin firstReadablePin(Music music, String trackKey) {
        LyricManualMemory.Pin pin = LyricManualMemory.read(trackKey);
        if (pin != null) return pin;
        try {
            Music playing = CloudMusic.currentlyPlaying;
            if (playing != null && playing != music && playing.isCrossSourcePeerOf(music)) {
                return LyricManualMemory.read(playing.getStableKey());
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private LyricLoadResult resolve(Music music, long songId, long profileId, File embeddedLyricFile, int fixed) {
        String key = music.getStableKey();
        LyricManualMemory.Pin manual = firstReadablePin(music, key);
        if (manual != null) {
            List<LyricLine> lines = LyricSearchService.fetchLyrics(manual);
            if (hasLyrics(lines)) {
                return served(key, new JsonObject(), lines, servedSourceOf(manual.source), Confidence.PINNED,
                        "manual ID " + manual.describe());
            }
        }
        if (!current.getAsBoolean()) return LyricLoadResult.empty();
        if (fixed != LyricSourceMemory.AUTO && fixed != LyricSourceMemory.PLATFORM) {
            List<LyricLine> lines = wordSource(fixed, music);
            if (LyricParser.hasWordByWordTiming(lines)) {
                return served(key, new JsonObject(), lines, fixed, Confidence.PINNED, "fixed source");
            }
        }

        if (!current.getAsBoolean()) return LyricLoadResult.empty();
        PlatformLyrics platform = nativeLyrics(music, songId, profileId, embeddedLyricFile);
        boolean onlineFirst = music.isLocal() && priority.onlineFirst() && priority.searchOthers();
        if (platform != null && (fixed == LyricSourceMemory.PLATFORM || !priority.searchOthers()
                || (music.isLocal() && !onlineFirst)
                || (!onlineFirst && priority.rank(format(platform.lines), 'p') == 0))) {
            return served(key, platform.rawJson, platform.lines, LyricSourceMemory.PLATFORM,
                    Confidence.EXACT, "native identifier");
        }

        if (!current.getAsBoolean()) return LyricLoadResult.empty();
        if (fixed != LyricSourceMemory.PLATFORM && priority.searchOthers()) {
            List<LyricLine> reference = platform == null ? null : platform.lines;
            // An explicit instrumental placeholder is an official verdict, not a missing fingerprint.
            if (reference == null || !reference.stream().anyMatch(line -> line != null
                    && LyricContentCheck.isPlaceholderLine(line.lyric))) {
                WordSource best = autoWordSource(music, reference);
                if (best != null && (reference == null || onlineFirst ||
                        best.priority(priority) < priority.rank(format(reference), 'p'))) {
                    if (reference != null) preserveSidecars(reference, best.lines);
                    return served(key, platform == null ? new JsonObject() : platform.rawJson, best.lines,
                            best.source, best.confidence, best.reason);
                }
            }
        }

        if (platform != null) {
            return served(key, platform.rawJson, platform.lines, LyricSourceMemory.PLATFORM,
                    Confidence.EXACT, "native reference retained");
        }

        if (!current.getAsBoolean()) return LyricLoadResult.empty();
        if (!priority.searchOthers()) return LyricLoadResult.empty();
        try {
            com.muoniumplayer.core.ncm.lxsource.LxSourceService.Lyrics script = music.resolveLxLyrics();
            if (script != null && script.lyric != null && !script.lyric.trim().isEmpty()) {
                List<LyricLine> lines = LyricParser.parseLyricText(script.lyric,
                        script.tlyric == null ? "" : script.tlyric, script.rlyric == null ? "" : script.rlyric);
                if (hasLyrics(lines)) return served(key, createEmbeddedLyricJson(script.lyric), lines,
                        LyricSourceMemory.PLATFORM, Confidence.FALLBACK, "user-supplied script");
            }
        } catch (Exception failure) {
            System.err.println("[Music/LX] " + key + " " + failure.getMessage());
        }
        return LyricLoadResult.empty();
    }

    static LyricLoadResult localLyrics(File file, String key, String identity) {
        var path = file.toPath();
        String trans = LibraryAssets.auxiliary(path, ".trans.lrc");
        String roma = LibraryAssets.auxiliary(path, ".roma.lrc");
        String assigned = LibraryAttachments.selected(identity, false);
        if (assigned != null) {
            String content = LibraryAssets.text(java.nio.file.Path.of(assigned));
            PlatformLyrics chosen = tryNative(key, "chosen file", () -> localText(content, trans, roma));
            if (chosen != null) return served(key, chosen.rawJson, chosen.lines,
                    LyricSourceMemory.PLATFORM, Confidence.EXACT, "chosen file");
        }
        PlatformLyrics embedded = tryNative(key, "local tag", () -> {
            String content = EmbeddedLyricsReader.read(file);
            return content.isBlank() ? null : localText(content, trans, roma);
        });
        if (embedded != null) return served(key, embedded.rawJson, embedded.lines,
                LyricSourceMemory.PLATFORM, Confidence.EXACT, "embedded");
        for (var sidecar : LibraryAssets.lyrics(path)) {
            String content = LibraryAssets.text(sidecar);
            if (content.isBlank()) continue;
            PlatformLyrics match = tryNative(key, "local file", () -> localText(content, trans, roma));
            if (match != null) return served(key, match.rawJson, match.lines,
                    LyricSourceMemory.PLATFORM, Confidence.EXACT, "local file");
        }
        return null;
    }

    private static PlatformLyrics localText(String content, String trans, String roma) {
        List<LyricLine> lines = new ArrayList<>();
        if (content.stripLeading().startsWith("<")) LyricParser.parseTtml(content, lines);
        else lines = LyricParser.parseLyricText(content, trans, roma);
        return platform(createEmbeddedLyricJson(content), lines);
    }

    private static PlatformLyrics nativeLyrics(Music music, long songId, long profileId, File embedded) {
        final String key = music.getStableKey();
        // A cloud-drive recording or an embedded lyric is tied to the actual playing file, not its title.
        if (music.isCloudSong() && profileId > 0L) {
            PlatformLyrics found = tryNative(key, "cloud track ID", () -> {
                JsonObject json = normalizeCloudLyricResponse(
                        CloudMusicApi.cloudLyricGet(profileId, songId).toJsonObject());
                return platform(json, LyricParser.parse(json));
            });
            if (found != null) return found;
        }
        if (music.isLocal()) {
            LyricLoadResult local = embedded == null ? null : localLyrics(embedded, key, music.getSourceId());
            return local == null ? null : platform(local.rawJson, local.lines);
        }
        if (embedded != null) {
            PlatformLyrics found = tryNative(key, "embedded", () -> {
                String content = EmbeddedLyricsReader.read(embedded);
                return content.isEmpty() ? null : platform(createEmbeddedLyricJson(content),
                        LyricParser.parseLyricText(content, "", ""));
            });
            if (found != null) return found;
        }

        String id = music.getSourceId();
        if (music.isNetease() && songId > 0L) {
            PlatformLyrics found = tryNative(key, "Netease song ID", () -> {
                String response = CloudMusicApi.lyricNew(songId).toString().replaceAll("[\u2000-\u200a]", " ");
                JsonObject json = JsonUtils.toJsonObject(response);
                return json == null || !hasLyricPayload(json) ? null : platform(json, LyricParser.parse(json));
            });
            if (found != null && LyricParser.hasWordByWordTiming(found.lines)) return found;
            PlatformLyrics bundled = tryNative(key, "bundled YRC by Netease song ID", () -> {
                try (InputStream stream = LyricLoadService.class.getResourceAsStream("/muonium/yrc/" + songId + ".yrc")) {
                    if (stream == null) return null;
                    String yrc = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                    List<LyricLine> lyrics = new ArrayList<>();
                    LyricParser.parseYrc(yrc, lyrics);
                    if (!LyricParser.hasWordByWordTiming(lyrics)) return null;
                    if (found != null) {
                        LyricContentCheck.Result check = LyricContentCheck.check(found.lines, lyrics);
                        if (!check.accepted) return null;
                        preserveSidecars(found.lines, lyrics);
                    }
                    return platform(createEmbeddedLyricJson(yrc), lyrics);
                }
            });
            return bundled != null ? bundled : found;
        }
        if (music.isYouTube()) {
            LyricLoadResult own = youTubeLyrics(music);
            return own == null ? null : platform(own.rawJson, own.lines);
        }
        if (music.isApple()) {
            LyricLoadResult own = appleTtmlLyrics(music);
            return own == null ? null : platform(own.rawJson, own.lines);
        }
        final String gd = music.isGd() && music.getGdPlatform() != null
                ? music.getGdPlatform().toLowerCase(java.util.Locale.ROOT) : "";
        if (music.isQQ() || gd.equals("tencent")) {
            PlatformLyrics found = tryNative(key, "QQ song ID", () ->
                    platform(new JsonObject(), LyricSearchService.exactQqLyrics(music)));
            if (found != null && LyricParser.hasWordByWordTiming(found.lines)) return found;
            if (music.isQQ()) {
                if (found != null) return found;
                return unifiedNative(music);
            }
            if (found != null) return found;
        }
        if (music.isKuGou() || gd.equals("kugou")) {
            PlatformLyrics found = tryNative(key, "KuGou recording hash", () ->
                    platform(new JsonObject(), LyricSearchService.exactKuGouLyrics(music)));
            if (found != null || music.isKuGou()) return found;
        }
        if (music.isQishui() && id != null && !id.trim().isEmpty()) {
            return tryNative(key, "Qishui track ID", () ->
                    platform(new JsonObject(), QishuiMusicService.getWordByWordLyrics(music)));
        }
        if (music.isBilibili() || music.isBodian()) return unifiedNative(music);
        if (music.isGd()) {
            return tryNative(key, "same-provider lyric ID", () -> {
                com.muoniumplayer.core.utils.Tuple<String, String> response =
                        GdStudioMusicService.getLyric(gd, music.getGdLyricId());
                if (response == null || response.getA() == null || response.getA().trim().isEmpty()) return null;
                return platform(createEmbeddedLyricJson(response.getA()),
                        LyricParser.parseLyricText(response.getA(), response.getB(), ""));
            });
        }
        return null;
    }

    private static PlatformLyrics unifiedNative(Music music) {
        return tryNative(music.getStableKey(), "same-platform track ID", () -> {
            com.muoniumplayer.core.music.source.Lyric source = MusicServices.getLyric(music);
            return source == null ? null : platform(new JsonObject(),
                    LyricParser.fromMuSource(source, music.getDuration(), false));
        });
    }

    private static PlatformLyrics tryNative(String key, String source, Callable<PlatformLyrics> action) {
        try {
            return action.call();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception failure) {
            System.err.println("[Music/Platform] " + key + " " + source + ": " + failure.getMessage());
        }
        return null;
    }

    private static boolean hasLyrics(List<LyricLine> lines) {
        return lines != null && lines.stream().anyMatch(line -> line != null && line.lyric != null
                && !line.lyric.trim().isEmpty()
                && !LyricContentCheck.isMetaLine(line.lyric) && !LyricContentCheck.isCreditLine(line.lyric));
    }

    private static PlatformLyrics platform(JsonObject raw, List<LyricLine> lines) {
        return hasLyrics(lines) ? new PlatformLyrics(raw, lines) : null;
    }

    private static LyricLoadResult served(String key, JsonObject raw, List<LyricLine> lines,
                                        int source, Confidence confidence, String reason) {
        System.out.println("[Music/LyricMatch] " + key + " " + LyricSourceMemory.displayName(source)
                + " confidence=" + confidence + " " + reason);
        return new LyricLoadResult(raw, lines, source, confidence);
    }

    private static LyricLoadResult youTubeLyrics(Music music) {
        if (!YouTubeSessionStore.isLoggedIn()) return null;
        String videoId = music.getSourceId();
        if (videoId == null || videoId.trim().isEmpty()) return null;
        try {
            YouTubeMusicService.Lyrics lyrics = YouTubeMusicService.getLyrics(videoId);
            if (lyrics == null || lyrics.isEmpty()) return null;
            String text = lyrics.timed ? lyrics.lrc : lyrics.plainText;
            if (text == null || text.trim().isEmpty()) return null;
            JsonObject json = createEmbeddedLyricJson(text);
            List<LyricLine> lines = LyricParser.parse(json);
            if (lines.isEmpty()) return null;
            System.out.println("[Music/YouTube] 官方歌词 " + lines.size() + " 行（"
                    + (lyrics.timed ? "带时间戳" : "纯文本") + "）for " + music.getStableKey());
            return new LyricLoadResult(json, lines);
        } catch (Throwable throwable) {
            System.err.println("[Music/YouTube] 歌词取回失败 " + videoId + ": " + throwable);
            return null;
        }
    }

    /**
     * Apple 官方 TTML → 共享时间轴。
     *
     * <p>保留通过 catalog ID 取到的行级 TTML 作为比对依据；空响应才视为未命中。</p>
     */
    private static LyricLoadResult appleTtmlLyrics(Music music) {
        String songId = music.getSourceId();
        if (songId == null || songId.trim().isEmpty()) return null;
        try {
            String ttml = com.muoniumplayer.core.ncm.apple.AppleMusicService.ttml(songId);
            if (ttml == null || ttml.trim().isEmpty()) return null;
            List<LyricLine> parsed = new ArrayList<>();
            LyricParser.parseTtml(ttml, parsed);
            if (!hasLyrics(parsed)) return null;
            System.out.println("[Music/Apple] 官方 TTML 歌词 " + parsed.size() + " 行 for "
                    + music.getStableKey());
            return new LyricLoadResult(createEmbeddedLyricJson(ttml), parsed);
        } catch (Throwable throwable) {
            System.err.println("[Music/Lyric] Apple TTML 取回失败 " + music.getStableKey()
                    + ": " + throwable);
            return null;
        }
    }

    private static List<LyricLine> wordSource(int source, Music music) {
        try {
            List<LyricLine> lines;
            switch (source) {
                case LyricSourceMemory.AMLL:
                    lines = AmllTtmlLyricService.resolve(music);
                    break;
                case LyricSourceMemory.QQ:
                    lines = QQQrcLyricService.resolve(music);
                    break;
                case LyricSourceMemory.KUGOU:
                    lines = KuGouMusicService.getWordByWordLyrics(music);
                    break;
                case LyricSourceMemory.QISHUI:
                    lines = QishuiMusicService.getWordByWordLyrics(music);
                    break;
                default:
                    return Collections.emptyList();
            }
            return lines == null ? Collections.<LyricLine>emptyList() : lines;
        } catch (Throwable failure) {
            System.err.println("[Music/Source] 指定来源解析失败: " + failure.getMessage());
            return Collections.emptyList();
        }
    }

    private WordSource autoWordSource(Music music, List<LyricLine> reference) {
        if (Thread.currentThread().isInterrupted()) return null;
        final LyricMatchScore.Target target = LyricSearchService.targetOf(music);
        final String query = LyricSearchService.defaultQuery(music);
        final String key = music.getStableKey();
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SEARCH_BUDGET_MS);
        final BlockingQueue<WordSource> events = new LinkedBlockingQueue<>();
        final List<Future<?>> jobs = new ArrayList<>();
        final List<WordSource> found = new ArrayList<>();
        for (LyricSearchSource source : LyricSearchSource.values()) {
            if (source == LyricSearchSource.QQ && !QQQrcLyricService.isEnabled()) continue;
            if (source == LyricSearchSource.AMLL && !AmllTtmlLyricService.isEnabled()) continue;
            if (source == LyricSearchSource.NETEASE && music.isNetease()) continue;
            try {
                jobs.add(AUTO_SEARCH.submit(() -> {
                    try {
                        if (expired(deadline)) return;
                        if (source == LyricSearchSource.AMLL) {
                            WordSource exact = directAmll(music, reference);
                            if (exact != null && !expired(deadline)) {
                                events.offer(exact);
                                return;
                            }
                        }
                        if (expired(deadline) || query.trim().isEmpty()) return;
                        List<LyricSearchHit> hits = source == LyricSearchSource.AMLL
                                ? LyricSearchService.searchAmllAuto(target)
                                : LyricSearchService.search(source, query, target);
                        int fetched = 0;
                        java.util.Set<String> seen = new java.util.HashSet<>();
                        for (LyricSearchHit hit : hits) {
                            if (expired(deadline) || fetched >= FETCH_LIMIT_PER_PROVIDER) break;
                            if (!seen.add(hit.platform + ":" + hit.trackId)) continue;
                            LyricMatchScore.Result evidence = LyricSearchService.autoEvidence(target, hit);
                            if (evidence.versionConflict || (!evidence.accepted()
                                    && (reference == null || !evidence.titleMatched ||
                                    !(evidence.artistMatched || Boolean.TRUE.equals(evidence.albumMatched))))) continue;
                            ++fetched;
                            if (expired(deadline)) break;
                            try {
                                List<LyricLine> lines = LyricSearchService.fetchAutoLyrics(hit);
                                if (expired(deadline)) break;
                                WordSource candidate = acceptWordSource(servedSourceOf(source), lines, reference,
                                        evidence, hit.durationMatched, key, source.id + ":" + hit.trackId);
                                if (candidate != null && !expired(deadline)) events.offer(candidate);
                            } catch (RuntimeException failure) {
                                System.err.println("[Music/LyricMatch] " + source.id + " candidate "
                                        + hit.trackId + ": " + failure.getMessage());
                            }
                        }
                    } catch (RuntimeException failure) {
                        System.err.println("[Music/LyricMatch] " + source.id + ": " + failure.getMessage());
                    } finally {
                        events.offer(WordSource.DONE);
                    }
                }));
            } catch (RejectedExecutionException full) {
                // Queue is shared with prefetch. Preserve the native reference rather than growing it.
            }
        }
        int pending = jobs.size();
        try {
            while (pending > 0) {
                if (!current.getAsBoolean()) return null;
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) break;
                // A replaced selection should free the search pool even if no provider has replied.
                WordSource event = events.poll(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(40)), TimeUnit.NANOSECONDS);
                if (event == null) continue;
                if (event == WordSource.DONE) --pending;
                else {
                    found.add(event);
                    // A vetted exact ID outranks every text-search candidate when no native track exists.
                    if (reference == null && event.confidence == Confidence.EXACT && event.priority(priority) == 0) break;
                }
            }
            for (WordSource ready; (ready = events.poll()) != null;) {
                if (ready != WordSource.DONE) found.add(ready);
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            for (Future<?> job : jobs) if (!job.isDone()) job.cancel(true);
            AUTO_SEARCH.purge();
        }

        found.sort(java.util.Comparator.comparingInt((WordSource match) -> match.priority(priority))
                .thenComparing(java.util.Comparator.comparingDouble((WordSource match) -> match.rank).reversed())
                .thenComparing(match -> match.reason));
        if (found.isEmpty()) return null;
        WordSource best = found.get(0);
        if (best.confidence == Confidence.STRONG_METADATA) {
            for (WordSource other : found) {
                if (other == best || best.rank - other.rank > 6.0) continue;
                LyricContentCheck.Result compare = LyricContentCheck.check(best.lines, other.lines);
                if (compare.verdict != LyricContentCheck.Verdict.VERIFIED) {
                    System.out.println("[Music/LyricMatch] " + key
                            + " ambiguous recording: " + best.reason + " vs " + other.reason);
                    return null;
                }
            }
        }
        return best;
    }

    private boolean expired(long deadline) {
        if (!current.getAsBoolean()) return true;
        return Thread.currentThread().isInterrupted() || deadline - System.nanoTime() <= 0L;
    }

    private static WordSource directAmll(Music music, List<LyricLine> reference) {
        String id = music.getSourceId();
        String param = null;
        if (music.isNetease() && music.getId() > 0L) {
            param = "ncmMusicId";
            id = Long.toString(music.getId());
        } else if (music.isQQ()) {
            param = "qqMusicId";
            if (music.getSourceMid() != null && !music.getSourceMid().isEmpty()) id = music.getSourceMid();
        } else if (music.isApple()) {
            param = "appleMusicId";
        } else if (music.isSpotify()) {
            param = "spotifyId";
        } else if (music.isGd() && music.getGdPlatform() != null) {
            switch (music.getGdPlatform().toLowerCase(java.util.Locale.ROOT)) {
                case "netease": param = "ncmMusicId"; break;
                case "tencent": param = "qqMusicId"; break;
                case "apple": param = "appleMusicId"; break;
                case "spotify": param = "spotifyId"; break;
                default: break;
            }
        }
        if (param == null || id == null || id.trim().isEmpty()) return null;
        List<LyricLine> timed = AmllTtmlLyricService.manualResolveByPlatformId(param, id);
        return acceptWordSource(LyricSourceMemory.AMLL, timed, reference, null, false,
                music.getStableKey(), "amll explicit ID " + param + ":" + id);
    }

    private static WordSource acceptWordSource(int source, List<LyricLine> lines, List<LyricLine> reference,
                                               LyricMatchScore.Result evidence, boolean durationMatched,
                                               String key, String id) {
        if (!hasLyrics(lines) || (evidence != null && evidence.versionConflict)) return null;
        double wordCoverage = wordCoverage(lines);
        boolean word = wordCoverage > 0.0 && LyricParser.hasWordByWordTiming(lines);
        String reason = id + " " + (evidence == null ? "same recording ID" : evidence.describe());
        if (reference != null) {
            if (!word && source != LyricSourceMemory.PLATFORM) return null;
            LyricContentCheck.Result compare = LyricContentCheck.check(reference, lines);
            reason += " " + compare.describe();
            if (compare.verdict != LyricContentCheck.Verdict.VERIFIED) {
                System.out.println("[Music/LyricMatch] " + key + " held reference; rejected " + reason);
                return null;
            }
            return new WordSource(source, lines, Confidence.VERIFIED,
                    220.0 + compare.score * 38.0 + wordCoverage * 17.0
                            + (evidence == null ? 100 : evidence.score) * 0.25, reason);
        }

        if (evidence == null) {
            return word ? new WordSource(source, lines, Confidence.EXACT, 205.0 + wordCoverage * 10, reason) : null;
        }
        boolean albumAndTime = Boolean.TRUE.equals(evidence.albumMatched) && durationMatched;
        if (!evidence.accepted() || !evidence.titleMatched || !durationMatched
                || !(evidence.confidence == LyricMatchScore.Confidence.HIGH
                || (albumAndTime && evidence.titleSimilarity >= .93))) return null;
        if (!word && source != LyricSourceMemory.PLATFORM) return null;
        return new WordSource(source, lines, Confidence.STRONG_METADATA,
                evidence.score + wordCoverage * 8.0 + (word ? 8 : 0), reason);
    }

    private static double wordCoverage(List<LyricLine> lines) {
        int total = 0, timed = 0;
        for (LyricLine line : lines) {
            if (line == null || line.lyric == null || line.lyric.trim().isEmpty() || line.isBreakLine
                    || LyricContentCheck.isMetaLine(line.lyric) || LyricContentCheck.isCreditLine(line.lyric)) continue;
            ++total;
            if (line.hasTimedWords()) ++timed;
        }
        return total > 0 ? timed / (double) total : 0.0;
    }

    /** Preserve native sidecars only on the same normalized line and nearby timestamp. */
    private static void preserveSidecars(List<LyricLine> reference, List<LyricLine> selected) {
        java.util.Map<String, List<LyricLine>> matches = new java.util.HashMap<>();
        for (LyricLine line : reference) {
            if (line == null || (line.translationText == null && line.romanizationText == null)) continue;
            String normalized = LyricMatchText.normalize(line.lyric);
            if (!normalized.isEmpty()) matches.computeIfAbsent(normalized, key -> new ArrayList<>()).add(line);
        }
        for (LyricLine line : selected) {
            if (line == null || (line.translationText != null && line.romanizationText != null)) continue;
            String normalized = LyricMatchText.normalize(line.lyric);
            LyricLine closest = null;
            long difference = 1201L;
            for (LyricLine candidate : matches.getOrDefault(normalized, Collections.emptyList())) {
                long distance = Math.abs(line.timestamp - candidate.timestamp);
                if (distance < difference) {
                    closest = candidate;
                    difference = distance;
                }
            }
            if (closest != null) {
                if (line.translationText == null) line.translationText = closest.translationText;
                if (line.romanizationText == null) line.romanizationText = closest.romanizationText;
            }
        }
    }

    private static final class PlatformLyrics {
        final JsonObject rawJson;
        final List<LyricLine> lines;
        PlatformLyrics(JsonObject rawJson, List<LyricLine> lines) {
            this.rawJson = rawJson;
            this.lines = lines;
        }
    }

    static char format(List<LyricLine> lines) {
        for (LyricLine line : lines) if (line != null && line.fromTtml) return 't';
        return LyricParser.hasWordByWordTiming(lines) ? 'w' : 'l';
    }

    private static final class WordSource {
        int priority(LyricPriority order) {
            // 搜索返回的 PLATFORM 是网易云检索结果，原曲 ID 的结果独立参与比较。
            char provider = switch (source) {
                case LyricSourceMemory.AMLL -> 'a';
                case LyricSourceMemory.QQ -> 'q';
                case LyricSourceMemory.KUGOU -> 'k';
                default -> 'n';
            };
            return order.rank(format(lines), provider);
        }

        static final WordSource DONE = new WordSource(-1, Collections.emptyList(), Confidence.FALLBACK, 0.0, "");
        final int source;
        final List<LyricLine> lines;
        final Confidence confidence;
        final double rank;
        final String reason;
        WordSource(int source, List<LyricLine> lines, Confidence confidence, double rank, String reason) {
            this.source = source;
            this.lines = lines;
            this.confidence = confidence;
            this.rank = rank;
            this.reason = reason;
        }
    }

    static File resolveEmbeddedLyricFile(File playbackFile) {
        if (playbackFile == null || !playbackFile.isFile()) {
            return null;
        }
        File original = NativeAudioPreparation.originalSource(playbackFile);
        if (original != null && original.isFile()) return original;
        String name = playbackFile.getName();
        final String decodedSuffix = ".decoded.wav";
        if (!name.endsWith(decodedSuffix)) {
            return playbackFile;
        }

        String baseName = name.substring(0, name.length() - decodedSuffix.length());
        String[] sourceExtensions = {"m4a", "aac", "mp3", "flac"};
        for (String extension : sourceExtensions) {
            File source = new File(playbackFile.getParentFile(), baseName + "." + extension);
            if (source.isFile()) {
                return source;
            }
        }
        return playbackFile;
    }

    private static JsonObject createEmbeddedLyricJson(String lyricText) {
        JsonObject root = new JsonObject();
        JsonObject lrc = new JsonObject();
        lrc.addProperty("lyric", lyricText);
        root.add("lrc", lrc);
        return root;
    }

    private static JsonObject normalizeCloudLyricResponse(JsonObject response) {
        if (response == null) return new JsonObject();
        if (hasLyricPayload(response)) return response;

        JsonElement data = response.get("data");
        if (data != null && data.isJsonObject() && hasLyricPayload(data.getAsJsonObject())) {
            return data.getAsJsonObject();
        }

        JsonElement result = response.get("result");
        if (result != null && result.isJsonObject() && hasLyricPayload(result.getAsJsonObject())) {
            return result.getAsJsonObject();
        }
        return response;
    }

    private static boolean hasLyricPayload(JsonObject object) {
        return object.has("lrc") || object.has("yrc") || object.has("ytlrc")
                || object.has("tlyric") || object.has("romalrc");
    }

    static final class LyricLoadResult {
        final JsonObject rawJson;
        final List<LyricLine> lines;

        final int source;
        final Confidence confidence;

        private LyricLoadResult(JsonObject rawJson, List<LyricLine> lines) {
            this(rawJson, lines, LyricSourceMemory.PLATFORM, Confidence.EXACT);
        }

        private LyricLoadResult(JsonObject rawJson, List<LyricLine> lines, int source, Confidence confidence) {
            this.rawJson = rawJson;
            this.lines = lines;
            this.source = source;
            this.confidence = confidence;
        }

        /** 加载彻底失败时的空结果：调用方仍然要提交一次，好让歌词时间轴的归属推进到当前歌曲。 */
        static LyricLoadResult empty() {
            return new LyricLoadResult(new JsonObject(), Collections.<LyricLine>emptyList());
        }
    }
}
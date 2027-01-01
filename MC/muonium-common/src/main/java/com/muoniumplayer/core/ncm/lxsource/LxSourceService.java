package com.muoniumplayer.core.ncm.lxsource;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.settings.ConfigPaths;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 自定义源对宿主的唯一入口。
 *
 * <p>只保留一个运行时：上游也是「同时只启用一个自定义源」（{@code common.apiSource} 只有一个值）。
 * 同时跑多个会让「这首歌到底是谁解析的」变成不可回答的问题，出问题时无从下手。</p>
 *
 * <p>所有 {@code resolveXxx} 在「没启用 / 没就绪 / 脚本没声明这个源或动作 / 脚本失败」时
 * 一律返回 null，让调用方安静地回退到内置解析链。这是刻意与上游不同的一点：上游在自定义源
 * 失败时就是播放失败，而这里自定义源只是内置链路前面多出来的一环。</p>
 */
public final class LxSourceService {

    /** 首次点歌时最多等脚本初始化多久。等不到就这一首走内置链路，下一首自然就好了。 */
    private static final long WAIT_READY_MS = 8_000L;

    private static final Object LOCK = new Object();
    private static volatile LxRuntime runtime;
    private static volatile boolean bundledRefreshStarted;
    private static volatile boolean bundledLoading;

    private LxSourceService() {
    }

    public static final class Resolved {
        public final String url;
        public final String format;
        /** 实际使用的 LX 音质档位，展示用。 */
        public final String quality;
        public final String sourceLabel;

        Resolved(String url, String format, String quality, String sourceLabel) {
            this.url = url;
            this.format = format;
            this.quality = quality;
            this.sourceLabel = sourceLabel;
        }
    }

    /** 歌词四件套，字段可能为 null。 */
    public static final class Lyrics {
        public final String lyric;
        public final String tlyric;
        public final String rlyric;
        public final String lxlyric;

        Lyrics(String lyric, String tlyric, String rlyric, String lxlyric) {
            this.lyric = lyric;
            this.tlyric = tlyric;
            this.rlyric = rlyric;
            this.lxlyric = lxlyric;
        }
    }

    // ════════════════════════════ 生命周期 ════════════════════════════

    /** Restore the selected source without waiting for the network. */
    public static void init() {
        startBundledRefresh();
        if (isEnabled()) ensureStarted();
    }

    /** 面板展示用：内置链接后台刷新还没结束。 */
    public static boolean isBundledLoading() {
        return bundledLoading;
    }

    private static void startBundledRefresh() {
        final boolean firstUse;
        synchronized (LOCK) {
            if (bundledRefreshStarted) return;
            firstUse = !ConfigPaths.LX_SOURCES.isFile();
            bundledRefreshStarted = true;
            bundledLoading = true;
        }
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                String activeBefore = LxSourceStore.getActiveId();
                boolean changed = false;
                Set<String> changedIds = new HashSet<>();
                try {
                    for (LxBundledSources.Source source : LxBundledSources.all()) {
                        if (!LxSourceStore.shouldProvisionBundled(source.id)) continue;
                        String downloaded = downloadBundled(source);
                        if (downloaded == null) continue;
                        try {
                            LxSourceStore.BundledUpdate update = LxSourceStore.upsertBundledSource(
                                    source.id, downloaded, firstUse);
                            if (update != null && ConfigPaths.LX_SOURCES.isFile()) {
                                try {
                                    java.nio.file.Files.writeString(ConfigPaths.LX_SOURCES.toPath().resolveSibling(".refresh-" + source.id),
                                            "1", java.nio.file.LinkOption.NOFOLLOW_LINKS, java.nio.file.StandardOpenOption.CREATE,
                                            java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
                                } catch (IOException ignored) { /* Next launch refreshes normally. */ }
                            }
                            if (update != null && update.changed) {
                                changed = true;
                                changedIds.add(source.id);
                                revision++;
                                if (firstUse && source.id.equals(LxSourceStore.getActiveId())) ensureStarted();
                            }
                        } catch (Throwable broken) {
                            System.err.println("[LX] 内置音源「" + source.displayName
                                    + "」内容无效：" + describe(broken));
                        }
                    }
                    String activeAfter = LxSourceStore.getActiveId();
                    if (!firstUse && runtime != null && changed && (!activeBefore.equals(activeAfter)
                            || changedIds.contains(activeAfter))) {
                        reload();
                    }
                } finally {
                    bundledLoading = false;
                }
            }
        }, "MuoniumPlayer-LxBundledSources");
        worker.setDaemon(true);
        worker.start();
    }

    /** 切换启用的脚本；传空字符串表示关闭。 */
    public static void select(String scriptId) {
        LxSourceStore.setActiveId(scriptId == null ? "" : scriptId);
        reload();
    }

    /** 停掉当前运行时并按存档重新起一个。 */
    public static void reload() {
        com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.invalidateAccess();
        synchronized (LOCK) {
            LxRuntime previous = runtime;
            runtime = null;
            if (previous != null) previous.shutdown();
        }
        ensureStarted();
    }

    private static void ensureStarted() {
        synchronized (LOCK) {
            if (runtime != null) return;
            LxSourceStore.Entry entry = LxSourceStore.getActive();
            if (entry == null) return;
            String source = entry.getSource();
            if (source.isEmpty()) {
                System.err.println("[LX] 启用的脚本正文读不出来，已忽略：" + entry.id);
                return;
            }
            // 转译器（Closure，启用脚本时按需下载的 13.7MB jar）没就绪就不起 runtime：
            // LX 自定义源全靠它把新语法脚本降成 ES5，硬起只会让脚本死在语法错误上、
            // 玩家看到的是「升级后 LX 源放不了了」。这里等它：下载通常几十秒内完成，
            // 就绪后自动把 runtime 拉起来，用户不用手动点重新加载。
            if (ClosureCompilerDownload.backend() == null) {
                ClosureCompilerDownload.ensureDownload();
                scheduleTranspilerWait();
                return;
            }
            runtime = LxRuntime.start(entry.id, entry.info, source, LxSourceStore.isExtraActionsEnabled());
        }
    }

    /**
     * 转译器就绪前的等待钩子：后台线程轮询（500ms 一次，上限 10 分钟——下载器自己有
     * 尝试预算与冷却，10 分钟足够它走完全部重试），就绪即重载。期间
     * {@link #isLoading()} 恒为 false、{@code ready()} 返回 null，取流安静地走内置链路，
     * 状态行显示「转译器下载中 x%」——是「暂缓」而不是「坏了」。
     * 等待期间用户手动关掉脚本（{@link #reload()} 走到这里 entry == null / 转译器就绪）
     * 由重启检查拦住，不会起出一个已无人要的 runtime。
     */
    private static volatile boolean transpilerWaiting;
    private static volatile boolean transpilerWaitScheduled;

    private static void scheduleTranspilerWait() {
        synchronized (LOCK) {
            if (transpilerWaitScheduled) return;
            transpilerWaitScheduled = true;
            transpilerWaiting = true;
        }
        Thread waiter = new Thread(() -> {
            try {
                long deadline = System.currentTimeMillis() + 10 * 60_000L;
                while (System.currentTimeMillis() < deadline) {
                    if (!isEnabled()) return; // 用户把脚本关了：别再起
                    if (ClosureCompilerDownload.backend() != null) {
                        System.out.println("[LX] 转译器就绪，自动加载启用的脚本");
                        reload();
                        return;
                    }
                    Thread.sleep(500L);
                }
                System.out.println("[LX] 等转译器超过 10 分钟仍未就绪，本次会话放弃自动加载"
                        + "（转译器就位后手动「重新加载」即可）");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                transpilerWaiting = false;
                transpilerWaitScheduled = false;
            }
        }, "MuoniumPlayer-LxTranspilerWait");
        waiter.setDaemon(true);
        waiter.start();
    }

    /** 转译器就绪前脚本被暂缓：给状态行与下载触发点看的（避免误报「加载失败」）。 */
    public static boolean isWaitingForTranspiler() {
        return transpilerWaiting;
    }

    public static LxRuntime getRuntime() {
        return runtime;
    }

    public static boolean isEnabled() {
        return !LxSourceStore.getActiveId().isEmpty();
    }

    /**
     * 脚本还在「正在起」的路上：启用了、运行时已经拉起来、且仍处于 {@link LxRuntime.State#LOADING}。
     *
     * <p>给预备（automix）与换源链路用来判断「现在做换源判定是不是太早」。脚本没就绪时候选表里
     * 靠脚本解 VIP 的那几格必然解不出来，整条流水线跑一遍等于把这一首<b>唯一一次</b>自动换源机会
     * （{@code CrossSourceSwitcher.AUTO_ATTEMPTED}）烧在「脚本还没起完」上，等真能解的时候反而不再换了。
     * 没启用脚本时恒为 false —— 那种情况下根本不该为 LX 等待。</p>
     */
    public static boolean isLoading() {
        if (!isEnabled()) return false;
        ensureStarted();
        if (isWaitingForTranspiler()) return true;
        LxRuntime current = runtime;
        return current != null && current.getState() == LxRuntime.State.LOADING;
    }

    /**
     * 在<b>调用线程</b>上有界等待脚本就绪。只给允许阻塞的后台线程用（预备、换源流水线），
     * 主线程与点击链路一律走 {@code ready()} 里那 8 秒的弃权预算。
     *
     * <p>和 {@code ready()} 的区别只有等待时长：那条链的一头可能是游戏主线程，只敢等
     * {@link #WAIT_READY_MS}；而脚本自己发 {@code inited} 的上限是
     * {@link LxRuntime#INIT_TIMEOUT_MS} —— 像野花这类要先跑一次「检查更新」的源能到十几秒，
     * 8 秒经常刚好差一点。预备期这一等不到，{@code Music.getPlayUrl()} 就会安静地降到内置链路，
     * 而 automix 的交接点不会重新解析，这一首就此按非 LX 的结果定死。</p>
     *
     * @return true 表示脚本已就绪；false 表示没启用、没有可用脚本、已失败或超时
     */
    public static boolean awaitReady(long timeoutMs) {
        if (!isEnabled()) return false;
        ensureStarted();
        if (isWaitingForTranspiler()) return false;
        LxRuntime current = runtime;
        if (current == null) return false;
        if (current.getState() == LxRuntime.State.READY) return true;
        if (current.getState() != LxRuntime.State.LOADING) return false;
        return current.awaitReady(Math.max(0L, timeoutMs));
    }

    /**
     * 本机脚本真正能取流的 LX 源键：运行时已 READY、该源在 {@code inited} 里声明过、且声明了
     * {@code musicUrl} 动作。返回的是不可变列表，按 key 排序以便上报值稳定。
     *
     * <p>给「一起听」房间上报本机能替谁解歌用（需求：不盲猜）。所以这里<b>不</b>顺手
     * {@code ensureStarted()}，也不按映射放行：还没起来、起失败、只声明了歌词/封面的脚本，
     * 报出去的都是答不上的承诺。宁可报空表，让服务端去问别人。</p>
     */
    public static List<String> musicUrlCapableKeys() {
        LxRuntime current = runtime;
        if (!isEnabled() || current == null || current.getState() != LxRuntime.State.READY) {
            return Collections.emptyList();
        }
        List<String> keys = new ArrayList<>();
        for (LxRuntime.SourceDecl decl : current.getSources().values()) {
            if (decl != null && decl.supports("musicUrl")) keys.add(decl.key);
        }
        Collections.sort(keys);
        return Collections.unmodifiableList(keys);
    }

    /** 面板上的一行状态。 */
    public static String statusLabel() {
        if (!isEnabled()) return "";
        if (isWaitingForTranspiler()) {
            String suffix = ClosureCompilerDownload.headlineSuffix();
            return "脚本转译器准备中" + (suffix == null ? "…" : " · " + suffix.replace("转译器", ""));
        }
        LxRuntime current = runtime;
        if (current == null) return "未加载";
        switch (current.getState()) {
            case READY:
                return "已就绪 · " + String.join("/", current.getSources().keySet());
            case LOADING:
                return "正在加载脚本…";
            case FAILED:
                return "加载失败：" + current.getError();
            default:
                return "已停止";
        }
    }

    /**
     * MuoniumPlayer 的平台 → LX 的源 key。
     *
     * @param platform    {@code MusicPlatform} 的枚举名
     * @param gdPlatform  平台为 GD 时的聚合子平台（netease/kuwo/tencent/...），其余情况传空
     * @return null 表示这个平台在 LX 里没有对应的源，自定义源管不了它
     */
    public static String sourceKeyFor(String platform, String gdPlatform) {
        String name = platform == null ? "" : platform.trim().toUpperCase(Locale.ROOT);
        switch (name) {
            case "NETEASE":
                return "wy";
            case "QQ":
                return "tx";
            case "KUGOU":
                return "kg";
            case "KUWO":
                return "kw";
            case "MIGU":
                return "mg";
            case "GD":
                String key = gdPlatform == null ? "" : gdPlatform.trim().toLowerCase(Locale.ROOT);
                if ("netease".equals(key)) return "wy";
                if ("kuwo".equals(key)) return "kw";
                if ("tencent".equals(key)) return "tx";
                if ("kugou".equals(key)) return "kg";
                if ("migu".equals(key)) return "mg";
                // joox / bilibili / tidal / spotify 这些 LX 没有对应的源。
                return null;
            default:
                return null;
        }
    }

    // ════════════════════════════ 解析 ════════════════════════════

    /** @return null 表示这一首不该由自定义源出面（调用方继续走内置链路） */
    public static Resolved resolveMusicUrl(LxTrack track, String muQuality) {
        LxRuntime current = ready(track, "musicUrl");
        if (current == null) return null;
        LxRuntime.SourceDecl decl = current.getSources().get(track.getSource());
        String quality = LxQuality.pick(LxQuality.fromMuQuality(muQuality), decl.qualitys);
        if (quality == null) return null;
        String info = "{\"type\":\"" + quality + "\",\"musicInfo\":" + track.toMusicInfoJson() + "}";
        try {
            JsonObject payload = JsonParser.parseString(
                    current.request(track.getSource(), "musicUrl", info)).getAsJsonObject();
            String url = payload.has("url") ? payload.get("url").getAsString() : "";
            if (url.isEmpty()) return null;
            return new Resolved(url, LxQuality.formatFor(url, quality), quality,
                    current.getInfo().getName().isEmpty() ? "自定义源" : current.getInfo().getName());
        } catch (LxSourceException failure) {
            System.err.println("[LX] musicUrl 失败（" + track.getSource() + "/" + quality + "）："
                    + failure.getMessage());
            return null;
        } catch (Throwable broken) {
            System.err.println("[LX] musicUrl 返回值无法解析：" + broken);
            return null;
        }
    }

    public static Lyrics resolveLyric(LxTrack track) {
        LxRuntime current = ready(track, "lyric");
        if (current == null) return null;
        try {
            JsonObject payload = JsonParser.parseString(current.request(track.getSource(), "lyric",
                    "{\"musicInfo\":" + track.toMusicInfoJson() + "}")).getAsJsonObject();
            return new Lyrics(optional(payload, "lyric"), optional(payload, "tlyric"),
                    optional(payload, "rlyric"), optional(payload, "lxlyric"));
        } catch (LxSourceException failure) {
            System.err.println("[LX] lyric 失败：" + failure.getMessage());
            return null;
        } catch (Throwable broken) {
            return null;
        }
    }

    public static String resolvePic(LxTrack track) {
        LxRuntime current = ready(track, "pic");
        if (current == null) return null;
        try {
            JsonObject payload = JsonParser.parseString(current.request(track.getSource(), "pic",
                    "{\"musicInfo\":" + track.toMusicInfoJson() + "}")).getAsJsonObject();
            String url = optional(payload, "url");
            return url == null || url.isEmpty() ? null : url;
        } catch (LxSourceException failure) {
            System.err.println("[LX] pic 失败：" + failure.getMessage());
            return null;
        } catch (Throwable broken) {
            return null;
        }
    }

    /** 一条搜索命中。字段名跟着内置 musicSdk 的结果走，方便脚本作者照抄自家 musicSearch.js。 */
    public static final class SearchHit {
        public final String name;
        public final String singer;
        public final String source;
        public final String songmid;
        public final String albumId;
        public final String albumName;
        /** "mm:ss"，可能为空。 */
        public final String interval;
        public final String img;
        public final String hash;
        public final String strMediaMid;
        public final String copyrightId;

        SearchHit(JsonObject item, String fallbackSource) {
            this.name = text(item, "name");
            this.singer = text(item, "singer");
            String source = text(item, "source");
            // 脚本在结果里写错源 key 时以宿主问它的那个为准，否则反向映射会找错平台。
            this.source = source.isEmpty() ? fallbackSource : source;
            this.songmid = text(item, "songmid");
            this.albumId = text(item, "albumId");
            this.albumName = text(item, "albumName");
            this.interval = text(item, "interval");
            this.img = text(item, "img");
            this.hash = text(item, "hash");
            this.strMediaMid = text(item, "strMediaMid");
            this.copyrightId = text(item, "copyrightId");
        }

        /**
         * 从一条内置 musicSearch 形状的结果拼出命中。
         *
         * <p>宿主照抄上游 {@code musicSdk/kw|mg/musicSearch.js} 的内置搜索也用这个出口，
         * 让脚本搜到的与内置搜到的走同一条 {@code Music.fromLxSearchHit} 拼装路。</p>
         */
        public static SearchHit of(JsonObject item, String fallbackSource) {
            return new SearchHit(item, fallbackSource);
        }

        /** 有没有够拼出一条可播曲目的最低信息。 */
        public boolean isUsable() {
            return !name.isEmpty() && !primaryKey().isEmpty();
        }

        /** 传给脚本与曲目主键用：酷狗看 hash、QQ 看 strMediaMid、咪咕看 copyrightId。 */
        public String primaryKey() {
            if (!songmid.isEmpty()) return songmid;
            if (!hash.isEmpty()) return hash;
            if (!strMediaMid.isEmpty()) return strMediaMid;
            return copyrightId;
        }

        private static String text(JsonObject item, String key) {
            if (!item.has(key) || item.get(key).isJsonNull()) return "";
            JsonElement value = item.get(key);
            try {
                return value.getAsString().trim();
            } catch (Throwable notText) {
                return String.valueOf(value).trim();
            }
        }
    }

    /** 一次搜索的完整结果（含分页信息，页面上「加载更多」要用）。 */
    public static final class SearchResult {
        public final List<SearchHit> hits;
        public final int allPage;
        public final int total;
        public final String source;

        SearchResult(List<SearchHit> hits, int allPage, int total, String source) {
            this.hits = Collections.unmodifiableList(hits);
            this.allPage = allPage;
            this.total = total;
            this.source = source;
        }
    }

    private static final Gson GSON = new Gson();

    /**
     * 让脚本搜一次歌。
     *
     * <p><b>search 不是上游 userApi 的动作</b>：洛雪客户端的搜索走内置
     * {@code musicSdk/<源>/musicSearch.js}，自定义源只有 musicUrl / lyric / pic 三个动作。
     * 所以这条是宿主加的扩展，只在扩展开关打开、且脚本自己在 {@code inited} 里声明了
     * search 时才会真的去问；载荷与返回结构照抄内置 musicSearch，脚本作者不需要学新东西。</p>
     *
     * @return null 表示不该由脚本出面（没启用、没就绪、没声明、失败）；空列表表示它确实没搜到
     */
    public static SearchResult resolveSearch(String sourceKey, String keyword, int page, int limit) {
        if (!isExtraActionsEnabled()) return null;
        if (keyword == null || keyword.trim().isEmpty()) return null;
        LxRuntime current = ready(sourceKey, "search");
        if (current == null) return null;
        JsonObject query = new JsonObject();
        query.addProperty("keyword", keyword.trim());
        query.addProperty("page", Math.max(1, page));
        query.addProperty("limit", Math.max(1, Math.min(limit, 60)));
        try {
            JsonObject payload = JsonParser.parseString(
                    current.request(sourceKey, "search", GSON.toJson(query))).getAsJsonObject();
            JsonArray list = payload.has("list") ? payload.getAsJsonArray("list") : null;
            if (list == null) return null;
            List<SearchHit> hits = new ArrayList<>();
            for (JsonElement element : list) {
                if (!element.isJsonObject()) continue;
                SearchHit hit = new SearchHit(element.getAsJsonObject(), sourceKey);
                if (hit.isUsable()) hits.add(hit);
            }
            int allPage = payload.has("allPage") ? payload.get("allPage").getAsInt() : 1;
            int total = payload.has("total") ? payload.get("total").getAsInt() : hits.size();
            return new SearchResult(hits, Math.max(1, allPage), Math.max(0, total), sourceKey);
        } catch (LxSourceException failure) {
            System.err.println("[LX] search 失败（" + sourceKey + " / " + keyword + "）："
                    + failure.getMessage());
            return null;
        } catch (Throwable broken) {
            System.err.println("[LX] search 返回值无法解析：" + broken);
            return null;
        }
    }

    /**
     * LX 的源 key → MuoniumPlayer 的平台。{@link #sourceKeyFor} 的反向。
     *
     * <p>酷我（kw）与咪咕（mg）也是可反查的：宿主照上游 musicSdk 内置了它们的搜索，
     * 取流则完全交给自定义源 —— 这两个平台的曲目只在脚本声明了对应渠道时可播。</p>
     */
    public static String platformForSourceKey(String lxSource) {
        String key = lxSource == null ? "" : lxSource.trim().toLowerCase(Locale.ROOT);
        if ("wy".equals(key)) return "NETEASE";
        if ("tx".equals(key)) return "QQ";
        if ("kg".equals(key)) return "KUGOU";
        if ("kw".equals(key)) return "KUWO";
        if ("mg".equals(key)) return "MIGU";
        return null;
    }

    /**
     * 脚本流那枚徽标的写法：<b>lx / 渠道显示名</b>，例：{@code lx/酷我}。
     *
     * <p>渠道键（wy/tx/kg/kw/mg）是写给脚本看的词，玩家读不出「kw 是哪家」；徽标要说的是
     * 「这一首的声音从哪来」，所以渠道键在这里翻回平台显示名（kw→酷我、mg→咪咕、wy→网易云），
     * 再挂上 lx 前缀说明走的是自定义源。一份脚本通常同时声明五个渠道，只写 lx 读不出落点，
     * 而酷我 / 咪咕这类 LX-only 渠道<b>根本没有本家流</b>，这一位就是它的全部身份信息。</p>
     *
     * <p>两侧都缺时退空串（徽标整枚不显示也不误报）；渠道键翻不出平台（上游将来加了新源、
     * 宿主映射没跟上）时退渠道键本身，宁可露生词也不丢落点。纯字符串，不碰运行期状态，
     * 单测直接钉格式。</p>
     */
    public static String badgeLabel(String scriptLabel, String sourceKey) {
        String key = sourceKey == null ? "" : sourceKey.trim();
        if (key.isEmpty()) return "";
        String platform = platformForSourceKey(key);
        if (platform == null) return "lx/" + key;
        String name = MusicPlatform.valueOf(platform).getDisplayName();
        // 徽标求短：「酷我音乐」在行上念成「酷我」（与玩家口中的平台名一致）。
        String shortName = name.endsWith("音乐") ? name.substring(0, name.length() - 2) : name;
        return "lx/" + shortName;
    }

    /** 四道门：启用了、起来了、声明了这个源、声明了这个动作。 */
    private static LxRuntime ready(LxTrack track, String action) {
        if (track == null) return null;
        return ready(track.getSource(), action);
    }

    private static LxRuntime ready(String sourceKey, String action) {
        if (sourceKey == null || sourceKey.isEmpty()) return null;
        if (!isEnabled()) return null;
        ensureStarted();
        LxRuntime current = runtime;
        if (current == null) return null;
        if (current.getState() == LxRuntime.State.LOADING && !current.awaitReady(WAIT_READY_MS)) return null;
        if (current.getState() != LxRuntime.State.READY) return null;
        LxRuntime.SourceDecl decl = current.getSources().get(sourceKey);
        return decl != null && decl.supports(action) ? current : null;
    }

    // ════════════════════════════ 面板要用的状态与操作 ════════════════════════════

    /** 单个脚本的正文上限。官方参考源约 18 KB，打包过的第三方源也在几十 KB 量级。 */
    private static final int MAX_SCRIPT_BYTES = 2 * 1024 * 1024;

    /** 上一次操作的结果，显示在面板底部那一行。 */
    private static volatile String notice = "";
    private static volatile boolean noticeBad;
    private static volatile boolean busy;
    /**
     * 列表版本号，只在<b>行数变了</b>（导入 / 删除）时递增。
     *
     * <p>选中态、更新提示开关、运行状态全都是面板每帧读的供应器，不需要重建整页 —— 而重建整页
     * 会连带重置弹窗的入场动画，于是每点一下都要看它重新淡入一遍。</p>
     */
    private static volatile int revision;

    public static String getNotice() {
        return notice;
    }

    public static boolean isNoticeBad() {
        return noticeBad;
    }

    /** 正在下载或读文件。面板据此把按钮换成等待态。 */
    public static boolean isBusy() {
        return busy;
    }

    public static int getRevision() {
        return revision;
    }

    /**
     * 打开系统文件选择框挑一个 .js 脚本。
     *
     * <p>反射调 LWJGL 的 tinyfd，理由与 {@code UiFontLibrary#browseForFile()} 相同：它随
     * Minecraft 一起分发，但版本之间未必都在编译期可见，而这个功能不该成为跨版本编译的
     * 风险点。拿不到就提示改用剪贴板那条路。</p>
     *
     * <p>单开一个线程：原生对话框是模态的，在渲染线程上弹会把整个游戏冻在那一帧。</p>
     */
    public static void browseForFile() {
        if (busy) return;
        busy = true;
        notice = "已打开系统文件选择框，请挑一个 .js 脚本";
        noticeBad = false;
        Thread picker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String picked = nativeOpenDialog();
                    if (picked != null && !picked.trim().isEmpty()) {
                        importFile(new File(picked.trim()));
                    } else if (!noticeBad) {
                        notice = "没有选择脚本文件";
                    }
                } finally {
                    busy = false;
                }
            }
        }, "MuoniumPlayer-LxSourcePicker");
        picker.setDaemon(true);
        picker.start();
    }

    private static String nativeOpenDialog() {
        try {
            Class<?> dialogs = Class.forName("org.lwjgl.util.tinyfd.TinyFileDialogs");
            Class<?> pointerBuffer = Class.forName("org.lwjgl.PointerBuffer");
            java.lang.reflect.Method open = dialogs.getMethod("tinyfd_openFileDialog",
                    CharSequence.class, CharSequence.class, pointerBuffer,
                    CharSequence.class, boolean.class);
            Object result = open.invoke(null, "选择 LX Music 自定义源脚本", "", null, null, Boolean.FALSE);
            return result == null ? null : result.toString();
        } catch (Throwable unavailable) {
            fail("这个版本打不开系统文件选择框，请复制脚本正文或链接后用「从剪贴板导入」");
            return null;
        }
    }

    /** 同步导入一个本地文件。已经在后台线程上时才该直接调它。 */
    public static void importFile(File file) {
        if (file == null || !file.isFile()) {
            fail("找不到这个文件");
            return;
        }
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            if (bytes.length > MAX_SCRIPT_BYTES) {
                fail("这个文件有 " + (bytes.length / 1024) + " KB，不像是自定义源脚本");
                return;
            }
            adopt(new String(bytes, StandardCharsets.UTF_8), file.getName());
        } catch (Throwable broken) {
            fail("读文件失败：" + describe(broken));
        }
    }
    /**
     * 从一段文本导入：{@code http(s)} 链接就先下载，否则当成脚本正文。
     *
     * <p>合成一个入口而不是拆成两个按钮：用户复制过来的要么是一个 raw 链接、要么是整段脚本，
     * 让程序看一眼比让用户先选一次更省事。</p>
     */
    public static void importFromText(final String text) {
        final String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            fail("剪贴板是空的：先复制脚本正文，或它的下载链接");
            return;
        }
        if (busy) return;
        busy = true;
        final boolean remote = looksLikeUrl(trimmed);
        notice = remote ? "正在下载脚本…" : "正在导入脚本…";
        noticeBad = false;
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!remote) {
                        adopt(trimmed, "剪贴板");
                        return;
                    }
                    String downloaded = download(trimmed);
                    if (downloaded != null) adopt(downloaded, trimmed);
                } finally {
                    busy = false;
                }
            }
        }, "MuoniumPlayer-LxSourceImport");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * 判断一段文本是不是一个单行 {@code http(s)} 链接。
     *
     * <p>public 是给自定义源页的网址导入弹窗用的：弹窗在提交前用它做同一判据的前置校验，
     * 不然界面上说「这不是链接」而服务层悄悄收下，两边就会打架。</p>
     */
    public static boolean looksLikeUrl(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        // 带换行的一定是正文：脚本正文里也可能出现 http 开头的一行。
        return (lower.startsWith("http://") || lower.startsWith("https://")) && text.indexOf('\n') < 0;
    }

    /**
     * 从用户在网址输入栏里手输的链接导入：只接受 {@code http(s)} 链接。
     *
     * <p>与 {@link #importFromText} 分开是因为两者的容错方向相反：剪贴板里的内容「多半是用户想要的」，
     * 链接和正文都试着收下；输入栏里敲出来的东西写错了就该直说——把一段误粘进网址栏的脚本正文再
     * 当成正文收下，只会让「我到底导入了什么」变得更糊涂。</p>
     */
    public static void importFromUrl(final String url) {
        final String trimmed = url == null ? "" : url.trim();
        if (trimmed.isEmpty()) {
            fail("先在输入栏里填一个脚本的下载链接");
            return;
        }
        if (!looksLikeUrl(trimmed)) {
            fail("这不像一个链接：要以 http:// 或 https:// 开头");
            return;
        }
        if (busy) return;
        busy = true;
        notice = "正在下载脚本…";
        noticeBad = false;
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String downloaded = download(trimmed);
                    if (downloaded != null) adopt(downloaded, trimmed);
                } finally {
                    busy = false;
                }
            }
        }, "MuoniumPlayer-LxSourceUrlImport");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * 下载脚本正文。
     *
     * <p>刻意<b>跟随</b>重定向，与 {@link LxHttp} 相反：那边不跟随是协议要求（脚本靠读 302 的
     * location 取直链），而这里下载的是一个文件，raw.githubusercontent 之类的镜像几乎都要跳一次。</p>
     */
    private static String download(String url) {
        try {
            return downloadText(url);
        } catch (Throwable broken) {
            fail("下载失败：" + describe(broken));
            return null;
        }
    }

    private static String downloadBundled(LxBundledSources.Source source) {
        try {
            java.nio.file.Path stamp = ConfigPaths.LX_SOURCES.toPath().resolveSibling(".refresh-" + source.id);
            long age = System.currentTimeMillis() - stamp.toFile().lastModified();
            if (age >= 0 && age < 6 * 3600_000L && LxSourceStore.find(source.id) != null) return null;
            return downloadText(source.url);
        } catch (Throwable broken) {
            System.err.println("[LX] 内置音源「" + source.displayName + "」下载失败："
                    + describe(broken));
            return null;
        }
    }

    private static String downloadText(String url) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(20_000);
            connection.setRequestProperty("User-Agent", "MuoniumPlayer/LxSource");
            int status = connection.getResponseCode();
            if (status / 100 != 2) {
                throw new IOException("服务器返回 " + status);
            }
            InputStream stream = connection.getInputStream();
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = stream.read(chunk)) > 0) {
                    out.write(chunk, 0, read);
                    if (out.size() > MAX_SCRIPT_BYTES) {
                        throw new IOException("内容超过 " + (MAX_SCRIPT_BYTES / 1024 / 1024)
                                + " MB，不像是脚本");
                    }
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } finally {
                stream.close();
            }
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
    /** 导入成功就立刻启用：刚导进来的那一个，十有八九就是想马上用的那一个。 */
    private static void adopt(String source, String origin) {
        try {
            LxSourceStore.Entry entry = LxSourceStore.importScript(source);
            select(entry.id);
            revision++;
            notice = "已导入并启用「" + displayName(entry) + "」";
            noticeBad = false;
        } catch (IllegalArgumentException rejected) {
            fail(rejected.getMessage());
        } catch (Throwable broken) {
            fail("导入失败（" + origin + "）：" + describe(broken));
        }
    }

    /** 点一行：已经在用的就关掉，否则换成它。 */
    public static void toggle(String scriptId) {
        if (scriptId == null || scriptId.isEmpty()) return;
        boolean turnOff = scriptId.equals(LxSourceStore.getActiveId());
        LxSourceStore.Entry entry = LxSourceStore.find(scriptId);
        select(turnOff ? "" : scriptId);
        notice = turnOff
                ? "已关闭自定义源，回到内置解析链路"
                : "已启用「" + (entry == null ? scriptId : displayName(entry)) + "」，正在加载…";
        noticeBad = false;
    }

    public static void removeScript(String scriptId) {
        LxSourceStore.Entry entry = LxSourceStore.find(scriptId);
        if (entry == null) return;
        boolean wasActive = scriptId.equals(LxSourceStore.getActiveId());
        LxSourceStore.remove(scriptId);
        // 删掉的正是在用的那一个：必须顺手把运行时停掉，否则它还在后台替这一首取流。
        if (wasActive) reload();
        revision++;
        notice = "已删除「" + displayName(entry) + "」";
        noticeBad = false;
    }

    /** 手动重开运行时。脚本作者刚发了新版、或者上次加载碰上网络抖动时用。 */
    public static void reloadActive() {
        if (!isEnabled()) {
            fail("还没有启用任何自定义源");
            return;
        }
        reload();
        notice = "正在重新加载脚本…";
        noticeBad = false;
    }

    public static boolean isActive(String scriptId) {
        return scriptId != null && scriptId.equals(LxSourceStore.getActiveId());
    }

    /** 启用中的脚本是否允许弹作者的更新提示。 */
    public static boolean isUpdateAlertAllowed() {
        LxSourceStore.Entry entry = LxSourceStore.getActive();
        return entry != null && entry.allowUpdateAlert;
    }

    public static void flipUpdateAlert() {
        LxSourceStore.Entry entry = LxSourceStore.getActive();
        if (entry == null) return;
        LxSourceStore.setAllowUpdateAlert(entry.id, !entry.allowUpdateAlert);
    }

    /**
     * 宿主扩展：要不要放开上游白名单之外的三个动作 {@code lyric} / {@code pic} / {@code search}。
     *
     * <p>默认关，此时动作白名单与上游 preload 一字不差。而上游只给 {@code local} 前两个动作，
     * {@code local} 指的是洛雪的本机文件，本播放器的曲目全来自远端平台，照抄等于
     * {@link #resolveLyric} / {@link #resolvePic} 永远等不到调用；{@code search} 更是上游
     * 没有的动作（那边的搜索走内置 musicSdk），只能宿主自己加。</p>
     *
     * <p>打开后也只是「宿主肯问」：仍然与脚本在 {@code inited} 里自己声明的动作取交集，
     * 没声明的一个都不会被问到。</p>
     */
    public static boolean isExtraActionsEnabled() {
        return LxSourceStore.isExtraActionsEnabled();
    }

    /**
     * 改这个开关必须重开运行时：动作白名单是脚本 {@code inited} 时过滤一次就定下来的，
     * 正在跑的那一份不会自己变。
     */
    public static void setExtraActions(boolean enabled) {
        if (LxSourceStore.isExtraActionsEnabled() == enabled) return;
        LxSourceStore.setExtraActions(enabled);
        notice = enabled
                ? "已允许脚本提供搜索 / 歌词 / 封面，正在重新加载…"
                : "已恢复上游白名单（脚本只接管取流），正在重新加载…";
        noticeBad = false;
        if (isEnabled()) reload();
    }

    /**
     * 把脚本主动发来的更新提示搬到状态行上。由面板每帧调一次。
     *
     * <p>只在面板打开时取，是因为这个提示唯一的去处就是那一行字：上游是弹一个模态窗，
     * 而游戏里在任何时刻弹窗都可能正好盖住玩家在做的事。</p>
     */
    public static void pollUpdateAlert() {
        LxRuntime current = runtime;
        if (current == null) return;
        LxRuntime.UpdateAlert alert = current.consumeUpdateAlert();
        if (alert == null || !isUpdateAlertAllowed()) return;
        notice = "脚本提示更新：" + (alert.log.isEmpty() ? "作者发布了新版本" : alert.log)
                + (alert.updateUrl.isEmpty() ? "" : "（" + alert.updateUrl + "）");
        noticeBad = false;
    }

    /** 脚本 console 的最近几行。脚本自己报错时，这是唯一能给用户看的线索。 */
    public static List<String> getLogs() {
        LxRuntime current = runtime;
        return current == null ? Collections.<String>emptyList() : current.getLogs();
    }

    private static String displayName(LxSourceStore.Entry entry) {
        String name = entry.info.getName();
        return name.isEmpty() ? entry.id : name;
    }

    private static void fail(String message) {
        notice = message == null || message.isEmpty() ? "操作失败" : message;
        noticeBad = true;
    }

    private static String describe(Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.trim().isEmpty()
                ? failure.getClass().getSimpleName() : message.trim();
    }

    private static String optional(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : null;
    }
}

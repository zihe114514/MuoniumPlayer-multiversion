package com.muoniumplayer.core.ncm.music.switching;

import com.muoniumplayer.core.ncm.kugou.KuGouDevice;
import com.muoniumplayer.core.ncm.lxsource.LxRuntime;
import com.muoniumplayer.core.ncm.lxsource.LxSourceService;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.kugou.KuGouListenTogetherService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.netease.NeteaseListenTogetherService;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.music.Quality;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.utils.Tuple;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.party.MpPartyClient;

import java.util.ArrayList;
import java.util.Collections;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * 跨平台换源：一首歌在自己的链路上彻底取不到流之后，拿曲名 / 艺人去别的平台重新匹配
 * 一条<b>真正的</b>曲目替换播放。
 *
 * <h3>它按谁的流程做的</h3>
 * 包括它的每一个关键设计：</p>
 * <ol>
 *   <li><b>两段式漏斗</b>：先并行搜索 + 便宜打分，最后才对少量头部候选做昂贵的取流验证；</li>
 *   <li><b>打分</b>：曲名归一化（小写 + 只留字母数字汉字）后按 Levenshtein 相似度，
 *       权重 0.7，艺人 0.3；艺人缺失时只按曲名；</li>
 *   <li><b>时长门槛</b>：差 ≤10 秒或 ≤原时长 15% 才收 —— 这是防「同名翻唱 / 现场版」的主闸门，
 *       比解灰链的 ±5 秒宽松一档，因为这里搜的是正版跨平台，版本差更常见；</li>
 *   <li><b>高置信提前返回</b>：任何源的搜索先完成且头部候选是「相似度 ≥0.98、时长差 ≤3 秒、
 *       验证可播」，立即收工，不等慢源；</li>
 *   <li><b>并行验证、按排名录取</b>：搜索结果到达后即可开始取流，最多验证 12 首、同时验证 6 首，
 *       但录取顺序仍是排名顺序，避免「次优的先返回就用了次优」。</li>
 * </ol>
 *
 * <h3>与解灰（{@link NeteaseGreyUnblocker}）的分工</h3>
 * <p>解灰保住的是「这条网易云曲目的身份」，换的是取流地址；换源换的是曲目本身 —— 换过去之后
 * 封面、歌词、收藏、最近播放全部按新平台的真曲目走。所以自动触发点排在解灰<b>之后</b>。</p>
 *
 * <p>徽标说的是<b>落点</b>，两种前缀分开：跨平台换源换来的曲目 → 「已换源 · 网易云」或
 * 「已换源 · lx/酷我」；本平台自己解出来的第三方流（解灰 / 脚本）→ 「解灰 · lx/网易云」。
 * 徽标内容由 {@link #destinationBadge} 定、由 {@link #propagateUnblockLabel} 在录取点写好，
 * 行对象与替身对象各一份 —— 界面上「换到了哪家」必须一眼读得出，否则换源成功与换源失败
 * 在歌曲行上是同一个样子。</p>
 *
 * <h3>触发半径：所有源，四种失败</h3>
 * <p>这里不区分歌来自哪个平台，自动换源在四种「放不出来」之后兜底：
 * ① {@code Music.getPlayUrl()} 整条链路返回 null（B 站 / 汽水 / GD / 酷狗 / QQ / YouTube /
 * LX 自定义源各自失败，或网易云的官方链路 + 解灰全扑空）；② 直链拿到了但下载 / 字节校验 /
 * 解码失败（CDN 链接过期、上游交付非音频载荷），且平台内兜底（网易云标准 MP3、GD 跨源）
 * 也用完；③ 流能解出、能出声，但解码器报出的真实时长远短于曲目声明 —— 非会员拿到的
 * 30/60 秒试听片段就是这个形状，与其放半首不如去别的平台找完整的；④ 同一个试听形状出现在
 * automix 的<b>预备</b>阶段 —— 「下一曲」在 {@code armTrack} 里就被解码并预载，根本走不到
 * playSong，前三条触发谁也看不见它，于是预备线程对解码器真实时长做同一判定，是试听就丢掉
 * 这张牌、就地换掉队列里那一格并 bump {@code queueRevision} 让旧 deck 作废。
 * ①②③ 都在 {@code PlayThread.playSong} 上，④ 在 BackgroundWork 预备线程上，
 * 成功后限时复用匹配，账号或音源设置变化时撤销旧结论。</p>
 *
 * <h3>护栏</h3>
 * <ul>
 *   <li>候选平台固定为 网易云 / QQ / 酷狗 / 酷我 / 咪咕 / GD / B 站 / 汽水，当前平台自动
 *       排除。YouTube 刻意不进候选：依赖代理，换过去大概率还是死的，白费一次搜索额度。
 *       汽水排在最末：上游对完整版有风控门，很多账号即使有会员也取不到完整流。</li>
 *   <li><b>自定义源渠道内互备</b>：一份 LX 脚本往往同时声明 kw/wy/mg/tx/kg 多个渠道，
 *       上游 lx-music-desktop 里这些渠道天然互为备份（一个渠道取流死了就换同脚本的别的
 *       渠道重搜）。这里对齐这个行为：酷我与咪咕作为候选进表，但它们<b>只有脚本声明了对应
 *       渠道才可播</b>（{@link #lxCovers}），宿主只内置了两家照抄上游 musicSdk 的搜索，
 *       没有本家取流链路 —— 脚本没启用或没声明 kw/mg 时它们根本进不了候选表。</li>
 *   <li><b>要会员的平台没会员就不试</b>（{@link #hasVipAccess}）：非会员在那些平台多半只有
 *       试听流，搜回来也验证不出完整曲目。网易云查 profile.vipType、酷狗查曲库权益、
 *       汽水查会员标记（都是登录时落好的状态，不碰网络），QQ 上游没有可查的会员字段、
 *       以登录为门槛；GD 音乐台与 B 站不卖会员，不受这条限制。<b>但只要 LX 自定义源启用
 *       且声明能吃下该平台（{@link #lxCovers}），没有本家会员也放行</b> —— 换过去的候选
 *       取流时脚本优先，等于借脚本的免费通道拿完整版。</li>
 *   <li>搜索响应没有时长的源（GD），或任何时长信息缺失的配对，相似度门槛抬到 0.85 才收 ——
 *       没有时长闸门兜底时宁可错杀。</li>
 *   <li>GD 有额度与健康度门（同解灰）：额度不足或处于冷却就整个跳过，不挤兑共享池。</li>
 *   <li>自动匹配成功后只记 10 分钟候选元数据。无结果冷却 30 秒，超时或过载冷却 3 秒，
 *       取消不记失败。账号权限、换源配置变化时清除历史结论。</li>
 *   <li>一起听（官方房间）与 party 房间内不做<b>自动</b>换源：房间按曲目本体同步，
 *       本地悄悄换一首会让整房脱队。</li>
 *   <li>每个源的搜索有 6 秒硬超时，整条流水线有墙钟上限；全部网络都发生在
 *       Play Thread 或本类自己的守护线程池上，绝不碰渲染线程。</li>
 * </ul>
 */
public final class CrossSourceSwitcher {

    /** 候选平台，按优先级排序；当前平台在收集时被剔除。 */
    private static final MusicPlatform[] CANDIDATE_ORDER = {
            MusicPlatform.NETEASE,
            MusicPlatform.QQ,
            MusicPlatform.KUGOU,
            // 酷我 / 咪咕是「自定义源渠道」：只有脚本声明了 kw / mg 才能进候选
            // （hasVipAccess 对它们没有本家会员可查，唯一放行路是 lxCovers）。
            // 上游 lx 的一个自定义源里各渠道互为备份，kg 死了换 kw/mg 正是它的原生玩法。
            MusicPlatform.KUWO,
            MusicPlatform.MIGU,
            // 质量垫底的聚合 / 免费池：主流平台（含 LX 覆盖的渠道）全部落空才轮到。
            MusicPlatform.GD,
            MusicPlatform.BILIBILI,
            // 最末：汽水上游对完整版有风控门，很多账号即使有会员也取不到完整流。
            // LX 自定义源不是一行候选而是一个通道（见 lxCovers），
            // 它覆盖的网易云 / QQ / 酷狗 / 酷我 / 咪咕天然坐在各自平台的位次上，
            // 优先级高于 B 站 —— 主流平台全空时才轮到 B 站 / GD 这两家。
            MusicPlatform.QISHUI,
            // LOCAL 绝不进候选表（与 Spotify/Apple 同理）：本地文件没有「流」可以被别的平台
            // 换走；反过来在线行也永远不该被「换」成本地文件——替身的身份会跟着队列落盘
            // （播放恢复/一起听），一个指向用户磁盘路径的替身在别的机器上必然是死行。
    };

    static final int MAX_CANDIDATES_PER_SOURCE = 8;
    static final long SOURCE_SEARCH_TIMEOUT_MILLIS = 6_000L;
    static final double HIGH_CONFIDENCE_SCORE = 0.98;
    /** 高置信提前返回还要求时长差 ≤3 秒。 */
    static final long HIGH_CONFIDENCE_DURATION_DELTA_MILLIS = 3_000L;
    static final int VALIDATION_LIMIT = 12;
    static final int VALIDATION_PARALLELISM = 6;
    /** 「试听片段」判定的最低声明时长：短过这条线的曲目本来就可能就这么长，不能起疑。 */
    static final long TRIAL_CHECK_MIN_DECLARED_MILLIS = 90_000L;
    /** 解码出的真实时长不足声明时长这个比例才可疑（70%）。 */
    static final double TRIAL_CHECK_MAX_RATIO = 0.7;
    /** 且绝对缺口不少于这个值（30 秒）；元数据的小误差绝不能触发换源。 */
    static final long TRIAL_CHECK_MIN_GAP_MILLIS = 30_000L;

    private static final long MATCH_MILLIS = 10L * 60L * 1000L;
    private static final long NEGATIVE_CACHE_MILLIS = 30_000L;
    private static final long TRANSIENT_MILLIS = 3_000L;
    private static final int GUARD_SET_LIMIT = 512;
    private static final long CHECK_MILLIS = 6_000L;
    private static final long PIPELINE_DEADLINE_MILLIS = 12_000L;
    private static final Object CACHE_LOCK = new Object();
    private static volatile long accessRevision;
    private static final Map<String, Long> NEGATIVE_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Long> AUTO_ATTEMPTED = new ConcurrentHashMap<>();
    private static final Map<String, Music> KNOWN_REPLACEMENTS =
            new ConcurrentHashMap<String, Music>();
    private static final Set<String> IN_FLIGHT =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private static final AtomicInteger THREADS = new AtomicInteger();
    private static ExecutorService pool(String role, int limit) {
        return new ThreadPoolExecutor(0, limit, 30L, TimeUnit.SECONDS, new SynchronousQueue<>(), body -> {
            Thread thread = new Thread(body, "CrossSourceSwitcher-" + role + "-" + THREADS.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    private record Lookup(String key, Quality quality, long revision, boolean room) {}
    private static final ExecutorService SEARCHES = pool("search", 24);
    private static final ExecutorService CHECKS = pool("check", 18);
    private static final SwitchRequests<Lookup, Match> REQUESTS = new SwitchRequests<>(pool("lookup", 4));

    /** Session changes invalidate metadata, never credentials or the file cache. */
    public static void invalidateAccess() {
        synchronized (CACHE_LOCK) {
            accessRevision++;
            NEGATIVE_CACHE.clear();
            AUTO_ATTEMPTED.clear();
            KNOWN_REPLACEMENTS.clear();
        }
    }

    public static long accessRevision() { return accessRevision; }

    public static List<MusicPlatform> switchPlatforms() {
        return List.of(CANDIDATE_ORDER);
    }

    public static MusicPlatform preferredPlatform() {
        String name = com.muoniumplayer.core.settings.HudConfig.preferredSwitchPlatform;
        for (MusicPlatform platform : CANDIDATE_ORDER) {
            if (platform.name().equals(name)) return platform;
        }
        return null;
    }

    public static void preferPlatform(MusicPlatform platform) {
        if (platform != null && !switchPlatforms().contains(platform)) return;
        if (preferredPlatform() == platform) return;
        com.muoniumplayer.core.settings.HudConfig.preferredSwitchPlatform = platform == null ? "" : platform.name();
        invalidateAccess();
    }

    private CrossSourceSwitcher() {
    }

    // ── 对外入口 ────────────────────────────────────────────────────────────

    /**
     * 一次换源的结果：新曲目本体 + 已验证可播的直链 + 匹配度。
     *
     * <p>{@code url} 为 null 表示来自成功账（{@link #knownReplacementFor}）——替身可信、
     * 直链已过期，调用方必须对替身重新 {@code getPlayUrl()} 取流，不能直接用 url。
     * 已知替身重取直链后返回新的结果，预备期只需要曲目本体。</p>
     */
    public static final class Match {
        public final Music music;
        public final Tuple<String, String> url;
        public final double score;
        public final String platformLabel;

        Match(Music music, Tuple<String, String> url, double score, String platformLabel) {
            this.music = music;
            this.url = url;
            this.score = score;
            this.platformLabel = platformLabel;
        }
    }

    /**
     * 换源录取后把<b>落点</b>写进徽标：替身与行对象两个都写。
     *
     * <p>播放队列是面板列表的浅拷贝（{@code new ArrayList<>(songs)}），已建好的行 widget 绑定的
     * 还是老对象；而第三方流的徽标（{@code Music.getUnblockedSourceLabel()}）在验证关
     * {@code resolveLxPlayUrl} 时只写进了替身。两个都写才两头都看得见：行 widget 那一侧靠回写，
     * 面板重建 / 全屏播放页那一侧读的是替身自己。</p>
     *
     * <p>文案由 {@link #destinationBadge} 定：脚本流是「lx / 渠道显示名」（例：{@code lx/酷我}），
     * 官方流是平台显示名（例：{@code 网易云}）。之所以必须自己算而不是「照抄替身那一跳留下的值」：
     * 官方链路根本不会写这个字段，换源换到某平台的官方完整流时它是空串，界面上就与
     * 「没换成」长得一模一样。无条件覆写：行对象自己那一跳留下的旧徽标同样要改掉，
     * 现在播的已经不是它了。</p>
     *
     * <p>同时把两个对象都标成「换源换来的」（{@code Music.markCrossSourceSwitched}），
     * 前缀由此从「解灰 · 」变成「已换源 · 」—— 换的是曲目本身，与「只换一条取流地址」不是一回事；
     * 并互持同一把换源配对钥匙（{@code Music#isCrossSourcePeerOf}），行 widget 的「正在播放」
     * 高亮与待播角标靠它跟上替身。二级换源沿用旧钥匙，同一格的钥匙一辈子不变。</p>
     */
    public static void propagateUnblockLabel(Music replaced, Music replacement) {
        if (replaced == null || replacement == null) return;
        String badge = destinationBadge(replacement);
        replacement.setUnblockedSourceLabel(badge);
        replaced.setUnblockedSourceLabel(badge);
        // 前缀要说的是「换了一首歌」而不是「换了一条取流地址」：这一位只有这里会置位。
        replacement.markCrossSourceSwitched();
        replaced.markCrossSourceSwitched();
        // 落点平台只记给替身：重播路径上脚本/解灰链路开头会清徽标、官方链路成功又不写，
        // getPlayUrl 的徽标恢复靠这一位自证「本次官方流确实来自录取时的落点」——
        // 原曲侧没有这份记录，重播它时绝不恢复旧落点（那会让徽标归因错平台）。
        replacement.setCrossSourceLandedPlatform(replacement.getSource());
        // 同一格两侧互持一把配对钥匙：行 widget（绑着 replaced）与替身在 stableKey 上
        // 已经对不上（平台与 id 都换了），高亮 / 待播角标靠这一位才跟得上声音。
        // 二级换源（试听救援会换到上一轮的替身）不再发新钥匙：replaced 已持钥时沿用
        // 那一把 —— 面板行 widget 绑的还是最初的原曲对象，换钥等于把最早那侧甩下线。
        String peerKey = replaced.getCrossSourcePeerKey();
        if (peerKey.isEmpty()) peerKey = replacement.getCrossSourcePeerKey();
        if (peerKey.isEmpty()) peerKey = java.util.UUID.randomUUID().toString();
        replacement.setCrossSourcePeerKey(peerKey);
        replaced.setCrossSourcePeerKey(peerKey);
    }

    /**
     * 换源落点的徽标文案：脚本流是「lx/渠道显示名」，官方流写平台显示名。
     *
     * <p>{@code MusicWidget} 与全屏页把这一位拼在前缀之后（换源换来的那一首前缀是「已换源 · 」），
     * 一行读完就知道声音出自哪里。平台名用 {@link MusicPlatform#getDisplayName()} 而不是枚举名，
     * 「网易云」是给玩家看的词。</p>
     */
    static String destinationBadge(Music replacement) {
        if (replacement == null) return "";
        String label = replacement.getUnblockedSourceLabel().trim();
        if (!label.isEmpty()) return label;
        // getSource() 不会返回 null（字段缺失时它自己退回网易云），这一层判空只是给未来改坏它的人兜底。
        MusicPlatform source = replacement.getSource();
        return source == null ? "" : source.getDisplayName();
    }

    /**
     * 自动换源的前置判定：开关开着、不是房间里、这首歌还没试过、也没有近期失败结论。
     *
     * <p>只在 Play Thread 上问；返回 true 之后调用方必须紧接着走
     * {@link #findReplacementForAuto}，否则「每首都只试一次」的账就对不上。</p>
     */
    public static boolean canAutoSwitch(Music current) {
        return canAutoSwitch(current, false);
    }

    /**
     * 同上，但允许调用方说明「这次换的<b>不是本机那一条</b>」。
     *
     * <p>{@code allowInRoom} 只放开最后那一道「在 mp-party 房间里就不换」的闸，因为换源的结果
     * 不是偷偷改本机这一首，而是一条 {@code track_replace} —— 服务端改的是<b>队列里那一格</b>，
     * 全房跟着一起换，不存在脱队。其余闸门一个都不放：</p>
     * <ul>
     *   <li>网易云 / 酷狗的<b>官方</b>一起听照旧拦：那两个房间系统按曲目本体（或 hash）同步，
     *       本机的队列根本不受我们控制，换了就是本机与其他人听不同的歌；</li>
     *   <li>用户那个「自动换源」总开关照旧管着：它管的是「愿不愿意为放不出来去别的平台搜一圈」，
     *       与在不在房间里无关；</li>
     *   <li>候选表为空（要会员的平台都没会员、脚本也没覆盖）照旧不发。</li>
     * </ul>
     *
     * <p>房间救援也遵守近期搜索的冷却时间。</p>
     */
    public static boolean canAutoSwitch(Music current, boolean allowInRoom) {
        return allowsAutomaticReplacement(current, allowInRoom) && canSearchAgain(current.getStableKey());
    }

    /** 复用旧匹配也会改变曲目身份，必须服从同一套开关和房间规则。 */
    private static boolean allowsAutomaticReplacement(Music current, boolean allowInRoom) {
        if (current == null) return false;
        // 电台 / 播客节目永不自动换源：节目名是"第 N 期 · xxx"式的串行标题，
        // 拿去别的平台按歌名搜索只会匹配到毫不相干的歌，替身比失败更伤内容。
        if (current.isDjProgram()) return false;
        // 本地文件永不换源：取流失败意味着文件没了/坏了，换一个在线平台的同名歌
        // 就是「用户没点过的歌在放」，比报错糟得多。LOCAL 也不在候选表里，双向都堵死。
        if (current.isLocal()) return false;
        if (!SwitchSourceSettings.isEnabled()) return false;
        if (candidatePlatforms(current.getSource()).isEmpty()) return false;
        // 一起听 / party 房间按曲目本体同步，本地悄悄换一首就是整房脱队。
        if (NeteaseListenTogetherService.isActive()) return false;
        // 酷狗的官方一起听同理：房间里换源会让本机的曲目与其它成员不是同一首，
        // 而酷狗房间是按 hash 同步的，换源得到的 hash 也不同。
        if (KuGouListenTogetherService.isActive()) return false;
        if (!allowInRoom && MpPartyClient.inRoom()) return false;
        String key = current.getStableKey();
        if (key == null || key.isEmpty()) return false;
        // 手动右键正在给同一首跑流水线时自动路径让路：用户显式指定的结果必须赢，
        // 两条流水线并发录取会让耳朵、底栏、面板行指向两个不同替身（自动结果回来
        // 还会静默覆盖用户刚选的）。让路不记账 —— 手动那条的结论会落账。
        return !IN_FLIGHT.contains(key);
    }

    public static boolean canAdoptQueued(Music song) {
        return allowsAutomaticReplacement(song, false);
    }

    public static boolean canRecover(Music song) {
        return allowsAutomaticReplacement(song, false) && (canSearchAgain(song.getStableKey())
                || KNOWN_REPLACEMENTS.containsKey(song.getStableKey()));
    }

    private static boolean canSearchAgain(String key) {
        synchronized (CACHE_LOCK) {
            Long expires = AUTO_ATTEMPTED.get(key);
            long now = System.nanoTime();
            if (expires != null) {
                if (expires - now > 0) return false;
                AUTO_ATTEMPTED.remove(key);
                KNOWN_REPLACEMENTS.remove(key);
            }
            return !isNegativelyCached(key, now);
        }
    }

    /**
     * 这一首当前是否有<b>手动右键</b>的换源流水线在跑。
     *
     * <p>自动录取点用它让路：用户显式指定的换源结果必须赢，两个替身先后录取会让
     * 耳朵、底栏、面板行指向两个不同平台，灵动岛还会连播两条互相矛盾的战报。
     * {@code canAutoSwitch} 在起跑前查的同一本账；录取在十几秒后，中间用户随时可能
     * 右键，所以录取前还要再查一次。</p>
     */
    public static boolean manualSwitchInFlight(Music current) {
        String key = current == null ? null : current.getStableKey();
        return key != null && !key.isEmpty() && IN_FLIGHT.contains(key);
    }

    /**
     * 本机到底有没有<b>跨平台换源这条流水线</b>（房间救援 {@code switch_rescue} 的前提）。
     *
     * <p>只看那个总开关：候选平台够不够、这首歌搜过没搜过、有没有失败结论，都是<b>逐曲目</b>
     * 的判据（{@link #canAutoSwitch}），而档案位要回答的是「这台机器值不值得服务端专门问一句」。
     * 服务端为收到救援帧的那一首会多等一个救援窗，问错人就是把整房晾在那儿。</p>
     */
    public static boolean rescueCapable() {
        return SwitchSourceSettings.isEnabled();
    }

    public static Match findReplacementForAuto(Music current, Quality quality) {
        return findReplacementForAuto(current, quality, () -> true);
    }

    private static Match findReplacementForAuto(Music song, Quality quality, BooleanSupplier current) {
        if (song == null || !SwitchSourceSettings.isEnabled() || manualSwitchInFlight(song)) return null;
        String key = song.getStableKey();
        if (key == null || key.isEmpty()) return null;
        Lookup lookup = new Lookup(key, quality == null ? CloudMusic.quality : quality,
                accessRevision, MpPartyClient.inRoom());
        BooleanSupplier valid = () -> lookup.revision == accessRevision && !manualSwitchInFlight(song)
                && lookup.room == MpPartyClient.inRoom() && SwitchSourceSettings.isEnabled();
        Match match = REQUESTS.resolve(lookup, () -> {
            var outcome = search(song, lookup.quality, valid);
            if (!valid.getAsBoolean() || Thread.currentThread().isInterrupted()) return null;
            Match found = outcome.match();
            synchronized (CACHE_LOCK) {
                if (lookup.revision != accessRevision || Thread.currentThread().isInterrupted()
                        || manualSwitchInFlight(song)) return null;
                if (found == null) {
                    markNegative(song, outcome.incomplete() ? TRANSIENT_MILLIS : NEGATIVE_CACHE_MILLIS);
                    PlaybackPerformance.Count.SWITCH_MISSED.mark();
                } else {
                    if (KNOWN_REPLACEMENTS.size() >= GUARD_SET_LIMIT) {
                        KNOWN_REPLACEMENTS.clear();
                        AUTO_ATTEMPTED.clear();
                    }
                    NEGATIVE_CACHE.remove(key);
                    Music metadata = found.music.queueIdentityCopy();
                    metadata.setUnblockedSourceLabel(found.music.getUnblockedSourceLabel());
                    KNOWN_REPLACEMENTS.put(key, metadata);
                    AUTO_ATTEMPTED.put(key, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MATCH_MILLIS));
                    PlaybackPerformance.Count.SWITCH_FOUND.mark();
                }
            }
            return found;
        }, () -> valid.getAsBoolean() && current.getAsBoolean());
        if (match == null || !valid.getAsBoolean() || !current.getAsBoolean()) return null;
        // Never share mutable row identity, labels or peer keys across two queue owners.
        Music copy = match.music.queueIdentityCopy();
        copy.setUnblockedSourceLabel(match.music.getUnblockedSourceLabel());
        copy.copyResolvedPlaybackState(match.music);
        return new Match(copy, match.url, match.score, match.platformLabel);
    }

    /** 正在播放和下一首预备共用一次搜索。预备只换队列身份，不提前刷新短期直链。 */
    public static Match findOrReuse(Music song, Quality quality) {
        return findOrReuse(song, quality, null);
    }

    private static Match findOrReuse(Music song, Quality quality, BooleanSupplier current) {
        if (!allowsAutomaticReplacement(song, false)) return null;
        if (canSearchAgain(song.getStableKey())) {
            DownloadDynamicIsland.showCrossSourceSearching(song.getName());
            try {
                if (current != null) return findReplacementForAuto(song, quality, current);
                return findReplacementForAuto(song, quality);
            } catch (Throwable failure) {
                System.err.println("[Music/Switch] 自动换源流水线异常 " + song.getStableKey() + ": " + failure);
                return null;
            }
        }
        Match known = knownReplacementFor(song);
        if (known != null) DownloadDynamicIsland.showCrossSourceSearching(song.getName());
        return known;
    }

    /** 重播时再取直链。过期播放任务不得把仍可用的替身从缓存中踢掉。 */
    public static Match resolveMissingStream(Music song, Quality quality, BooleanSupplier stillCurrent) {
        if (!stillCurrent.getAsBoolean()) return null;
        long revision = accessRevision;
        Match match = findOrReuse(song, quality, stillCurrent);
        if (match == null || !stillCurrent.getAsBoolean() || revision != accessRevision
                || !allowsAutomaticReplacement(song, false)) return null;
        if (match.url != null) return match;
        Tuple<String, String> url = null;
        try {
            url = await(CHECKS.submit(match.music::getPlayUrl), CHECK_MILLIS,
                    () -> revision == accessRevision && stillCurrent.getAsBoolean());
        } catch (Throwable failure) {
            System.err.println("[Music/Switch] 已知替身重新取流失败 " + match.music.getStableKey() + ": " + failure);
        }
        if (!stillCurrent.getAsBoolean() || !allowsAutomaticReplacement(song, false)
                || revision != accessRevision || Thread.currentThread().isInterrupted()) return null;
        if (url == null || match.music.isProviderPreview()) {
            expireKnownReplacement(song, match.music);
            return findReplacementForAuto(song, quality, stillCurrent);
        }
        return new Match(match.music, url, match.score, match.platformLabel);
    }

    /** 仅复用原位置已经录取的换源对象，不能把移动到这里的同曲副本当作替身。 */
    public static Match retryWithQueuedStandIn(List<Music> queue, int index, Music song) {
        return retryWithQueuedStandIn(queue, index, song, () -> true);
    }

    public static Match retryWithQueuedStandIn(List<Music> queue, int index, Music song, BooleanSupplier current) {
        long revision = accessRevision;
        try {
            if (!current.getAsBoolean() || Thread.currentThread().isInterrupted()) return null;
            if (queue == null || index < 0 || index >= queue.size()) return null;
            Music cell = queue.get(index);
            if (cell == null || cell == song || !cell.isCrossSourcePeerOf(song)) return null;
            if (cell == CloudMusic.currentlyPlaying) return null;
            Tuple<String, String> url = await(CHECKS.submit(cell::getPlayUrl), CHECK_MILLIS,
                    () -> revision == accessRevision && current.getAsBoolean());
            if (url == null || revision != accessRevision || !current.getAsBoolean()
                    || cell.isProviderPreview() || Thread.currentThread().isInterrupted()
                    || queue.get(index) != cell || cell == CloudMusic.currentlyPlaying) return null;
            System.out.println("[Music/Switch] 手动点播撞上预备期救援：直接采用队列里的替身 "
                    + cell.getSource() + " «" + cell.getName() + "»");
            return new Match(cell, url, 1.0,
                    cell.getSource() == null ? "其他平台" : cell.getSource().getDisplayName());
        } catch (Throwable failure) {
            System.err.println("[Music/Switch] 采用队列替身失败: " + failure);
            return null;
        }
    }

    /**
     * 这首死流原曲是否已有验证过的替身（成功账）；有就基于它拼一次录取。
     *
     * <p>给自动触发被 {@code AUTO_ATTEMPTED}/负缓存拦住时的兜底用：直链不缓存，
     * {@code url} 交回调用方重新解析（分钟级过期，旧链只会 403）。</p>
     */
    private static Match knownReplacementFor(Music current) {
        String key = current.getStableKey();
        Music standIn = KNOWN_REPLACEMENTS.get(key);
        if (standIn == null || standIn.equals(current)) return null;
        if (!hasVipAccess(standIn.getSource())) {
            expireKnownReplacement(current, standIn);
            return null;
        }
        PlaybackPerformance.Count.SWITCH_KNOWN.mark();
        // 缓存中的对象可能还占着另一个队列位置，不能把它再次登记为待播。
        Music copy = standIn.queueIdentityCopy();
        copy.setUnblockedSourceLabel(standIn.getUnblockedSourceLabel());
        return new Match(copy, null, 1.0, copy.getSource().getDisplayName());
    }

    /** 已知替身这次也取不到流了（脚本关了/候选下架）：账过期，下次重播给一次重搜。 */
    public static void expireKnownReplacement(Music original, Music standIn) {
        if (original == null || standIn == null) return;
        String key = original.getStableKey();
        synchronized (CACHE_LOCK) {
            if (KNOWN_REPLACEMENTS.remove(key, standIn)) AUTO_ATTEMPTED.remove(key);
        }
    }

    /**
     * 手动换源（歌曲行右键）：不受自动开关约束，成功后把播放列表里这一条换成新曲目并刷新面板。
     *
     * <p>全部网络在后台线程；列表替换与提示回投主线程。同一首歌在结果回来之前重复右键会被
     * {@link #IN_FLIGHT} 吃掉。</p>
     */
    public static void requestManualSwitch(final Music current, final PlayList playList, final int index) {
        if (current == null || playList == null) return;
        // 电台 / 播客节目与自动路径同理不换源：右键的语义是"在本平台的放法不好，去别处找
        // 同一首"，而节目不是"同一首歌在别家也有"的东西，匹配只会换来串台内容。
        if (current.isDjProgram()) {
            DownloadDynamicIsland.showCrossSourceFailure(current.getName(),
                    "电台节目不支持换源：节目是电台专属内容，其他平台没有对应条目");
            return;
        }
        final String key = current.getStableKey();
        if (key == null || key.isEmpty()) return;
        if (candidatePlatforms(current.getSource()).isEmpty()) {
            DownloadDynamicIsland.showCrossSourceFailure(current.getName(),
                    "要会员的平台都没有会员（LX 自定义源也未覆盖），免费候选（GD / B 站）也已用尽");
            return;
        }
        if (IN_FLIGHT.size() > GUARD_SET_LIMIT) IN_FLIGHT.clear();
        if (!IN_FLIGHT.add(key)) return;

        final long revision = accessRevision;
        DownloadDynamicIsland.showCrossSourceSearching(current.getName());
        MultiThreadingUtil.runAsync(new Runnable() {
            @Override
            public void run() {
                Match match = null;
                try {
                    match = findReplacement(current, CloudMusic.quality);
                } catch (Throwable failure) {
                    System.err.println("[Music/Switch] 手动换源流水线异常 " + key + ": " + failure);
                }
                final Match result = match;
                MultiThreadingUtil.runOnMainThread(new Runnable() {
                    @Override
                    public void run() {
                        IN_FLIGHT.remove(key);
                        if (revision != accessRevision) return;
                        if (result == null) {
                            DownloadDynamicIsland.showCrossSourceFailure(current.getName(),
                                    "候选源没有匹配到可播放版本");
                            return;
                        }
                        try {
                            if (!CloudMusic.applyManualSourceSwitch(playList.getMusics(), index, current,
                                    result.music)) return;
                        } catch (UnsupportedOperationException readOnly) {
                            DownloadDynamicIsland.showCrossSourceFailure(current.getName(), "列表只读，无法替换曲目");
                            return;
                        }
                        DownloadDynamicIsland.showCrossSourceSwitched(result.music.getName(),
                                result.platformLabel);
                    }
                });
            }
        });
    }

    // ── 流水线 ──────────────────────────────────────────────────────────────

    /**
     * 阻塞式地给 {@code current} 找一条别的平台上的可播替身。只能在后台线程调用。
     *
     * @return 找到就返回替身（直链已经过验证）；没有任何合格匹配时返回 {@code null}
     */
    public static Match findReplacement(Music current, Quality quality) {
        long revision = accessRevision;
        return search(current, quality, () -> revision == accessRevision).match();
    }

    private static SwitchPipeline.Outcome search(Music current, Quality quality, BooleanSupplier valid) {
        if (current == null) return new SwitchPipeline.Outcome(null, true);
        String title = TrackMatching.cleanTitle(current.getName());
        if (title.isEmpty()) return new SwitchPipeline.Outcome(null, true);
        String names = TrackMatching.keywordArtists(current);
        String artist = names.isEmpty() ? safe(current.getArtistsName()).trim() : names;
        String keyword = TrackMatching.searchQuery(title, artist);
        long duration = current.getDuration();
        Quality requested = quality == null ? CloudMusic.quality : quality;
        List<MusicPlatform> platforms = candidatePlatforms(current.getSource());
        if (platforms.isEmpty()) return new SwitchPipeline.Outcome(null, true);
        return new SwitchPipeline(SEARCHES, CHECKS, SOURCE_SEARCH_TIMEOUT_MILLIS, CHECK_MILLIS,
                PIPELINE_DEADLINE_MILLIS, preferredPlatform()).run(platforms, duration, valid,
                platform -> scoreCandidates(current, TrackMatching.searchPlatform(platform, keyword, title, artist),
                        platform, duration, title, artist),
                candidate -> tryPlayable(candidate, requested));
    }

    /**
     * 验证一条候选「现在真的放得出来」：先问本家链路，本家给不了流再让 LX 自定义源补位。
     *
     * <p>顺序必须与 {@code Music.getPlayUrl()} 里「自定义源排最前」呼应，否则验证和实播会
     * 分叉：非会员在本家只有试听甚至 403 的 VIP 曲，脚本明明能解出完整流，却会因为这里
     * 只看官方结果而被判死。{@link Music#resolveLxPlayUrl()} 自己带开关与平台覆盖判断，
     * 脚本没启用 / 不覆盖该源时返回 null，这里不重复那套逻辑。</p>
     */
    private static Tuple<String, String> tryPlayable(Music candidate, Quality quality) {
        long started = System.nanoTime();
        try {
            if (Thread.currentThread().isInterrupted() || !hasVipAccess(candidate.getSource())) return null;
            Tuple<String, String> stream = MusicServices.getSongUrl(candidate, quality);
            if (Thread.currentThread().isInterrupted()) return null;
            if (candidate.isProviderPreview()) stream = null;
            if (stream != null && stream.getA() != null && !stream.getA().trim().isEmpty()) return stream;
            if (!lxCovers(candidate.getSource())) return null;
            Tuple<String, String> result = candidate.resolveLxPlayUrl();
            return Thread.currentThread().isInterrupted() ? null : result;
        } catch (Throwable failure) {
            // 全部候选都卡在这里时，只看日志只能知道「没匹配到」；留一行区分「取流层在抛」与「搜索无结果」。
            System.err.println("[Music/switch] 候选取流失败 " + candidate.getSource()
                    + " «" + candidate.getName() + "»: " + failure);
            return null;
        } finally {
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.SWITCH_CHECK, started);
        }
    }

    static <T> T await(Future<T> future, long timeoutMillis) {
        return await(future, timeoutMillis, () -> true);
    }

    static <T> T await(Future<T> future, long timeoutMillis, BooleanSupplier current) {
        if (future == null) return null;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeoutMillis));
        try {
            while (!Thread.currentThread().isInterrupted() && current.getAsBoolean()) {
                long remaining = Math.max(0L, deadline - System.nanoTime());
                try {
                    return future.get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(40)), TimeUnit.NANOSECONDS);
                } catch (java.util.concurrent.TimeoutException waiting) {
                    if (deadline - System.nanoTime() <= 0) {
                        PlaybackPerformance.Count.SWITCH_TIMEOUT.mark();
                        break;
                    }
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.CancellationException | java.util.concurrent.ExecutionException failed) {
            // A failed candidate does not invalidate other sources.
        } finally {
            if (!future.isDone()) future.cancel(true);
        }
        return null;
    }

    // ── 打分与候选过滤 ──────────────────────────────────────────────────────

    private static List<Candidate> scoreCandidates(Music current, List<Music> results,
                                                   MusicPlatform platform, long durationMillis,
                                                   String title, String artist) {
        List<Candidate> candidates = new ArrayList<Candidate>();
        if (results == null || results.isEmpty()) return candidates;
        String currentKey = current.getStableKey();
        int limit = Math.min(results.size(), MAX_CANDIDATES_PER_SOURCE);
        for (int index = 0; index < limit; index++) {
            Music candidate = results.get(index);
            if (candidate == null) continue;
            if (currentKey != null && currentKey.equals(candidate.getStableKey())) continue;
            long diff = durationDeltaMillis(durationMillis, candidate.getDuration());
            Candidate entry = new Candidate(candidate, platform, 0.0, diff);
            double score = candidateAcceptance(title, artist, durationMillis, entry);
            if (score <= 0.0) continue;
            candidates.add(new Candidate(candidate, platform, score, diff));
        }
        return candidates;
    }

    /**
     * 一条<b>已成候选</b>的录取判定：先 VIP 淘汰，再走相似度 + 时长闸门。
     *
     * <p>搜索侧自带「会员/付费受限」标记的候选，只在<b>本机拿不到该平台完整流</b>时淘汰
     * （返回 0）：非会员换到这种候选拿到的必然是试听片段，而取流验证只验「取得到流」
     * 验不出「是完整的」—— 等起播的试听判定再兜底，这首歌唯一一次自动换源机会
     * （{@code AUTO_ATTEMPTED}）已经烧掉了。三条「拿得到」的路都放行：本家有会员
     * （{@link #hasVipAccess} 的登录态判据）；脚本覆盖该渠道（{@link #lxCovers}，取流时
     * 脚本优先，VIP 曲借脚本通道拿完整版）。有会员的账号不淘汰 —— 那正是它能换到的
     * 最高音质候选，误杀会把会员逼到 GD/B 站的 320k。</p>
     */
    static double candidateAcceptance(String title, String artist, long durationMillis,
                                      Candidate candidate) {
        if (candidate.music.hasVipRestriction()
                && !hasVipAccess(candidate.platform) && !lxCovers(candidate.platform)) {
            return 0.0;
        }
        return TrackMatching.acceptanceScore(title, artist, durationMillis,
                candidate.music.getName(), candidate.music.getArtistsName(),
                candidate.music.getDuration());
    }

    static void sortCandidates(List<Candidate> candidates) {
        Collections.sort(candidates, (left, right) -> {
            if (left.score != right.score) return Double.compare(right.score, left.score);
            return Long.compare(left.durationDeltaMillis, right.durationDeltaMillis);
        });
    }

    static boolean isHighConfidence(Candidate candidate, long durationMillis) {
        if (candidate == null || candidate.score < HIGH_CONFIDENCE_SCORE) return false;
        if (durationMillis > 0L && candidate.music.getDuration() > 0L
                && candidate.durationDeltaMillis > HIGH_CONFIDENCE_DURATION_DELTA_MILLIS) {
            return false;
        }
        return true;
    }

    /**
     * 起播后完整性判定：解码器报出的真实时长远短于曲目声明时长 —— 非会员在某个平台拿到的
     * 30/60 秒试听流正是这个形状（取流成功、字节合法、解码器没有异议，前两级触发都看不见它）。
     *
     * <p>刻意保守：声明时长本身未知（GD 搜索、元数据缺失）时不判 —— 没有参照系的猜测只会
     * 误伤完整曲目；短歌（低于 90 秒）不判 —— 前奏 / 过场 / 片段类曲目本来就这么长。</p>
     */
    public static boolean isIncompleteStream(long declaredMillis, long decodedMillis) {
        if (declaredMillis < TRIAL_CHECK_MIN_DECLARED_MILLIS) return false;
        if (decodedMillis <= 0L) return false;
        if (decodedMillis >= declaredMillis * TRIAL_CHECK_MAX_RATIO) return false;
        return declaredMillis - decodedMillis >= TRIAL_CHECK_MIN_GAP_MILLIS;
    }

    /**
     * 「声明时长其实是解码器回填的」曲目（GD 落点）的试听旁路判定。
     *
     * <p>{@link #isIncompleteStream} 对这类曲目自指失效：搜索响应不带时长 → 解码后 30 秒
     * 试听被 {@code applyDecodedDuration} 回填成「声明时长」→ 「声明 ≥90 秒」的闸一票放行，
     * 残曲被 automix 当完整曲目预备、交接、放完。这里改用绝对时长：一首没有任何上游时长
     * 参照的歌解出来连两分钟都不到，当完整曲目交给无人值守的下一曲交接太冒险 ——
     * 换到 GD 的候选宁可被多问一次（playSong 的试听归因），也不放 30 秒残曲静默过场。
     * 阈值取 120 秒：正常歌曲几乎不可能这么短，而试听片段常见 30/60 秒。</p>
     */
    public static boolean isDecoderBackedShortStream(long declaredMillis, long decodedMillis) {
        return declaredMillis <= 0L && decodedMillis > 0L && decodedMillis < 120_000L;
    }

    static long durationDeltaMillis(long originalMillis, long candidateMillis) {
        if (originalMillis <= 0L || candidateMillis <= 0L) return 0L;
        return Math.abs(originalMillis - candidateMillis);
    }

    /** 候选平台序列：固定优先级、剔除当前平台，再剔除当前账号够不着会员的「要会员」平台。 */
    static List<MusicPlatform> candidatePlatforms(MusicPlatform current) {
        return candidatePlatforms(current, CrossSourceSwitcher::hasVipAccess);
    }

    /** 纯选表部分：会员闸门以参数传入，选表逻辑才能被单测钉死（不碰任何登录态全局）。 */
    static List<MusicPlatform> candidatePlatforms(MusicPlatform current,
                                                  java.util.function.Predicate<MusicPlatform> vipGate) {
        List<MusicPlatform> platforms = new ArrayList<MusicPlatform>();
        for (MusicPlatform platform : CANDIDATE_ORDER) {
            if (platform == current) continue;
            if (!vipGate.test(platform)) continue;
            platforms.add(platform);
        }
        return platforms;
    }

    /**
     * 该平台现在的账号值不值得去换。
     *
     * <p>非会员在「要会员」的平台多半只能拿到 30/60 秒试听流 —— 搜索与取流验证搜不出
     * 完整曲目，不如整源不发。<b>GD 音乐台与 B 站不受这条限制</b>（GD 是聚合直链、B 站是
     * 音乐区音频池，都不卖会员）。网易云与酷狗查的是真实会员，且都是登录时就落在内存/凭证
     * 里的状态，这里不发任何网络请求：{@code CloudMusic.profile.vipType} 与酷狗凭证的
     * {@code vip_type}。QQ 音乐在登录包与 {@code QQUserInfo} 里都没有会员字段可查，只能以
     * 「已登录」为门槛 —— 没登录连取流密钥都没有；登录了但不是绿钻，换过去拿到试听也会
     * 被我方第三/四级检测拦住。</p>
     *
     * <p><b>LX 自定义源改写这条闸门</b>（{@link #lxCovers}）：脚本本身支持免费解 VIP 曲，
     * 只要它启用并声明能吃下某平台，该平台就没有「本家会员」一说的必要 —— 没会员也进候选，
     * 换过去的候选在 {@code Music.getPlayUrl} / {@link #tryPlayable} 里脚本优先。</p>
     */
    public static boolean hasVipAccess(MusicPlatform platform) {
        if (platform == MusicPlatform.GD || platform == MusicPlatform.BILIBILI) return true;
        // LX 通道优先：自定义源已启用且声明覆盖该平台时，本家会员与否都不再是门槛。
        if (lxCovers(platform)) return true;
        if (platform == MusicPlatform.NETEASE) {
            return CloudMusic.profile != null && CloudMusic.profile.isVipMember();
        }
        if (platform == MusicPlatform.KUGOU) {
            return KuGouDevice.isLoggedIn() && com.muoniumplayer.core.ncm.kugou.KuGouMembership.unlocksCatalog();
        }
        if (platform == MusicPlatform.QQ) {
            return MusicServices.isLoggedIn(MusicPlatform.QQ);
        }
        if (platform == MusicPlatform.QISHUI) {
            return QishuiMusicService.isLoggedIn() && QishuiMusicService.isVipAccount();
        }
        // 酷我 / 咪咕没有本家会员可查，也没有本家取流：能不能换全看上面 lxCovers 放没放行，
        // 走到这里说明脚本没声明 kw/mg，别烧一次必死的搜索 + 验证。
        if (platform == MusicPlatform.KUWO || platform == MusicPlatform.MIGU) return false;
        // YouTube 等不在候选表里的平台不会被问到；保守放行不如保守拒绝——
        // 走到这里说明候选表被改过而这里没跟上，宁可不换也别烧请求。
        return false;
    }

    /**
     * LX 自定义源是否覆盖了该平台的取流：源已启用、且它的 info.sources 声明能解这个平台
     * （网易云→wy、QQ→tx、酷狗→kg、酷我→kw、咪咕→mg；GD 行按当前选定的下游平台映射，
     * B 站 / 汽水没有 LX 概念恒为 false）。纯查已加载脚本的元数据，不发网络。脚本只声明
     * 它真能解的 key，所以这里跟着 {@code sourceKeyFor} 的正反两次映射走，不自作主张放行。
     *
     * <p>对 kw / mg 这一票就是生死判：它们的曲目没有本家流，脚本解不出的渠道不值得进候选。
     * 脚本<b>起失败</b>（FAILED：语法错误 / init 超时 / 中途崩溃）时同样判否 —— LOADING
     * 按映射放行赌的是「马上就好」，FAILED 是既成事实，放行只会让 kw/mg 候选白吃一轮
     * 必死的搜索加验证（每首最多等待 12 秒），脚本修好前的每一首 LX-only 曲都在交这笔税。</p>
     */
    public static boolean lxCovers(MusicPlatform platform) {
        if (!LxSourceService.isEnabled()) return false;
        String key = lxChannelKey(platform);
        if (key == null) return false;
        LxRuntime runtime = LxSourceService.getRuntime();
        if (runtime == null) return true;
        LxRuntime.State state = runtime.getState();
        if (state == LxRuntime.State.FAILED) return false;
        // 还没加载完（LOADING，含转译器下载）时按映射放行 —— 即便放行早了，验证关的
        // tryPlayable 也只会在官方链路与脚本都拿不出流时才淘汰这一路，不会乱换。
        if (state != LxRuntime.State.READY) return true;
        LxRuntime.SourceDecl decl = runtime.getSources().get(key);
        return decl != null && decl.supports("musicUrl");
    }

    private static String platformLabel(MusicPlatform platform) {
        return platform == null ? "其他平台" : platform.getDisplayName();
    }

    /**
     * 该平台在本机 LX 脚本里的<b>渠道键</b>（网易云→wy、QQ→tx、酷狗→kg、酷我→kw、咪咕→mg；
     * GD 按当前选定的下游平台映射；B 站 / 汽水 / YouTube 没有 LX 概念，返回 null）。
     *
     * <p>正反两次映射都过得去才算数：{@code sourceKeyFor} 是平台→键，{@code platformForSourceKey}
     * 是键→平台，只查前一半的话，将来给某个平台新加了映射而反查表没跟上，就会拿着一个
     * 房间认不出的键去取流。{@link #lxCovers} 用的就是这一份，两边不许各写一套。</p>
     *
     * <p>纯查映射表，不发网络、不看脚本加载没加载 —— 与 {@code lxCovers} 的区别就在这儿：
     * 这里回答的是「这台机器的脚本用哪个词称呼这个平台」，而弃权原因要的就是这个词。</p>
     */
    public static String lxChannelKey(MusicPlatform platform) {
        if (platform == null) return null;
        String key = LxSourceService.sourceKeyFor(platform.name(), GdStudioSourceSettings.getPlatform());
        if (key == null || LxSourceService.platformForSourceKey(key) == null) return null;
        return key;
    }

    // ── 负缓存 ──────────────────────────────────────────────────────────────

    private static boolean isNegativelyCached(String key, long now) {
        Long expiry = NEGATIVE_CACHE.get(key);
        if (expiry == null) return false;
        if (expiry - now > 0) return true;
        NEGATIVE_CACHE.remove(key, expiry);
        return false;
    }

    private static void markNegative(Music current, long millis) {
        String key = current == null ? null : current.getStableKey();
        if (key == null || key.isEmpty()) return;
        if (NEGATIVE_CACHE.size() > GUARD_SET_LIMIT) {
            // 粗粒度防泄漏：整表过期太重，直接清空重新记账最多少挡几次重复尝试。
            NEGATIVE_CACHE.clear();
        }
        NEGATIVE_CACHE.put(key, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis));
    }

    /** 换源失败结论的测试钩子：让单测能清账。 */
    static void clearCachesForTests() {
        invalidateAccess();
        IN_FLIGHT.clear();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    // ── 内部类型 ────────────────────────────────────────────────────────────

    static final class Candidate {
        final Music music;
        final MusicPlatform platform;
        final double score;
        final long durationDeltaMillis;

        Candidate(Music music, MusicPlatform platform, double score, long durationDeltaMillis) {
            this.music = music;
            this.platform = platform;
            this.score = score;
            this.durationDeltaMillis = durationDeltaMillis;
        }
    }

}

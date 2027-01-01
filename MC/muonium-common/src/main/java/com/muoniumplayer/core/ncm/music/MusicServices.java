package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.music.source.AudioQuality;
import com.muoniumplayer.core.music.source.Lyric;
import com.muoniumplayer.core.music.source.MuCredentialStore;
import com.muoniumplayer.core.music.source.MuMusicApi;
import com.muoniumplayer.core.music.source.MusicSource;
import com.muoniumplayer.core.music.source.QrCode;
import com.muoniumplayer.core.music.source.QrLoginState;
import com.muoniumplayer.core.music.source.SongUrl;
import com.muoniumplayer.core.music.source.Track;
import com.muoniumplayer.core.ncm.OptionsUtil;
import com.muoniumplayer.core.ncm.bilibili.BilibiliLogin;
import com.muoniumplayer.core.ncm.music.search.ProviderTracks;
import com.muoniumplayer.core.ncm.bilibili.BilibiliMusicService;
import com.muoniumplayer.core.ncm.bilibili.BilibiliSubtitleService;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioMusicService;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.kugou.KuGouProfile;
import com.muoniumplayer.core.ncm.kuwo.KuwoMusicService;
import com.muoniumplayer.core.ncm.migu.MiguMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.netease.NeteaseAccountSession;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.ncm.qq.QQMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeSessionStore;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.Tuple;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 共享音源入口。只在这里选择平台和分发请求，平台内部状态由对应服务持有。 */
public final class MusicServices {

    private static final MuMusicApi SERVICE = new MuMusicApi();
    private static final MuCredentialStore CREDENTIALS = new MuCredentialStore(
            ConfigPaths.MUSIC_AUTH);
    public static final QQMusicService QQ = new QQMusicService(SERVICE.getQq(), CREDENTIALS, MusicServices::initializeIfNeeded);

    private static volatile MusicPlatform currentPlatform = MusicPlatform.NETEASE;
    private static volatile boolean currentPlatformLoaded;
    private static volatile boolean initialized;

    static { AccountEvents.start(); }

    public static String syncStatus() { return AccountEvents.status(); }

    private MusicServices() {
    }

    public static synchronized void initialize(String legacyNeteaseCookie) {
        ensureCurrentPlatformLoaded();

        if (!initialized) {
            CREDENTIALS.load();
            QQ.restore();
            initialized = true;
            QQ.warmAccount();
        }

        String cookie = !isBlank(legacyNeteaseCookie)
                ? legacyNeteaseCookie
                : CREDENTIALS.getNeteaseCookie();
        SERVICE.getNetease().setCookie(nonNull(cookie));
        if (!isBlank(cookie)) OptionsUtil.setCookie(cookie);
    }

    public static MusicPlatform getCurrentPlatform() {
        ensureCurrentPlatformLoaded();
        return currentPlatform;
    }

    public static synchronized void setCurrentPlatform(MusicPlatform platform) {
        MusicPlatform selected = platform == null ? MusicPlatform.NETEASE : platform;
        if (selected != MusicPlatform.GD) {
            // GD 是可选的持久化提供方。选择官方源时也必须
            // 禁用持久化的 GD 选择；否则 initialize() 会在每次搜索前恢复 GD，
            // 于是 UI 看似切回官方源，而请求
            // 仍发往第三方 GD API。
            GdStudioSourceSettings.setPlatform("");
        }
        currentPlatform = selected;
        NCMPlayerConfig.setMusicSourcePlatform(selected);
        // FM 的批次/历史是跨源共用的(见 PersonalFmManager#onPlatformChanged 的说明):
        // 换源这一下最该把旧源的推荐清掉,否则新源 FM 页一打开摆的还是上一个源的歌。
        PersonalFmManager.onPlatformChanged(selected);
        if (selected == MusicPlatform.QISHUI) QishuiMusicService.onSelected();
    }

    public static List<Music> search(String keyword, int limit) {
        return searchSelected(MusicSourceIdentity.current(), keyword, limit);
    }

    static List<Music> searchSelected(MusicSourceIdentity source, String keyword, int limit) {
        if (isBlank(keyword) || source.invalidated()) return Collections.emptyList();
        MusicPlatform selected = source.platform();
        // 自定义源（LX 脚本）先答一次。没搜到就安静地落回下面的内置链路，而且连
        // initialize() 都不必跑 —— 脚本能答上时不需要网易云会话。
        List<Music> fromScript = source.equals(MusicSourceIdentity.current())
                ? searchViaLxSource(keyword, limit, source)
                : Collections.emptyList();
        if (!fromScript.isEmpty()) return fromScript;
        initialize(OptionsUtil.getCookie());
        if (selected == MusicPlatform.GD) {
            return searchGd(keyword, limit, source.subSource());
        }
        if (selected == MusicPlatform.KUGOU) {
            return KuGouMusicService.search(keyword, limit);
        }
        if (selected == MusicPlatform.YOUTUBE) {
            return ProviderTracks.youtube(keyword, limit);
        }
        if (selected == MusicPlatform.BILIBILI) {
            return ProviderTracks.bilibili(keyword, limit);
        }
        if (selected == MusicPlatform.QISHUI) {
            return ProviderTracks.qishui(keyword, limit);
        }
        if (selected == MusicPlatform.KUWO) {
            return KuwoMusicService.search(keyword, limit);
        }
        if (selected == MusicPlatform.MIGU) {
            return MiguMusicService.search(keyword, limit);
        }
        if (selected == MusicPlatform.SPOTIFY) {
            return ProviderTracks.spotify(keyword, limit);
        }
        if (selected == MusicPlatform.APPLE) {
            return ProviderTracks.apple(keyword, limit);
        }
        try {
            List<Track> tracks = SERVICE.search(selected.toMuSource(), keyword.trim(), Math.max(1, limit));
            return adaptTracks(tracks);
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] Search failed for " + selected + ": " + throwable.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 问一次自定义源要搜索结果。
     *
     * <p><b>上游 lx 的搜索并不走自定义源</b>：初始化用户 API 的钩子只把脚本包成
     * {@code getMusicUrl} / {@code getLyric} / {@code getPic} 三个方法，搜索走的是内置
     * {@code musicSdk/<源>/musicSearch.js}。所以这条是宿主加在上游之外的扩展：脚本要在
     * 自己的 {@code inited} 里把 {@code search} 声明进 actions，宿主还要开着扩展开关。
     * 返回结构照抄内置 musicSearch 的 {@code {list, allPage, total, limit}}，
     * 脚本作者按自家那份 musicSearch.js 写就行。</p>
     *
     * <p>与取流一致，这里失败一律返回空列表让调用方继续走内置链路 —— 一份坏脚本
     * 不该让人搜不到东西。</p>
     */
    private static List<Music> searchViaLxSource(String keyword, int limit, MusicSourceIdentity source) {
        if (!com.muoniumplayer.core.ncm.lxsource.LxSourceService.isEnabled()) {
            return Collections.emptyList();
        }
        String sourceKey = com.muoniumplayer.core.ncm.lxsource.LxSourceService
                .sourceKeyFor(source.platform().name(), source.subSource());
        if (sourceKey == null) return Collections.emptyList();
        // 只接能反查回本播放器的源（wy / tx / kg / kw / mg）：kw 与 mg 的曲目取流只认
        // 自定义源，脚本自己能搜自己就能播，闭环成立；反查不回来的 key（local 等）丢掉。
        if (com.muoniumplayer.core.ncm.lxsource.LxSourceService.platformForSourceKey(sourceKey) == null) {
            return Collections.emptyList();
        }
        com.muoniumplayer.core.ncm.lxsource.LxSourceService.SearchResult result =
                com.muoniumplayer.core.ncm.lxsource.LxSourceService
                        .resolveSearch(sourceKey, keyword, 1, limit);
        if (result == null || result.hits.isEmpty()) return Collections.emptyList();
        List<Music> out = new ArrayList<>();
        for (com.muoniumplayer.core.ncm.lxsource.LxSourceService.SearchHit hit : result.hits) {
            Music music = Music.fromLxSearchHit(hit);
            if (music != null) out.add(music);
        }
        if (!out.isEmpty()) {
            System.out.println("[Music/LX] 自定义源搜到 " + out.size() + " 条（源 " + sourceKey
                    + "，共 " + result.total + " 条 / " + result.allPage + " 页）");
        }
        return out;
    }

    private static List<Music> searchGd(String keyword, int limit, String platform) {
        if (platform.isEmpty()) return Collections.emptyList();
        // GD API 文档默认每页 20 条；保持在该范围内可避免过大的载荷。
        // searchWithFallback 总是先试选中的源，仅在该源真正失败时才把查询
        // 交给一个健康的源，因此界面绝不会静默变空。
        GdStudioMusicService.SearchOutcome outcome = GdStudioMusicService.searchWithFallback(
                platform, keyword.trim(), Math.min(20, Math.max(1, limit)), 1);
        if (outcome.isFallback()) {
            DownloadDynamicIsland.showGdSearchFallback(GdStudioMusicService.displayName(platform),
                    GdStudioMusicService.displayName(outcome.source), outcome.requestedSourceFailed);
        } else if (outcome.isEmpty() && !outcome.failureReason.isEmpty()) {
            System.err.println("[Music/GD] Search failed for " + platform + ": " + outcome.failureReason);
            DownloadDynamicIsland.showGdSearchFailure(GdStudioMusicService.displayName(platform),
                    outcome.failureReason);
        }
        String servedSource = outcome.source.isEmpty() ? platform : outcome.source;
        List<Music> result = new ArrayList<>();
        for (GdStudioMusicService.GdTrack track : outcome.tracks) {
            Music adapted = Music.fromGdTrack(track, servedSource);
            if (adapted != null) result.add(adapted);
        }
        return result;
    }


    /**
     * 在不改变可见提供方的前提下，执行一次调用方选定的官方提供方搜索。
     * 仅用于调用方显式选择的平台。
     */
    public static List<Music> search(MusicPlatform platform, String keyword, int limit) {
        if (isBlank(keyword) || platform == null) return Collections.emptyList();
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.search(keyword, limit);
        if (platform == MusicPlatform.YOUTUBE) return ProviderTracks.youtube(keyword, limit);
        if (platform == MusicPlatform.BILIBILI) return ProviderTracks.bilibili(keyword, limit);
        if (platform == MusicPlatform.QISHUI) return ProviderTracks.qishui(keyword, limit);
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.search(keyword, limit);
        // 酷我 / 咪咕没有内置音源层通道，宿主照上游 musicSdk 内置了它们的搜索（供
        // 换源流水线拿它们当候选）；取流则只认自定义源，见 Music#getPlayUrl 的早退。
        if (platform == MusicPlatform.KUWO) return KuwoMusicService.search(keyword, limit);
        if (platform == MusicPlatform.MIGU) return MiguMusicService.search(keyword, limit);
        // Spotify 没有候选用途：它在这里只可能是用户显式选中的平台。行是元数据行，
        // 播放由换源流水线在其余平台找替身（Music#getPlayUrl 对它恒返回空）。
        if (platform == MusicPlatform.SPOTIFY) return ProviderTracks.spotify(keyword, limit);
        // Apple 同理没有候选用途（没有完整流可以给别人换），只服务用户显式选中的搜索。
        if (platform == MusicPlatform.APPLE) return ProviderTracks.apple(keyword, limit);
        if (!platform.isMuSourceBacked()) return Collections.emptyList();
        initialize(OptionsUtil.getCookie());
        try {
            return adaptTracks(SERVICE.search(platform.toMuSource(), keyword.trim(), Math.max(1, limit)));
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] Manual source search failed for " + platform + ": " + throwable.getMessage());
            return Collections.emptyList();
        }
    }
    /** 对旧调用方按当前配置的档位解析。 */
    public static Tuple<String, String> getSongUrl(Music music) {
        return getSongUrl(music, CloudMusic.quality);
    }

    /** 在不改动全局偏好的前提下，按显式档位解析一次内置音源层流尝试。 */
    public static Tuple<String, String> getSongUrl(Music music, Quality requestedQuality) {
        if (music == null) return null;
        if (music.isYouTube()) {
            Quality effectiveQuality = requestedQuality == null ? Quality.LOSSLESS : requestedQuality;
            YouTubeMusicService.ResolveResult result =
                    YouTubeMusicService.getSongUrl(music.getSourceId(), effectiveQuality);
            return result == null ? null : new Tuple<>(result.url, result.format);
        }
        if (music.isBilibili()) {
            Quality effectiveQuality = requestedQuality == null ? Quality.LOSSLESS : requestedQuality;
            BilibiliMusicService.ResolveResult result =
                    BilibiliMusicService.getSongUrl(music.getSourceId(), effectiveQuality);
            return result == null ? null : new Tuple<>(result.url, result.format);
        }
        if (music.isQishui()) {
            Quality effectiveQuality = requestedQuality == null ? Quality.STANDARD : requestedQuality;
            QishuiMusicService.ResolveResult result =
                    QishuiMusicService.getSongUrl(music.getSourceId(), effectiveQuality);
            if (result != null) {
                music.setQishuiPlayAuth(result.playAuth);
                music.setQishuiActualTier(result.actualTier);
                music.setQishuiTrialResolve(!result.full);
            }
            return result == null ? null : new Tuple<>(result.url, result.format);
        }
        if (music.isBodian()) {
            BodianMusicService.ResolveResult result = BodianMusicService.getSongUrl(
                    music.getSourceId(), requestedQuality == null ? Quality.LOSSLESS : requestedQuality);
            return result == null ? null : new Tuple<>(result.url, result.format);
        }
        if (music.isKuGou()) {
            return KuGouMusicService.getSongUrl(music, requestedQuality);
        }
        if (music.isGd()) {
            try {
                Quality effectiveQuality = requestedQuality == null ? Quality.LOSSLESS : requestedQuality;
                GdStudioMusicService.ResolveResult result = GdStudioMusicService.resolveTrackWithFallback(
                        music.getGdPlatform(), music.getSourceId(), music.getName(),
                        music.getArtistsName(), effectiveQuality);
                return result == null ? null : new Tuple<>(result.url, result.format);
            } catch (Throwable throwable) {
                System.err.println("[Music/GD] Song URL failed for " + music.getStableKey() + ": " + throwable.getMessage());
                return null;
            }
        }
        if (music.isLxOnlyChannel()) {
            // 酷我 / 咪咕没有内置取流：继续往下会把它们当成内置音源层网易云曲目，
            // 拿错平台的 id 解出别人的歌。这一路的活路是自定义源（Music#resolveLxPlayUrl）。
            return null;
        }
        if (music.isSpotify()) {
            // Spotify 行是元数据行（官方 Web API 无音频出口）：返回 null 让播放链路落进
            // CrossSourceSwitcher。继续往下会把它当网易云曲目，拿 spotify id 解出别人的歌。
            return null;
        }
        if (music.isApple()) {
            // Apple 行同理：完整版走本机引擎（Music#resolveApplePlayUrl 的伪 URL 链），
            // 这条统一取流链路只认网易云 id。继续往下会拿 apple 数字 id 解出别人的歌。
            return null;
        }
        if (music.isLocal()) {
            // 本地行取流走 muonium-local:// 伪 URL（Music#resolveLocalPlayUrl → CloudMusic
            // 分派点直读磁盘）。这条链路只认网易云 id，LOCAL 行的 sourceId 是磁盘路径，
            // 送下去只会解出别人的歌。
            return null;
        }
        initialize(OptionsUtil.getCookie());
        try {
            // 上一次解析残留的归因先清掉：本次失败时不读，避免播放层把旧失败说成这次的。
            music.setQqResultCode(-1);
            music.setQqTrialResolve(false);
            Track track = music.toMuTrack();
            Quality effectiveQuality = requestedQuality == null ? Quality.LOSSLESS : requestedQuality;
            SongUrl result = SERVICE.getSongUrl(track, mapQuality(effectiveQuality));
            if (result == null || !result.getAvailable() || isBlank(result.getUrl())) {
                // 失败归因留给播放层读：result 码落行上（104003/104004/104013 分级文案）。
                if (result != null && track.getSource() == MusicSource.QQ) {
                    music.setQqFailure(result.getResultCode(), result.standardDenied());
                    music.setQqTrialResolve(false);
                }
                return null;
            }
            // 试听/命中档位是取流层权益状态，随流落行——播放层不再靠解码时长瞎猜。
            music.setQqResultCode(result.getResultCode());
            music.setQqTrialResolve(result.isTrial());
            String format = isBlank(result.getFormat()) ? inferFormat(result.getUrl()) : result.getFormat();
            return new Tuple<>(result.getUrl(), format);
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] Song URL failed for " + music.getStableKey() + ": " + throwable.getMessage());
            return null;
        }
    }

    public static Lyric getLyric(Music music) {
        if (music == null) return null;
        if (music.isBilibili()) {
            // B 站的「歌词」就是播放器字幕，且未登录时上游恒返回空清单。
            // 拿不到时必须返回 null 而不是空 Lyric —— 空 Lyric 会让 LyricLoadService
            // 认为这一源已经有结果，从而跳过 AMLL 的按标题匹配兜底。
            return getBilibiliLyric(music);
        }
        if (music.isYouTube() || music.isQishui()) {
            // 汽水音乐有自己的逐字提供方；其他匿名源使用兜底匹配器。
            return null;
        }
        if (music.isBodian()) {
            try {
                String lrc = BodianMusicService.getLyricText(music.getSourceId());
                if (isBlank(lrc)) return null;
                List<com.muoniumplayer.core.music.source.LyricLine> lines =
                        com.muoniumplayer.core.music.source.LyricParser.INSTANCE.parse(lrc, "", "");
                return new Lyric(lrc, "", "", lines);
            } catch (Throwable throwable) {
                System.err.println("[Music/Bodian] Lyric failed for " + music.getStableKey() + ": "
                        + throwable.getMessage());
                return null;
            }
        }
        if (music.isKuGou()) {
            // 酷狗的歌词走 KRC（逐字），在 LyricLoadService 里比这条统一兜底链路更早被问。
            // 这里返回 null 而不是硬凑一个空 Lyric：null 才会让调用方继续往下走兜底。
            return null;
        }
        if (music.isGd()) {
            try {
                com.muoniumplayer.core.utils.Tuple<String, String> lrc =
                        GdStudioMusicService.getLyricWithFallback(music.getGdPlatform(),
                                music.getGdLyricId(), music.getName(), music.getArtistsName());
                if (lrc == null) return null;
                String original = lrc.getA() == null ? "" : lrc.getA();
                String translated = lrc.getB() == null ? "" : lrc.getB();
                List<com.muoniumplayer.core.music.source.LyricLine> lines =
                        com.muoniumplayer.core.music.source.LyricParser.INSTANCE.parse(original, translated, "");
                return new Lyric(original, translated, "", lines);
            } catch (Throwable throwable) {
                System.err.println("[Music/GD] Lyric failed for " + music.getStableKey() + ": " + throwable.getMessage());
                return null;
            }
        }
        if (music.isLxOnlyChannel()) {
            // 酷我 / 咪咕没有本家歌词通道；null 让调用方继续走标题匹配的 AMLL 兜底，
            // 绝不能把酷我的数字 id 当网易云 id 送去拿词（会拿到别的歌的词）。
            return null;
        }
        if (music.isApple()) {
            // Apple 的歌词走自己的 TTML 链（LyricLoadService 里的 Apple 早段），这里
            // 返回 null；继续往下会把 apple 数字 id 当网易云 id 送去拿词。
            return null;
        }
        if (music.isLocal()) {
            // 本地文件的歌词：嵌入轨（LyricLoadService 的 LOCAL 早段）+ 按标题的在线逐字匹配
            // （AMLL/QQ QRC/酷狗）。这条统一兜底链只认网易云 id，LOCAL 行的 sourceId 是磁盘
            // 路径，送下去只会拿到别人的词。null 让调用方继续走匹配兜底。
            return null;
        }
        initialize(OptionsUtil.getCookie());
        try {
            return SERVICE.getLyric(music.toMuTrack());
        } catch (Throwable throwable) {
            System.err.println("[Music/Netease] Lyric failed for " + music.getStableKey() + ": " + throwable.getMessage());
            return null;
        }
    }

    /**
     * Bilibili 字幕 → {@link Lyric}。
     *
     * <p>字幕只有整句、没有逐字时间戳，所以 {@code parse(lrc, "", "")} 出来的
     * {@code LyricLine} 只带行级时间 —— 逐字渲染器要能接受这种行，这已在
     * {@code LyricLoadService} 的非逐字兜底路径上覆盖。</p>
     */
    private static Lyric getBilibiliLyric(Music music) {
        try {
            String lrc = BilibiliSubtitleService.getLyricText(music.getSourceId());
            if (isBlank(lrc)) return null;
            List<com.muoniumplayer.core.music.source.LyricLine> lines =
                    com.muoniumplayer.core.music.source.LyricParser.INSTANCE.parse(lrc, "", "");
            return new Lyric(lrc, "", "", lines);
        } catch (Throwable throwable) {
            System.err.println("[Music/Bilibili] Lyric failed for " + music.getStableKey() + ": "
                    + throwable.getMessage());
            return null;
        }
    }

    public static QrCode createQrCode(MusicPlatform platform) {
        return createQrCode(platform, false);
    }

    /**
     * 申请一次扫码登录的二维码。
     *
     * <p>{@code kuGouConcept} <b>只对酷狗有效</b>：概念版与标准版在同一个登录端点上签的是
     * <b>两种凭证</b>（二维码文本里嵌的 {@code appid} 一个是 3116、一个是 1005），签完就得让
     * 之后所有请求跟着这个身份走。身份由 {@link KuGouMusicService#createQrSession} 记在
     * 会话里，轮询与落盘自动跟随，调用方不必再传第二次。</p>
     *
     * <p>酷狗概念版这一档<b>优先用上游回的二维码图</b>（塞进 {@link QrCode} 的内容位，
     * 账号面板认 {@code data:image} 前缀）：概念版从没在真机上测过，本地按 URL 重画二维码等于
     * 拿我们猜的形态去赌上游的判定；上游给的那张图就是它自己要给手机扫的东西。
     * 标准版仍走本地生成——那是实测能扫通的一条，不为对齐参考实现去动它。</p>
     */
    public static QrCode createQrCode(MusicPlatform platform, boolean kuGouConcept) {
        if (platform == MusicPlatform.YOUTUBE) {
            // YouTube 没有可用的扫码端点，登录方式是粘贴浏览器 Cookie
            // （OAuth 设备码要自备 Google Cloud 的 client 凭据，不适合公开分发）。
            // 这里不能只说「不需要登录」——那是在骗人，歌词与私人歌单确实要登录。
            throw new UnsupportedOperationException(
                    "YouTube Music 用粘贴 Cookie 登录：音乐来源 → YouTube Music → 登录");
        }
        if (platform == MusicPlatform.BILIBILI) {
            return BilibiliLogin.createQrCode();
        }
        if (platform == MusicPlatform.QISHUI) {
            return QishuiMusicService.createQrCode();
        }
        if (platform == MusicPlatform.BODIAN) {
            return BodianMusicService.createQrCode();
        }
        if (platform == MusicPlatform.KUGOU) {
            KuGouMusicService.KuGouSession session = KuGouMusicService.createQrSession(
                    kuGouConcept ? KuGouProfile.CONCEPT : KuGouProfile.STANDARD);
            if (session == null || isBlank(session.key)) {
                throw new IllegalStateException("酷狗未返回扫码 key");
            }
            if (kuGouConcept && !isBlank(session.imageDataUrl)) {
                return new QrCode(session.key, session.imageDataUrl);
            }
            return new QrCode(session.key, KuGouMusicService.qrContent(session.key, kuGouConcept));
        }
        initialize(OptionsUtil.getCookie());
        return SERVICE.createQrCode(platform.toMuSource());
    }

    public static QrLoginState checkQrCode(MusicPlatform platform, QrCode qrCode) {
        initialize(OptionsUtil.getCookie());
        return checkQrCodeSession(platform, qrCode);
    }

    /**
     * 检查已创建的 QR 会话状态，而不重新初始化
     * 网易云 cookie。每次轮询都重新初始化，会用此前活动账号的 cookie
     * 覆盖临时 QR 登录会话，
     * 导致新扫码的网易云账号无法持久化。
     *
     * <p>QR 会话仅由 {@link #createQrCode(MusicPlatform)} 初始化一次。
     * QQ 调用方保留同一内置音源层状态，刻意不改动。</p>
     */
    public static QrLoginState checkQrCodeSession(MusicPlatform platform, QrCode qrCode) {
        if (platform == null || qrCode == null) {
            return QrLoginState.ERROR;
        }
        if (platform == MusicPlatform.YOUTUBE) {
            return QrLoginState.ERROR;
        }
        if (platform == MusicPlatform.BILIBILI) {
            // BilibiliLogin 在返回 CONFIRMED 之前就把 Cookie 落盘并刷新了资料，
            // 和汽水/酷狗一样不需要这里的 persistLogin 二次写入。
            return BilibiliLogin.checkQrCode(qrCode);
        }
        if (platform == MusicPlatform.QISHUI) {
            QrLoginState state = QishuiMusicService.checkQrCode(qrCode);
            return state;
        }
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.checkQrCode(qrCode);
        if (platform == MusicPlatform.KUGOU) {
            // 酷狗不经内置音源层：上游给的是原始码，这里翻成宿主的状态机。
            switch (KuGouMusicService.checkQr(qrCode.getKey())) {
                case 4:
                    KuGouMusicService.ensureUserPlaylistsAsync(null);
                    return QrLoginState.CONFIRMED;
                case 2:
                    return QrLoginState.SCANNED;
                case 1:
                    return QrLoginState.WAITING;
                case 0:
                    return QrLoginState.EXPIRED;
                default:
                    return QrLoginState.ERROR;
            }
        }
        initializeIfNeeded();
        QrLoginState state = SERVICE.checkQrCode(platform.toMuSource(), qrCode);
        if (state == QrLoginState.CONFIRMED) {
            persistLogin(platform);
        }
        return state;
    }

    public static synchronized void persistLogin(MusicPlatform platform) {
        if (platform == MusicPlatform.YOUTUBE || platform == MusicPlatform.BILIBILI) {
            return;
        }
        if (platform == MusicPlatform.APPLE) {
            return; // Apple 的 cookies 在导入那一刻已由 AppleCookieSupport 原子落盘。
        }
        if (platform == MusicPlatform.QISHUI) {
            return; // QishuiMusicService 在扫码确认时已经原子写入自己的凭据文件。
        }
        if (platform == MusicPlatform.BODIAN) return;
        if (platform == MusicPlatform.KUGOU) {
            // 酷狗的 token 在扫码成功那一刻已由 KuGouDevice 落盘，这里无需二次写入。
            return;
        }
        if (platform == MusicPlatform.QQ) {
            QQ.persistLogin();
        } else {
            String cookie = SERVICE.getNetease().getCookie();
            // A confirmed scan is provisional until the account service returns a valid profile.
            OptionsUtil.setCookie(nonNull(cookie));
        }
    }


    /** The saved-account switcher also enters through loadNCM, not through the QR poller. */
    public static synchronized void confirmNetease(long request) {
        if (request != NeteaseAccountSession.currentGeneration()) return;
        String cookie = OptionsUtil.getCookie();
        if (isBlank(cookie)) return;
        CloudMusic.onStop();
        SERVICE.getNetease().setCookie(cookie);
        CREDENTIALS.setNetease(cookie);
        if (CREDENTIALS.savePending()) throw new IllegalStateException("账号保存冲突，请稍后重试");
    }

    public static synchronized void rejectNetease(long request, String attempted) {
        if (request != NeteaseAccountSession.currentGeneration()) return;
        String previous = nonNull(CREDENTIALS.getNeteaseCookie());
        if (previous.equals(attempted)) return;
        SERVICE.getNetease().setCookie(previous);
        NeteaseAccountSession.adoptSharedCookie(previous);
    }

    static synchronized boolean reloadSharedMusic(boolean combined, boolean legacy) throws java.io.IOException {
        String oldId = CREDENTIALS.getQqMusicId();
        String oldKey = CREDENTIALS.getQqMusicKey();
        String before = OptionsUtil.getCookie();
        if (combined && !CREDENTIALS.reload()) throw new java.io.IOException("Cannot open shared accounts");
        if (combined && (!oldId.equals(CREDENTIALS.getQqMusicId()) || !oldKey.equals(CREDENTIALS.getQqMusicKey()))) {
            QQ.restore();
            HomeRecommendations.invalidate(MusicPlatform.QQ);
            QQ.warmAccount();
        }
        String next = nonNull(CREDENTIALS.getNeteaseCookie());
        var path = ConfigPaths.NETEASE_COOKIE.toPath();
        if (legacy && java.nio.file.Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            String saved = com.muoniumplayer.core.settings.AccountStorage.text(path).lines().findFirst().orElse("");
            if (!combined) next = saved;
        }
        if (legacy && !combined && java.nio.file.Files.notExists(path)) next = "";
        if (!java.util.Objects.equals(before, next)) {
            SERVICE.getNetease().setCookie(next);
            NeteaseAccountSession.adoptSharedCookie(next);
        }
        return true;
    }

    static void reloadSharedAccount(MusicPlatform platform) {
        switch (platform) {
            case BILIBILI -> BilibiliMusicService.reloadSharedAccount();
            case BODIAN -> BodianMusicService.reloadSharedAccount();
            case QISHUI -> QishuiMusicService.reloadSharedAccount();
            case KUGOU -> KuGouMusicService.reloadSharedAccount();
            case SPOTIFY -> com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.reloadSharedAccount();
            case YOUTUBE -> YouTubeSessionStore.reloadSharedAccount();
            case APPLE -> com.muoniumplayer.core.ncm.apple.AppleMusicService.reloadSharedAccount();
            default -> throw new IllegalArgumentException("Not a provider-specific account");
        }
        HomeRecommendations.invalidate(platform);
        UnifiedMusicSearchService.clearCache();
    }

    static synchronized boolean reloadSharedPreferences() {
        NCMPlayerConfig.reloadShared();
        CloudMusic.quality = NCMPlayerConfig.getAudioQuality();
        MusicPlatform next = NCMPlayerConfig.getMusicSourcePlatform();
        if (GdStudioSourceSettings.isEnabled()) next = MusicPlatform.GD;
        if (next == currentPlatform) return false;
        currentPlatform = next;
        currentPlatformLoaded = true;
        PersonalFmManager.onPlatformChanged(next);
        return true;
    }

    private static boolean hasAccount(MusicPlatform platform) {
        return platform != null && switch (platform) {
            case NETEASE, QQ, KUGOU, BILIBILI, YOUTUBE, QISHUI, BODIAN, APPLE, SPOTIFY -> true;
            case LOCAL, KUWO, MIGU, GD, SMTC -> false;
        };
    }

    public static synchronized void logout(MusicPlatform platform) {
        if (!hasAccount(platform)) return;
        com.muoniumplayer.core.settings.AccountStorage.beginLogout();
        logoutSession(platform);
        if (com.muoniumplayer.core.settings.AccountStorage.rejectedLogout())
            throw new IllegalStateException("本次退出未能同步，请重启并检查登录状态");
        AccountEvents.publish(platform);
    }

    private static void logoutSession(MusicPlatform platform) {
        // 搜索结果缓存跟账号走：任何平台登出都清掉，不能把上个账号搜到的结果再端出来。
        UnifiedMusicSearchService.clearCache();
        if (platform == MusicPlatform.YOUTUBE) {
            // 用户主动退出才清凭据；上游判定过期走的是 markReauthRequired，只打标记。
            YouTubeSessionStore.clear();
            return;
        }
        if (platform == MusicPlatform.BILIBILI) {
            // 必须挡在 initialize 之前返回：下面的 else 分支会清网易云 cookie，
            // B 站掉进去就会把网易云账号一起注销。
            BilibiliMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.QISHUI) {
            QishuiMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.BODIAN) {
            BodianMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.KUGOU) {
            // 必须挡在 initialize 之前返回：下面的 else 分支会清网易云 cookie，
            // 酷狗掉进去就会把网易云一起注销。
            KuGouMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.SPOTIFY) {
            // 同理挡在 initialize 之前：Spotify 的凭据文件与网易云 cookie 互不相干。
            com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.logout();
            return;
        }
        if (platform == MusicPlatform.APPLE) {
            // 同理挡在 initialize 之前：Apple 的 cookies.txt 与网易云 cookie 互不相干，
            // 掉进下面的 else 会把网易云账号一起注销。
            com.muoniumplayer.core.ncm.apple.AppleMusicService.logout();
            return;
        }
        initialize(OptionsUtil.getCookie());
        if (platform == MusicPlatform.QQ) {
            QQ.logout();
        } else {
            SERVICE.getNetease().clearLogin();
            CREDENTIALS.clearNetease();
            OptionsUtil.setCookie("");
            NeteaseAccountSession.clearAccount();
            try {
                com.muoniumplayer.core.settings.AccountStorage.remove(CloudMusic.COOKIE_FILE.toPath());
            } catch (java.io.IOException failure) {
                System.err.println("[Music/Netease] Could not remove credential. Check other sessions.");
            }
        }
    }

    public static boolean isLoggedIn(MusicPlatform platform) {
        if (!hasAccount(platform)) return false;
        if (platform == MusicPlatform.YOUTUBE) return YouTubeSessionStore.isLoggedIn();
        if (platform == MusicPlatform.BILIBILI) return BilibiliMusicService.isLoggedIn();
        if (platform == MusicPlatform.QISHUI) return QishuiMusicService.isLoggedIn();
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.isLoggedIn();
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.isLoggedIn();
        // 必须挡在 initializeIfNeeded 之前：Spotify 的登录态与网易云 cookie 无关，
        // 掉进下面的 内置音源层 分支会为了查登录态去初始化一整套网易云会话。
        if (platform == MusicPlatform.SPOTIFY) {
            return com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.isLoggedIn();
        }
        if (platform == MusicPlatform.APPLE) {
            return com.muoniumplayer.core.ncm.apple.AppleMusicService.isLoggedIn();
        }
        initializeIfNeeded();
        if (platform == MusicPlatform.QQ) {
            return SERVICE.getQq().getLoggedIn();
        }
        return !isBlank(SERVICE.getNetease().getCookie()) || !isBlank(OptionsUtil.getCookie());
    }

    public static String getAccountName(MusicPlatform platform) {
        if (!hasAccount(platform)) return "无需登录";
        if (platform == MusicPlatform.YOUTUBE) {
            // 匿名能搜能播，所以「未登录」不是错误状态，只是能力受限：歌词与私人歌单要登录。
            if (!YouTubeSessionStore.isLoggedIn()) return "无需登录（匿名）";
            String name = YouTubeSessionStore.snapshot().accountName;
            return name.isEmpty() ? "YouTube 账号" : name;
        }
        if (platform == MusicPlatform.BILIBILI) return BilibiliMusicService.getAccountName();
        if (platform == MusicPlatform.QISHUI) return QishuiMusicService.getAccountName();
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.getAccountName();
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.getAccountName();
        if (platform == MusicPlatform.SPOTIFY) {
            return com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.getAccountName();
        }
        if (platform == MusicPlatform.APPLE) {
            return com.muoniumplayer.core.ncm.apple.AppleMusicService.getAccountName();
        }
        if (platform == MusicPlatform.QQ) {
            return QQ.accountName();
        }
        return CloudMusic.profile == null ? (isLoggedIn(platform) ? "网易云账号" : "未登录") : CloudMusic.profile.getName();
    }

    /** 网易云头像的取图参数。原来写死 32y32，全屏歌词里的头像比那大得多，32 px 放大后是一团糊。 */
    private static final String NETEASE_AVATAR_PARAM = "?param=128y128";

    /**
     * 当前登录账号头像的远端地址；未登录或账号没有头像时返回空串。
     *
     * <p>提到这里是因为需要它的地方不止一处（侧边栏的账号行、群唱样式的右侧头像），
     * 而两处必须请出<b>同一个</b>地址：贴图位置是按账号定的，两处若请求不同尺寸就会互相覆盖。</p>
     */
    public static String getAccountAvatarUrl(MusicPlatform platform) {
        if (!hasAccount(platform)) return "";
        if (platform == MusicPlatform.YOUTUBE) return YouTubeSessionStore.snapshot().avatarUrl;
        if (platform == MusicPlatform.BILIBILI) return BilibiliMusicService.getAvatarUrl();
        if (platform == MusicPlatform.QISHUI) return QishuiMusicService.getAvatarUrl();
        if (platform == MusicPlatform.BODIAN) return BodianMusicService.getAvatarUrl();
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.getAvatarUrl();
        if (platform == MusicPlatform.SPOTIFY) {
            return com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.getAvatarUrl();
        }
        if (platform == MusicPlatform.APPLE) {
            // Apple 不提供账号头像；空串让 UI 落到字母头像兜底。
            return "";
        }
        if (platform == MusicPlatform.QQ) return QQ.getQQAvatarUrl();
        if (CloudMusic.profile == null) return "";
        String url = nonNull(CloudMusic.profile.getAvatarUrl());
        return url.isEmpty() ? "" : url + NETEASE_AVATAR_PARAM;
    }

    /** 同 {@link #getAccountAvatarUrl(MusicPlatform)}，取当前平台。 */
    public static String getAccountAvatarUrl() {
        return getAccountAvatarUrl(getCurrentPlatform());
    }

    /**
     * 当前登录账号头像的贴图位置；没有头像可下时返回 {@code null}。
     *
     * <p>返回非 {@code null} 只表示「这个账号有头像、该往这个位置放」，<b>不表示贴图已经就绪</b>。
     * 就绪判断交给 {@link com.muoniumplayer.core.rendering.texture.AccountAvatar}。</p>
     */
    public static Location getAccountAvatarLocation(MusicPlatform platform) {
        if (!hasAccount(platform)) return null;
        if (platform == MusicPlatform.YOUTUBE) return null;
        if (platform == MusicPlatform.APPLE) return null; // 无头像可下，走字母头像兜底。
        if (platform == MusicPlatform.SPOTIFY) {
            // Spotify 头像走 AccountAvatar 的远端下载路径，与 B 站 / 汽水同一形态。
            return com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.getAvatarUrl().isEmpty()
                    ? null : Location.of("muonium/textures/account/spotify_avatar.png");
        }
        if (platform == MusicPlatform.BILIBILI) {
            return BilibiliMusicService.getAvatarUrl().isEmpty()
                    ? null : Location.of("muonium/textures/account/bilibili_avatar.png");
        }
        if (platform == MusicPlatform.QISHUI) {
            String url = QishuiMusicService.getAvatarUrl();
            return QishuiMusicService.avatarLocation(QishuiMusicService.getAccountId(), url);
        }
        if (platform == MusicPlatform.BODIAN) {
            return BodianMusicService.getAvatarUrl().isEmpty()
                    ? null : Location.of("muonium/textures/account/bodian_avatar.png");
        }
        if (platform == MusicPlatform.KUGOU) return KuGouMusicService.getAvatarLocation();
        if (platform == MusicPlatform.QQ) {
            return QQ.getQQAvatarUrl().isEmpty()
                    ? null : Location.of("muonium/textures/account/qq_avatar.png");
        }
        return CloudMusic.profile == null ? null : CloudMusic.profile.getAvatarLocation();
    }

    /** 同 {@link #getAccountAvatarLocation(MusicPlatform)}，取当前平台。 */
    public static Location getAccountAvatarLocation() {
        return getAccountAvatarLocation(getCurrentPlatform());
    }

    private static void ensureCurrentPlatformLoaded() {
        if (currentPlatformLoaded) return;
        synchronized (MusicServices.class) {
            if (currentPlatformLoaded) return;
            currentPlatform = NCMPlayerConfig.getMusicSourcePlatform();
            if (GdStudioSourceSettings.isEnabled()) {
                currentPlatform = MusicPlatform.GD;
            }
            currentPlatformLoaded = true;
        }
    }

    private static void initializeIfNeeded() {
        if (!initialized) initialize(OptionsUtil.getCookie());
    }

    private static List<Music> adaptTracks(List<Track> tracks) {
        List<Music> result = new ArrayList<>();
        if (tracks == null) return result;
        for (Track track : tracks) {
            if (track != null) result.add(Music.fromMuSourceTrack(track));
        }
        return result;
    }

    private static AudioQuality mapQuality(Quality quality) {
        if (quality == Quality.LOSSLESS || quality == Quality.HIRES
                || quality == Quality.JYEFFECT || quality == Quality.JYMASTER) {
            return AudioQuality.LOSSLESS;
        }
        if (quality == Quality.HIGHER || quality == Quality.EXHIGH || quality == Quality.SKY) {
            return AudioQuality.HIGH;
        }
        return AudioQuality.STANDARD;
    }

    private static String inferFormat(String url) {
        String clean = url == null ? "" : url.toLowerCase();
        int query = clean.indexOf('?');
        if (query >= 0) clean = clean.substring(0, query);
        int dot = clean.lastIndexOf('.');
        return dot >= 0 && dot < clean.length() - 1 ? clean.substring(dot + 1) : "mp3";
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}

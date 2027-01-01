package com.muoniumplayer.core.ncm.kugou;

/**
 * 酷狗账号权益的进程内快照。
 *
 * <h3>为什么要有这一层</h3>
 * <p>{@link KuGouDevice#isVip()} 只回答「{@code vip_type} 是不是非 0」，那是一个布尔。但酷狗的会员
 * 是<b>四条独立的产品线</b>（见 {@link KuGouAccountApi.Membership}），它们对取流的意义不同：
 * 概念VIP 够解锁常规档位，蝰蛇三档要超级VIP，而概念版的「免费听」<b>不需要任何会员</b>。
 * 一个布尔表达不了这些，所以权益要单独有一份快照。</p>
 *
 * <h3>「没问到」不等于「没有」</h3>
 * <p>快照有三种状态，界面上必须分得开：</p>
 * <ul>
 *   <li><b>未查询</b>（{@code ready == false}）：刚登录、或上一次查询失败；</li>
 *   <li><b>已查询、非会员</b>（{@code ready}，四条全 false）；</li>
 *   <li><b>已查询、有会员</b>。</li>
 * </ul>
 * <p>把网络抖动当成「非会员」会把面板刷成「未开通」，也会让取流跳过本该能播的会员档——
 * 所以 {@link #membership()} 在未就绪时返回 {@code null}，调用方按「不知道」处理，
 * 而不是回一份全 false 的默认值。</p>
 *
 * <h3>线程与生命周期</h3>
 * <p>全部字段 {@code volatile}，读写无锁：写只发生在后台线程的查询回填里，读可能在渲染线程
 * （账号胶囊每帧都要读徽标文案）。换账号 / 登出时由 {@link KuGouMusicService#logout()} 与
 * 登录回调调 {@link #invalidate()} 清空，等下一次 {@link #refresh()} 回填。</p>
 */
public final class KuGouMembership {

    private static final Object LOCK = new Object();
    /** 快照有效期。权益在几分钟内不会变，但领了每日会员之后要能及时反映出来。 */
    private static final long TTL_MILLIS = 5L * 60L * 1000L;

    private static volatile KuGouAccountApi.Membership snapshot;
    private static volatile boolean ready;
    /** 快照是哪个账号的：{@code userid|token}。换账号后旧快照立刻作废，不等 invalidate 被调到。 */
    private static volatile String accountKey = "";
    private static volatile long updatedAt;
    private static volatile boolean refreshing;

    private KuGouMembership() {
    }

    /** 当前账号的权益快照；未登录、未查询或查询失败时返回 {@code null}。 */
    public static KuGouAccountApi.Membership membership() {
        KuGouAccountApi.Membership value = snapshot;
        if (value == null || !ready) return null;
        // 账号已经换了，旧快照不能再被读到：这与 invalidate() 是双保险。
        if (!accountKey.equals(currentAccountKey())) return null;
        return value;
    }

    /** 快照是否已经就绪（已查询且属于当前账号）。 */
    public static boolean isReady() {
        return membership() != null;
    }

    /** 清空快照。换账号、登出、切身份后调用。 */
    public static void invalidate() {
        synchronized (LOCK) {
            if (ready) com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.invalidateAccess();
            snapshot = null;
            ready = false;
            accountKey = "";
            updatedAt = 0L;
        }
    }

    /**
     * 同步刷新一次；快照仍在有效期内时直接返回，不发请求。
     *
     * <p><b>会打网络请求</b>，只能在后台线程调（{@code KuGouMusicService.refreshVipStatus()} 本来
     * 就在后台线程）。失败时把 {@code ready} 置回 {@code false}——保留上一次的 {@code snapshot}
     * 没有意义，因为读方只认 {@code ready}。</p>
     *
     * @return 这次刷新后的快照；没登录、仍在有效期、或查询失败时返回 {@code null}
     */
    public static KuGouAccountApi.Membership refresh() {
        if (!KuGouDevice.isLoggedIn()) return null;
        String key = currentAccountKey();
        long now = System.currentTimeMillis();
        if (ready && key.equals(accountKey) && now - updatedAt < TTL_MILLIS) return snapshot;
        synchronized (LOCK) {
            // 双检：等锁期间别的线程可能已经刷新完了。
            if (ready && key.equals(accountKey) && System.currentTimeMillis() - updatedAt < TTL_MILLIS) {
                return snapshot;
            }
            if (refreshing) return null;
            refreshing = true;
        }
        try {
            KuGouAccountApi.Membership fresh = KuGouAccountApi.membership();
            synchronized (LOCK) {
                refreshing = false;
                // 查询期间账号又换了：这份结果不属于当前账号，丢弃。
                if (!key.equals(currentAccountKey())) return null;
                if (fresh == null) {
                    ready = false;
                    return null;
                }
                boolean changed = snapshot == null || !ready || !key.equals(accountKey)
                        || snapshot.unlocksCatalog() != fresh.unlocksCatalog();
                snapshot = fresh;
                accountKey = key;
                updatedAt = System.currentTimeMillis();
                ready = true;
                if (changed) com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.invalidateAccess();
            }
            return fresh;
        } catch (Throwable throwable) {
            synchronized (LOCK) {
                refreshing = false;
                ready = false;
            }
            System.err.println("[Music/KuGou] 权益刷新失败: " + throwable.getMessage());
            return null;
        }
    }

    private static String currentAccountKey() {
        if (!KuGouDevice.isLoggedIn()) return "";
        return KuGouDevice.userId() + "|" + KuGouDevice.token();
    }

    // ── 派生判断（给取流与界面用） ──────────────────────────────────────────

    /**
     * 常规档位（128 / 320 / flac / high）的会员曲这个账号能不能拿。
     *
     * <p>权益未就绪时<b>退回旧的布尔判据</b>（{@link KuGouDevice#isVip()}）：那是登录时
     * {@code get_union_vip} 顶层字段给的结论，比「不知道」强。这样一次权益查询失败不会让
     * 会员账号突然播不了会员曲。</p>
     */
    public static boolean unlocksCatalog() {
        KuGouAccountApi.Membership value = membership();
        return value != null ? value.unlocksCatalog() : KuGouDevice.isVip();
    }

    /** 蝰蛇三档要超级VIP。权益未就绪时退回 {@link KuGouDevice#isVip()}，由上游裁决。 */
    public static boolean unlocksViper() {
        KuGouAccountApi.Membership value = membership();
        return value != null ? value.unlocksViper() : KuGouDevice.isVip();
    }

    /**
     * 音频缓存的权益世代。
     *
     * <p>酷狗缓存键原本只由「曲目 + 音质档」决定。但同一个「标准档」在概念版下可能是 mp3，
     * 也可能是免费听的 ogg——两者是<b>不同的文件</b>：非会员时落盘的 ogg，开了会员之后再点，
     * 键没变就会直接命中缓存，重新解析出的 mp3 地址被丢弃（与汽水的 {@code audioCacheEpoch}
     * 是同一类问题）。把「身份 + 是否能解锁常规档」折进键里，权益一翻旧键自然不命中，
     * 旧文件交给既有 LRU 淘汰，不需要显式失效钩子。</p>
     *
     * <p>读取全部是 volatile 快照，零阻塞；缓存键计算虽不在渲染路径，也保持不发请求。</p>
     */
    public static int audioCacheEpoch() {
        int epoch = 0;
        if (KuGouProfile.active() == KuGouProfile.CONCEPT) epoch |= 1;
        if (unlocksCatalog()) epoch |= 2;
        return epoch;
    }
}

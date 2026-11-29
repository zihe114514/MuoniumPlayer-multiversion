package com.muoniumplayer.core.ncm.kugou;

/**
 * 听歌等级的时长入账（{@code /v2/get_grade_info} 的 {@code d_sec + diff_sec} 上报模式）。
 *
 * <h3>它与 CSCC 是两件事</h3>
 * <p>酷狗侧有两条互相独立的时长通道：</p>
 * <ul>
 *   <li><b>CSCC</b>（{@link KuGouCsccReporter}）：start / end 成对的事件流，是成长值结算的依据；
 *       「这一首听了多久」。</li>
 *   <li><b>等级</b>（本类）：账号累计听歌秒数 {@code d_sec}，决定听歌等级与「听歌领会员」的进度；
 *       「这个账号一共听了多久」。</li>
 * </ul>
 * <p>两者<b>不互相替代</b>，也不该把同一段时长在 grade 上报两遍——所以这里只在周期任务里写入，
 * 不挂在 CSCC 的 end 事件上（对照 EchoMusic {@code listeningTime.ts} 的同一条注释）。</p>
 *
 * <h3>三条不能破的账本规则</h3>
 * <ol>
 *   <li><b>基线只升不降</b>。服务端按「客户端给的基线 + diff」记账。结算有延迟时 GET 回来的值
 *       会落后于本地产总账，拿它当基线会让下一次上报覆盖上一次，越报越少。所以本地维护
 *       {@code ledgerSec}：只在 GET 值<b>大于</b>账本时才对齐（说明别的设备也听了）。</li>
 *   <li><b>凑满一窗才报</b>。本地攒够 {@link #DIFF_SEC} 秒才发，每轮固定报这么多；暂停/切歌造成的
 *       零碎秒数顺延到下一窗，不报零碎值。</li>
 *   <li><b>结果不确定就丢这一窗</b>。超时的请求可能已经被记账，重试会重复计入。EchoMusic 能把
 *       「上游明确拒绝」与「网络失败」分开处理（前者保留重试），但本仓的 {@code KuGouHttp.requestBare}
 *       对两者都回 {@code null}，<b>分不开</b>——所以这里不假装分得开：上报未获接受一律丢弃，
 *       宁可少记 60 秒，也不把可能已入账的一窗再报一遍（与 CSCC「失败不重试」同一纪律）。
 *       只有「基线查询失败、POST 还没发」这一种情况保留重试，那时确定没记账。</li>
 * </ol>
 *
 * <h3>线程</h3>
 * <p>账本本身的读写都在 {@code synchronized (LEDGER)} 里；网络请求一律丢到后台线程，
 * 绝不在采样路径（可能来自音频/渲染线程）上同步发。</p>
 */
public final class KuGouListenLedger {

    /** 每窗上报的秒数。 */
    static final long DIFF_SEC = 60L;
    /** 两次尝试之间的最小间隔。采样每次都会检查是否到点，所以不需要另起定时器。 */
    private static final long MIN_INTERVAL_MILLIS = 60L * 1000L;

    private static final Object LEDGER = new Object();

    /** 本地已实听、尚未入账的毫秒数。 */
    private static long pendingMillis;
    /** 已成功上报秒数的累积基线；只随成功上报增加，绝不下调。 */
    private static long ledgerSec;
    /** 这份账属于哪个账号（{@code userid|token}）。换账号后整本作废。 */
    private static String accountKey = "";
    private static long lastAttemptAt;
    private static boolean syncing;
    /** 账本有没有从服务端取过基线。第一次入账前要先 GET 一次。 */
    private static boolean seeded;

    private KuGouListenLedger() {
    }

    /**
     * 记一笔实听时长，到点时在后台发起一次入账。
     *
     * <p>由 {@code KuGouPlaybackReporter} 在采样时调，值已经是「暂停不累计、卡顿封顶」的。
     * 本方法本身不阻塞：网络请求全部在后台线程。</p>
     *
     * @param playedMillis 本次采样到的真实播放毫秒数；非正数忽略
     */
    public static void accrue(long playedMillis) {
        if (playedMillis <= 0L) return;
        String key;
        boolean due;
        synchronized (LEDGER) {
            if (!bindAccount()) return;
            key = accountKey;
            pendingMillis += playedMillis;
            long now = System.currentTimeMillis();
            due = pendingMillis >= DIFF_SEC * 1000L
                    && !syncing && now - lastAttemptAt >= MIN_INTERVAL_MILLIS;
            if (due) {
                syncing = true;
                lastAttemptAt = now;
            }
        }
        if (due) {
            final String expected = key;
            com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(
                    () -> syncWindow(expected));
        }
    }

    /**
     * 确认账本属于当前账号；换了就整本清空。
     *
     * <p>必须在持有 {@link #LEDGER} 时调。</p>
     *
     * @return 当前已登录（账本可用）时 {@code true}
     */
    private static boolean bindAccount() {
        if (!KuGouDevice.isLoggedIn()) {
            resetLocked();
            return false;
        }
        String key = KuGouDevice.userId() + "|" + KuGouDevice.token();
        if (!key.equals(accountKey)) {
            // 换账号：上一个账号的零碎时长与基线都不能带到下一个账号去。
            resetLocked();
            accountKey = key;
        }
        return true;
    }

    private static void resetLocked() {
        pendingMillis = 0L;
        ledgerSec = 0L;
        accountKey = "";
        lastAttemptAt = 0L;
        seeded = false;
        // syncing 不在这里清：后台那次同步可能还在跑，由它自己收尾并按账号键丢弃结果。
    }

    /** 清空账本。登出时由 {@code KuGouMusicService.logout()} 调。 */
    public static void reset() {
        synchronized (LEDGER) {
            resetLocked();
        }
    }

    /** 服务端累计听歌秒数（已成功入账的本地基线）；还没对齐过时返回 {@code -1}。 */
    public static long ledgerSeconds() {
        synchronized (LEDGER) {
            return seeded ? ledgerSec : -1L;
        }
    }

    /**
     * 入账一窗：先 GET 取基线，再 POST 上报。
     *
     * @param expected 发起这次同步时的账号键；回来时账号已换则整次作废
     */
    private static void syncWindow(String expected) {
        long baseline;
        try {
            KuGouAccountApi.GradeInfo info = KuGouAccountApi.gradeInfo();
            if (info == null) {
                // 基线查询失败：POST 还没发生，这一窗原样留着，下个周期再试。
                finishSync(expected, SyncOutcome.RETRY);
                return;
            }
            baseline = info.dSec;
        } catch (Throwable throwable) {
            finishSync(expected, SyncOutcome.RETRY);
            return;
        }
        // 「确认账号没换」与「取基线」必须在同一次加锁里完成：分两次加锁的话，中间换账号
        // 会让上一个账号的基线被拿来给下一个账号上报。
        final long[] baselineHolder = new long[1];
        final boolean[] sameAccount = new boolean[1];
        synchronized (LEDGER) {
            if (!expected.equals(accountKey)) {
                sameAccount[0] = false;
            } else {
                sameAccount[0] = true;
                if (!seeded) {
                    ledgerSec = Math.max(0L, baseline);
                    seeded = true;
                } else if (baseline > ledgerSec) {
                    // 服务端比账本多：别的设备也听了，或上一次的结算到账了。只升不降。
                    ledgerSec = baseline;
                }
                baselineHolder[0] = ledgerSec;
            }
        }
        if (!sameAccount[0]) {
            finishSync(expected, SyncOutcome.ABANDON);
            return;
        }

        // reportGrade 不抛异常，也区分不了「上游明确拒绝」与「网络失败」——KuGouHttp.requestBare
        // 对两者都回 null。所以这里拿到的 false 只能读成「不确定」：按不重复计入的纪律丢掉这一窗。
        // 代价是真正的被拒也会丢 60 秒；这比把可能已记账的一窗再报一遍要安全（对照 CSCC 的
        // 「失败不重试」）。
        boolean accepted;
        try {
            accepted = KuGouAccountApi.reportGrade(baselineHolder[0], DIFF_SEC);
        } catch (Throwable throwable) {
            accepted = false;
        }
        finishSync(expected, accepted ? SyncOutcome.ACCEPTED : SyncOutcome.DROP);
    }

    private enum SyncOutcome {
        /** 上游接受：账本前进一窗。 */
        ACCEPTED,
        /** 基线查询失败（POST 尚未发生）：这一窗留着下轮重试。 */
        RETRY,
        /** 上报结果不确定（被拒或网络失败，本仓的请求层分不开）：丢弃这一窗，避免重复计入。 */
        DROP,
        /** 账号已换或已登出：整本作废。 */
        ABANDON
    }

    private static void finishSync(String expected, SyncOutcome outcome) {
        synchronized (LEDGER) {
            syncing = false;
            if (!expected.equals(accountKey)) return; // 换了账号，结果不属于当前账本
            switch (outcome) {
                case ACCEPTED:
                    ledgerSec += DIFF_SEC;
                    pendingMillis -= DIFF_SEC * 1000L;
                    break;
                case RETRY:
                    break;
                case DROP:
                    pendingMillis -= DIFF_SEC * 1000L;
                    break;
                case ABANDON:
                    resetLocked();
                    break;
                default:
                    break;
            }
            if (pendingMillis < 0L) pendingMillis = 0L;
        }
    }
}

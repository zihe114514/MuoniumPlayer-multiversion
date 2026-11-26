package com.muoniumplayer.core.ncm.kugou;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 酷狗账号权益、概念版免费听与 ogg 放行的回归：只跑纯逻辑与源码协议不变量，不访问网络。
 *
 * <p>与 {@link KuGouAuthStreamTest} 同一立场。这里钉的是三件「写错了界面照样能点、只是结果不对」
 * 的事——它们在运行期不报错，单元测试之外没有任何东西会拦：</p>
 * <ol>
 *   <li><b>会员是四条产品线</b>，不是一个布尔；「没问到」不能被读成「不是会员」；</li>
 *   <li><b>免费听用的是另一个文件</b>（{@code ogg_128_hash}），而且那个文件是 ogg 容器；</li>
 *   <li><b>权益变了缓存键要跟着变</b>，否则非会员时落盘的 ogg 会在开通会员后继续被命中。</li>
 * </ol>
 */
@DisplayName("酷狗账号权益、免费听与 ogg 放行")
class KuGouMembershipTest {

    private static final Path KUGOU = ProjectPaths.sharedJava()
            .resolve("com/muoniumplayer/core/ncm/kugou");
    private static final Path MUSIC = ProjectPaths.sharedJava()
            .resolve("com/muoniumplayer/core/ncm/music");
    private static final Path SCREENS = ProjectPaths.sharedJava()
            .resolve("com/muoniumplayer/core/screens/ncm");

    private static String read(Path folder, String fileName) throws Exception {
        Path path = folder.resolve(fileName);
        assertTrue(Files.isRegularFile(path), "missing " + path);
        // 工作区的 EOL 按文件混用；静态回归比的是结构，行尾风格不该影响结果。
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    // ──────────────────────────── 四条产品线 ────────────────────────────

    @Test
    @DisplayName("超级VIP 是 user_type 的一个位，豪华VIP 是 vip_type==6，概念/畅听看 busi_vip[]")
    void membershipParsesFourProductLines() {
        JsonObject root = json("{\"status\":1,\"error_code\":0,\"data\":{"
                + "\"vip_type\":6,\"user_type\":17,"
                + "\"vip_end_time\":\"2026-10-06 08:31:40\",\"su_vip_end_time\":\"2027-01-01 00:00:00\","
                + "\"busi_vip\":["
                + "{\"product_type\":\"svip\",\"is_vip\":1,\"vip_end_time\":\"2026-12-31 23:59:59\"},"
                + "{\"product_type\":\"tvip\",\"is_vip\":0},"
                + "{\"product_type\":\"dvip\",\"is_vip\":1}"
                + "]}}");

        KuGouAccountApi.Membership membership = KuGouAccountApi.parseMembership(root);

        assertNotNull(membership, "status=1 且 data 有内容时要解析出结果");
        assertTrue(membership.superVip, "user_type=17 即 bit4 置位：超级VIP");
        assertTrue(membership.deluxeVip, "vip_type=6：豪华VIP");
        assertTrue(membership.conceptVip, "busi_vip 里 product_type=svip 且 is_vip=1：概念VIP");
        assertFalse(membership.musicVip, "tvip 的 is_vip=0：畅听VIP 未生效");
        assertTrue(membership.unlocksCatalog(), "超级/豪华/概念任一即解锁常规档位");
        assertTrue(membership.unlocksViper(), "蝰蛇三档要超级VIP，这里正好有");
        // 顺序固定为「超级 → 豪华 → 概念 → 畅听」，面板按这个顺序逐行画。
        assertEquals(3, membership.activeProducts.size(), "dvip 产品线不单独成行：豪华已由 vip_type 表达");
        assertEquals("超级VIP", membership.activeProducts.get(0).label);
        assertEquals("豪华VIP", membership.activeProducts.get(1).label);
        assertEquals("概念VIP", membership.activeProducts.get(2).label);
        // 到期时间取各条里最晚的那个；格式是 yyyy-MM-dd HH:mm:ss，字典序即时间序。
        assertEquals("2027-01-01 00:00:00", membership.expiresAt, "最晚到期的是超级VIP那一条");
    }

    @Test
    @DisplayName("只有概念VIP 的账号：vip_type 不是 6、也没有超级位，但它确实能听会员曲")
    void conceptVipOnlyAccountUnlocksCatalog() {
        JsonObject root = json("{\"status\":1,\"data\":{"
                + "\"vip_type\":3,\"user_type\":0,"
                + "\"busi_vip\":[{\"product_type\":\"svip\",\"is_vip\":1,\"vip_end_time\":\"2026-11-11 00:00:00\"}]"
                + "}}");

        KuGouAccountApi.Membership membership = KuGouAccountApi.parseMembership(root);

        assertNotNull(membership);
        assertFalse(membership.superVip);
        assertFalse(membership.deluxeVip);
        assertTrue(membership.conceptVip);
        // 这正是旧的布尔判据会漏掉的那类账号：vip_type 非 0 但不是 6，旧代码只认「非 0」。
        assertTrue(membership.unlocksCatalog(), "概念VIP 够解锁常规档位");
        assertFalse(membership.unlocksViper(), "但蝰蛇三档仍然要超级VIP");
        assertEquals(1, membership.activeProducts.size());
    }

    @Test
    @DisplayName("已查询、非会员：四条全 false，但仍然是「已就绪」，不是「不知道」")
    void nonVipIsAKnownAnswer() {
        JsonObject root = json("{\"status\":1,\"data\":{\"vip_type\":0,\"user_type\":0,\"busi_vip\":[]}}");

        KuGouAccountApi.Membership membership = KuGouAccountApi.parseMembership(root);

        assertNotNull(membership, "全 0 是一个明确的回答，不能返回 null");
        assertFalse(membership.anyVip());
        assertFalse(membership.unlocksCatalog());
        assertTrue(membership.activeProducts.isEmpty());
        assertEquals("", membership.expiresAt);
    }

    @Test
    @DisplayName("空响应、status!=1、或 data 里三个来源都没有：一律返回 null（「没问到」≠「非会员」）")
    void incompleteResponseIsUnknownNotNonVip() {
        assertNull(KuGouAccountApi.parseMembership(null), "没有响应");
        assertNull(KuGouAccountApi.parseMembership(json("{\"status\":0,\"data\":{\"vip_type\":0}}")),
                "status=0 是业务失败");
        assertNull(KuGouAccountApi.parseMembership(json("{\"status\":1}")), "没有 data");
        assertNull(KuGouAccountApi.parseMembership(json("{\"status\":1,\"data\":{\"nickname\":\"x\"}}")),
                "data 里三个来源一个都没有：把这种响应当成「非会员」会让一次抖动把面板刷成未开通");
        assertNull(KuGouAccountApi.parseMembership(
                json("{\"status\":1,\"data\":{\"vip_type\":null,\"user_type\":null,\"busi_vip\":null}}")),
                "三个来源全是 null 同样不算回答");
    }

    @Test
    @DisplayName("busi_vip 里 is_vip 缺失或不是 1 时不算生效")
    void busiVipRequiresIsVipOne() {
        JsonObject root = json("{\"status\":1,\"data\":{\"busi_vip\":["
                + "{\"product_type\":\"svip\"},"
                + "{\"product_type\":\"tvip\",\"is_vip\":\"1\"}"
                + "]}}");

        KuGouAccountApi.Membership membership = KuGouAccountApi.parseMembership(root);

        assertNotNull(membership);
        assertFalse(membership.conceptVip, "缺 is_vip 不算生效");
        assertTrue(membership.musicVip, "is_vip 以字符串 \"1\" 给出时也要认：上游的字段类型不稳定");
    }

    // ──────────────────────────── 免费听的 ogg hash ────────────────────────────

    @Test
    @DisplayName("免费听的 hash 在 trans_param 里，与 128 档的 mp3 hash 不是同一个文件")
    void freeListenHashComesFromTransParam() {
        JsonObject node = json("{"
                + "\"hash\":\"" + "A".repeat(32) + "\","
                + "\"trans_param\":{"
                + "\"ogg_128_hash\":\"" + "B".repeat(32) + "\","
                + "\"ogg_320_hash\":\"" + "C".repeat(32) + "\""
                + "}}");
        KuGouMusicApi.Privilege privilege = new KuGouMusicApi.Privilege();

        KuGouMusicApi.parseFreeListenHashes(node, privilege);

        assertEquals("b".repeat(32), privilege.freeListenOggHash, "统一成小写");
        assertEquals("c".repeat(32), privilege.ogg320Hash);
        assertTrue(privilege.hasFreeListen());
    }

    @Test
    @DisplayName("没有 trans_param、或值不是 32 位十六进制时，免费听 hash 留空而不是乱填")
    void freeListenHashStaysEmptyWhenAbsentOrInvalid() {
        KuGouMusicApi.Privilege absent = new KuGouMusicApi.Privilege();
        KuGouMusicApi.parseFreeListenHashes(json("{\"hash\":\"AAAA\"}"), absent);
        assertEquals("", absent.freeListenOggHash);
        assertFalse(absent.hasFreeListen());

        KuGouMusicApi.Privilege invalid = new KuGouMusicApi.Privilege();
        KuGouMusicApi.parseFreeListenHashes(json("{\"trans_param\":{"
                + "\"ogg_128_hash\":\"not-a-hash\",\"ogg_320_hash\":\"123\"}}"), invalid);
        assertEquals("", invalid.freeListenOggHash, "不是 32 位十六进制就不能当 hash 用");
        assertEquals("", invalid.ogg320Hash);

        // null 入参不许抛：解析器会被塞进各种残缺的响应。
        KuGouMusicApi.parseFreeListenHashes(null, new KuGouMusicApi.Privilege());
        KuGouMusicApi.parseFreeListenHashes(json("{}"), null);
    }

    @Test
    @DisplayName("资源级错误码 _errno 原样记下（6 表示 mediastore 已下架索引）")
    void resourceErrnoIsRecorded() {
        KuGouMusicApi.Privilege privilege = new KuGouMusicApi.Privilege();
        KuGouMusicApi.parseFreeListenHashes(json("{\"_errno\":6}"), privilege);
        // parseFreeListenHashes 只管 hash；错误码在 parsePrivilege 里归档，这里只钉默认值不被它误改。
        assertEquals(-1, privilege.resourceErrno, "没经过 parsePrivilege 时保持「未知」");
    }

    // ──────────────────────────── 源码协议不变量 ────────────────────────────

    @Test
    @DisplayName("ogg 不再被当成「不可用」弃掉：宿主容器白名单早就含 ogg/opus")
    void oggIsAcceptedNotDiscarded() throws Exception {
        String auth = read(KUGOU, "KuGouAuth.java");
        assertFalse(auth.contains("播放链路不支持，降级下一档"),
                "这条弃用逻辑会把概念版的 128/320 两档一起关死：非会员的免费听与会员的高品质都拿不到");
        assertTrue(auth.contains("if (isOggFormat(format, url)) format = \"ogg\";"),
                "交付 ogg 时把格式记成 ogg，让缓存按真实容器落盘");
        assertTrue(auth.contains("need_ogg\", \"1\""), "need_ogg=1 仍是概念版客户端的原生行为，不改");

        String music = read(MUSIC, "dto/Music.java");
        assertTrue(music.contains("|| \"ogg\".equals(type) || \"opus\".equals(type)"),
                "Music.isSupportedFormat 必须放行 ogg/opus：否则 ogg 流会在 normalizePlayUrl 被整条丢弃");
        String containers = read(MUSIC, "AudioContainerSupport.java");
        assertTrue(containers.contains("\"ogg\", \"opus\""),
                "解码能力由 AudioContainerSupport 的白名单与下载后的 native 探测背书，这是放行的前提");
    }

    @Test
    @DisplayName("交付身份校验不因为放行 ogg 而松动：判据仍是「交付的 hash 等于请求的 hash」")
    void deliveryCheckStillAppliesToOgg() throws Exception {
        String auth = read(KUGOU, "KuGouAuth.java");
        int oggAccept = auth.indexOf("if (isOggFormat(format, url)) format = \"ogg\";");
        int deliveryCheck = auth.indexOf("String delivered = deliveredHashOf(root, url);");
        assertTrue(oggAccept > 0 && deliveryCheck > oggAccept,
                "交付校验必须在「接受 ogg」之后：放行的是容器，不是「随便给个文件都要」");
        assertTrue(auth.contains("if (!delivered.isEmpty() && !delivered.equals(cleanHash))"),
                "判据不变：请求 ogg_128_hash 就该交付它，换成了别的文件照样弃用");
    }

    @Test
    @DisplayName("标准版身份的 auth 链路排在 /v5/url 全档失败之后；概念版仍是 auth 优先")
    void authLadderOrdering() throws Exception {
        String api = read(KUGOU, "KuGouMusicApi.java");
        int start = api.indexOf("public static Stream songUrl(Track track, KuGouQuality requested)");
        int end = api.indexOf("private static Stream resolveAuthLadder", start);
        assertTrue(start > 0 && end > start, "找不到 songUrl(Track, KuGouQuality) 的方法体");
        String ladder = api.substring(start, end);

        // 概念版的 auth 优先（既有行为，原样保留）。
        assertTrue(ladder.contains("KuGouProfile.active() == KuGouProfile.CONCEPT"));
        assertTrue(ladder.contains("isKuGouAuthStreamEnabled()"));
        int authFirst = ladder.indexOf("KuGouAuth.resolveViaAuth(track, lower, quality.key())");
        int gateway = ladder.indexOf("resolveViaGateway(track, lower, quality.key())");
        assertTrue(authFirst > 0 && gateway > authFirst, "概念版：同一档内 auth 先行、/v5/url 兜底");

        // 标准版的二次兜底：必须在最后一发 /v5/url 之后，且概念版不再重复。
        int lastGateway = ladder.lastIndexOf("resolveViaGateway(track, lower, \"128\")");
        int authLadder = ladder.indexOf("return resolveAuthLadder(track, requested);");
        assertTrue(lastGateway > 0 && authLadder > lastGateway,
                "标准版的 auth 兜底排在所有已验证路径之后：那条链路对标准版没有实测结论");
        assertTrue(ladder.contains("if (authFirst) return null;"),
                "概念版的 auth 主路径已经优先试过，不要再走一遍二次兜底");
    }

    @Test
    @DisplayName("免费听：概念版身份 + 探到了 ogg hash 时，用那个 hash 走 auth 链路，而不是被跳档逻辑略过")
    void freeListenIsTriedBeforeVipSkip() throws Exception {
        String api = read(KUGOU, "KuGouMusicApi.java");
        int start = api.indexOf("public static Stream songUrl(Track track, KuGouQuality requested)");
        int end = api.indexOf("private static Stream resolveAuthLadder", start);
        String ladder = api.substring(start, end);

        int free = ladder.indexOf("KuGouAuth.resolveViaAuth(track, track.freeListenOggHash,");
        int skip = ladder.indexOf("if (isVipLockedForCurrentAccount(track, quality)) continue;");
        assertTrue(free > 0, "要有免费听分支");
        assertTrue(skip > free, "免费听必须在「非会员跳过会员档」之前：否则非会员永远走不到这个分支");
        assertTrue(ladder.contains("quality == KuGouQuality.STANDARD && authFirst"),
                "只有标准档有免费听，且只有概念版身份（authFirst）才有这条权益");
    }

    @Test
    @DisplayName("概念版身份下不论目标档位都要探一次权益：免费听的 hash 只在探测里带回来")
    void conceptProfileAlwaysProbesQualities() throws Exception {
        String service = read(MUSIC, "KuGouMusicService.java");
        assertTrue(service.contains(
                        "if (target.rank() > KuGouQuality.FLAC.rank() || concept) probeQualities(track);"),
                "非会员恰恰听的是标准档；只在高档位才探的话免费听永远拿不到它的 hash");
        assertTrue(service.contains("boolean concept = KuGouProfile.active() == KuGouProfile.CONCEPT;"));
        // 探测结果要真的合并进曲目，否则主循环读到的 freeListenOggHash 永远是空串。
        assertTrue(service.contains("mergeFreeListen(track, value);"), "首次探测后合并");
        assertTrue(service.contains("mergeFreeListen(track, cached);"), "命中缓存时也要合并");
    }

    @Test
    @DisplayName("权益世代进了酷狗的音频缓存键：免费听的 ogg 与会员的 mp3 不能共用一个键位")
    void audioCacheKeyCarriesMembershipEpoch() throws Exception {
        String cloud = read(MUSIC, "CloudMusic.java");
        // 既有守卫钉的子串必须原样保留（见 KuGouStaticTest.kuGouCacheEpochIsWired）。
        assertTrue(cloud.contains("song.isKuGou() ? KuGouMusicApi.AUDIO_CACHE_EPOCH"));
        assertTrue(cloud.contains("KuGouMembership.audioCacheEpoch()"),
                "权益世代要真的拼进键里");
        assertTrue(cloud.contains("\"e\" + com.muoniumplayer.core.ncm.kugou.KuGouMembership.audioCacheEpoch() + \"_\""),
                "世代段与前后段之间要有分隔符：不加分隔符的话 kg2 与世代数字会拼成别的组合");
        assertFalse(cloud.contains("? \"pv_\" : \"\");\n                    + (song.isApple()"),
                "audioCachePrefix 不许残留重复行");

        String membership = read(KUGOU, "KuGouMembership.java");
        assertTrue(membership.contains("if (KuGouProfile.active() == KuGouProfile.CONCEPT) epoch |= 1;"),
                "身份进世代：同一个标准档在两种身份下是不同的文件");
        assertTrue(membership.contains("if (unlocksCatalog()) epoch |= 2;"),
                "能否解锁常规档进世代：开通会员后不该继续命中非会员时落盘的 ogg");
    }

    @Test
    @DisplayName("「没问到」时权益判断退回旧的布尔判据，不让一次查询失败把会员账号打回非会员")
    void membershipFallsBackToBooleanWhenNotReady() throws Exception {
        String membership = read(KUGOU, "KuGouMembership.java");
        assertTrue(membership.contains("return value != null ? value.unlocksCatalog() : KuGouDevice.isVip();"),
                "常规档：未就绪时退回 vip_type 布尔");
        assertTrue(membership.contains("return value != null ? value.unlocksViper() : KuGouDevice.isVip();"),
                "蝰蛇档：未就绪时同样退回，由上游裁决");
        assertTrue(membership.contains("if (value == null || !ready) return null;"),
                "快照未就绪时 membership() 返回 null，而不是一份全 false 的默认值");
        assertTrue(membership.contains("if (!accountKey.equals(currentAccountKey())) return null;"),
                "换了账号后旧快照立刻作废，不等 invalidate 被调到");
    }

    // ──────────────────────────── 界面接线 ────────────────────────────

    @Test
    @DisplayName("侧栏账号胶囊与账号面板的会员标都对酷狗亮了，且与权益快照同源")
    void membershipBadgeIsWiredForKuGou() throws Exception {
        String bar = read(SCREENS.resolve("panels"), "NavigateBar.java");
        assertTrue(bar.contains("if (platform == MusicPlatform.KUGOU) {\n            return KuGouMusicService.membershipBadgeText();"),
                "账号胶囊：酷狗要有自己的徽标分支");
        String overlay = read(SCREENS, "AccountManagerOverlay.java");
        assertTrue(overlay.contains(
                        "return NeteaseMusicService.isLoggedIn(platform) && KuGouMusicService.membershipBadgeText() != null;"),
                "账号面板：酷狗会员不许再掉进 isNeteaseVip 的默认档（对非网易云恒 false）");
        String service = read(MUSIC, "KuGouMusicService.java");
        assertTrue(service.contains("if (membership.superVip) return \"SVIP\";"),
                "徽标优先级：超级 → 豪华 → 概念 → 畅听，只亮最高那一级");
        assertTrue(service.contains("return KuGouDevice.isVip() ? \"VIP\" : null;"),
                "权益未就绪时退回布尔判据：一次查询失败不该让会员丢了徽标");
    }

    @Test
    @DisplayName("权益分区：高度与挂载同源，且高度已累加进页高（漏算会被页脚盖住）")
    void benefitBlockHeightIsAccountedFor() throws Exception {
        String overlay = read(SCREENS, "AccountManagerOverlay.java");
        assertTrue(overlay.contains("if (benefitVisible()) content += SECTION_GAP + benefitBlockHeight();"),
                "构建期算页高时要累加权益分区");
        assertTrue(overlay.contains("benefitBlock(strip(feed, benefitBlockHeight()), platform);"),
                "挂进滚动区时用的是同一个高度函数");
        assertTrue(overlay.contains("benefitBlockHeight() - SECTION_LABEL_BLOCK"),
                "卡片高度 = 分区高度 - 分区标题高度");
        // 免费听那一行画不画、算不算高度，必须是同一个判据——各写一遍迟早错位。
        // 1 处定义 + 2 处调用（高度、隐藏），一共 3 次。
        assertTrue(overlay.contains("freeListen.setHidden(!benefitShowsFreeListen());"));
        assertTrue(overlay.contains("if (benefitShowsFreeListen()) card += BENEFIT_RULE_GAP + BENEFIT_LINE;"));
        assertEquals(3, countOf(overlay, "benefitShowsFreeListen()"),
                "判据只许有一处定义、两处调用：多出来的那一处就是「各写了一遍」的开头");
        // 渲染线程不许发请求：权益分区只读快照。
        String block = slice(overlay, "private void benefitBlock(final Panel row, final MusicPlatform platform)",
                "private static String benefitProductName(int line)");
        assertFalse(block.contains("refreshVipStatus"), "面板跑在渲染线程，不许触发网络请求");
        assertFalse(block.contains("refreshAccountDetail"), "同上");
        assertFalse(block.contains("KuGouAccountApi.membership()"), "同上");
    }

    @Test
    @DisplayName("权益快照只在后台线程回填，登出与换账号都清")
    void membershipLifecycle() throws Exception {
        String service = read(MUSIC, "KuGouMusicService.java");
        // 写：refreshVipStatus 跑在扫码轮询的后台线程里。
        assertTrue(service.contains("com.muoniumplayer.core.ncm.kugou.KuGouMembership.refresh();"));
        // refreshVipStatus() 是 logout() 之后的第一个方法：终点锚点必须是logout() 之后真实存在的东西。
        String logout = slice(service, "public static void logout()",
                "public static void refreshVipStatus()");
        assertTrue(logout.contains("KuGouMembership.invalidate();"), "登出要清权益快照");
        assertTrue(logout.contains("KuGouListenLedger.reset();"), "登出要清听歌账本");
        assertTrue(logout.contains("clearAccountDetail();"), "登出要清资料与等级快照");
        String changed = slice(service, "private static void afterAccountChanged()",
                "public static String dynamicCoverUrl(Music music)");
        assertTrue(changed.contains("KuGouMembership.invalidate();"), "换账号要清权益快照");
        assertTrue(changed.contains("clearAccountDetail();"), "换账号要清资料与等级快照");
        assertTrue(changed.contains("MultiThreadingUtil.runAsync(KuGouMusicService::refreshAccountDetail)"),
                "资料刷新要打两次网络，必须在后台线程");
    }

    @Test
    @DisplayName("听歌账本挂在采样路径上，且采样路径不同步发网络")
    void listenLedgerIsFedBySampling() throws Exception {
        String reporter = read(MUSIC, "KuGouPlaybackReporter.java");
        assertTrue(reporter.contains("com.muoniumplayer.core.ncm.kugou.KuGouListenLedger.accrue(step / 1_000_000L);"),
                "实听时长要喂给等级账本");
        String sample = slice(reporter, "private static void sampleLocked(", "private static boolean isEligible(");
        assertFalse(sample.contains("KuGouAccountApi."), "采样可能来自音频/渲染线程：这里只记账，网络由账本丢到后台");
        String ledger = read(KUGOU, "KuGouListenLedger.java");
        assertTrue(ledger.contains("MultiThreadingUtil.runAsync("), "账本的网络请求一律在后台线程");
        assertTrue(ledger.contains("else if (baseline > ledgerSec)"), "基线只升不降：GET 值大于账本才对齐");
        assertTrue(ledger.contains("pendingMillis >= DIFF_SEC * 1000L"), "攒够一窗才报，不报零碎秒数");
    }

    // ──────────────────────────── 工具 ────────────────────────────

    /** 取 [start, end) 之间的一段；找不到标记直接失败，免得断言悄悄作用在整份文件上。 */
    private static String slice(String text, String start, String end) {
        int from = text.indexOf(start);
        assertTrue(from >= 0, "起点没找到：" + start);
        int to = text.indexOf(end, from + start.length());
        assertTrue(to > from, "终点没找到或在起点之前：" + end);
        return text.substring(from, to);
    }

    private static int countOf(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) count++;
        return count;
    }
}

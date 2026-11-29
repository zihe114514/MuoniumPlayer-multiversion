package com.muoniumplayer.core.ncm.kugou;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 酷狗账号侧接口：会员产品线、听歌等级、账号资料。
 *
 * <h3>为什么不并进 {@link KuGouMusicApi}</h3>
 * <p>那一类是「内容」（搜索、歌单、取流），这一类是「这个账号是谁、有什么权益、听了多久」。
 * 消费方也不同：权益给取流编排与账号面板用，等级只给面板用。分开放，改取流时不会碰到权益，
 * 反过来也一样。</p>
 *
 * <h3>会员是四条产品线，不是一个布尔</h3>
 * <p>{@code /v1/get_union_vip} 一次回答四件事（对照 EchoMusic {@code accountVip.ts} 的口径）：</p>
 * <ul>
 *   <li><b>超级VIP</b>：{@code user_type} 按位含 16；</li>
 *   <li><b>豪华VIP</b>：{@code vip_type == 6}；</li>
 *   <li><b>概念VIP</b>：{@code busi_vip[]} 里 {@code product_type == "svip"} 且 {@code is_vip == 1}；</li>
 *   <li><b>畅听VIP</b>：同上但 {@code product_type == "tvip"}。</li>
 * </ul>
 * <p>它们对取流的意义各不相同：概念VIP 够解锁常规档位，蝰蛇三档（臻品系列）要超级VIP。
 * 只看 {@code vip_type != 0} 会把「有概念VIP」与「有超级VIP」混成同一件事。</p>
 *
 * <h3>失败约定</h3>
 * <p>与 {@link KuGouMusicApi} 一致：失败返回 {@code null}，不抛异常。调用方把 {@code null}
 * 读成「这次没问到」，而不是「没有会员」——两者在界面上必须分开。</p>
 */
public final class KuGouAccountApi {

    private KuGouAccountApi() {
    }

    /** 一次会员查询的结果。四个布尔互相独立：一个账号可以同时有多条产品线在生效。 */
    public static final class Membership {
        public final boolean superVip;
        public final boolean deluxeVip;
        public final boolean conceptVip;
        public final boolean musicVip;
        /** 四条产品线里最晚的到期时间原文（形如 {@code 2026-10-06 08:31:40}）；都没有时为空串。 */
        public final String expiresAt;
        /** 逐条生效中的产品线，顺序固定为「超级 → 豪华 → 概念 → 畅听」，给面板逐行画。 */
        public final java.util.List<Product> activeProducts;

        Membership(boolean superVip, boolean deluxeVip, boolean conceptVip, boolean musicVip,
                   String expiresAt, java.util.List<Product> activeProducts) {
            this.superVip = superVip;
            this.deluxeVip = deluxeVip;
            this.conceptVip = conceptVip;
            this.musicVip = musicVip;
            this.expiresAt = expiresAt == null ? "" : expiresAt;
            this.activeProducts = java.util.Collections.unmodifiableList(
                    new java.util.ArrayList<Product>(activeProducts));
        }

        public boolean anyVip() {
            return superVip || deluxeVip || conceptVip || musicVip;
        }

        /**
         * 常规档位（128 / 320 / flac / high）的会员曲能不能拿。
         *
         * <p>与 EchoMusic 的 {@code QualityMembership.concept} 同口径：超级或豪华天然覆盖概念版权益，
         * 所以三者任一即算。</p>
         */
        public boolean unlocksCatalog() {
            return superVip || deluxeVip || conceptVip;
        }

        /** 蝰蛇三档（{@code viper_*}）要超级VIP；豪华与概念VIP 都不够。 */
        public boolean unlocksViper() {
            return superVip;
        }
    }

    /** 一条生效中的产品线。 */
    public static final class Product {
        /** {@code suvip} / {@code dvip} / {@code svip} / {@code tvip}。 */
        public final String type;
        public final String label;
        public final String expiresAt;

        Product(String type, String label, String expiresAt) {
            this.type = type;
            this.label = label;
            this.expiresAt = expiresAt == null ? "" : expiresAt;
        }
    }

    /**
     * 查当前账号的会员产品线。
     *
     * <p>参数照抄 {@code youth_union_vip.js}：{@code busi_type=concept}、
     * {@code opt_product_types=dvip,qvip}、{@code product_type=svip}。多带后两个是为了让上游按产品线
     * 拆开回 {@code busi_vip[]}；不带时某些账号上仍在生效的产品线会被顶层字段盖住。</p>
     *
     * @return 未登录、请求失败或响应不完整时返回 {@code null}
     */
    public static Membership membership() {
        if (!KuGouDevice.isLoggedIn()) return null;
        Map<String, String> params = KuGouHttp.deviceParams();
        params.put("busi_type", "concept");
        params.put("opt_product_types", "dvip,qvip");
        params.put("product_type", "svip");
        JsonObject root = KuGouHttp.get(KuGouHttp.VIP, "/v1/get_union_vip", params, KuGouHttp.Sign.ANDROID);
        return parseMembership(root);
    }

    /**
     * 把 {@code get_union_vip} 的响应解析成产品线。
     *
     * <p>包级可见只为了单测：直接喂 JSON 断言四条产品线的归档结果。</p>
     *
     * <p>「响应不完整」的判据与 EchoMusic 的 {@code parseQualityMembership} 一致：{@code status != 1}
     * 或 {@code data} 里三个来源（{@code vip_type} / {@code user_type} / {@code busi_vip}）一个都没有，
     * 都返回 {@code null}。把空响应当成「非会员」会让一次网络抖动把面板刷成「未开通」。</p>
     */
    static Membership parseMembership(JsonObject root) {
        if (root == null || integer(root, "status") != 1) return null;
        JsonObject data = object(root, "data");
        if (data == null) return null;
        boolean hasType = data.has("vip_type") && !data.get("vip_type").isJsonNull();
        boolean hasUserType = data.has("user_type") && !data.get("user_type").isJsonNull();
        boolean hasBusi = data.has("busi_vip") && !data.get("busi_vip").isJsonNull();
        if (!hasType && !hasUserType && !hasBusi) return null;

        // 超级VIP 是 user_type 的一个位；Java 的 & 对负数也成立，所以不必先判非负。
        boolean superVip = (integer(data, "user_type") & 16) != 0;
        boolean deluxeVip = integer(data, "vip_type") == 6;

        java.util.List<Product> products = new java.util.ArrayList<Product>();
        if (superVip) products.add(new Product("suvip", "超级VIP", firstText(data, "su_vip_end_time")));
        if (deluxeVip) products.add(new Product("dvip", "豪华VIP", firstText(data, "vip_end_time")));
        boolean conceptVip = addBusiProduct(data, "svip", "概念VIP", products);
        boolean musicVip = addBusiProduct(data, "tvip", "畅听VIP", products);

        String latest = "";
        for (Product product : products) {
            if (product.expiresAt.isEmpty()) continue;
            // 到期时间是 {@code yyyy-MM-dd HH:mm:ss}，字典序即时间序，直接比字符串即可。
            if (latest.isEmpty() || product.expiresAt.compareTo(latest) > 0) latest = product.expiresAt;
        }
        return new Membership(superVip, deluxeVip, conceptVip, musicVip, latest, products);
    }

    /** {@code busi_vip[]} 里找一条 {@code product_type} 对得上且 {@code is_vip == 1} 的产品线。 */
    private static boolean addBusiProduct(JsonObject data, String productType, String label,
                                          java.util.List<Product> out) {
        com.google.gson.JsonArray busi = array(data, "busi_vip");
        if (busi == null) return false;
        for (JsonElement element : busi) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (!productType.equals(text(item, "product_type"))) continue;
            if (integer(item, "is_vip") != 1) continue;
            out.add(new Product(productType, label, firstText(item, "vip_end_time")));
            return true;
        }
        return false;
    }

    // ── 听歌等级 ────────────────────────────────────────────────────────────

    /**
     * 等级接口用的客户端版本与校验盐。对照 {@code user_grade_info.js}：这条端点<b>不</b>跟随身份默认的
     * {@code clientver}，而是写死 {@code 10597}，校验 {@code key} 也用它来算。
     */
    static final String GRADE_CLIENT_VER = "10597";
    static final String GRADE_APP_ID = "3116";
    private static final String GRADE_HOST = "http://userinfo.user.kugou.com";
    private static final String GRADE_USER_AGENT_SUFFIX = "get_user_grade_info";

    /** 听歌等级信息。{@code dSec} 是服务端累计听歌秒数；拿不到的字段保持默认值。 */
    public static final class GradeInfo {
        /** 服务端累计听歌秒数。 */
        public final long dSec;
        /** 当前等级；上游没给时为 {@code -1}。 */
        public final int grade;
        /** 当前等级积分与升到下一级还差多少；上游没给时为 {@code -1}。 */
        public final long currentPoint;
        public final long gradePoint;

        GradeInfo(long dSec, int grade, long currentPoint, long gradePoint) {
            this.dSec = dSec;
            this.grade = grade;
            this.currentPoint = currentPoint;
            this.gradePoint = gradePoint;
        }
    }

    /**
     * 查听歌等级（累计时长 / 等级 / 积分）。
     *
     * <p>这是 {@code /v2/get_grade_info} 的<b>查询</b>模式。它不带 Android 签名，鉴权靠请求体里的
     * {@code key}（{@code MD5(appid + appkey + clientver + clienttime)}）与 RSA 加密的 {@code p}
     * （明文 {@code {"clienttime":…,"userid":…}}）。请求头要带 {@code KG-THash}/{@code KG-RC}/{@code KG-Rec}，
     * 但<b>不能</b>带 {@code KuGouHttp} 默认那一整套 {@code kg-*} 头——参考实现是逐个显式给的。</p>
     *
     * @return 未登录或请求失败返回 {@code null}
     */
    public static GradeInfo gradeInfo() {
        if (!KuGouDevice.isLoggedIn()) return null;
        long clientTime = System.currentTimeMillis() / 1000L;
        String innerJson = "{\"clienttime\":" + clientTime + ",\"userid\":" + KuGouDevice.userId() + "}";
        String p = KuGouCrypto.rsaEncryptLiteHexUpper(innerJson);
        if (p.isEmpty()) return null;

        JsonObject body = new JsonObject();
        body.addProperty("mid", KuGouDevice.mid());
        body.addProperty("type", 1);
        body.addProperty("uuid", KuGouDevice.guid());
        body.addProperty("userid", KuGouDevice.userId());
        body.addProperty("p", p);
        body.addProperty("appid", GRADE_APP_ID);
        body.addProperty("clientver", GRADE_CLIENT_VER);
        body.addProperty("clienttime", clientTime);
        body.addProperty("key", KuGouSign.md5(GRADE_APP_ID + KuGouProfile.CONCEPT.signSalt()
                + GRADE_CLIENT_VER + clientTime));

        JsonObject root = gradeRequest(body);
        if (root == null || integer(root, "status") != 1) return null;
        JsonObject data = object(root, "data");
        if (data == null) return null;
        return new GradeInfo(longOr(data, 0L, "d_sec"),
                integerOr(data, -1, "p_grade"),
                longOr(data, -1L, "p_current_point"),
                longOr(data, -1L, "p_grade_point"));
    }

    /**
     * 上报一段新增听歌时长（{@code d_sec + diff_sec} 模式）。
     *
     * <p>{@code dSec} 是「服务端当前累计」的基线，{@code diffSec} 是本次新增。{@code p} 的明文是
     * {@code {"token":…,"md5":…}}，其中 {@code md5 = MD5(d_sec + diff_sec + y_type + m_type)}；
     * 拼接顺序照参考实现，调换后服务端校验不过（表现是被拒，不是报错）。</p>
     *
     * @return 上游<b>明确接受</b>时返回 {@code true}；网络失败与被拒都返回 {@code false}
     */
    public static boolean reportGrade(long dSec, long diffSec) {
        if (!KuGouDevice.isLoggedIn() || dSec < 0L || diffSec <= 0L) return false;
        long clientTime = System.currentTimeMillis() / 1000L;
        String digest = KuGouSign.md5(String.valueOf(dSec) + diffSec + 0 + 0);
        JsonObject inner = new JsonObject();
        inner.addProperty("token", KuGouDevice.token());
        inner.addProperty("md5", digest);
        String p = KuGouCrypto.rsaEncryptLiteHexUpper(inner.toString());
        if (p.isEmpty()) return false;

        JsonObject body = new JsonObject();
        body.addProperty("mid", KuGouDevice.mid());
        body.addProperty("type", 1);
        body.addProperty("uuid", KuGouDevice.guid());
        body.addProperty("userid", KuGouDevice.userId());
        body.addProperty("p", p);
        body.addProperty("d_sec", dSec);
        body.addProperty("diff_sec", diffSec);
        body.addProperty("y_type", 0);
        body.addProperty("m_type", 0);
        body.addProperty("appid", GRADE_APP_ID);
        body.addProperty("clientver", GRADE_CLIENT_VER);
        body.addProperty("clienttime", clientTime);
        body.addProperty("key", KuGouSign.md5(GRADE_APP_ID + KuGouProfile.CONCEPT.signSalt()
                + GRADE_CLIENT_VER + clientTime));

        JsonObject root = gradeRequest(body);
        return root != null && integer(root, "status") == 1
                && integer(root, "error_code") == 0 && integer(root, "errcode") == 0;
    }

    /** 发一次等级接口请求。与默认头集互斥，见 {@link #gradeInfo()}。 */
    private static JsonObject gradeRequest(JsonObject body) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "text/plain; charset=ISO-8859-1");
        headers.put("User-Agent", "Android15-1070-" + GRADE_CLIENT_VER + "-201-0-"
                + GRADE_USER_AGENT_SUFFIX + "-wifi");
        // 每次请求随机 7 位十六进制的 KG-THash，模拟客户端行为；固定值会被风控当成脚本。
        headers.put("KG-THash", randomHash7());
        headers.put("KG-RC", "1");
        headers.put("KG-Rec", "1");
        String url = GRADE_HOST + "/v2/get_grade_info?dfid=" + KuGouSign.urlEncode(KuGouDevice.dfid());
        byte[] response = KuGouHttp.requestBare("POST", url, headers, body.toString(),
                "text/plain; charset=ISO-8859-1");
        return response == null ? null : KuGouHttp.parseText(KuGouHttp.asText(response));
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static String randomHash7() {
        java.security.SecureRandom random = new java.security.SecureRandom();
        char[] out = new char[7];
        for (int index = 0; index < out.length; index++) out[index] = HEX[random.nextInt(16)];
        return new String(out);
    }

    // ── 账号资料 ────────────────────────────────────────────────────────────

    /** 账号资料里界面会用到的那几项；拿不到的保持空串 / 0。 */
    public static final class Profile {
        public String nickname = "";
        public String avatarUrl = "";
        public String signature = "";
        public long fans = -1L;
        public long follows = -1L;
        public long friends = -1L;
    }

    /**
     * 查当前账号资料（昵称、头像、签名、粉丝/关注/好友数）。
     *
     * <p>对照 {@code user_detail.js}：{@code p} 是 {@code RSA(token, clienttime=秒)} 的大写十六进制，
     * 走 {@code x-router: usercenter.kugou.com}。扫码登录只带回昵称与头像，签名与三项计数要靠这条补齐。</p>
     *
     * @return 未登录或请求失败返回 {@code null}
     */
    public static Profile profile() {
        if (!KuGouDevice.isLoggedIn()) return null;
        long clientTime = System.currentTimeMillis() / 1000L;
        JsonObject inner = new JsonObject();
        inner.addProperty("token", KuGouDevice.token());
        inner.addProperty("clienttime", clientTime);
        String p = KuGouCrypto.rsaEncryptHexUpper(inner.toString());
        if (p.isEmpty()) return null;

        JsonObject body = new JsonObject();
        body.addProperty("visit_time", clientTime);
        body.addProperty("usertype", 1);
        body.addProperty("p", p);
        body.addProperty("userid", KuGouDevice.userId());

        Map<String, String> params = KuGouHttp.deviceParams();
        params.put("plat", "1");
        JsonObject root = KuGouHttp.postJson(KuGouHttp.GATEWAY, "/v3/get_my_info", params,
                body.toString(), KuGouHttp.Sign.ANDROID, router("usercenter.kugou.com"));
        return parseProfile(root);
    }

    /** 包级可见只为了单测。 */
    static Profile parseProfile(JsonObject root) {
        if (root == null || integer(root, "status") != 1) return null;
        JsonObject data = object(root, "data");
        if (data == null) return null;
        Profile profile = new Profile();
        profile.nickname = firstText(data, "nickname", "nick_name");
        profile.avatarUrl = firstText(data, "pic", "avatar", "head_pic", "img");
        profile.signature = firstText(data, "descri", "signature", "intro");
        profile.fans = longOr(data, -1L, "fans", "fan_count", "fanscount");
        profile.follows = longOr(data, -1L, "follows", "follow_count", "followscount");
        profile.friends = longOr(data, -1L, "friends", "friend_count", "friendscount");
        return profile;
    }

    // ── 解析辅助 ────────────────────────────────────────────────────────────

    private static Map<String, String> router(String name) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        if (!KuGouSign.isBlank(name)) headers.put("x-router", name);
        return headers;
    }

    private static JsonObject object(JsonObject parent, String name) {
        if (parent == null) return null;
        JsonElement element = parent.get(name);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static com.google.gson.JsonArray array(JsonObject parent, String name) {
        if (parent == null) return null;
        JsonElement element = parent.get(name);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private static String text(JsonObject parent, String name) {
        if (parent == null) return "";
        JsonElement element = parent.get(name);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) return "";
        String value = element.getAsString();
        return KuGouSign.isBlank(value) ? "" : value.trim();
    }

    private static String firstText(JsonObject parent, String... names) {
        for (String name : names) {
            String value = text(parent, name);
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static int integer(JsonObject parent, String name) {
        if (parent == null) return 0;
        JsonElement element = parent.get(name);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) return 0;
        try {
            return element.getAsInt();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static long longOr(JsonObject parent, long fallback, String... names) {
        if (parent == null) return fallback;
        for (String name : names) {
            JsonElement element = parent.get(name);
            if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) continue;
            try {
                return element.getAsLong();
            } catch (Throwable ignored) {
                // 不是数字就试下一个候选字段名
            }
        }
        return fallback;
    }

    private static int integerOr(JsonObject parent, int fallback, String... names) {
        long value = longOr(parent, Long.MIN_VALUE, names);
        if (value == Long.MIN_VALUE || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) return fallback;
        return (int) value;
    }
}

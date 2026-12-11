package com.muoniumplayer.party.relay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 一起听中继（{@code /party}）的线协议 —— 客户端一份。
 *
 * <h2>两层协议</h2>
 * 中继帧（本类）是外壳，里面装的是 mpsync 帧（{@link com.muoniumplayer.party.MpProto}）。
 * 外壳用 JSON 文本走 WebSocket；mpsync 帧以 base64 放在 {@code f} 字段里，
 * <b>服务器不解析它</b>，逐字节原样转发。
 *
 * <h2>为什么外壳不复用 mpsync 的分帧</h2>
 * mpsync 的 {@code varint + JSON} 是为「一条裸 TCP 流上切帧」设计的；WebSocket 自带
 * 消息边界，再套一层长度前缀只是多一次解析。外壳用 JSON 还有两个实际好处：
 * 服务端可以直接做 zod 校验（长度、字符集、枚举），并且报错信息对人可读。
 *
 * <h2>本类不碰 Minecraft</h2>
 * 纯 gson + JDK，因此能被 {@code tools/relay-tests} 的纯 JVM 冒烟直接编译运行。
 */
public final class RelayProtocol {

    private RelayProtocol() {}

    /** 与服务器 {@code PARTY_PATH} 一致。 */
    public static final String PATH = "/party";
    /** 外壳协议版本。 */
    public static final int VERSION = 1;

    /** 角色。房主跑引擎，成员只是终端。 */
    public static final String ROLE_HOST = "host";
    public static final String ROLE_MEMBER = "member";

    // ── 服务端 → 客户端 ──────────────────────────────────────────────────────

    public static final String T_HELLO  = "hello";
    public static final String T_READY  = "ready";
    public static final String T_JOIN   = "join";
    public static final String T_LEAVE  = "leave";
    public static final String T_C2S    = "c2s";     // 服务器 → 房主
    public static final String T_S2C    = "s2c";     // 服务器 → 成员
    public static final String T_ERR    = "err";
    public static final String T_CLOSED = "closed";
    public static final String T_PONG   = "pong";

    // ── 客户端 → 服务端 ──────────────────────────────────────────────────────

    public static final String T_PING   = "ping";
    public static final String T_ENGINE = "engine";

    /** 房间里的一个人。 */
    public static final class Member {
        public final String id;
        public final String name;
        public final String uuid;
        public final boolean host;
        public final String accountId;

        Member(String id, String name, String uuid, boolean host, String accountId) {
            this.id = id;
            this.name = name;
            this.uuid = uuid;
            this.host = host;
            this.accountId = accountId;
        }

        /** 引擎按 UUID 建座位；自报值非法时退回按成员 ID 派生（稳定、不撞）。 */
        UUID uuidOrDerived() {
            try {
                return UUID.fromString(uuid);
            } catch (Throwable ignored) {
                return UUID.nameUUIDFromBytes(("muonium-relay:" + id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }

        public JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("id", id);
            o.addProperty("name", name);
            o.addProperty("uuid", uuid);
            o.addProperty("role", host ? ROLE_HOST : ROLE_MEMBER);
            if (accountId != null) o.addProperty("accountId", accountId);
            return o;
        }
    }

    /** 握手回帧。 */
    public static final class Hello {
        public final String self;
        public final boolean host;
        public final String roomCode;
        /** 引擎房间码；房主还没回报时为 null（随后补一帧 ready）。 */
        public final String engineCode;
        public final List<Member> members;

        Hello(String self, boolean host, String roomCode, String engineCode, List<Member> members) {
            this.self = self;
            this.host = host;
            this.roomCode = roomCode;
            this.engineCode = engineCode;
            this.members = Collections.unmodifiableList(members);
        }
    }

    // ── 编码 ────────────────────────────────────────────────────────────────

    /** 握手帧。{@code room} 为空 = 房主让服务器分配新号。 */
    public static JsonObject hello(String role, String room, String name, UUID uuid,
                                   String auth, String modVersion) {
        JsonObject o = new JsonObject();
        o.addProperty("t", T_HELLO);
        o.addProperty("v", VERSION);
        o.addProperty("role", role);
        if (room != null && !room.trim().isEmpty()) o.addProperty("room", room.trim());
        o.addProperty("name", name == null || name.isEmpty() ? "玩家" : name);
        if (uuid != null) o.addProperty("uuid", uuid.toString());
        if (auth != null && !auth.isEmpty()) o.addProperty("auth", auth);
        if (modVersion != null && !modVersion.isEmpty()) o.addProperty("modVersion", modVersion);
        return o;
    }

    public static JsonObject c2s(byte[] frame) {
        JsonObject o = new JsonObject();
        o.addProperty("t", "c2s");
        o.addProperty("f", Base64.encode(frame));
        return o;
    }

    public static JsonObject s2c(String memberId, byte[] frame) {
        JsonObject o = new JsonObject();
        o.addProperty("t", "s2c");
        o.addProperty("to", memberId);
        o.addProperty("f", Base64.encode(frame));
        return o;
    }

    public static JsonObject engineCode(String code) {
        JsonObject o = new JsonObject();
        o.addProperty("t", T_ENGINE);
        o.addProperty("code", code);
        return o;
    }

    public static JsonObject ping() {
        JsonObject o = new JsonObject();
        o.addProperty("t", T_PING);
        return o;
    }

    // ── 邀请串 ──────────────────────────────────────────────────────────────

    /** 去掉末尾斜杠。 */
    public static String trimUrl(String url) {
        String s = url == null ? "" : url.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** 拼一个可直接粘贴的服务器地址（去掉末尾斜杠，补上 {@link #PATH}）。 */
    public static String partyUrl(String base) {
        String s = trimUrl(base);
        if (s.endsWith(PATH)) return s;
        return s + PATH;
    }

    /** 给 {@link RelayClient} 握手用的 mod 版本串。 */
    public static String versionString() {
        try {
            return com.muoniumplayer.party.MpProto.CLIENT_NAME;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 邀请串：{@code wss://host/party#房间号}。 */
    public static String inviteUrl(String serverUrl, String roomCode) {
        if (roomCode == null || roomCode.isEmpty()) return "";
        return partyUrl(serverUrl) + "#" + roomCode;
    }

    /** 房间号字符集：6 位，去掉容易看错的 O / I。 */
    public static boolean isRoomCode(String code) {
        if (code == null || code.length() != 6) return false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= '2' && c <= '9');
            if (!ok || c == 'O' || c == 'I') return false;
        }
        return true;
    }

    /**
     * 解析邀请串。支持三种写法：
     * <ul>
     *   <li>{@code wss://host/party#ABC234}</li>
     *   <li>{@code wss://host#ABC234}（调用方再用 {@link #partyUrl} 补路径）</li>
     *   <li>{@code ABC234}（只有房间号，用 {@code lastServer} 那次记住的服务器地址）</li>
     * </ul>
     *
     * @param lastServer 上一次成功连接的服务器地址；只有房间号时用它
     * @return {@code [服务器地址, 房间号]}；不合法返回 null
     */
    public static String[] parseInvite(String invite, String lastServer) {
        if (invite == null) return null;
        String s = invite.trim();
        if (s.isEmpty()) return null;
        int hash = s.lastIndexOf('#');
        if (hash < 0) {
            String code = s.toUpperCase(java.util.Locale.ROOT);
            if (!isRoomCode(code)) return null;
            if (lastServer == null || lastServer.isEmpty()) return null;
            return new String[]{trimUrl(lastServer), code};
        }
        String base = s.substring(0, hash).trim();
        String code = s.substring(hash + 1).trim().toUpperCase(java.util.Locale.ROOT);
        if (base.isEmpty() || !isRoomCode(code)) return null;
        if (!base.startsWith("ws://") && !base.startsWith("wss://")) return null;
        return new String[]{trimUrl(base), code};
    }

    // ── 解码 ────────────────────────────────────────────────────────────────

    /** 解一帧；不是合法对象时返回 null（调用方按坏帧丢弃）。 */
    public static JsonObject parse(String text) {
        try {
            JsonElement el = JsonParser.parseString(text);
            return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Hello helloOf(JsonObject msg) {
        JsonObject room = obj(msg, "room");
        if (room == null) return null;
        List<Member> members = new ArrayList<>();
        JsonArray arr = arr(room, "members");
        if (arr != null) {
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                Member m = memberOf(el.getAsJsonObject());
                if (m != null) members.add(m);
            }
        }
        return new Hello(
                str(msg, "self", ""),
                ROLE_HOST.equals(str(msg, "role", "")),
                str(room, "code", ""),
                str(room, "engineCode", null),
                members);
    }

    public static Member memberOf(JsonObject o) {
        if (o == null) return null;
        String id = str(o, "id", "");
        if (id.isEmpty()) return null;
        return new Member(
                id,
                str(o, "name", "玩家"),
                str(o, "uuid", ""),
                ROLE_HOST.equals(str(o, "role", "")),
                str(o, "accountId", null));
    }

    /** mpsync 帧本体；base64 解不开或超长返回 null。 */
    public static byte[] frameOf(JsonObject msg) {
        String b64 = str(msg, "f", "");
        if (b64.isEmpty()) return null;
        return Base64.decode(b64);
    }

    // ── 宽松取值 ────────────────────────────────────────────────────────────

    public static String str(JsonObject o, String key, String def) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) return def;
        try { return o.get(key).getAsString(); } catch (Throwable ignored) { return def; }
    }

    public static JsonObject obj(JsonObject o, String key) {
        if (o == null || !o.has(key) || !o.get(key).isJsonObject()) return null;
        return o.getAsJsonObject(key);
    }

    public static JsonArray arr(JsonObject o, String key) {
        if (o == null || !o.has(key) || !o.get(key).isJsonArray()) return null;
        return o.getAsJsonArray(key);
    }

    /**
     * base64 编解码。
     *
     * <p>不直接用 {@link java.util.Base64}：它虽然从 Java 8 就有，但这里包一层是为了
     * 把「超长帧」的判定和 {@link com.muoniumplayer.party.MpProto#MAX_FRAME} 绑在一起 ——
     * 解出来超过上限的载荷必须在进入引擎之前就被拒掉。
     */
    static final class Base64 {
        private Base64() {}

        static String encode(byte[] data) {
            return java.util.Base64.getEncoder().encodeToString(data);
        }

        static byte[] decode(String text) {
            try {
                byte[] out = java.util.Base64.getDecoder().decode(text);
                if (out.length == 0 || out.length > com.muoniumplayer.party.MpProto.MAX_FRAME) return null;
                return out;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}

package com.muoniumplayer.party.relay;

import com.google.gson.JsonObject;
import com.muoniumplayer.party.MpHost;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 中继房间的一条连接。
 *
 * <h2>两个角色，一个类</h2>
 * <ul>
 *   <li><b>成员</b>：实现 {@link MpHost}，{@code send} 把 mpsync 帧包进 {@code c2s} 发出去；
 *       收到的 {@code s2c} 交给 {@link #setFrameSink} 注入的出口（{@code MpRelay} 在那里
 *       打上中继标记再投给 {@code MpPartyClient}）。</li>
 *   <li><b>房主</b>：不作为 MpHost 使用。它收到的 {@code c2s} 交给本机引擎
 *       （{@link RelayMpPlatform}），引擎的 {@code sendRaw} 再由平台包成 {@code s2c} 发回去。</li>
 * </ul>
 *
 * <h2>房主的本地回环</h2>
 * 房主自己也是一个成员，但它的帧不能走网络：服务器只允许<b>成员</b>发 {@code c2s}、
 * 只允许<b>房主</b>发 {@code s2c}，房主的 C2S 无处可去。所以两个方向都在本机短路，
 * 且方向必须分开 ——
 * <pre>
 * 房主客户端 --send()--> engineSink --> 引擎
 * 引擎 --sendRaw(房主自己)--> clientSink --> 房主客户端
 * </pre>
 * 两个出口合成一个（早期写法）会把引擎发给房主的帧又当成 C2S 喂回引擎，形成回环风暴。
 * 与直连房间用 127.0.0.1 回环连接是同一个语义（只是连 socket 都省了）。
 *
 * <h2>成员身份</h2>
 * 中继服务器在握手回帧里给每个人一个成员 ID，并把 MC UUID 一起带回来。
 * 房主侧按 <b>UUID</b> 给引擎建座 —— 与直连房间同构，所以引擎的成员列表、
 * 权限、邀请、踢人一行都不用改。
 *
 * <h2>线程</h2>
 * 收帧回调来自传输层线程。所有会碰引擎状态的动作都经 {@code execute} 交给引擎线程
 * （由 {@link RelayMpPlatform} 注入）。成员侧则直接投给注入的出口，
 * 由 {@code MpPartyClient} 自己处理线程跳转。
 *
 * <h2>不碰 Minecraft、也不碰 {@code MpPartyClient}</h2>
 * 本类只依赖 gson、{@link MpHost} 与 JDK，两个方向都由调用方注入
 * （{@link #setHostLoopback} / {@link #setFrameSink}）。因此 {@code tools/relay-tests}
 * 的纯 JVM 冒烟能把它连同引擎一起编译运行。
 */
public final class RelayClient implements MpHost {

    /** 一条远端成员。 */
    static final class Remote {
        final String memberId;
        final UUID uuid;
        final String name;

        Remote(String memberId, UUID uuid, String name) {
            this.memberId = memberId;
            this.uuid = uuid;
            this.name = name;
        }
    }

    /** 房主侧的成员表：成员 ID ⇄ UUID 双向。全部在引擎线程上读写。 */
    static final class Members {
        private final Map<String, Remote> byId = new LinkedHashMap<>();
        private final Map<UUID, Remote> byUuid = new LinkedHashMap<>();

        synchronized Remote getById(String id) { return byId.get(id); }

        synchronized Remote getByUuid(UUID uuid) { return byUuid.get(uuid); }

        synchronized void put(Remote remote) {
            byId.put(remote.memberId, remote);
            byUuid.put(remote.uuid, remote);
        }

        synchronized Remote removeById(String id) {
            Remote r = byId.remove(id);
            if (r != null) byUuid.remove(r.uuid);
            return r;
        }

        synchronized List<Remote> all() { return new ArrayList<>(byId.values()); }

        synchronized int size() { return byId.size(); }
    }

    /** 生命周期回调（都在传输层线程上）。 */
    public interface Observer {
        /** 握手成功。 */
        default void onHello(RelayProtocol.Hello hello) { }

        /** 引擎房间码到了（房主回报后广播给成员）。 */
        default void onReady(String engineCode) { }

        /** 有人加入 / 离开。 */
        default void onMemberChanged() { }

        /** 房间关闭（房主走了 / 服务器关停）。 */
        default void onClosed(String reason) { }

        /** 可读错误（服务器回的 err 帧）。 */
        default void onError(String code, String message) { }
    }

    private final RelayTransport transport;
    private final RelayTransport.Listener listener = new RelayTransport.Listener() {
        @Override
        public void onText(String text) {
            RelayClient.this.onText(text);
        }

        @Override
        public void onClosed(String reason) {
            RelayClient.this.onClosed(reason);
        }
    };

    private volatile boolean hostRole;
    private volatile boolean connected;
    private volatile String selfId = "";
    private volatile String roomCode = "";
    private volatile String engineCode = "";
    private volatile String lastError = "";
    private volatile Observer observer;

    /** 房主侧：成员表 + 投递口（由 {@link RelayMpPlatform} 注入）。 */
    private final Members members = new Members();
    // Both host and listeners receive the authenticated relay roster.
    private final java.util.concurrent.ConcurrentHashMap<String, RelayProtocol.Member> profiles =
            new java.util.concurrent.ConcurrentHashMap<>();

    RelayProtocol.Member profile(java.util.UUID uuid) {
        if (uuid == null) return null;
        for (var member : profiles.values()) if (uuid.equals(member.uuidOrDerived())) return member;
        return null;
    }
    private volatile RelayMpPlatform platform;

    /** 房主侧：房主客户端发出的 C2S → 本机引擎。 */
    private volatile Consumer<byte[]> engineSink;
    /** 房主侧：引擎发给房主自己那一份 S2C → 房主客户端。 */
    private volatile Consumer<byte[]> clientSink;
    /** 成员侧：服务器下行的 S2C → 客户端链路。 */
    private volatile Consumer<byte[]> frameSink;

    /** 成员侧：MC 身份（握手用）。 */
    private volatile UUID mcUuid;
    private volatile String mcName;

    RelayClient(RelayTransport transport) {
        this.transport = transport;
    }

    // ── 生命周期 ────────────────────────────────────────────────────────────

    /**
     * 连接并握手。
     *
     * @param url     {@code wss://host/party}
     * @param role    {@link RelayProtocol#ROLE_HOST} / {@link RelayProtocol#ROLE_MEMBER}
     * @param room    成员：中继房间号；房主：null（让服务器分配）
     * @param name    游戏内名字
     * @param uuid    MC UUID
     * @param auth    一次性房间票据（空 = 游客）
     * @param version mod 版本（仅日志）
     */
    void connect(String url, String role, String room, String name, UUID uuid,
                 String auth, String version, Observer sink) throws Exception {
        this.hostRole = RelayProtocol.ROLE_HOST.equals(role);
        this.observer = sink;
        this.mcUuid = uuid;
        this.mcName = name;
        transport.connect(url, listener);
        this.connected = true;
        transport.send(RelayProtocol.hello(role, room, name, uuid, auth, version).toString());
    }

    void setPlatform(RelayMpPlatform p) {
        this.platform = p;
    }

    /**
     * 房主侧本地回环。两个方向必须分开：{@code toEngine} 收房主客户端发出的 C2S，
     * {@code toClient} 收引擎发给房主自己那一份的 S2C。
     */
    void setHostLoopback(Consumer<byte[]> toEngine, Consumer<byte[]> toClient) {
        this.engineSink = toEngine;
        this.clientSink = toClient;
    }

    /** 成员侧：服务器下行的帧出口（{@code MpRelay} 在这里打中继标记后投给客户端）。 */
    void setFrameSink(Consumer<byte[]> sink) {
        this.frameSink = sink;
    }

    public boolean isHost() { return hostRole; }

    public boolean isConnected() { return connected && transport.isOpen(); }

    public String roomCode() { return roomCode; }

    public String engineCode() { return engineCode; }

    public String selfId() { return selfId; }

    public String lastError() { return lastError; }

    /** 房主侧成员表（引擎线程读）。 */
    Members members() { return members; }

    /** 房主自己的座位 UUID；没握手时退回 MC 身份。 */
    UUID selfSeatUuid() {
        Remote self = members.getById(selfId);
        if (self != null) return self.uuid;
        return mcUuid;
    }

    /** 成员数（含房主自己）。 */
    public int memberCount() {
        return hostRole ? members.size() : 0;
    }

    /** 当前房间的人名列表（UI 用）。 */
    public List<String> memberNames() {
        List<String> out = new ArrayList<>();
        if (hostRole) {
            for (Remote r : members.all()) out.add(r.name);
        }
        return Collections.unmodifiableList(out);
    }

    public void close() {
        connected = false;
        transport.close();
    }

    // ── 收帧 ────────────────────────────────────────────────────────────────

    private void onText(String text) {
        JsonObject msg = RelayProtocol.parse(text);
        if (msg == null) return;
        String type = RelayProtocol.str(msg, "t", "");
        switch (type) {
            case RelayProtocol.T_HELLO -> onHello(msg);
            case RelayProtocol.T_READY -> {
                engineCode = RelayProtocol.str(msg, "engineCode", "");
                Observer o = observer;
                if (o != null) o.onReady(engineCode);
            }
            case RelayProtocol.T_JOIN -> onJoin(msg);
            case RelayProtocol.T_LEAVE -> onLeave(msg);
            case RelayProtocol.T_C2S -> onC2S(msg);
            case RelayProtocol.T_S2C -> onS2C(msg);
            case RelayProtocol.T_ERR -> {
                lastError = RelayProtocol.str(msg, "msg", "操作失败");
                Observer o = observer;
                if (o != null) o.onError(RelayProtocol.str(msg, "code", "error"), lastError);
            }
            case RelayProtocol.T_CLOSED -> {
                String reason = RelayProtocol.str(msg, "reason", "房间已关闭");
                lastError = reason;
                connected = false;
                Observer o = observer;
                if (o != null) o.onClosed(reason);
            }
            case RelayProtocol.T_PONG -> { }
            default -> { }
        }
    }

    private void onHello(JsonObject msg) {
        RelayProtocol.Hello hello = RelayProtocol.helloOf(msg);
        if (hello == null || !selfId.isEmpty()) return;
        for (var member : hello.members) profiles.put(member.id, member);
        for (RelayProtocol.Member member : hello.members) {
            if (member.id.equals(hello.self)) {
                mcUuid = member.uuidOrDerived();
                break;
            }
        }
        selfId = hello.self;
        roomCode = hello.roomCode;
        engineCode = hello.engineCode == null ? "" : hello.engineCode;
        if (hostRole) {
            // 房主自己也是引擎里的一个座位：直接进成员表，UUID 用本机 MC 身份。
            UUID self = mcUuid != null ? mcUuid : UUID.nameUUIDFromBytes(("muonium-relay:" + selfId)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            members.put(new Remote(selfId, self, mcName == null ? "房主" : mcName));
        }
        Observer o = observer;
        if (o != null) o.onHello(hello);
    }

    private void onJoin(JsonObject msg) {
        RelayProtocol.Member m = RelayProtocol.memberOf(RelayProtocol.obj(msg, "member"));
        if (m == null) return;
        profiles.put(m.id, m);
        if (!hostRole) return;
        final Remote remote = new Remote(m.id, m.uuidOrDerived(), m.name);
        final RelayMpPlatform p = platform;
        if (p != null) {
            p.execute(() -> {
                members.put(remote);
                // 引擎的 onPlayerJoin 只做「复座/入座」，不要求之前有帧 —— 直连房间
                // 也是握手后先 onPacket 再 onPlayerJoin；这里反过来是因为 relay 的
                // 握手帧由服务器代收，成员的第一帧还没到。
                p.onRemoteJoined(remote.uuid);
            });
        }
        Observer o = observer;
        if (o != null) o.onMemberChanged();
    }

    private void onLeave(JsonObject msg) {
        final String id = RelayProtocol.str(msg, "id", "");
        if (id.isEmpty()) return;
        profiles.remove(id);
        if (!hostRole) return;
        final RelayMpPlatform p = platform;
        if (p != null) {
            p.execute(() -> {
                Remote r = members.removeById(id);
                if (r != null) p.onRemoteLeft(r.uuid);
            });
        }
        Observer o = observer;
        if (o != null) o.onMemberChanged();
    }

    /** 房主：成员发来的一帧 mpsync → 本机引擎。 */
    private void onC2S(JsonObject msg) {
        if (!hostRole) return;
        final String from = RelayProtocol.str(msg, "from", "");
        final byte[] frame = RelayProtocol.frameOf(msg);
        if (from.isEmpty() || frame == null) return;
        final RelayMpPlatform p = platform;
        if (p == null) return;
        p.execute(() -> {
            Remote r = members.getById(from);
            if (r == null) return;
            p.deliver(r.uuid, frame);
        });
    }

    /** 成员：房主发来的一帧 mpsync → 客户端链路。 */
    private void onS2C(JsonObject msg) {
        byte[] frame = RelayProtocol.frameOf(msg);
        if (frame == null) return;
        Consumer<byte[]> sink = frameSink;
        if (sink != null) sink.accept(frame);
    }

    private void onClosed(String reason) {
        boolean was = connected;
        connected = false;
        if (!was) return;
        Observer o = observer;
        if (o != null) o.onClosed(reason == null || reason.isEmpty() ? "连接已断开" : reason);
    }

    // ── 发送 ────────────────────────────────────────────────────────────────

    /** 房主向某个成员发一帧 mpsync。发给自己的那一份在本地短路，不进网络。 */
    void sendToMember(String memberId, byte[] frame) {
        if (!hostRole || memberId == null || frame == null) return;
        if (memberId.equals(selfId)) {
            // 房主自己的座位：引擎 → 房主客户端（注意方向，绝不能投回引擎）。
            Consumer<byte[]> sink = clientSink;
            if (sink != null) sink.accept(frame);
            return;
        }
        transport.send(RelayProtocol.s2c(memberId, frame).toString());
    }

    /** 房主回报引擎房间码。 */
    public void reportEngineCode(String code) {
        if (!hostRole || code == null || code.isEmpty()) return;
        engineCode = code;
        transport.send(RelayProtocol.engineCode(code).toString());
    }

    // ── MpHost（仅成员角色） ─────────────────────────────────────────────────

    @Override
    public boolean canSend() {
        // 房主也「能发」：它的帧在本地短路进引擎，不经过网络。
        return isConnected();
    }

    @Override
    public void send(byte[] frame) {
        if (frame == null || !isConnected()) return;
        if (hostRole) {
            // 房主 = 本机引擎的直接上游：它的 C2S 不必出网（服务器不接受房主的 c2s）。
            Consumer<byte[]> sink = engineSink;
            if (sink != null) sink.accept(frame);
            return;
        }
        transport.send(RelayProtocol.c2s(frame).toString());
    }

    @Override
    public UUID selfUuid() {
        // 与 DirectClient 同一条理由：返回 MC 侧真实身份，引擎的座位与 isOwner() 都按它匹配。
        if (mcUuid != null) return mcUuid;
        com.muoniumplayer.party.direct.MpHostRouter r =
                com.muoniumplayer.party.direct.MpHostRouter.instance();
        return r == null ? null : r.mcSelfUuid();
    }

    @Override
    public String selfName() {
        return mcName;
    }

    @Override
    public void chat(String message) {
        // 反馈走 MC 聊天栏：路由会把它转给 MC 通道的 chat。
    }

    /** 供测试与诊断：当前是否在收帧。 */
    boolean transportOpen() {
        return transport.isOpen();
    }

    /** 供测试注入一个固定帧（模拟服务端下行）。 */
    void injectForTest(String text) {
        onText(text);
    }
}

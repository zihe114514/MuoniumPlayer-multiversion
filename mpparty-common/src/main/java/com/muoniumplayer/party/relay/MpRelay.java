package com.muoniumplayer.party.relay;

import com.google.gson.JsonObject;
import com.muoniumplayer.party.MpProto;
import yun.shan.mpsync.MpParty;
import yun.shan.mpsync.config.MpConfig;
import yun.shan.mpsync.room.Room;

import java.nio.file.Path;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 中继房间的门面：开房、加入、关房、邀请串拼解。
 *
 * <h2>与直连房间的关系</h2>
 * 直连房间是「房主的 JVM 里跑引擎，成员用 TCP 直连进来」。中继房间是同一个模型，
 * 只把那条 TCP 换成「经服务器转发的 WebSocket」—— 房主不再需要开端口、不需要内网穿透，
 * 成员也不需要知道房主的地址。
 *
 * <pre>
 * 房主 JVM                                   服务器（Node）                 成员 JVM
 *   MpPartyClient ──本地回环──┐                                            ┌── MpPartyClient
 *                            ├─ RelayClient(host) ──wss──▶ /party ──wss──▶ RelayClient(member)
 *   MpParty(引擎) ◀──────────┘                    （只转发）                └──▶ MpPartyClient
 * </pre>
 *
 * <h2>房主也是成员</h2>
 * 与直连房间同一套哲学：房主的 {@code MpPartyClient} 走「本地回环」——它的帧不进网络，
 * 直接交给本机引擎；引擎发给它的帧也不进网络，直接投回客户端。
 * 这样房主的 UI 与成员的 UI 走的是<b>完全相同</b>的一条链路，客户端侧没有任何房主特判。
 *
 * <p><b>两个方向必须分开</b>：{@code send} 走 {@code engineSink}（客户端 → 引擎），
 * {@code sendRaw(房主自己)} 走 {@code clientSink}（引擎 → 客户端）。合成一个出口会把
 * 引擎下发的帧当成 C2S 喂回引擎，形成回环风暴 —— 早期的写法踩过这个坑。</p>
 *
 * <h2>房主引擎里的房间</h2>
 * 中继服务器分配的房间号（6 位、给玩家念的那个）与引擎自己生成的房间号是两套东西。
 * 房主开房后本机引擎自动建一个房间，再把引擎房间码 {@code engine} 报给服务器；
 * 成员收到 {@code ready} 后用它发 {@code C_JOIN} 进引擎。房主自己被引擎自动放进
 * 那个房间（{@link #onEngineRoomReady}），否则房主的客户端会停在「未入房」状态。
 *
 * <h2>与客户端层的解耦</h2>
 * 本类不 import {@code MpPartyClient}：会话开始/结束/投递都经 {@link ClientBridge}
 * 注入（{@code RelayClientBridge} 是真实实现）。{@code RelayTransport} 同理由
 * {@link #setTransportFactory} 注入。两个注入点让 {@code tools/relay-tests} 的纯 JVM
 * 冒烟能编译并驱动真正的开房/加入流程，而不需要牵出 CloudMusic / Minecraft 类型。
 *
 * <h2>引擎线程</h2>
 * 一条守护线程既跑 50ms 的 {@code MpParty.tick()}，也承接 {@code platform.execute}
 * 投进来的任务（帧处理、join/quit）。引擎假设「handle 与 tick 同线程」，
 * 这两件事必须落在同一条线程上。
 */
public final class MpRelay {

    private static volatile MpRelay instance;

    public static MpRelay instance() {
        return instance;
    }

    /** 装好门面（各版本入口调用一次）。已有实例时原样返回。 */
    public static synchronized MpRelay install() {
        if (instance == null) instance = new MpRelay();
        return instance;
    }

    /**
     * 客户端层的三件事。由 {@code RelayClientBridge} 用 {@code MpPartyClient} 实现；
     * 测试里换成记录器。为空时全部静默 —— 引擎与会话本身照常工作。
     */
    public interface ClientBridge {
        /** 会话即将接管：扔掉上一个房间的残留。 */
        void resetForSession();

        default void execute(Runnable task) { task.run(); }
        default String conflict(boolean hosting) { return null; }
        default boolean seated() { return true; }

        /** 一帧 S2C 投给客户端（实现负责打中继标记放行收帧闸门）。 */
        void deliver(byte[] frame);

        /** 会话终结：清客户端状态。 */
        void onDisconnect();

        /**
         * 成员侧：按引擎房间码进房（发一帧 {@code C_JOIN} 经中继到房主引擎）。
         *
         * <p>成员本机没有引擎，不能像房主那样把帧直接塞进本地队列 —— 必须走
         * {@code MpPartyClient} 的发送路径，由路由把它包成 {@code c2s}。</p>
         */
        default void joinRoom(String engineCode) { }

        /**
         * 房主把引擎交还出去时调用（中继托管顶掉过 LAN 引擎，关房后要还给它）。
         *
         * <p>放在这个接口里而不是直接调 {@code LanMpParty}：那条引用会把
         * {@code MpDirect → MpPartyClient → CloudMusic} 整条链拉进编译单元，
         * 纯 JVM 冒烟就编不动了。</p>
         */
        default void onEngineReleased() { }
    }

    // ── 状态 ────────────────────────────────────────────────────────────────

    private volatile RelayClient client;
    private volatile RelayMpPlatform platform;
    private volatile boolean active;
    private volatile boolean pending;
    private volatile boolean preparingHost;
    private Consumer<String> completion;

    public static boolean engaged() {
        MpRelay r = instance;
        return r != null && (r.pending || r.active);
    }

    public boolean isReady() { return active && !pending; }
    /** 会话代次：每次 close / 会话终结 +1；在途的连接落地前核对它。 */
    private final AtomicLong generation = new AtomicLong();
    private volatile String lastError = "";
    private volatile String roomCode = "";
    private volatile String engineCode = "";
    /** 房主是否已经建好引擎房间并把它报给了服务器。 */
    private volatile boolean engineRoomReported;
    /** 成员是否已经按引擎房间码发过 C_JOIN（hello 与 ready 两条路都要去重）。 */
    private volatile boolean joinedEngineRoom;

    private volatile ClientBridge bridge;
    private volatile Supplier<RelayTransport> transportFactory = JdkRelayTransport::new;

    /** 引擎线程的任务队列。 */
    private final ConcurrentLinkedQueue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private Thread engineThread;
    private volatile boolean running;

    /** 上一次成功连接的服务器地址（供「只填房间号」的快捷加入）。 */
    private static volatile String lastServerUrl = "";

    public boolean isActive() {
        return active;
    }

    public boolean isPending() {
        return pending;
    }

    public boolean isHosting() {
        RelayClient c = client;
        return preparingHost || (active && c != null && c.isHost());
    }

    public String lastError() {
        return lastError;
    }

    /** 中继房间号（6 位）；未开房时为空串。 */
    public String roomCode() {
        return roomCode;
    }

    /** 引擎自己生成的房间码；房主回报前为空串。 */
    public String engineCode() {
        return engineCode;
    }

    public int memberCount() {
        RelayClient c = client;
        return c == null ? 0 : c.memberCount();
    }

    /** 当前房间的人名列表（UI 用）。 */
    public Object memberAvatar(java.util.UUID uuid) {
        RelayClient current = client;
        if (!isReady() || current == null || !serverUrl().equals(RelayAccess.defaultServer())) return null;
        var member = current.profile(uuid);
        return member == null ? null : RelayAccess.avatar(member.accountId, member.avatarAssetId);
    }

    public java.util.List<String> memberNames() {
        RelayClient c = client;
        return c == null ? java.util.Collections.emptyList() : c.memberNames();
    }

    /** 只分享六位邀请码。 */
    public String inviteString(String serverUrl) {
        return RelayProtocol.inviteUrl(serverUrl, roomCode);
    }

    /** 服务器地址（用于邀请串展示与「只有房间号」的快捷加入）。 */
    public static String serverUrl() {
        return lastServerUrl;
    }

    /** 拼一个可直接粘贴的服务器地址（去掉末尾斜杠，补上 /party）。 */
    public static String partyUrl(String base) {
        return RelayProtocol.partyUrl(base);
    }

    // ── 注入点 ──────────────────────────────────────────────────────────────

    public void setClientBridge(ClientBridge b) {
        this.bridge = b;
    }

    /** 传输工厂。默认 JDK WebSocket；测试换成内存实现。 */
    public void setTransportFactory(Supplier<RelayTransport> factory) {
        this.transportFactory = factory == null ? JdkRelayTransport::new : factory;
    }

    // ── 收帧闸门（MpPartyClient 用） ─────────────────────────────────────────

    /** 中继活跃时，MC 通道来的 S2C 一律丢弃 —— 与直连房间同一条理由。 */
    public boolean frameSinkLive() {
        RelayClient c = client;
        return c != null && c.isConnected();
    }

    // ── 开房（房主） ────────────────────────────────────────────────────────

    /**
     * 开一个中继房间。
     *
     * @param serverUrl 服务器根地址（{@code wss://host} 或 {@code wss://host/party}）
     * @param name      玩家名
     * @param uuid      MC UUID
     * @param auth      兼容传入票据；传 null 时按目标地址向 IRC 申请一次性票据
     * @param configDir 配置目录（引擎配置落这里）
     * @param onReady   房间就绪回调；参数 null = 成功，非 null = 用户可读的错误
     * @return 立即返回的错误说明；null = 已在后台开始建连
     */
    public String hostRoom(String serverUrl, String name, java.util.UUID uuid, String auth,
                           Path configDir, Consumer<String> onReady) {
        return start(RelayProtocol.ROLE_HOST, serverUrl, null, name, uuid, auth, configDir, onReady);
    }

    // ── 加入（成员） ────────────────────────────────────────────────────────

    /**
     * 加入一个中继房间。
     *
     * @param invite 好友分享的六位邀请码
     */
    public String joinRoom(String invite, String name, java.util.UUID uuid, String auth,
                           Path configDir, Consumer<String> onReady) {
        if (!RelayAccess.loggedIn()) return "请先登录 IRC 账号，再加入好友房间";
        String[] parts = parseInvite(invite);
        if (parts == null) return "请只输入 6 位邀请码，不支持网址或 IP 地址";
        return start(RelayProtocol.ROLE_MEMBER, parts[0], parts[1], name, uuid, auth, configDir, onReady);
    }

    private synchronized String start(String role, String serverUrl, String room, String name, java.util.UUID uuid,
                                      String auth, Path configDir, Consumer<String> onReady) {
        if (pending) return "正在连接，请稍候";
        if (active) return "请先退出当前房间";
        if (uuid == null) return "请先进入游戏世界，再开始一起听";
        String url = RelayAccess.normalize(serverUrl);
        if (!RelayAccess.loggedIn()) return "请先登录 IRC 账号，再使用好友房间";
        if (url.isEmpty() || !url.equals(RelayAccess.defaultServer())) return "IRC 服务已切换，请重新进入好友房间";
        boolean host = RelayProtocol.ROLE_HOST.equals(role);
        ClientBridge target = bridge;
        if (target == null) return "播放器还未就绪，请稍后重试";
        String conflict = target.conflict(host);
        if (conflict != null) return conflict;
        long id = generation.incrementAndGet();
        pending = true;
        lastError = "";
        completion = onReady;
        String selfName = name == null || name.isBlank() ? "玩家" : name;
        CompletableFuture.delayedExecutor(25, TimeUnit.SECONDS).execute(() -> target.execute(() -> {
            if (id == generation.get() && pending) fail(id, "等待房间超时，请检查网络后重试");
        }));
        Thread worker = new Thread(() -> {
            String token;
            try {
                token = RelayAccess.ticket(url).get(8, TimeUnit.SECONDS);
                if (token == null || token.isBlank()) {
                    target.execute(() -> fail(id, "请先登录 IRC 账号，再使用好友房间"));
                    return;
                }
            } catch (Exception failure) {
                target.execute(() -> fail(id, "无法验证聊天账号，请检查登录状态和服务端版本后重试"));
                return;
            }
            if (id != generation.get()) return;
            if (!RelayAccess.loggedIn() || !url.equals(RelayAccess.defaultServer())) {
                target.execute(() -> fail(id, "IRC 登录状态已变化，请重新登录"));
                return;
            }
            try {
                RelayClient c = new RelayClient(transportFactory.get());
                c.setFrameSink(frame -> deliverToClient(c, frame));
                synchronized (this) {
                    if (id != generation.get()) return;
                    client = c;
                }
                c.connect(url, role, room, selfName, uuid, token, RelayProtocol.versionString(), new RelayClient.Observer() {
                    @Override public void onHello(RelayProtocol.Hello hello) {
                        target.execute(() -> activate(id, c, hello, url, selfName, configDir));
                    }
                    @Override public void onReady(String code) {
                        target.execute(() -> {
                            if (id != generation.get() || !active) return;
                            engineCode = code;
                            maybeJoinEngineRoom(c);
                            checkReady();
                        });
                    }
                    @Override public void onClosed(String reason) {
                        target.execute(() -> fail(id, reason.startsWith("房主") ? reason : "房间连接已断开，请重新连接"));
                    }
                    @Override public void onError(String code, String message) {
                        target.execute(() -> fail(id, message));
                    }
                });
                if (id != generation.get()) c.close();
            } catch (Exception error) {
                target.execute(() -> fail(id, "无法连接一起听服务器，请检查地址和网络"));
            }
        }, host ? "muonium-relay-host" : "muonium-relay-join");
        worker.setDaemon(true);
        worker.start();
        return null;
    }

    // Wait for the server hello, then attach the route before sending either engine frame.
    private synchronized void activate(long id, RelayClient c, RelayProtocol.Hello hello,
                                       String url, String name, Path configDir) {
        if (id != generation.get() || active || !c.isConnected()) return;
        if (hello.host != c.isHost() || !RelayProtocol.isRoomCode(hello.roomCode)) {
            fail(id, "房间回应无效，请检查服务器地址");
            return;
        }
        String conflict = bridge.conflict(c.isHost());
        if (conflict != null) { fail(id, conflict); return; }
        try {
            if (c.isHost()) {
                preparingHost = true;
                startEngine(c, configDir);
            }
            bridge.resetForSession();
            var router = com.muoniumplayer.party.direct.MpHostRouter.instance();
            if (router != null) router.attachRelay(c);
            roomCode = hello.roomCode;
            engineCode = c.engineCode();
            rememberServer(url);
            active = true;
            preparingHost = false;
            c.send(MpProto.encode(hostHello(name, c.selfUuid())));
            if (c.isHost()) {
                seatSelf();
                createRoomInEngine();
            } else {
                maybeJoinEngineRoom(c);
            }
        } catch (RuntimeException error) {
            fail(id, "无法初始化房间，请重新连接");
        }
    }

    private void checkReady() {
        if (!pending || !active || engineCode.isEmpty() || !bridge.seated()) return;
        pending = false;
        Consumer<String> callback = completion;
        completion = null;
        if (callback != null) callback.accept(null);
    }

    /** 成员：拿引擎房间码进房。经客户端桥发出（成员本机没有引擎）。 */
    private void joinEngineRoom(RelayClient c, String code) {
        if (code == null || code.isEmpty()) return;
        ClientBridge b = bridge;
        if (b != null) b.joinRoom(code);
    }

    /**
     * 成员侧：拿到引擎房间码就进房，只进一次。
     *
     * <p>hello 与 ready 可能以任意顺序到达（服务器先回 hello 再广播 ready，但房主
     * 可能早就报过房间码 —— 那时 hello 里就带着它）。两条路径都调这里，
     * 用 {@code joinedEngineRoom} 去重，避免重复发 {@code C_JOIN}。</p>
     */
    private void maybeJoinEngineRoom(RelayClient c) {
        if (joinedEngineRoom || c == null || c.isHost()) return;
        // 会话还没接上路由时不能发：此刻 C_JOIN 会落到 MC 通道、打到真实服务器上。
        // hello 早于 active 到达是可能的（握手回调比 connect 返回早），那时先记下房间码，
        // 由 start() 在 attachRelay 之后再调一次这里。
        if (!active) return;
        String code = engineCode;
        if (code == null || code.isEmpty()) code = c.engineCode();
        if (code == null || code.isEmpty()) return;
        joinedEngineRoom = true;
        joinEngineRoom(c, code);
    }

    /** 引擎建房。与 DirectServer 的回环路径同构：发一帧 C_CREATE 即可。 */
    private void createRoomInEngine() {
        JsonObject create = MpProto.msg(MpProto.C_CREATE);
        create.addProperty("name", "一起听房间");
        feedEngine(MpProto.encode(create));
    }

    /**
     * 房主开房后引擎侧的房间码回报（由 {@link #onEngineTick} 调用）。
     *
     * <p>房主的客户端走本地回环，不会自己发 {@code C_JOIN}；不在这里补一步，
     * 房主的 UI 会停在「未入房」，看不到成员列表也点不了歌。引擎的 {@code create}
     * 只把建房人放进 {@code playerRoom}，房间成员表要等 {@code join} 才落座。</p>
     */
    private void onEngineRoomReady(Room room) {
        if (room == null) return;
        RelayClient c = client;
        if (c == null) return;
        java.util.UUID self = c.selfSeatUuid();
        if (self != null) {
            JsonObject join = MpProto.msg(MpProto.C_JOIN);
            join.addProperty("code", room.code);
            feedEngine(MpProto.encode(join));
        }
        if (!engineRoomReported) {
            engineRoomReported = true;
            engineCode = room.code;
            c.reportEngineCode(room.code);
        }
    }

    /** 房主的握手帧：与 DirectClient 发给直连房间的那一帧同形。 */
    private JsonObject hostHello(String name, java.util.UUID uuid) {
        JsonObject hello = MpProto.msg(MpProto.C_HELLO);
        hello.addProperty("proto", MpProto.VERSION);
        hello.addProperty("client", MpProto.CLIENT_ID);
        hello.addProperty("modName", MpProto.CLIENT_NAME);
        if (uuid != null) hello.addProperty("uuid", uuid.toString());
        hello.addProperty("playerName", name);
        return hello;
    }

    // ── 引擎装配 ────────────────────────────────────────────────────────────

    private void startEngine(RelayClient c, Path configDir) {
        platform = new RelayMpPlatform(c, task -> { if (client == c) postToEngine(task); }, null);
        c.setPlatform(platform);
        // 房主的本地回环：两个方向分开（见类注释）。
        c.setHostLoopback(this::feedEngine, frame -> deliverToClient(c, frame));
        Path cfgFile = configDir == null ? null : configDir.resolve("mpsync-relay.json");
        MpConfig cfg = RelayRoomConfig.load(cfgFile);
        try {
            MpParty.init(platform, cfg, cfgFile);
        } catch (Throwable t) {
            throw new IllegalStateException("引擎启动失败：" + t.getMessage(), t);
        }
        running = true;
        engineThread = new Thread(this::engineLoop, "muonium-relay-engine");
        engineThread.setDaemon(true);
        engineThread.start();
    }

    private void stopEngine() {
        running = false;
        Thread t = engineThread;
        engineThread = null;
        if (t != null) t.interrupt();
        tasks.clear();
        try {
            MpParty.shutdown();
        } catch (Throwable ignored) {
        }
    }

    /** 引擎线程主循环：50ms 一次 tick，间隙里清空任务队列。 */
    private void engineLoop() {
        long lastTick = System.nanoTime();
        while (running && Thread.currentThread() == engineThread && !Thread.currentThread().isInterrupted()) {
            Runnable task;
            while (running && (task = tasks.poll()) != null) {
                try {
                    task.run();
                } catch (Throwable t) {
                    warn("engine task failed", t);
                }
            }
            if (!running) return;
            long now = System.nanoTime();
            if ((now - lastTick) / 1_000_000L >= 50L) {
                lastTick = now;
                try {
                    MpParty.tick();
                    onEngineTick();
                } catch (Throwable t) {
                    warn("engine tick failed", t);
                }
            }
            try {
                Thread.sleep(5L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** 房主：等引擎建好房间（建房帧异步落在引擎线程上，这里逐 tick 观察）。 */
    private void onEngineTick() {
        if (engineRoomReported) return;
        RelayClient c = client;
        if (c == null || !c.isHost()) return;
        try {
            yun.shan.mpsync.room.RoomManager m = MpParty.manager();
            if (m == null) return;
            java.util.UUID self = c.selfSeatUuid();
            Room room = self == null ? null : m.roomOf(self);
            if (room != null) onEngineRoomReady(room);
        } catch (Throwable ignored) {
        }
    }

    /** 把一帧交给引擎（异步，落到引擎线程）。 */
    private void feedEngine(byte[] frame) {
        RelayClient c = client;
        java.util.UUID self = c == null ? null : c.selfUuid();
        if (self == null) return;
        postToEngine(() -> {
            try {
                MpParty.onPacket(self, frame);
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * 房主自己入座（只做一次）。
     *
     * <p>与 DirectServer 的握手路径同序：先喂握手帧，再 {@code onPlayerJoin} 复座。
     * 不能把这一步并进 {@link #feedEngine}：那样房主每发一条命令都会触发一次
     * {@code onPlayerJoin} → 整房 {@code broadcastState}。</p>
     */
    private void seatSelf() {
        RelayClient c = client;
        java.util.UUID self = c == null ? null : c.selfUuid();
        if (self == null) return;
        postToEngine(() -> {
            try {
                MpParty.onPlayerJoin(self);
            } catch (Throwable ignored) {
            }
        });
    }

    /** 引擎发给房主自己那一份的帧：投回客户端链路。 */
    private void deliverToClient(RelayClient source, byte[] frame) {
        ClientBridge target = bridge;
        if (target == null) return;
        target.execute(() -> {
            if (source != client || !active) return;
            boolean seated = target.seated();
            target.deliver(frame);
            if (seated && !target.seated()) {
                fail(generation.get(), "你已离开房间");
                return;
            }
            checkReady();
        });
    }

    private void postToEngine(Runnable task) {
        if (running) tasks.offer(task);
    }

    // ── 关房 / 断开 ─────────────────────────────────────────────────────────

    /** 关闭中继会话。幂等。 */
    public synchronized void close() {
        if (!active && !pending && client == null) return;
        generation.incrementAndGet();
        RelayClient c = client;
        boolean attached = active;
        boolean ownedEngine = preparingHost || (attached && c != null && c.isHost());
        client = null;
        completion = null;
        active = pending = preparingHost = false;
        roomCode = engineCode = "";
        engineRoomReported = joinedEngineRoom = false;
        if (c != null) c.close();
        if (ownedEngine) {
            stopEngine();
            bridge.onEngineReleased();
        }
        if (attached) {
            var router = com.muoniumplayer.party.direct.MpHostRouter.instance();
            if (router != null) router.detachRelay();
            bridge.onDisconnect();
        }
    }

    private synchronized void fail(long id, String error) {
        if (generation.get() != id) return;
        Consumer<String> callback = completion;
        lastError = error;
        close();
        if (callback != null) callback.accept(error);
    }

    // ── 邀请串 ──────────────────────────────────────────────────────────────

    /** 供测试与诊断：当前会话的连接。 */
    RelayClient clientForTest() {
        return client;
    }

    public static String[] parseInvite(String invite) {
        return RelayProtocol.parseInvite(invite, RelayAccess.defaultServer());
    }

    public static void rememberServer(String serverUrl) {
        lastServerUrl = RelayProtocol.trimUrl(serverUrl);
    }

    public static String rememberedServer() {
        return lastServerUrl;
    }

    private static void warn(String message, Throwable t) {
        try {
            org.slf4j.LoggerFactory.getLogger("muonium-relay").warn(message, t);
        } catch (Throwable ignored) {
        }
    }
}

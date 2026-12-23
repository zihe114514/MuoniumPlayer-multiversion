package com.muoniumplayer.party.relay;

import yun.shan.mpsync.MpParty;
import yun.shan.mpsync.platform.MpPlatform;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * 房主侧：把一起听引擎挂到中继房间上。
 *
 * <p>这是 {@code DirectMpPlatform} 的第四个兄弟 —— 前三个分别是 MC 插件通道
 * （各加载器的 {@code *Platform}）、局域网（{@code LanMpPlatform}）、直连 TCP
 * （{@code DirectMpPlatform}）。引擎一行不改，因为它只认 {@link MpPlatform}
 * 这八个方法。</p>
 *
 * <h2>与 DirectMpPlatform 的差别</h2>
 * <ul>
 *   <li>没有 socket：{@code sendRaw} 把帧交给 {@link RelayClient#sendToMember}，
 *       由它包成 {@code s2c} 发出去。</li>
 *   <li>成员表由服务器通知（join/leave 帧）维护，而不是由握手帧自报。</li>
 *   <li>{@code execute} 仍然必须把任务落到引擎线程 —— 中继的收帧来自
 *       WebSocket 线程，与直连的 reader 线程是同一类问题。</li>
 * </ul>
 *
 * <h2>引擎线程</h2>
 * 由 {@link MpRelay} 建一条独立的守护线程，既跑 50ms 一次的 {@code MpParty.tick()}，
 * 也承接 {@code execute} 投进来的所有任务。**不能**把 tick 单独提交给一个
 * 永不返回的 executor —— 那会把线程占死、后续帧全部饿死（直连房间踩过这个坑）。
 */
public final class RelayMpPlatform implements MpPlatform {

    private final RelayClient client;
    private final java.util.function.Consumer<Runnable> engineExecutor;
    private final java.util.function.Consumer<String> localChat;

    RelayMpPlatform(RelayClient client,
                    java.util.function.Consumer<Runnable> engineExecutor,
                    java.util.function.Consumer<String> localChat) {
        this.client = client;
        this.engineExecutor = engineExecutor;
        this.localChat = localChat;
    }

    // ── 成员事件（由 RelayClient 在服务器 join/leave 帧上调用） ──────────────

    /** 有人加入：引擎复座/入座。 */
    void onRemoteJoined(UUID uuid) {
        try {
            MpParty.onPlayerJoin(uuid);
        } catch (Throwable ignored) {
            // 引擎未初始化（关房竞态）时静默：会话已经不在了。
        }
    }

    /** 有人离开：引擎释放座位。 */
    void onRemoteLeft(UUID uuid) {
        try {
            MpParty.onPlayerQuit(uuid);
        } catch (Throwable ignored) {
        }
    }

    /** 把一帧 mpsync 喂给引擎（已经在引擎线程上）。 */
    void deliver(UUID uuid, byte[] frame) {
        try {
            // onPacket 内部会再 hop 一次到 execute —— 这里已经在引擎线程上，
            // hop 是直通（executor 就是当前线程的任务队列），代价可以忽略。
            MpParty.onPacket(uuid, frame);
        } catch (Throwable ignored) {
        }
    }

    // ── MpPlatform ──────────────────────────────────────────────────────────

    @Override
    public String nameOf(UUID uuid) {
        RelayClient.Remote r = uuid == null ? null : client.members().getByUuid(uuid);
        return r == null ? null : r.name;
    }

    @Override
    public UUID uuidByName(String name) {
        if (name == null || name.isBlank()) return null;
        String want = name.trim();
        for (RelayClient.Remote r : client.members().all()) {
            if (want.equalsIgnoreCase(r.name)) return r.uuid;
        }
        return null;
    }

    @Override
    public Collection<UUID> onlinePlayers() {
        List<UUID> out = new ArrayList<>();
        for (RelayClient.Remote r : client.members().all()) out.add(r.uuid);
        return out;
    }

    @Override
    public boolean canSend(UUID uuid) {
        // 会话表里的每个人都是装着 mod 的中继客户端（没装的根本连不上），
        // 无须像 MC 通道那样再问一遍声明。
        return uuid != null && client.members().getByUuid(uuid) != null;
    }

    @Override
    public void sendRaw(UUID uuid, byte[] payload) {
        if (uuid == null || payload == null) return;
        RelayClient.Remote r = client.members().getByUuid(uuid);
        if (r == null) return;
        client.sendToMember(r.memberId, payload);
    }

    @Override
    public void chat(UUID uuid, String text) {
        // 房主本机一个出口：成员都有 mod，notice/error 帧已经覆盖。
        if (uuid != null && localChat != null) localChat.accept(text);
    }

    @Override
    public void execute(Runnable task) {
        if (engineExecutor != null) engineExecutor.accept(task);
        else task.run();
    }

    @Override
    public void warn(String message, Throwable t) {
        org.slf4j.LoggerFactory.getLogger("muonium-relay").warn(message, t);
    }

    @Override
    public boolean isOperator(UUID uuid) {
        // 中继房间没有「服务器管理员」概念：房主就是房主，其余是成员。
        // 返回 false 让引擎按房间内角色判权（与直连房间一致）。
        return false;
    }
}

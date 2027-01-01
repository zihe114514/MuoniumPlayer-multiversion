package com.muoniumplayer.party.direct;

import com.muoniumplayer.party.MpHost;

import java.util.UUID;

/**
 * 传输路由：MC 通道、直连房间、中继房间共用一个 {@link MpPartyClient}，但客户端只有
 * 「单当前通道」语义（{@code bind} 直接替换 host）。这一层把三路都收在手里，
 * 对外仍是一个 {@link MpHost}：直连/中继活跃时帧走 socket，否则走 MC 通道。
 *
 * <p>三路互斥由各自的会话生命周期保证：{@code MpDirect} 与 {@code MpRelay} 都要求
 * 同一时刻只有一路活跃（开房前先关另一路）。路由只负责「当前该往哪发」。</p>
 *
 * <p>各版本的 {@code MpNet} 初始化时调用 {@link #wrap} 把自己包进来再 bind，
 * {@link com.muoniumplayer.party.MpPartyClient} 其余代码不知道路由的存在。</p>
 */
public final class MpHostRouter implements MpHost {

    private static volatile MpHostRouter router;

    /** 各版本初始化时调用：把 MC 通道 host 包成路由并返回。幂等 —— 已包过就原样返回。 */
    public static synchronized MpHost wrap(MpHost mcHost) {
        if (mcHost instanceof MpHostRouter) return mcHost;
        MpHostRouter r = new MpHostRouter(mcHost);
        router = r;
        return r;
    }

    public static MpHostRouter instance() {
        return router;
    }

    /** Unpublish only the router created for the session being stopped. */
    public static synchronized void release(MpHost expected) {
        if (router == expected) router = null;
    }

    private final MpHost mcHost;
    /** 直连会话（成员侧）；null = 直连未活跃，帧走 MC 通道。由 {@link DirectClient} 换绑。 */
    private volatile MpHost directHost;
    /** 中继会话（成员侧或房主回环）；null = 中继未活跃。由 {@link MpRelay} 换绑。 */
    private volatile MpHost relayHost;

    private MpHostRouter(MpHost mcHost) {
        this.mcHost = mcHost;
    }

    void attachDirect(MpHost direct) {
        this.directHost = direct;
    }

    void detachDirect() {
        this.directHost = null;
    }

    /** 中继会话换绑（由 {@code MpRelay} 在握手成功后调用）。 */
    public void attachRelay(MpHost relay) {
        this.relayHost = relay;
    }

    public void detachRelay() {
        this.relayHost = null;
    }

    /** 当前路由指向的直连会话；null = 走 MC 通道（DirectClient.close 用它判「是不是我」）。 */
    MpHost currentDirect() {
        return directHost;
    }

    /** 当前路由指向的中继会话；null = 没在跑中继（RelayClient.close 用它判「是不是我」）。 */
    MpHost currentRelay() {
        return relayHost;
    }

    /**
     * 当前该往哪发。
     *
     * <p>优先级：直连 &gt; 中继 &gt; MC。两者理论上互斥，但会话切换的窗口里可能同时
     * 短暂非空 —— 直连先绑定，所以它赢；中继在绑定时已经要求直连为空。
     */
    private MpHost current() {
        MpHost d = directHost;
        if (d != null) return d;
        MpHost r = relayHost;
        if (r != null) return r;
        return mcHost;
    }

    /** 只问 MC 通道侧的身份（直连 / 中继握手用，不受路由当前指向影响）。 */
    public UUID mcSelfUuid() {
        try {
            return mcHost == null ? null : mcHost.selfUuid();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 只问 MC 通道侧的名字（直连 / 中继握手、中继页面用）。 */
    public String mcSelfName() {
        try {
            return mcHost == null ? null : mcHost.selfName();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public boolean canProbe() {
        MpHost selected = current();
        return selected != null && selected.canProbe();
    }

    @Override
    public boolean canSend() {
        MpHost h = current();
        try {
            return h != null && h.canSend();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void send(byte[] frame) {
        MpHost h = current();
        if (h != null) h.send(frame);
    }

    @Override
    public UUID selfUuid() {
        MpHost h = current();
        try {
            return h == null ? null : h.selfUuid();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public String selfName() {
        MpHost h = current();
        try {
            return h == null ? null : h.selfName();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public void chat(String message) {
        // 反馈写进 MC 聊天栏：直连房间独立于游戏服务器存活，聊天栏是唯一常在的出口。
        MpHost h = mcHost;
        if (h != null) h.chat(message);
    }
}

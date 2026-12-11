package com.muoniumplayer.party.relay;

import com.muoniumplayer.party.MpPartyClient;

/**
 * 中继会话与 {@code MpPartyClient} 之间的桥（真实实现）。
 *
 * <p>拆成单独一个类，是为了让 {@link MpRelay} 与 {@link RelayClient} 不 import
 * {@code MpPartyClient} —— 后者牵出 CloudMusic 与各平台的音乐类型，
 * {@code tools/relay-tests} 的纯 JVM 冒烟就编不动了。这里只有三行转发，
 * 代价远小于把整条链路从测试里摘出去。</p>
 */
public final class RelayClientBridge implements MpRelay.ClientBridge {

    @Override
    public void resetForSession() {
        MpPartyClient.resetForRelaySession();
    }

    @Override
    public void deliver(byte[] frame) {
        // 打中继标记：MpPartyClient.onFrame 的接收闸门据此放行（中继活跃时
        // MC 通道来的帧被丢弃，这一路必须过）。
        MpPartyClient.markRelaySource();
        try {
            MpPartyClient.onFrame(frame);
        } finally {
            MpPartyClient.clearRelaySource();
        }
    }

    @Override
    public void onDisconnect() {
        MpPartyClient.onDisconnect();
    }

    @Override
    public void onEngineReleased() {
        // 纯单人世界里中继房主把 LAN 引擎顶掉过；关房后按原参数重挂回去。
        try {
            com.muoniumplayer.party.lan.LanMpParty.onDirectReleased();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void joinRoom(String engineCode) {
        // 成员侧：引擎在房主那边，C_JOIN 必须经中继发出去（走路由 → RelayClient.send → c2s）。
        MpPartyClient.joinRelayEngineRoom(engineCode);
    }
}

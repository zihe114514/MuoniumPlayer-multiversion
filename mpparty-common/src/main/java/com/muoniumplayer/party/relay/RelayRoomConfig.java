package com.muoniumplayer.party.relay;

import yun.shan.mpsync.config.MpConfig;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 中继房间托管侧的引擎配置。
 *
 * <p>与 {@code DirectRoomConfig} 同一条思路：直接用 {@link MpConfig} 的默认值
 * （与服务器 mod 全新安装一致），只关掉在这个场景里没有意义的两样 ——
 * 服务器频道与公开房列表。中继模式下「全服」就是这一个房间，没有第二个房间可去，
 * 也没有发现页。</p>
 *
 * <p>配置落盘在 {@code config/muonium/mpsync-relay.json}；房主可以照服务器 mod 的
 * 文档调同步阈值、automix 提前量等参数。文件不存在时用默认值
 * （{@link MpConfig#load(Path)} 自带逐项夹取）。</p>
 */
public final class RelayRoomConfig {

    private RelayRoomConfig() {}

    /** 装配一份托管配置。 */
    public static MpConfig load(Path file) {
        MpConfig cfg = file != null && Files.isRegularFile(file)
                ? MpConfig.load(file)
                : new MpConfig();
        cfg.channelEnabled = false;
        cfg.publicRoomsEnabled = false;
        return cfg;
    }
}

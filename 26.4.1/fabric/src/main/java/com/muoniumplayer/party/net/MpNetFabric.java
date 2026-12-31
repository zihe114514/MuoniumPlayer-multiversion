package com.muoniumplayer.party.net;

import com.muoniumplayer.compat.mc.RuntimeParty;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import com.muoniumplayer.party.MpHost;
import com.muoniumplayer.party.MpPartyClient;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.UUID;

/**
 * 一起听通道的 Fabric 实现（26.2：负载注册表叫 serverbound/clientboundPlay）。
 *
 * <p>负载类型（{@link MpPayloads}）是原版 API，与 NeoForge 侧共用同一份共享源码；
 * 这里只换「怎么登记、怎么收发、怎么监听进出服务器」。
 */
public final class MpNetFabric implements MpHost {

    private static final MpNetFabric INSTANCE = new MpNetFabric();

    /** Use the same identity and channel types as the installed client. */
    public static void prepareSession() {
        RuntimeParty.configure(INSTANCE, MpNetFabric::listen,
                com.muoniumplayer.party.lan.LanNetFabric::platform);
    }

    private static boolean sessionTypes;

    private static Runnable listen() {
        if (!sessionTypes) {
            registerPayloadsCompat();
            sessionTypes = true;
        }
        if (!ClientPlayNetworking.registerGlobalReceiver(MpPayloads.S2C.TYPE,
                (payload, context) -> RuntimeParty.fromServer(payload.data()))) {
            throw new IllegalStateException("The room client receiver already has an owner");
        }
        try {
            if (!ServerPlayNetworking.registerGlobalReceiver(MpPayloads.C2S.TYPE,
                    (payload, context) -> RuntimeParty.fromPlayer(context.server(), context.player(), payload.data()))) {
                throw new IllegalStateException("The LAN receiver already has an owner");
            }
        } catch (RuntimeException | LinkageError error) {
            ClientPlayNetworking.unregisterGlobalReceiver(MpPayloads.S2C.TYPE.id());
            throw error;
        }
        return () -> {
            try { ClientPlayNetworking.unregisterGlobalReceiver(MpPayloads.S2C.TYPE.id()); }
            finally { ServerPlayNetworking.unregisterGlobalReceiver(MpPayloads.C2S.TYPE.id()); }
        };
    }

    private MpNetFabric() {
    }

    /** 客户端初始化时调用一次；服务器没装一起听服务端 mod 时全程无副作用。 */
    public static void register() {
        registerPayloadsCompat();

        MpPartyClient.bind(com.muoniumplayer.party.direct.MpHostRouter.wrap(INSTANCE));

        ClientPlayNetworking.registerGlobalReceiver(MpPayloads.S2C.TYPE,
                (payload, context) -> MpPartyClient.onFrame(payload.data()));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> MpPartyClient.onWorldJoin());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> MpPartyClient.onDisconnect());
    }

    /**
     * 同装服务端 mod 时服务端已登记过这两个 payload，注册表对重复登记直接抛
     * {@code IllegalArgumentException} 崩在启动。codec 两侧同一份源码，跳过不影响收发。
     */
    private static void registerPayloadsCompat() {
        try {
            PayloadTypeRegistry.serverboundPlay().register(MpPayloads.C2S.TYPE, MpPayloads.C2S.CODEC);
            PayloadTypeRegistry.clientboundPlay().register(MpPayloads.S2C.TYPE, MpPayloads.S2C.CODEC);
        } catch (IllegalArgumentException alreadyRegistered) {
            System.out.println("[MpParty] mpsync payload 已由服务端 mod 登记，跳过重复登记（同装模式）");
        }
    }

    @Override
    public boolean canSend() {
        try {
            return ClientPlayNetworking.canSend(MpPayloads.C2S.TYPE);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void send(byte[] frame) {
        ClientPlayNetworking.send(new MpPayloads.C2S(frame));
    }

    @Override
    public UUID selfUuid() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player == null ? null : mc.player.getUUID();
    }

    @Override
    public String selfName() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player == null ? null : mc.player.getName().getString();
    }

    @Override
    public void chat(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal(message));
    }
}

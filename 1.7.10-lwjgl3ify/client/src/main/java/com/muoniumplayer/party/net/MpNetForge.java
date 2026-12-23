package com.muoniumplayer.party.net;

import com.muoniumplayer.party.MpHost;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.party.MpProto;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.network.FMLEventChannel;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.handshake.NetworkDispatcher;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.util.ChatComponentText;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * 1.7.10 Forge 一起听网络通道（{@code mpsync:c2s} / {@code mpsync:s2c}）。
 */
public final class MpNetForge implements MpHost {

    public static final String C2S_CHANNEL = MpProto.NAMESPACE + ":" + MpProto.C2S_PATH;
    public static final String S2C_CHANNEL = MpProto.NAMESPACE + ":" + MpProto.S2C_PATH;

    private static final MpNetForge INSTANCE = new MpNetForge();

    private static FMLEventChannel c2sChannel;
    private static FMLEventChannel s2cChannel;
    private static volatile BiConsumer<EntityPlayerMP, byte[]> serverListener;
    private static volatile boolean receivedAnyS2c;

    private static final FrameChunker.Reassembler S2C_REASSEMBLER = new FrameChunker.Reassembler();
    private static final Map<UUID, FrameChunker.Reassembler> C2S_REASSEMBLERS = new ConcurrentHashMap<>();

    private MpNetForge() {
    }

    public static void register() {
        c2sChannel = NetworkRegistry.INSTANCE.newEventDrivenChannel(C2S_CHANNEL);
        s2cChannel = NetworkRegistry.INSTANCE.newEventDrivenChannel(S2C_CHANNEL);

        c2sChannel.register(INSTANCE);
        s2cChannel.register(INSTANCE);
        FMLCommonHandler.instance().bus().register(INSTANCE);

        MpPartyClient.bind(com.muoniumplayer.party.direct.MpHostRouter.wrap(INSTANCE));
    }

    public static void addServerListener(BiConsumer<EntityPlayerMP, byte[]> sink) {
        serverListener = sink;
    }

    public static void sendS2cRaw(EntityPlayerMP player, byte[] frame) {
        if (player == null || frame == null || s2cChannel == null) {
            return;
        }
        List<byte[]> packets = FrameChunker.split(frame);
        for (byte[] chunk : packets) {
            s2cChannel.sendTo(new FMLProxyPacket(Unpooled.wrappedBuffer(chunk), S2C_CHANNEL), player);
        }
    }

    @SubscribeEvent
    public void onClientPacket(FMLNetworkEvent.ClientCustomPacketEvent event) {
        if (event.packet == null || !S2C_CHANNEL.equals(event.packet.channel())) {
            return;
        }
        ByteBuf buf = event.packet.payload();
        if (buf == null || !buf.isReadable()) {
            return;
        }
        byte[] raw = new byte[Math.min(buf.readableBytes(), MpProto.MAX_FRAME)];
        buf.readBytes(raw);
        receivedAnyS2c = true;
        byte[] full = S2C_REASSEMBLER.accept(raw);
        if (full != null) {
            MpPartyClient.onFrame(full);
        }
    }

    @SubscribeEvent
    public void onServerPacket(FMLNetworkEvent.ServerCustomPacketEvent event) {
        BiConsumer<EntityPlayerMP, byte[]> sink = serverListener;
        if (sink == null || event.packet == null || !C2S_CHANNEL.equals(event.packet.channel())) {
            return;
        }
        if (!(event.handler instanceof NetHandlerPlayServer)) {
            return;
        }
        EntityPlayerMP sender = ((NetHandlerPlayServer) event.handler).playerEntity;
        if (sender == null) {
            return;
        }
        ByteBuf buf = event.packet.payload();
        if (buf == null || !buf.isReadable()) {
            return;
        }
        byte[] raw = new byte[Math.min(buf.readableBytes(), MpProto.MAX_FRAME)];
        buf.readBytes(raw);
        FrameChunker.Reassembler re = C2S_REASSEMBLERS.computeIfAbsent(
                sender.getUniqueID(), k -> new FrameChunker.Reassembler());
        byte[] full = re.accept(raw);
        if (full != null) {
            sink.accept(sender, full);
        }
    }

    @SubscribeEvent
    public void onConnected(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        receivedAnyS2c = false;
        S2C_REASSEMBLER.clear();
        MpPartyClient.onWorldJoin();
    }

    @SubscribeEvent
    public void onDisconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        receivedAnyS2c = false;
        S2C_REASSEMBLER.clear();
        C2S_REASSEMBLERS.clear();
        MpPartyClient.onDisconnect();
    }

    @Override
    public boolean canSend() {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null || mc.thePlayer == null) {
                return false;
            }
            if (mc.isIntegratedServerRunning() || receivedAnyS2c) {
                return true;
            }
            NetHandlerPlayClient nh = mc.getNetHandler();
            return nh != null && nh.getNetworkManager() != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void send(byte[] frame) {
        if (frame == null || c2sChannel == null) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.getNetHandler() == null) {
            return;
        }
        List<byte[]> packets = FrameChunker.split(frame);
        for (byte[] chunk : packets) {
            c2sChannel.sendToServer(new FMLProxyPacket(Unpooled.wrappedBuffer(chunk), C2S_CHANNEL));
        }
    }

    @Override
    public UUID selfUuid() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.thePlayer == null) {
            return null;
        }
        return mc.thePlayer.getUniqueID();
    }

    @Override
    public String selfName() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.thePlayer != null) {
            return mc.thePlayer.getCommandSenderName();
        }
        if (mc != null && mc.getSession() != null) {
            return mc.getSession().getUsername();
        }
        return null;
    }

    @Override
    public void chat(String message) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.thePlayer != null && message != null) {
            mc.thePlayer.addChatMessage(new ChatComponentText(message));
        }
    }
}

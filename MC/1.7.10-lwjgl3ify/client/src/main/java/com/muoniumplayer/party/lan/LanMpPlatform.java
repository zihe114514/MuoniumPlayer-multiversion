package com.muoniumplayer.party.lan;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;
import yun.shan.mpsync.platform.MpPlatform;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * 1.7.10 集成服务器 / 局域网主机一起听平台适配器。
 */
public final class LanMpPlatform implements MpPlatform {

    private final MinecraftServer server;
    private final Predicate<EntityPlayerMP> canSend;
    private final BiConsumer<EntityPlayerMP, byte[]> sender;
    private final Queue<Runnable> pendingTasks = new ConcurrentLinkedQueue<>();

    public LanMpPlatform(MinecraftServer server,
                         Predicate<EntityPlayerMP> canSend,
                         BiConsumer<EntityPlayerMP, byte[]> sender) {
        this.server = server;
        this.canSend = canSend;
        this.sender = sender;
    }

    public void drainTasks() {
        Runnable task;
        while ((task = pendingTasks.poll()) != null) {
            try {
                task.run();
            } catch (Throwable t) {
                warn("[muonium-lan] 服务端任务执行异常", t);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private List<EntityPlayerMP> allPlayers() {
        if (server == null || server.getConfigurationManager() == null) {
            return java.util.Collections.emptyList();
        }
        return (List<EntityPlayerMP>) server.getConfigurationManager().playerEntityList;
    }

    private EntityPlayerMP player(UUID uuid) {
        if (uuid == null) return null;
        for (EntityPlayerMP p : allPlayers()) {
            if (p != null && uuid.equals(p.getUniqueID())) {
                return p;
            }
        }
        return null;
    }

    @Override
    public String nameOf(UUID uuid) {
        EntityPlayerMP p = player(uuid);
        return p == null ? null : p.getCommandSenderName();
    }

    @Override
    public UUID uuidByName(String name) {
        if (name == null || name.trim().isEmpty()) return null;
        for (EntityPlayerMP p : allPlayers()) {
            if (p != null && name.equalsIgnoreCase(p.getCommandSenderName())) {
                return p.getUniqueID();
            }
        }
        return null;
    }

    @Override
    public Collection<UUID> onlinePlayers() {
        List<UUID> out = new ArrayList<>();
        for (EntityPlayerMP p : allPlayers()) {
            if (p != null) {
                out.add(p.getUniqueID());
            }
        }
        return out;
    }

    @Override
    public boolean canSend(UUID uuid) {
        EntityPlayerMP p = player(uuid);
        if (p == null) return false;
        try {
            return canSend.test(p);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void sendRaw(UUID uuid, byte[] payload) {
        EntityPlayerMP p = player(uuid);
        if (p == null || payload == null) return;
        sender.accept(p, payload);
    }

    @Override
    public void chat(UUID uuid, String text) {
        EntityPlayerMP p = player(uuid);
        if (p != null && text != null) {
            p.addChatMessage(new ChatComponentText(text));
        }
    }

    @Override
    public void execute(Runnable task) {
        if (task != null) {
            pendingTasks.add(task);
        }
    }

    @Override
    public void warn(String message, Throwable t) {
        LanMpParty.LanLog.warn(message, t);
    }

    @Override
    public boolean isOperator(UUID uuid) {
        EntityPlayerMP p = player(uuid);
        if (p == null || server == null || server.getConfigurationManager() == null) {
            return false;
        }
        return server.getConfigurationManager().func_152596_g(p.getGameProfile());
    }
}

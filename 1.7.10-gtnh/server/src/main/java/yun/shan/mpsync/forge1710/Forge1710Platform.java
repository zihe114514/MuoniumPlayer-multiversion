package yun.shan.mpsync.forge1710;

import cpw.mods.fml.common.network.FMLEventChannel;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import yun.shan.mpsync.platform.MpPlatform;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Forge 1.7.10 专用服务端 {@link MpPlatform} 实现。
 */
final class Forge1710Platform implements MpPlatform {

    private static final Logger LOG = LogManager.getLogger("mpsync");

    private final MinecraftServer server;
    private final FMLEventChannel s2cChannel;
    private final String s2cChannelName;
    private final Queue<Runnable> pendingTasks = new ConcurrentLinkedQueue<>();

    Forge1710Platform(MinecraftServer server, FMLEventChannel s2cChannel, String s2cChannelName) {
        this.server = server;
        this.s2cChannel = s2cChannel;
        this.s2cChannelName = s2cChannelName;
    }

    void drainTasks() {
        Runnable task;
        while ((task = pendingTasks.poll()) != null) {
            try {
                task.run();
            } catch (Throwable t) {
                LOG.warn("[mpsync] 任务执行异常", t);
            }
        }
    }

    @SuppressWarnings("unchecked")
    List<EntityPlayerMP> allPlayers() {
        if (server == null || server.getConfigurationManager() == null) {
            return Collections.emptyList();
        }
        return (List<EntityPlayerMP>) server.getConfigurationManager().playerEntityList;
    }

    EntityPlayerMP player(UUID uuid) {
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
        return p != null && p.playerNetServerHandler != null;
    }

    @Override
    public void sendRaw(UUID uuid, byte[] payload) {
        EntityPlayerMP p = player(uuid);
        if (p == null || p.playerNetServerHandler == null || payload == null) return;
        for (byte[] chunk : ServerFrameChunker.split(payload)) {
            s2cChannel.sendTo(new FMLProxyPacket(Unpooled.wrappedBuffer(chunk), s2cChannelName), p);
        }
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
        if (t == null) LOG.warn(message);
        else LOG.warn(message, t);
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

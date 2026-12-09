package com.muoniumplayer.party.lan;

import com.muoniumplayer.party.net.MpNetForge;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;

import java.io.File;
import java.nio.file.Path;

/**
 * 1.7.10 集成服务器 / 局域网一起听桥接。
 */
public final class LanNetForge {

    private static final LanNetForge INSTANCE = new LanNetForge();
    private static Path configDir;
    private static volatile LanMpPlatform activePlatform;

    private LanNetForge() {
    }

    public static void register(File modConfigDir) {
        configDir = (modConfigDir != null ? modConfigDir.toPath() : Path.of("config")).resolve("muonium");
        MpNetForge.addServerListener(LanNetForge::onC2s);
        FMLCommonHandler.instance().bus().register(INSTANCE);
    }

    private static void onC2s(EntityPlayerMP sender, byte[] data) {
        if (sender == null || data == null) {
            return;
        }
        final java.util.UUID uuid = sender.getUniqueID();
        final LanMpPlatform p = activePlatform;
        if (p != null) {
            p.execute(() -> LanMpParty.onC2sFrame(uuid, data));
        } else {
            LanMpParty.onC2sFrame(uuid, data);
        }
    }

    public static void onServerStarting(FMLServerStartingEvent event) {
        try {
            MinecraftServer server = event.getServer();
            LanMpPlatform platform = new LanMpPlatform(server,
                    p -> p != null && p.playerNetServerHandler != null,
                    MpNetForge::sendS2cRaw);
            activePlatform = platform;
            LanMpParty.onServerStarting(isIntegrated(server), platform, configDir);
        } catch (Throwable t) {
            org.apache.logging.log4j.LogManager.getLogger("muonium-lan")
                    .error("[muonium-lan] 集成服务端一起听引擎启动失败（不影响单人世界进入）", t);
            activePlatform = null;
        }
    }

    public static void onServerStopped() {
        activePlatform = null;
        LanMpParty.onServerStopped();
    }

    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.player instanceof EntityPlayerMP) {
            LanMpParty.onPlayerJoin(event.player.getUniqueID());
        }
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.player instanceof EntityPlayerMP) {
            LanMpParty.onPlayerQuit(event.player.getUniqueID());
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        LanMpPlatform p = activePlatform;
        if (p != null) {
            p.drainTasks();
        }
        LanMpParty.tick();
    }

    private static boolean isIntegrated(MinecraftServer server) {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            return mc != null && server != null && server == mc.getIntegratedServer();
        } catch (Throwable t) {
            return false;
        }
    }
}

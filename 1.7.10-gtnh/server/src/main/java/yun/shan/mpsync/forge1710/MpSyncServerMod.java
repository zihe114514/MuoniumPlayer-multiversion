package yun.shan.mpsync.forge1710;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.FMLEventChannel;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.common.network.NetworkRegistry;
import io.netty.buffer.ByteBuf;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.util.ChatComponentText;
import yun.shan.mpsync.MpParty;
import yun.shan.mpsync.command.MpTextCommands;
import yun.shan.mpsync.net.Proto;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 1.7.10 GTNH 轻量级一起听服务端同步 Mod（{@code mpsync}）。
 *
 * <p>{@code acceptableRemoteVersions = "*"} 保证未装 MuoniumPlayer 的普通玩家也能正常进入服务器。</p>
 */
@Mod(
        modid = MpParty.MODID,
        name = "MuoniumSync",
        version = "2.7.3",
        acceptableRemoteVersions = "*"
)
public final class MpSyncServerMod {

    public static final String C2S_CHANNEL = Proto.NAMESPACE + ":" + Proto.C2S_PATH;
    public static final String S2C_CHANNEL = Proto.NAMESPACE + ":" + Proto.S2C_PATH;

    private static FMLEventChannel c2sChannel;
    private static FMLEventChannel s2cChannel;
    private static Path configFile;
    private static volatile Forge1710Platform activePlatform;
    private static final Map<UUID, ServerFrameChunker.Reassembler> REASSEMBLERS = new ConcurrentHashMap<>();

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        File cfgDir = event.getModConfigurationDirectory();
        configFile = (cfgDir != null ? cfgDir.toPath() : Path.of("config")).resolve("mpsync.json");

        c2sChannel = NetworkRegistry.INSTANCE.newEventDrivenChannel(C2S_CHANNEL);
        s2cChannel = NetworkRegistry.INSTANCE.newEventDrivenChannel(S2C_CHANNEL);
        c2sChannel.register(this);
        s2cChannel.register(this);
        FMLCommonHandler.instance().bus().register(this);
    }

    @Mod.EventHandler
    public void onServerStarting(FMLServerStartingEvent event) {
        // 避免与单人客户端内嵌的 LanMpParty 双重初始化
        if (!event.getServer().isDedicatedServer()) {
            return;
        }
        REASSEMBLERS.clear();
        Forge1710Platform platform = new Forge1710Platform(event.getServer(), s2cChannel, S2C_CHANNEL);
        activePlatform = platform;
        MpParty.init(platform, configFile);
        event.registerServerCommand(new MpCommand());
    }

    @Mod.EventHandler
    public void onServerStopping(FMLServerStoppingEvent event) {
        if (activePlatform != null) {
            MpParty.shutdown();
            activePlatform = null;
            REASSEMBLERS.clear();
        }
    }

    @SubscribeEvent
    public void onServerPacket(FMLNetworkEvent.ServerCustomPacketEvent event) {
        if (activePlatform == null || event.packet == null || !C2S_CHANNEL.equals(event.packet.channel())) {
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
        byte[] raw = new byte[Math.min(buf.readableBytes(), Proto.MAX_FRAME)];
        buf.readBytes(raw);
        ServerFrameChunker.Reassembler re = REASSEMBLERS.computeIfAbsent(
                sender.getUniqueID(), k -> new ServerFrameChunker.Reassembler());
        byte[] full = re.accept(raw);
        if (full != null) {
            MpParty.onPacket(sender.getUniqueID(), full);
        }
    }

    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (activePlatform != null && event.player instanceof EntityPlayerMP) {
            MpParty.onPlayerJoin(event.player.getUniqueID());
        }
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (activePlatform != null && event.player instanceof EntityPlayerMP) {
            UUID uuid = event.player.getUniqueID();
            REASSEMBLERS.remove(uuid);
            MpParty.onPlayerQuit(uuid);
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Forge1710Platform p = activePlatform;
        if (p == null) {
            return;
        }
        p.drainTasks();
        MpParty.tick();
    }

    private static final class MpCommand extends CommandBase {

        @Override
        public String getCommandName() {
            return "mp";
        }

        @Override
        public String getCommandUsage(ICommandSender sender) {
            return "/mp <create|join|leave|invite|play|skip|pause|resume|info|queue|help>";
        }

        @Override
        public int getRequiredPermissionLevel() {
            return 0;
        }

        @Override
        public boolean canCommandSenderUseCommand(ICommandSender sender) {
            return sender instanceof EntityPlayerMP;
        }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            if (!(sender instanceof EntityPlayerMP)) {
                sender.addChatMessage(new ChatComponentText("此指令仅限玩家使用"));
                return;
            }
            EntityPlayerMP player = (EntityPlayerMP) sender;
            Forge1710Platform p = activePlatform;
            boolean op = p != null && p.isOperator(player.getUniqueID());
            List<String> lines = MpTextCommands.run(player.getUniqueID(), op, args);
            for (String line : lines) {
                player.addChatMessage(new ChatComponentText(line));
            }
        }

        @Override
        @SuppressWarnings("rawtypes")
        public List addTabCompletionOptions(ICommandSender sender, String[] args) {
            Forge1710Platform p = activePlatform;
            List<String> names = new ArrayList<>();
            boolean op = false;
            if (p != null) {
                for (EntityPlayerMP online : p.allPlayers()) {
                    if (online != null) names.add(online.getCommandSenderName());
                }
                if (sender instanceof EntityPlayerMP) {
                    op = p.isOperator(((EntityPlayerMP) sender).getUniqueID());
                }
            }
            return MpTextCommands.suggest(args, names, op);
        }
    }
}

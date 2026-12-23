package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.acoustics.SpeakerLayout;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerSession;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.Locale;

/**
 * 1.7.10 世界声源管理：世界身份隔离、单箱/双箱/多声道舞台布局与预览，核心会话逻辑委托共享 {@link SpeakerSession}。
 */
public final class SpeakerManager {

    private static final double SURFACE_OFFSET = 0.5;
    private static SpeakerStore store;
    private static SpeakerSession session;

    private SpeakerManager() {
    }

    public static void init() {
        store = SpeakerStore.load();
        session = new SpeakerSession(store);
    }

    static SpeakerLayout layout() {
        if (session == null) {
            init();
        }
        return session.layout();
    }

    public static SpeakerSession controls() {
        return session;
    }

    public static boolean hasSpeaker() {
        return SpeakerState.active();
    }

    static boolean worldOutput() {
        return session != null && session.worldOutput();
    }

    static Object samplingKey() {
        return session == null ? null : session.token();
    }

    static SpeakerState samplingOrigin(World world, int channel) {
        return worldOutput() && session.matches(world) && session.status(channel) == SpeakerState.Status.ACTIVE
                ? layout().at(channel) : null;
    }

    private static void bind(Minecraft mc) {
        if (session == null) {
            init();
        }
        if (mc == null || mc.theWorld == null || mc.thePlayer == null) {
            if (!session.matches(null)) {
                session.enter(null, null, null);
            }
            return;
        }
        if (session.matches(mc.theWorld) && session.ready()) {
            return;
        }
        String identity = resolveWorldIdentity(mc);
        if (!session.matches(mc.theWorld) || identity != null) {
            session.enter(mc.theWorld, identity, dimKey(mc.theWorld));
        }
    }

    private static String resolveWorldIdentity(Minecraft mc) {
        try {
            IntegratedServer local = mc.getIntegratedServer();
            if (local != null && local.getFolderName() != null && !local.getFolderName().isEmpty()) {
                return "save:" + local.getFolderName();
            }
        } catch (Throwable ignored) {
        }
        try {
            ServerData remote = mc.func_147104_D();
            if (remote != null && remote.serverIP != null && !remote.serverIP.trim().isEmpty()) {
                return "server:" + remote.serverIP.trim().toLowerCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static void toggle() {
        Minecraft mc = Minecraft.getMinecraft();
        bind(mc);
        if (mc == null || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        if (!session.ready()) {
            say(mc, "\u00a7e[声源] 暂时无法识别存档或服务器，未更改音响。");
            return;
        }
        double eyeX = mc.thePlayer.posX;
        double eyeY = ListenerProbe.eyeYOf(mc.thePlayer);
        double eyeZ = mc.thePlayer.posZ;
        session.updateEye(eyeX, eyeY, eyeZ);
        if (target(mc, eyeX, eyeY, eyeZ, true)) {
            SpeakerStore.save(store);
        }
    }

    private static boolean target(Minecraft mc, double eyeX, double eyeY, double eyeZ, boolean apply) {
        MovingObjectPosition hit = mc.objectMouseOver;
        boolean isBlock = hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK && hit.hitVec != null;
        if (!isBlock) {
            session.clearAim();
            if (!apply || (hit != null && hit.typeOfHit != MovingObjectPosition.MovingObjectType.MISS)) {
                return false;
            }
            if (hit == null || session.preset() != null) {
                return session.emptyAction(mc.thePlayer.isSneaking(), msg -> say(mc, msg));
            }
            return false;
        }
        Vec3 loc = hit.hitVec;
        ForgeDirection dir = ForgeDirection.getOrientation(hit.sideHit);
        double ax = loc.xCoord + dir.offsetX * SURFACE_OFFSET;
        double ay = loc.yCoord + dir.offsetY * SURFACE_OFFSET;
        double az = loc.zCoord + dir.offsetZ * SURFACE_OFFSET;
        if (session.preset() != null) {
            session.aim(ax, ay, az, dir.offsetX, dir.offsetZ);
            return apply && session.placePreview(msg -> say(mc, msg));
        }
        SpeakerState placed = SpeakerState.place(ax, ay, az, dimKey(mc.theWorld));
        if (placed == null) {
            say(mc, "\u00a7c[声源] 坐标非法，放置失败。");
            return false;
        }
        return apply && session.edit(mc.thePlayer.isSneaking(), placed, eyeX, eyeY, eyeZ,
                loc.xCoord, loc.yCoord, loc.zCoord, msg -> say(mc, msg));
    }

    public static void tick() {
        Minecraft mc = Minecraft.getMinecraft();
        bind(mc);
        if (mc == null || mc.theWorld == null || mc.thePlayer == null) {
            return;
        }
        double eyeX = mc.thePlayer.posX;
        double eyeY = ListenerProbe.eyeYOf(mc.thePlayer);
        double eyeZ = mc.thePlayer.posZ;
        if (store.consumeSaveFailure()) {
            say(mc, "\u00a7e[声源] 布局未能写入文件，本次更改仅在本局生效。");
        }
        session.updateEye(eyeX, eyeY, eyeZ);
        if (session.preset() != null) {
            target(mc, eyeX, eyeY, eyeZ, false);
        }
        SpeakerLayout layout = layout();
        session.update(
                status(mc.theWorld, eyeX, eyeY, eyeZ, layout.first()),
                layout.paired() ? status(mc.theWorld, eyeX, eyeY, eyeZ, layout.second()) : null,
                msg -> say(mc, msg));
    }

    private static SpeakerState.Status status(World world, double eyeX, double eyeY, double eyeZ, SpeakerState s) {
        if (s == null) {
            return worldOutput() ? SpeakerState.Status.DIMENSION_MISMATCH : SpeakerState.Status.ACTIVE;
        }
        if (s.distanceTo(eyeX, eyeY, eyeZ) > SpeakerState.RANGE_METERS) {
            return SpeakerState.Status.OUT_OF_RANGE;
        }
        return chunkLoaded(world, s) ? SpeakerState.Status.ACTIVE : SpeakerState.Status.CHUNK_UNLOADED;
    }

    private static boolean chunkLoaded(World world, SpeakerState s) {
        try {
            int cx = MathHelper.floor_double(s.x()) >> 4;
            int cz = MathHelper.floor_double(s.z()) >> 4;
            return world.getChunkProvider() != null && world.getChunkProvider().chunkExists(cx, cz);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static String dimKey(World world) {
        int id = world != null && world.provider != null ? world.provider.dimensionId : 0;
        return "dim:" + id;
    }

    private static void say(Minecraft mc, String text) {
        try {
            if (mc != null && mc.ingameGUI != null && mc.ingameGUI.getChatGUI() != null && text != null) {
                mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(text));
            }
        } catch (Throwable ignored) {
        }
    }
}

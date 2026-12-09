package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerStore;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

/**
 * 1.7.10 世界声源（「虚拟音箱」）的放置/移除与逐 tick 降级判定。
 */
public final class SpeakerManager {

    private static final double REMOVE_RADIUS = 2.5;
    private static final double SURFACE_OFFSET = 0.5;

    private static volatile SpeakerState.Status status = SpeakerState.Status.ACTIVE;
    private static SpeakerState.Status lastAnnounced;

    private SpeakerManager() {
    }

    public static void init() {
        SpeakerState loaded = SpeakerStore.load();
        if (loaded != null) {
            SpeakerState.set(loaded);
            status = SpeakerState.Status.ACTIVE;
        }
    }

    public static SpeakerState.Status currentStatus() {
        return status;
    }

    public static boolean hasSpeaker() {
        return SpeakerState.active();
    }

    public static SpeakerState samplingOrigin(World world) {
        SpeakerState s = SpeakerState.get();
        if (s == null || world == null) {
            return null;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.thePlayer == null) {
            return null;
        }
        if (status != SpeakerState.Status.ACTIVE) {
            return null;
        }
        return s;
    }

    public static void toggle() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        SpeakerState existing = SpeakerState.get();
        if (existing != null) {
            MovingObjectPosition hit = mc.objectMouseOver;
            if (hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                    && hit.hitVec != null) {
                double dx = hit.hitVec.xCoord - existing.x();
                double dy = hit.hitVec.yCoord - existing.y();
                double dz = hit.hitVec.zCoord - existing.z();
                if (dx * dx + dy * dy + dz * dz < REMOVE_RADIUS * REMOVE_RADIUS) {
                    remove(mc);
                    return;
                }
            }
        }
        place(mc);
    }

    private static void place(Minecraft mc) {
        MovingObjectPosition hit = mc.objectMouseOver;
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK || hit.hitVec == null) {
            say(mc, "\u00a7e[声源] 需要一个落点：准星对准方块表面再按。");
            return;
        }
        Vec3 loc = hit.hitVec;
        ForgeDirection dir = ForgeDirection.getOrientation(hit.sideHit);
        double ax = loc.xCoord + dir.offsetX * SURFACE_OFFSET;
        double ay = loc.yCoord + dir.offsetY * SURFACE_OFFSET;
        double az = loc.zCoord + dir.offsetZ * SURFACE_OFFSET;

        SpeakerState placed = SpeakerState.place(ax, ay, az, dimKey(mc.theWorld));
        if (placed == null) {
            say(mc, "\u00a7c[声源] 坐标非法，放置失败。");
            return;
        }
        SpeakerState.set(placed);
        status = SpeakerState.Status.ACTIVE;
        lastAnnounced = null;
        SpeakerStore.save(placed);
        say(mc, String.format("\u00a7a[声源] 已放置在 (%.1f, %.1f, %.1f)。再按一次（瞄准它）移除，瞄准别处挪位。",
                ax, ay, az));
    }

    private static void remove(Minecraft mc) {
        SpeakerState.set(null);
        status = SpeakerState.Status.ACTIVE;
        lastAnnounced = null;
        SpeakerStore.save(null);
        say(mc, "\u00a7a[声源] 已移除，音乐回到随身（玩家即声源）。");
    }

    public static void tick() {
        Minecraft mc = Minecraft.getMinecraft();
        SpeakerState s = SpeakerState.get();
        if (s == null) {
            status = SpeakerState.Status.ACTIVE;
            lastAnnounced = null;
            return;
        }
        if (mc == null || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        SpeakerState.Status prev = status;
        if (!dimKey(mc.theWorld).equals(s.dimension())) {
            status = SpeakerState.Status.DIMENSION_MISMATCH;
        } else {
            double eyeY = ListenerProbe.eyeYOf(mc.thePlayer);
            double dist = s.distanceTo(mc.thePlayer.posX, eyeY, mc.thePlayer.posZ);
            if (dist > SpeakerState.RANGE_METERS) {
                status = SpeakerState.Status.OUT_OF_RANGE;
            } else if (!chunkLoaded(mc.theWorld, s)) {
                status = SpeakerState.Status.CHUNK_UNLOADED;
            } else {
                status = SpeakerState.Status.ACTIVE;
            }
        }
        if (status != prev || (status != SpeakerState.Status.ACTIVE && lastAnnounced != status)) {
            announceStatus(mc, status);
        }
        lastAnnounced = status;
    }

    private static String dimKey(World world) {
        int id = world != null && world.provider != null ? world.provider.dimensionId : 0;
        return "dim:" + id;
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

    private static void announceStatus(Minecraft mc, SpeakerState.Status st) {
        switch (st) {
            case OUT_OF_RANGE:
                say(mc, "\u00a7e[声源] 已超出有效范围（" + (int) SpeakerState.RANGE_METERS
                        + " 格），音量淡出；走近自动恢复。");
                break;
            case DIMENSION_MISMATCH:
                say(mc, "\u00a7e[声源] 音箱在其他维度，这里听不到。");
                break;
            case CHUNK_UNLOADED:
                say(mc, "\u00a7e[声源] 音箱所在区块已卸载，声音降级；回到加载范围恢复。");
                break;
            case ACTIVE:
                say(mc, "\u00a7a[声源] 信号恢复。");
                break;
            default:
                break;
        }
    }

    private static void say(Minecraft mc, String text) {
        try {
            if (mc != null && mc.ingameGUI != null && mc.ingameGUI.getChatGUI() != null) {
                mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(text));
            }
        } catch (Throwable ignored) {
        }
    }
}

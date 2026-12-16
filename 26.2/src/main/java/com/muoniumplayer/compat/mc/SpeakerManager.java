package com.muoniumplayer.compat.mc;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import com.muoniumplayer.core.ncm.music.acoustics.SpeakerSession;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerStore;

/** 世界身份和输入在客户端线程读取，跨维度布局与迁移由共享层管理。 */
public final class SpeakerManager {
    private static final double REMOVE_RADIUS = 2.5;
    private static final double SURFACE_OFFSET = 0.5;
    private static SpeakerStore store;
    private static SpeakerSession session;

    private SpeakerManager() { }

    public static void init() {
        store = SpeakerStore.load();
        session = new SpeakerSession(store);
    }

    public static SpeakerState.Status currentStatus() {
        return session.status();
    }

    public static boolean hasSpeaker() {
        return SpeakerState.active();
    }

    static boolean worldOutput() {
        return session.worldOutput();
    }

    static Object samplingKey() {
        return session.token();
    }

    static SpeakerState samplingOrigin(Level world) {
        return worldOutput() && session.matches(world) && currentStatus() == SpeakerState.Status.ACTIVE
                ? SpeakerState.get() : null;
    }

    private static void bind(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            if (!session.matches(null)) session.enter(null, null, null);
            return;
        }
        if (session.matches(mc.level) && session.ready()) return;
        var local = mc.getSingleplayerServer();
        var remote = mc.getCurrentServer();
        String identity = local != null
                ? "save:" + local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                : remote != null && remote.ip != null && !remote.ip.isBlank()
                    ? "server:" + remote.ip.trim().toLowerCase(java.util.Locale.ROOT) : null;
        if (!session.matches(mc.level) || identity != null) {
            session.enter(mc.level, identity, mc.level.dimension().toString());
        }
    }

    public static void toggle() {
        final Minecraft mc = Minecraft.getInstance();
        // 按键派发早于本 tick 的声学采样，不能沿用上一世界的布局。
        bind(mc);
        if (mc.player == null || mc.level == null) return;
        if (!session.ready()) {
            say(mc, "§e[声源] 暂时无法识别存档或服务器，未更改音响。");
            return;
        }
        if (mc.player.isShiftKeyDown() && session.unclaimed() != null
                && (mc.hitResult == null || mc.hitResult.getType() == HitResult.Type.MISS)) {
            change(mc, session.unclaimed());
            say(mc, "§a[声源] 已将旧音响绑定到当前世界。");
            return;
        }
        if (session.hasLayout() && (mc.hitResult == null || mc.hitResult.getType() == HitResult.Type.MISS)) {
            if (session.toggleOutput(message -> say(mc, message))) save(mc);
            return;
        }
        final SpeakerState existing = SpeakerState.get();
        if (existing != null) {
            final HitResult hit = mc.hitResult;
            if (hit != null && hit.getType() == HitResult.Type.BLOCK
                    && hit.getLocation().distanceToSqr(existing.x(), existing.y(), existing.z())
                            < REMOVE_RADIUS * REMOVE_RADIUS) {
                change(mc, null);
                say(mc, session.hasLayout() ? "§a[声源] 已移除本维度音响，其他维度的音响仍保留。"
                        : "§a[声源] 已移除音响，音乐回到随身播放。");
                return;
            }
        }
        place(mc);
    }

    /** 放置:准星命中面外浮 0.5 格。 */
    private static void place(Minecraft mc) {
        final HitResult hit = mc.hitResult;
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) {
            say(mc, "§e[声源] 需要一个落点:准星对准方块表面再按。");
            return;
        }
        final BlockHitResult blockHit = (BlockHitResult) hit;
        final Vec3 loc = blockHit.getLocation();
        final Vec3 normal = new Vec3(blockHit.getDirection().getStepX(),
                blockHit.getDirection().getStepY(), blockHit.getDirection().getStepZ());
        final Vec3 anchor = loc.add(normal.scale(SURFACE_OFFSET));
        final SpeakerState placed = SpeakerState.place(
                anchor.x, anchor.y, anchor.z, mc.level.dimension().toString());
        if (placed == null) {
            say(mc, "§c[声源] 坐标非法,放置失败。");
            return;
        }
        change(mc, placed);
        session.describePlacement(message -> say(mc, message));
    }

    private static void change(Minecraft mc, SpeakerState next) {
        session.replace(next);
        save(mc);
    }

    private static void save(Minecraft mc) {
        if (!SpeakerStore.save(store)) say(mc, "§e[声源] 布局未能写入文件，本次更改仅在本局生效。");
    }

    public static void tick() {
        final Minecraft mc = Minecraft.getInstance();
        bind(mc);
        if (mc.level == null || mc.player == null) return;
        SpeakerState s = SpeakerState.get();
        SpeakerState.Status next = SpeakerState.Status.ACTIVE;
        if (s == null) {
            if (worldOutput()) next = SpeakerState.Status.DIMENSION_MISMATCH;
        } else {
            Vec3 eye = mc.player.getEyePosition();
            if (s.distanceTo(eye.x, eye.y, eye.z) > SpeakerState.RANGE_METERS) {
                next = SpeakerState.Status.OUT_OF_RANGE;
            } else if (!chunkLoaded(mc.level, s)) {
                next = SpeakerState.Status.CHUNK_UNLOADED;
            }
        }
        session.update(next, message -> say(mc, message));
    }

    private static boolean chunkLoaded(Level world, SpeakerState s) {
        final BlockPos pos = BlockPos.containing(s.x(), s.y(), s.z());
        return world.hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static void say(Minecraft mc, String text) {
        try {
            mc.gui.hud.getChat().addClientSystemMessage(Component.literal(text));
        } catch (Throwable ignored) {
            // 聊天栏偶尔不可用(截图/加载屏):提示是锦上添花,静默。
        }
    }
}

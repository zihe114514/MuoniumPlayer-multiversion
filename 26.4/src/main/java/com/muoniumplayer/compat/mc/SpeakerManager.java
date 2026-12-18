package com.muoniumplayer.compat.mc;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import com.muoniumplayer.core.ncm.music.acoustics.SpeakerLayout;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerSession;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerState;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerStore;

/** 世界身份和输入在客户端线程读取，跨维度布局与迁移由共享层管理。 */
public final class SpeakerManager {
    private static final double SURFACE_OFFSET = 0.5;
    private static SpeakerStore store;
    private static SpeakerSession session;

    private SpeakerManager() { }

    public static void init() {
        store = SpeakerStore.load();
        session = new SpeakerSession(store);
    }

    static SpeakerLayout layout() {
        return session.layout();
    }

    public static SpeakerSession controls() {
        return session;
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

    static SpeakerState samplingOrigin(Level world, int channel) {
        return worldOutput() && session.matches(world) && session.status(channel) == SpeakerState.Status.ACTIVE
                ? layout().at(channel) : null;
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
        Vec3 eye = mc.player.getEyePosition();
        session.updateEye(eye.x, eye.y, eye.z);
        if (target(mc, eye, true)) SpeakerStore.save(store);
    }

    /** 仅预览时由 tick 刷新，实际按键重新取准星，避免提交已失效的命中。 */
    private static boolean target(Minecraft mc, Vec3 eye, boolean apply) {
        final HitResult hit = mc.hitResult;
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) {
            session.clearAim();
            if (!apply || (hit != null && hit.getType() != HitResult.Type.MISS)) return false;
            if (hit == null || session.preset() != null)
                return session.emptyAction(mc.player.isShiftKeyDown(), message -> say(mc, message));
        }
        final Vec3 loc = hit.getLocation();
        SpeakerState placed = null;
        if (hit instanceof BlockHitResult blockHit && hit.getType() == HitResult.Type.BLOCK) {
            final Vec3 normal = new Vec3(blockHit.getDirection().getStepX(),
                    blockHit.getDirection().getStepY(), blockHit.getDirection().getStepZ());
            final Vec3 anchor = loc.add(normal.scale(SURFACE_OFFSET));
            if (session.preset() != null) {
                session.aim(anchor.x, anchor.y, anchor.z, normal.x, normal.z);
                return apply && session.placePreview(message -> say(mc, message));
            }
            placed = SpeakerState.place(anchor.x, anchor.y, anchor.z, mc.level.dimension().toString());
            if (placed == null) {
                say(mc, "§c[声源] 坐标非法，放置失败。");
                return false;
            }
        }
        return apply && session.edit(mc.player.isShiftKeyDown(), placed, eye.x, eye.y, eye.z,
                loc.x, loc.y, loc.z, message -> say(mc, message));
    }

    public static void tick() {
        final Minecraft mc = Minecraft.getInstance();
        bind(mc);
        if (mc.level == null || mc.player == null) return;
        Vec3 eye = mc.player.getEyePosition();
        if (store.consumeSaveFailure()) say(mc, "§e[声源] 布局未能写入文件，本次更改仅在本局生效。");
        session.updateEye(eye.x, eye.y, eye.z);
        if (session.preset() != null) target(mc, eye, false);
        SpeakerLayout layout = layout();
        session.update(status(mc.level, eye, layout.first()),
                layout.paired() ? status(mc.level, eye, layout.second()) : null, message -> say(mc, message));
    }

    private static SpeakerState.Status status(Level world, Vec3 eye, SpeakerState s) {
        if (s == null) return worldOutput() ? SpeakerState.Status.DIMENSION_MISMATCH : SpeakerState.Status.ACTIVE;
        if (s.distanceTo(eye.x, eye.y, eye.z) > SpeakerState.RANGE_METERS) return SpeakerState.Status.OUT_OF_RANGE;
        return chunkLoaded(world, s) ? SpeakerState.Status.ACTIVE : SpeakerState.Status.CHUNK_UNLOADED;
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

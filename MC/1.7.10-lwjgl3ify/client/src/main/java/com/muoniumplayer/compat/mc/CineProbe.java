package com.muoniumplayer.compat.mc;

import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.core.cine.CineDirector;
import com.muoniumplayer.core.cine.CineDirector.MobSample;
import com.muoniumplayer.core.cine.CineDirector.Vec3Holder;
import com.muoniumplayer.core.cine.CineSettings;
import com.muoniumplayer.core.ncm.music.MusicSpin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.passive.EntityBat;
import net.minecraft.util.Vec3;

/** Sample only on the FML client tick. The director publishes immutable poses. */
public final class CineProbe implements CineDirector.SceneProbe {
    private static EntityClientPlayerMP previous;
    private static int lastHurt, savedView;
    private static boolean activity, owned, hidHud;
    private static float lastYaw, lastPitch;
    private final Minecraft mc;
    private final EntityClientPlayerMP player;
    private final WorldClient world;
    private final boolean hurt, input;

    public static void input() { activity = true; }

    private CineProbe(Minecraft mc) {
        this.mc = mc;
        player = mc.thePlayer;
        world = mc.theWorld;
        var settings = mc.gameSettings;
        hurt = player != null && player == previous && player.hurtTime > lastHurt;
        input = activity || !Display.isActive() || (!mc.inGameHasFocus && mc.currentScreen == null)
                || settings.keyBindForward.getIsKeyPressed() || settings.keyBindBack.getIsKeyPressed()
                || settings.keyBindLeft.getIsKeyPressed() || settings.keyBindRight.getIsKeyPressed()
                || settings.keyBindJump.getIsKeyPressed()
                || com.muoniumplayer.compat.lwjgl2.Mouse.isButtonDown(0)
                || com.muoniumplayer.compat.lwjgl2.Mouse.isButtonDown(1)
                || player != null && player == previous && (lastYaw != player.rotationYaw || lastPitch != player.rotationPitch);
        activity = false;
        previous = player;
        lastHurt = player == null ? 0 : player.hurtTime;
    }

    public static void tick(Minecraft mc) {
        PlayerEffects.ready = true;
        var probe = new CineProbe(mc);
        var p = probe.player;
        boolean inWorld = p != null && probe.world != null;
        float yaw = MusicSpin.onClientTick(inWorld, probe.playerYaw(), probe.playerPitch());
        if (inWorld && !mc.isGamePaused()) {
            if (Float.isFinite(yaw)) p.rotationYaw = yaw;
            float pitch = MusicSpin.cameraPitchOverride();
            if (Float.isFinite(pitch)) p.rotationPitch = pitch;
        }
        lastYaw = probe.playerYaw();
        lastPitch = probe.playerPitch();
        CineDirector.onClientTick(probe);
        var settings = mc.gameSettings;
        if (CineDirector.isActive() && !owned) {
            savedView = settings.thirdPersonView;
            settings.thirdPersonView = 1;
            hidHud = CineSettings.hideHud() && !settings.hideGUI;
            if (hidHud) settings.hideGUI = true;
            owned = true;
        } else if (!CineDirector.isActive() && owned) {
            if (settings.thirdPersonView == 1) settings.thirdPersonView = savedView;
            if (hidHud) settings.hideGUI = false;
            owned = false;
        }
    }

    public Object worldIdentity() { return world; }
    public Object playerIdentity() { return player; }
    public double playerX() { return player == null ? 0 : player.posX; }
    public double playerY() { return player == null ? 0 : player.boundingBox.minY; }
    public double playerZ() { return player == null ? 0 : player.posZ; }
    public double playerEyeY() { return player == null ? 0 : player.posY + player.getEyeHeight() - player.getDefaultEyeHeight(); }
    public float playerYaw() { return player == null ? 0 : player.rotationYaw; }
    public float playerPitch() { return player == null ? 0 : player.rotationPitch; }
    public Object openScreen() { return mc.currentScreen; }
    public boolean hurtThisTick() { return hurt; }
    public boolean inputThisTick() { return input; }
    public boolean skyVisible() {
        return world != null && player != null && world.canBlockSeeTheSky((int)Math.floor(playerX()),
                (int)Math.floor(playerEyeY()), (int)Math.floor(playerZ()));
    }
    public int dimensionKind() {
        return world == null ? -1 : switch (world.provider.dimensionId) {
            case 0 -> 0;
            case -1 -> 1;
            case 1 -> 2;
            default -> 3;
        };
    }
    public String biomeKey() {
        return world == null || player == null ? "" : world.getBiomeGenForCoords(
                (int)Math.floor(playerX()), (int)Math.floor(playerZ())).biomeName.toLowerCase(java.util.Locale.ROOT);
    }
    public long timeOfDay() { return world == null ? 6000 : world.getWorldTime(); }
    public boolean playerAlive() {
        return player != null && world != null && player.isEntityAlive() && !player.isPlayerSleeping()
                && mc.renderViewEntity == player && !mc.isGamePaused() && !mc.gameSettings.debugCamEnable;
    }

    public Vec3Holder clipCamera(double x, double y, double z, double tx, double ty, double tz) {
        double dx = tx-x, dy = ty-y, dz = tz-z;
        double length = Math.sqrt(dx*dx + dy*dy + dz*dz);
        if (!Double.isFinite(length)) throw new IllegalArgumentException("Invalid camera ray");
        if (world == null || length < 1e-5) return new Vec3Holder(x,y,z);
        double limit = 1;
        for (int n = -1; n < 8; n++) {
            double a = n < 0 ? 0 : (n & 1) == 0 ? -.1 : .1;
            double b = n < 0 ? 0 : (n & 2) == 0 ? -.1 : .1;
            double c = n < 0 ? 0 : (n & 4) == 0 ? -.1 : .1;
            // Legacy rayTraceBlocks mutates its start vector.
            var hit = world.rayTraceBlocks(Vec3.createVectorHelper(x+a,y+b,z+c),
                    Vec3.createVectorHelper(tx+a,ty+b,tz+c));
            if (hit == null) continue;
            var q = hit.hitVec;
            double t = ((q.xCoord-x-a)*dx + (q.yCoord-y-b)*dy + (q.zCoord-z-c)*dz)/(length*length);
            limit = Math.min(limit, Math.max(0, t-.25/length));
        }
        return new Vec3Holder(x+dx*limit,y+dy*limit,z+dz*limit);
    }

    private boolean allowed(EntityLiving m, double r) {
        return !m.isDead && m.isEntityAlive() && !m.isInvisible() && m.getDistanceSqToEntity(player) <= r*r
                && !(CineSettings.excludeHostileMobs() && m instanceof IMob)
                && !(CineSettings.excludeBats() && m instanceof EntityBat);
    }
    private static MobSample sample(EntityLiving m) {
        return new MobSample(m.getEntityId(),m.prevPosX,m.prevPosY,m.prevPosZ,m.posX,m.posY,m.posZ,m.height);
    }
    public MobSample trackedMob(int id, double r) {
        return world != null && player != null && world.getEntityByID(id) instanceof EntityLiving m
                && allowed(m,r) ? sample(m) : null;
    }
    public MobSample nearestMovingMob(double r) {
        if (world == null || player == null || r <= 0) return null;
        double best = Double.NEGATIVE_INFINITY;
        MobSample result = null;
        for (Object obj : world.loadedEntityList) {
            if (!(obj instanceof EntityLiving m) || !allowed(m,r)) continue;
            double x = m.posX-m.prevPosX, y = m.posY-m.prevPosY, z = m.posZ-m.prevPosZ;
            double speed = Math.max(x*x+y*y+z*z, m.motionX*m.motionX+m.motionY*m.motionY+m.motionZ*m.motionZ);
            double score = speed*600 - m.getDistanceSqToEntity(player)/(r*r);
            if (score <= best || world.rayTraceBlocks(Vec3.createVectorHelper(playerX(),playerEyeY(),playerZ()),
                    Vec3.createVectorHelper(m.posX,m.posY+.55*m.height,m.posZ)) != null) continue;
            best = score;
            result = sample(m);
        }
        return result;
    }
}

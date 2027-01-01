package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.settings.HudConfig;

/** Only the sampling of player movement, latency and frame rate belongs to this host. */
final class IslandAmbientStatus extends IslandAmbientModel {
    private IslandAmbientStatus() {}
    private static long lastMovingAt;

    static Snapshot capture(long now) {
        boolean moving = sampleMoving(now);
        return selectPage(now, moving, HudConfig.dynamicIslandAmbientPing, () -> captureStatus(now, moving));
    }

    static Snapshot captureHandoff(long now) {
        return captureNowPlaying(now, sampleMoving(now));
    }

    /** 玩家是否在移动。带滞回：停下后 {@link #MOVING_HOLD_MILLIS} 内仍算移动。 */
    static boolean sampleMoving(long now) {
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc == null || mc.player == null) {
                lastMovingAt = 0L;
                return false;
            }
            // 26.2 的官方名里 Entity 的「上一 tick 坐标」叫 xOld/yOld/zOld
            // （1.8.9 的 prevX/prevY/prevZ、1.21.11 Yarn 的 lastX/lastY/lastZ）。
            // 语义不变，仍然是上一 tick 的位置，所以判定阈值一字未改。
            double delta = Math.abs(mc.player.getX() - mc.player.xOld)
                    + Math.abs(mc.player.getY() - mc.player.yOld)
                    + Math.abs(mc.player.getZ() - mc.player.zOld);
            if (delta > 0.0035) lastMovingAt = now;
        } catch (Throwable ignored) {
            return false;
        }
        return lastMovingAt > 0L && now - lastMovingAt <= MOVING_HOLD_MILLIS;
    }

    private static Snapshot captureStatus(long now, boolean moving) {
        boolean showFps = HudConfig.dynamicIslandAmbientFps;
        boolean showPing = HudConfig.dynamicIslandAmbientPing;
        boolean showClock = HudConfig.dynamicIslandAmbientClock;
        if (!showFps && !showPing && !showClock) return EMPTY;
        int fps = -1;
        int ping = 0;
        boolean pingKnown = false;
        if (showFps) {
            try {
                fps = net.minecraft.client.Minecraft.getInstance().getFps();
            } catch (Throwable ignored) {
                fps = -1;
            }
        }
        if (showPing) {
            try {
                net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                if (mc != null && mc.player != null && mc.getConnection() != null) {
                    net.minecraft.client.multiplayer.PlayerInfo info =
                            mc.getConnection().getPlayerInfo(mc.player.getUUID());
                    if (info != null) {
                        ping = info.getLatency();
                        pingKnown = true;
                    }
                }
            } catch (Throwable ignored) {
                pingKnown = false;
            }
        }
        Snapshot status = describe(showFps, showPing, showClock, fps, ping, pingKnown, now);
        // describe 保持原签名（离线探针在用），移动状态在这里补进快照。
        return status.isEmpty() ? EMPTY : new Snapshot(status.chips, now, Page.STATUS, moving);
    }
}

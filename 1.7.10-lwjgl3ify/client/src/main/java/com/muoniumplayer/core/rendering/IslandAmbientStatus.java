package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.settings.HudConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiPlayerInfo;
import net.minecraft.client.network.NetHandlerPlayClient;

import java.lang.reflect.Field;
import java.util.Calendar;
import java.util.List;

/**
 * 1.7.10 常驻灵动岛内容采样与状态判定。
 */
final class IslandAmbientStatus {

    enum Kind {
        FPS,
        PING,
        CLOCK,
        NOW_PLAYING
    }

    enum Page {
        STATUS,
        NOW_PLAYING
    }

    enum Health {
        NEUTRAL,
        GOOD,
        WARN,
        BAD
    }

    static final long SAMPLE_INTERVAL_MILLIS = 250L;
    private static final Chip[] NO_CHIPS = new Chip[0];
    private static final Calendar CALENDAR = Calendar.getInstance();

    private IslandAmbientStatus() {
    }

    static final class Chip {
        final Kind kind;
        final String value;
        final String widthTemplate;
        final String unit;
        final Health health;
        final boolean showIcon;

        private Chip(Kind kind, String value, String widthTemplate, String unit, Health health) {
            this(kind, value, widthTemplate, unit, health, true);
        }

        private Chip(Kind kind, String value, String widthTemplate, String unit, Health health, boolean showIcon) {
            this.kind = kind;
            this.value = value;
            this.widthTemplate = widthTemplate;
            this.unit = unit;
            this.health = health;
            this.showIcon = showIcon;
        }
    }

    static final class Snapshot {
        final Chip[] chips;
        final long sampledAt;
        final Page page;
        final boolean moving;

        private Snapshot(Chip[] chips, long sampledAt) {
            this(chips, sampledAt, Page.STATUS, false);
        }

        private Snapshot(Chip[] chips, long sampledAt, Page page, boolean moving) {
            this.chips = chips;
            this.sampledAt = sampledAt;
            this.page = page;
            this.moving = moving;
        }

        boolean isEmpty() {
            return chips.length == 0;
        }

        boolean isNowPlaying() {
            return page == Page.NOW_PLAYING;
        }
    }

    static final Snapshot EMPTY = new Snapshot(NO_CHIPS, 0L);
    private static long lastMovingAt;
    static final long MOVING_HOLD_MILLIS = 450L;
    private static final int NOW_PLAYING_TITLE_LIMIT = 64;
    private static final int NOW_PLAYING_ARTIST_LIMIT = 40;

    private static Field debugFpsField;
    private static boolean debugFpsChecked;

    private static int readDebugFps() {
        if (!debugFpsChecked) {
            debugFpsChecked = true;
            for (String name : new String[]{"debugFPS", "field_71470_ab"}) {
                try {
                    Field f = Minecraft.class.getDeclaredField(name);
                    f.setAccessible(true);
                    debugFpsField = f;
                    break;
                } catch (Throwable ignored) {
                }
            }
        }
        if (debugFpsField != null) {
            try {
                return debugFpsField.getInt(null);
            } catch (Throwable ignored) {
            }
        }
        return -1;
    }

    static Snapshot describe(boolean showFps, boolean showPing, boolean showClock,
                             int fps, int ping, boolean pingKnown, long epochMillis) {
        int count = (showFps ? 1 : 0) + (showPing ? 1 : 0) + (showClock ? 1 : 0);
        if (count == 0) return EMPTY;
        Chip[] chips = new Chip[count];
        int index = 0;
        if (showFps) {
            int safeFps = Math.max(0, Math.min(9999, fps));
            chips[index++] = new Chip(Kind.FPS, fps < 0 ? "--" : Integer.toString(safeFps),
                    safeFps >= 1000 ? "8888" : "888", "FPS",
                    fps < 0 ? Health.NEUTRAL : fpsHealth(safeFps));
        }
        if (showPing) {
            int safePing = Math.max(0, Math.min(9999, ping));
            chips[index++] = new Chip(Kind.PING, pingKnown ? Integer.toString(safePing) : "--",
                    "8888", "ms", pingKnown ? pingHealth(safePing) : Health.NEUTRAL);
        }
        if (showClock) {
            chips[index] = new Chip(Kind.CLOCK, formatClock(epochMillis), "88:88", "", Health.NEUTRAL);
        }
        return new Snapshot(chips, epochMillis);
    }

    static Snapshot describeNowPlaying(String title, String artist, long epochMillis, boolean moving) {
        String safeTitle = trimText(title, NOW_PLAYING_TITLE_LIMIT);
        if (safeTitle.isEmpty()) return EMPTY;
        String safeArtist = trimText(artist, NOW_PLAYING_ARTIST_LIMIT);
        String artistLabel = safeArtist.isEmpty() ? "" : "· " + safeArtist;
        Chip[] chips = new Chip[]{
                new Chip(Kind.NOW_PLAYING, safeTitle, safeTitle, artistLabel, Health.NEUTRAL, false)
        };
        return new Snapshot(chips, epochMillis, Page.NOW_PLAYING, moving);
    }

    private static String trimText(String value, int limit) {
        if (value == null) return "";
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return "";
        if (trimmed.length() <= limit) return trimmed;
        return trimmed.substring(0, Math.max(1, limit - 1)) + "…";
    }

    static Page pageFor(long now, boolean statusAvailable, boolean nowPlayingAvailable,
                        boolean rotate, double statusMillis, double nowPlayingMillis) {
        if (!nowPlayingAvailable) return Page.STATUS;
        if (!statusAvailable) return Page.NOW_PLAYING;
        if (!rotate) return Page.STATUS;
        long status = Math.max(1L, Math.round(statusMillis > 0.0 ? statusMillis : 5000.0));
        long playing = Math.max(1L, Math.round(nowPlayingMillis > 0.0 ? nowPlayingMillis : 8000.0));
        long phase = Math.floorMod(now, status + playing);
        return phase < status ? Page.STATUS : Page.NOW_PLAYING;
    }

    static boolean sampleMoving(long now) {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null || mc.thePlayer == null) {
                lastMovingAt = 0L;
                return false;
            }
            double delta = Math.abs(mc.thePlayer.posX - mc.thePlayer.prevPosX)
                    + Math.abs(mc.thePlayer.posY - mc.thePlayer.prevPosY)
                    + Math.abs(mc.thePlayer.posZ - mc.thePlayer.prevPosZ);
            if (delta > 0.0035) lastMovingAt = now;
        } catch (Throwable ignored) {
            return false;
        }
        return lastMovingAt > 0L && now - lastMovingAt <= MOVING_HOLD_MILLIS;
    }

    static Snapshot capture(long now) {
        boolean moving = sampleMoving(now);
        Page page = pageFor(now, HudConfig.dynamicIslandAmbientFps || HudConfig.dynamicIslandAmbientPing
                        || HudConfig.dynamicIslandAmbientClock,
                HudConfig.dynamicIslandAmbientNowPlaying && hasCurrentTrack(),
                HudConfig.dynamicIslandAmbientRotate,
                HudConfig.dynamicIslandAmbientStatusSeconds * 1000.0,
                HudConfig.dynamicIslandAmbientNowPlayingSeconds * 1000.0);
        if (page == Page.NOW_PLAYING) {
            Snapshot nowPlaying = captureNowPlaying(now, moving);
            if (!nowPlaying.isEmpty()) return nowPlaying;
        }
        return captureStatus(now, moving);
    }

    static Snapshot captureHandoff(long now) {
        return captureNowPlaying(now, sampleMoving(now));
    }

    private static boolean hasCurrentTrack() {
        try {
            return com.muoniumplayer.core.ncm.music.CloudMusic.currentlyPlaying != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Snapshot captureNowPlaying(long now, boolean moving) {
        try {
            com.muoniumplayer.core.ncm.music.dto.Music music =
                    com.muoniumplayer.core.ncm.music.CloudMusic.currentlyPlaying;
            if (music == null) return EMPTY;
            return describeNowPlaying(music.getName(), music.getArtistsName(), now, moving);
        } catch (Throwable ignored) {
            return EMPTY;
        }
    }

    @SuppressWarnings("unchecked")
    private static Snapshot captureStatus(long now, boolean moving) {
        boolean showFps = HudConfig.dynamicIslandAmbientFps;
        boolean showPing = HudConfig.dynamicIslandAmbientPing;
        boolean showClock = HudConfig.dynamicIslandAmbientClock;
        if (!showFps && !showPing && !showClock) return EMPTY;
        int fps = showFps ? readDebugFps() : -1;
        int ping = 0;
        boolean pingKnown = false;
        if (showPing) {
            try {
                Minecraft mc = Minecraft.getMinecraft();
                if (mc != null && mc.thePlayer != null) {
                    NetHandlerPlayClient net = mc.getNetHandler();
                    String selfName = mc.thePlayer.getCommandSenderName();
                    if (net != null && selfName != null) {
                        List<GuiPlayerInfo> infos = net.playerInfoList;
                        if (infos != null) {
                            for (GuiPlayerInfo info : infos) {
                                if (info != null && selfName.equalsIgnoreCase(info.name)) {
                                    ping = info.responseTime;
                                    pingKnown = true;
                                    break;
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                pingKnown = false;
            }
        }
        Snapshot status = describe(showFps, showPing, showClock, fps, ping, pingKnown, now);
        return status.isEmpty() ? EMPTY : new Snapshot(status.chips, now, Page.STATUS, moving);
    }

    private static Health fpsHealth(int fps) {
        if (fps >= 90) return Health.GOOD;
        if (fps >= 45) return Health.NEUTRAL;
        if (fps >= 25) return Health.WARN;
        return Health.BAD;
    }

    private static Health pingHealth(int ping) {
        if (ping <= 60) return Health.GOOD;
        if (ping <= 120) return Health.NEUTRAL;
        if (ping <= 250) return Health.WARN;
        return Health.BAD;
    }

    private static String formatClock(long epochMillis) {
        CALENDAR.setTimeInMillis(epochMillis);
        return twoDigits(CALENDAR.get(Calendar.HOUR_OF_DAY)) + ":" + twoDigits(CALENDAR.get(Calendar.MINUTE));
    }

    private static String twoDigits(int value) {
        int safe = Math.max(0, Math.min(99, value));
        return safe < 10 ? "0" + safe : Integer.toString(safe);
    }

    static boolean shouldShow(boolean enabled, boolean alwaysOn, boolean activeDownload,
                              boolean holdingCompletion, boolean activeNotice) {
        return enabled && (alwaysOn || activeDownload || holdingCompletion || activeNotice);
    }

    static boolean isAmbient(boolean enabled, boolean alwaysOn, boolean activeDownload,
                             boolean holdingCompletion, boolean activeNotice) {
        return enabled && alwaysOn && !activeDownload && !holdingCompletion && !activeNotice;
    }

    static boolean suppressEntry(boolean alwaysOn, float visibility) {
        return alwaysOn && visibility > .55f;
    }

    static double expansionTarget(boolean shouldShow, boolean ambient, boolean hasChips) {
        if (!shouldShow) return 0.0;
        return ambient && !hasChips ? 0.0 : 1.0;
    }
}

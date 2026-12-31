package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.cine.CineSettings;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Artist;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.screens.GuiAnnouncements;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.render.d3d12.RenderMode;
import com.muoniumplayer.render.skija.SkijaHudCache;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/** Compiled only in a private copy of Loom's classes. Keep the production jar free of test hooks. */
public final class SceneProbe {
    private static final String[] scenes = System.getProperty("bench.scenes", "none,hud,world,both").split(",");
    private static final String backend = System.getProperty("bench.output", "host");
    private static final long duration = Long.getLong("bench.ms", 30000L) * 1_000_000;
    private static final long warm = Long.getLong("bench.warm", 12000L) * 1_000_000;
    private static final int limit = 131072;
    private static final long[] times = new long[limit], bytes = new long[limit], work = new long[limit];
    private static final int[] dxFrames = new int[limit];
    private static final int[] quads = new int[limit], hud = new int[limit], batches = new int[limit];
    private static final com.sun.management.ThreadMXBean bean =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final long launch = System.nanoTime();
    private static final boolean shots = Boolean.getBoolean("bench.screen");
    private static final boolean live = Boolean.getBoolean("bench.live");
    private static final int LINE = 2000;
    private static final String[] text = {
        "薄雾覆盖山坡云层逐渐透出微光", "小河穿过长桥远处闪着蓝色信号",
        "林间相机记录黄昏光线和星轨", "遥远星球亮起两圈青色的光带",
        "雨后观测站测量风速和水面高度", "翠鸟飞过浅滩落在河岸的木桩上",
        "清晨打开天文台屋顶的采光窗口", "白色风车缓慢旋转影子移过田野"};
    private static final Music track = new Music("晨雾观测", "晨雾观测", "", 1083,
            List.of(new Artist(2026, "光谱记录", List.of(), List.of())), List.of(),
            new Album(1083, "试验场", "", List.of()), 240000L, 0, 0, List.of());
    public static volatile CloudMusic.PlaybackSnapshot sample;
    private static long worldAt, phaseAt, start, threadId, rendererAt, rendererNanos;
    private static int sceneIndex = -1, count, nQuads, nBatches, nHud;
    private static boolean done, snapped, corrected;
    private static volatile boolean placed;
    private static String host;
    private static float yaw, pitch;
    private static double x, y, z;
    private static final long[] outputs = new long[limit * 2];
    private static volatile int presented;
    private static volatile boolean recordOutputs;
    private static int firstOutput;
    public static int tutorialDraws;
    public static void output() {
        if (recordOutputs && presented < outputs.length) {
            int i = presented;
            outputs[i] = System.nanoTime();
            presented = i + 1;
        }
    }
    private static int dxFrame;
    public static void dxPresented() { ++dxFrame; }
    public static void hud() { nHud++; }
    public static void draw(int n, int runs) { nQuads += n; nBatches += runs; }
    public static void begin() { rendererAt = System.nanoTime(); }
    public static void end() { rendererNanos += System.nanoTime() - rendererAt; }
    public static void present(String actual) {
        if (done) return;
        try { handle(actual); }
        catch (Throwable failure) {
            done = true;
            System.err.println("BENCH-INVALID " + failure);
            failure.printStackTrace();
            Minecraft.getInstance().stop();
        }
    }

    private static void place(Minecraft mc) {
        placed = false;
        var server = mc.getSingleplayerServer();
        if (server == null) throw new AssertionError("not a private world");
        server.execute(() -> {
            var actor = server.getPlayerList().getPlayer("SceneTest");
            actor.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            actor.getAbilities().flying = true;
            actor.onUpdateAbilities();
            if (!actor.teleportTo(actor.level(), 34.346, 84, -356.817, java.util.Set.of(), 30f, 8f, false))
                throw new AssertionError("camera placement failed");
            server.tickRateManager().setFrozen(!live);
            placed = server.tickRateManager().isFrozen() == !live;
            System.out.println("BENCH-SIM " + (live ? "live" : "frozen") + " ok=" + placed);
        });
    }

    private static void handle(String actual) throws Exception {
        long now = System.nanoTime();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gui == null) return;
        if (now - launch > 180_000_000_000L && sceneIndex < 0) throw new AssertionError("world load timeout");
        if (sceneIndex < 0 && mc.gui.screen() instanceof GuiAnnouncements notice) {
            notice.onClose();
            return;
        }
        if (mc.level == null || mc.player == null || mc.gui.screen() != null || mc.isPaused()
                || mc.getWindow().isIconified() || mc.gui.hud.isHidden()) {
            if (sceneIndex >= 0) throw new AssertionError("scene lost during " + scenes[sceneIndex] + " " + mc.gui.screen());
            return;
        }
        if (worldAt == 0) {
            worldAt = now;
            host = actual;
            threadId = Thread.currentThread().threadId();
            if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
            if (!actual.equals(System.getProperty("bench.host"))) throw new AssertionError("wrong GPU " + actual);
            CineSettings.setEnabled(false);
            mc.mouseHandler.releaseMouse();
            place(mc);
            System.out.println("BENCH-WORLD " + host + " " + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight());
            return;
        }
        if (!placed) return;
        if (sceneIndex < 0 && !corrected && now - worldAt >= 5_000_000_000L) {
            // A late spawn update can leave the creative player on the ground.
            corrected = true;
            if (Math.abs(mc.gameRenderer.mainCamera().position().y - 85.62) > .01) {
                place(mc);
                return;
            }
        }
        if (now - worldAt < Long.getLong("bench.settle", 18000) * 1_000_000L) return;
        var cam = mc.gameRenderer.mainCamera();
        var pos = cam.position();
        if (sceneIndex == -1) {
            mc.gui.toastManager().clear();
            yaw = cam.yRot(); pitch = cam.xRot(); x = pos.x; y = pos.y; z = pos.z;
            System.out.printf(Locale.ROOT, "BENCH-CAMERA %.4f %.4f %.4f %.3f %.3f%n", x,y,z,yaw,pitch);
            if (Math.abs(x - 34.346) + Math.abs(y - 85.62) + Math.abs(z + 356.817) > .001 ||
                    Math.abs(yaw - 30) > .001 || Math.abs(pitch - 8) > .001)
                throw new AssertionError("wrong initial camera");
            next(mc);
            return;
        }
        if (Math.abs(yaw - cam.yRot()) > .001 || Math.abs(pitch - cam.xRot()) > .001 ||
                Math.abs(x - pos.x) + Math.abs(y - pos.y) + Math.abs(z - pos.z) > .01 ||
                mc.getWindow().getWidth() != 1280 || mc.getWindow().getHeight() != 720 ||
                !actual.equals(host) || !RenderMode.key().equals(backend))
            throw new AssertionError("scene changed " + pos + " yaw=" + cam.yRot() + " pitch=" + cam.xRot()
                    + " " + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight() + " " + RenderMode.key());
        if (tutorialDraws != 0) throw new AssertionError("unexpected tutorial overlay");
        if (start == 0) {
            if (!snapped && shots && now - phaseAt >= warm / 2) {
                snapped = true;
                Screenshot.grab(new java.io.File("."), scenes[sceneIndex] + ".png",
                        mc.gameRenderer.mainRenderTarget(), 1, msg -> {});
            }
            if (now - phaseAt >= warm) {
                reportLoad(mc, "before");
                System.out.println("BENCH-START " + scenes[sceneIndex] + " at=" + System.currentTimeMillis() + " " + RenderMode.current() + " " + RenderMode.device());
                HudProbe.reset();
                firstOutput = presented;
                recordOutputs = true;
                now = start = System.nanoTime();
                times[0] = now;
                bytes[0] = bean.getThreadAllocatedBytes(threadId);
            }
        } else {
            if (++count >= limit) throw new AssertionError("insufficient storage for entire sample");
            times[count] = now;
            HudProbe.frame();
            bytes[count] = bean.getThreadAllocatedBytes(threadId);
            quads[count] = nQuads;
            batches[count] = nBatches;
            hud[count] = nHud;
            dxFrames[count] = dxFrame;
            work[count] = rendererNanos;
            if (now - start >= duration) {
                recordOutputs = false;
                report(now);
                reportLoad(mc, "after");
                next(mc);
                return;
            }
        }
        nHud = nQuads = nBatches = dxFrame = 0;
        rendererNanos = 0;
        clock(4000 + (now - phaseAt) / 1_000_000);
    }

    // Outside the timed interval. Freezing ticks does not seed particles created during startup.
    private static void reportLoad(Minecraft mc, String when) {
        System.out.println("BENCH-LOAD " + scenes[sceneIndex] + " " + when
                + " particles=" + mc.particleEngine.countParticles()
                + " entities=" + mc.level.getEntityCount()
                + " sections=" + mc.levelRenderer.visibleSections().size());
    }

    private static void clock(long time) {
        sample = new CloudMusic.PlaybackSnapshot(1083, track.getId(), time, track.getDuration(), true, null, track);
        CloudMusic.currentLyric = CloudMusic.lyrics.get((int) (time / LINE));
    }

    private static void next(Minecraft mc) throws Exception {
        if (++sceneIndex == scenes.length) {
            done = true;
            sample = null;
            CloudMusic.currentlyPlaying = null;
            System.out.println("BENCH-DONE tutorialDraws=" + tutorialDraws);
            mc.stop();
            return;
        }
        String scene = scenes[sceneIndex];
        boolean ui = scene.equals("hud") || scene.equals("both") || HudProbe.extra(scene);
        boolean world = scene.equals("world") || scene.equals("both") || scene.endsWith("-3d");
        HudConfig.worldLyricsEnabled = world;
        HudConfig.worldLyricsHuiguang = true;
        HudConfig.worldLyricsHuiguangTrails = true;
        HudConfig.worldLyricsBlossom = HudConfig.worldLyricsCadenza = HudConfig.worldLyricsSonnet = false;
        HudConfig.worldLyricsSplitLines = HudConfig.worldLyricsRandomDistance = HudConfig.worldLyricsAurora = false;
        HudConfig.worldLyricsStayOnScreen = HudConfig.worldLyricsFacePlayer = HudConfig.worldLyricsModernStyle = true;
        HudConfig.worldLyricsHudDraw = true;
        HudConfig.worldLyricsDistance = 8;
        HudConfig.worldLyricsSpreadDeg = 0;
        HudConfig.worldLyricsScale = 1.4f;
        HudConfig.worldLyricsTranslation = 2;
        HudConfig.worldLyricsTransEffects = HudConfig.worldLyricsGlowEnabled = true;
        HudConfig.worldLyricsGlowStrength = .75f;
        HudConfig.worldLyricsGlowSpread = 1.1f;
        HudConfig.worldLyricsQualityTier = 7;
        HudConfig.worldLyricsGlowColorMode = HudConfig.worldLyricsGlowMode = 0;
        HudConfig.worldLyricsGlowTier = 2;
        HudConfig.worldLyricsKeywordColors = "微光:FFE28F,星:FF98BA,河岸:86C9FA,光:ACB2FA";
        HudConfig.worldLyricsCoverColorMode = 2;
        HudConfig.worldLyricsCoverGradient = true;
        HudConfig.worldLyricsCoverPaletteRgb0 = 0xff994d;
        HudConfig.worldLyricsCoverPaletteRgb1 = 0x33abff;
        HudConfig.worldLyricsCoverPaletteRgb2 = 0x99e58b;
        HudConfig.worldLyricsCoverPaletteRgb3 = 0xff7592;
        HudConfig.dynamicIslandEnabled = HudConfig.spectrumEnabled = false;
        HudConfig.musicInfoEnabled = HudConfig.musicLyricsEnabled = ui;
        HudConfig.osdLyricStyle = 0;
        HudConfig.infoCardBackdrop = 2;
        HudConfig.infoX = .04f;
        HudConfig.infoY = .10f;
        HudConfig.lyricX = .5f;
        HudConfig.lyricY = .92f;
        var extension = MuoniumPlayerExtension.getInstance();
        extension.musicInfo.setEnabled(ui);
        extension.musicLyrics.setEnabled(ui);
        WorldLyricsState.get().resetForTest();
        var seed = WorldLyricsState.class.getDeclaredField("random");
        seed.setAccessible(true);
        ((Random) seed.get(WorldLyricsState.get())).setSeed(1083);
        CloudMusic.currentlyPlaying = track;
        synchronized (CloudMusic.lyrics) {
            CloudMusic.lyrics.clear();
            for (int i = 0; i < 120; ++i) {
                String s = text[i % text.length];
                var line = new LyricLine((long)i * LINE, s);
                line.duration = LINE;
                line.translationText = "Camera " + (i % 8 + 1) + "  ·  Field observations";
                for (int j = 0; j < s.length(); ++j) {
                    int from = LINE * j / s.length();
                    line.words.add(new LyricLine.Word(s.substring(j, j + 1), line.timestamp + from,
                            LINE * (j + 1) / s.length() - from));
                }
                CloudMusic.lyrics.add(line);
            }
            CloudMusic.haveNoWords = false;
            CloudMusic.hasTransLyrics = true;
            CloudMusic.lyricsTrackKey = track.getStableKey();
            ++CloudMusic.lyricsRevision;
        }
        RenderMode.load(backend, RenderMode.UNLIMITED);
        HudProbe.configure(scene, track);
        SkijaHudCache.invalidate();
        phaseAt = System.nanoTime();
        start = 0;
        count = 0;
        snapped = false;
        clock(4000);
        System.out.println("BENCH-WARM " + scene);
    }

    private static void report(long now) throws Exception {
        String scene = scenes[sceneIndex];
        int visible = 0, overlays = 0;
        StringBuilder csv = new StringBuilder("frame,end_ns,interval_ns,render_alloc_B,world_collect_ns,quads,runs,hud_redraw,dx_world_present\n");
        for (int i = 1; i <= count; ++i) {
            if (quads[i] > 0) ++visible;
            overlays += hud[i];
            csv.append(i).append(',').append(times[i] - start).append(',').append(times[i] - times[i-1])
                    .append(',').append(bytes[i] - bytes[i-1]).append(',').append(work[i]).append(',')
                    .append(quads[i]).append(',').append(batches[i]).append(',').append(hud[i]).append(',').append(dxFrames[i]).append('\n');
        }
        Files.writeString(Path.of(scene + ".csv"), csv);
        int last = presented;
        StringBuilder out = new StringBuilder("present_ns\n");
        for (int i = firstOutput; i < last; ++i) out.append(outputs[i] - start).append('\n');
        Files.writeString(Path.of(scene + "-overlay.csv"), out);
        System.out.printf(Locale.ROOT, "BENCH-RESULT %s %d %d %.2f visible=%d hud=%d outputs=%d %s%n",
                scene, count, now - start, count * 1e9 / (now-start), visible, overlays, last - firstOutput, RenderMode.current());
        HudProbe.report(scene, count);
        if ((scene.equals("world") || scene.equals("both") || scene.endsWith("-3d")) ? visible < count * .8 : visible != 0)
            throw new AssertionError("wrong world draws " + visible);
        if ((scene.equals("hud") || scene.equals("both") || HudProbe.extra(scene)) ? overlays < duration * 1e-8 : overlays != 0)
            throw new AssertionError("wrong HUD " + overlays);
        if (last == outputs.length) throw new AssertionError("presentation counter overflow");
    }
}

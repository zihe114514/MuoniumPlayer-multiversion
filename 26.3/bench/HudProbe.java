package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.render.d3d12.RenderMode;
import java.nio.file.Files;
import java.nio.file.Path;

/** Extra fixture for the per-style suite. All generated numbers and pixels stay in the test process. */
public final class HudProbe {
    private record Style(int osd, int card, int island, int spectrum, NCMTheme.ThemePreset theme) {}
    private static Style active;
    private static boolean installed;
    private static int classic, blossom, info, island, spectrum, cardGlass, islandGlass, lyricGlass, wrong;
    private static int hostFrames, compositionFrames, liveFrames, fallbackFrames;
    private static String lastStatus;
    private static int route;
    private static long lastBandTime = -1;

    static boolean extra(String scene) {
        return !scene.equals("none") && !scene.equals("world") && !scene.equals("hud") && !scene.equals("both");
    }

    static void configure(String scene, Music music) {
        active = null;
        if (!extra(scene)) return;
        String variant = scene.endsWith("-3d") ? scene.substring(0, scene.length()-3) : scene;
        var normal = NCMTheme.defaultTheme();
        active = switch (variant) {
            case "pill" -> new Style(0, 0, 0, 0, normal);
            case "compact" -> new Style(1, 0, 2, 1, normal);
            case "bounce" -> new Style(0, 2, 7, 1, normal);
            case "capsule" -> new Style(1, 0, 8, 0, normal);
            case "liquid" -> new Style(1, 1, 6, 0, NCMTheme.ThemePreset.LIQUID_GLASS);
            case "crystal" -> new Style(0, 1, 8, 1, NCMTheme.ThemePreset.CRYSTAL);
            default -> throw new AssertionError("Unknown profile " + scene);
        };
        if (NCMTheme.setCurrent(active.theme) != active.theme) throw new AssertionError("Theme unavailable");
        HudConfig.osdLyricStyle = active.osd;
        HudConfig.infoCardBackdrop = active.card;
        HudConfig.dynamicIslandEnabled = HudConfig.dynamicIslandAlwaysOn = true;
        HudConfig.dynamicIslandStyle = active.island;
        HudConfig.dynamicIslandAmbientRotate = true;
        HudConfig.dynamicIslandAmbientStatusSeconds = 5;
        HudConfig.dynamicIslandAmbientNowPlayingSeconds = 8;
        HudConfig.dynamicIslandAmbientNowPlaying = true;
        HudConfig.spectrumEnabled = HudConfig.spectrumInHud = true;
        HudConfig.spectrumHudStyle = active.spectrum;
        HudConfig.glassSurfaceDesktopLyric = HudConfig.glassSurfaceIsland = true;
        HudConfig.glassRealtimeCapture = true;
        HudConfig.blossomBackdropBlur = 1;
        HudConfig.blossomRhythmBorder = true;
        if (!installed) {
            Textures.loadTexture(music.getCoverLocation(), cover(256, false));
            Textures.loadTexture(music.getSmallCoverLocation(), cover(96, false));
            Textures.loadTexture(music.getBlurredCoverLocation(), cover(128, true));
            installed = true;
        }
        lastBandTime = -1;
    }

    private static Textures.Pixels cover(int n, boolean soft) {
        int[] image = new int[n*n];
        for (int y=0; y<n; y++) for (int x=0; x<n; x++) {
            double u=x/(double)n, v=y/(double)n;
            double ridge = Math.sin(11*u + 3*v)*.06 + .7;
            double t = soft ? Math.max(0,Math.min(1,(v-ridge)*4+.5)) : (v > ridge ? 1 : 0);
            double sun = Math.hypot(u-.63,v-.35);
            double light = soft ? Math.max(0,1-sun*2) : (sun < .15 ? 1 : 0);
            int r = (int)Math.min(255,(.22+.48*v+.48*light)*(1-.86*t)*255);
            int g = (int)((.26+.26*u+.35*light)*(1-.46*t)*255);
            int b = (int)((.69+.12*u-.18*v)*(1-.35*t)*255);
            image[y*n+x] = 0xff000000 | (r<<16) | (g<<8) | b;
        }
        return new Textures.Pixels(n,n,image);
    }

    public static boolean spectrumOn() { return active != null && SceneProbe.sample != null; }

    /** Repeatable, non-audio numerical inputs at the analysis cadence. No playback engine is started. */
    public static float[] bands(int count) {
        long tick = SceneProbe.sample.positionMs * 30 / 1000;
        if (tick == lastBandTime) return null;
        lastBandTime = tick;
        float[] result = new float[count];
        for (int i = 0; i<count; i++) {
            double t = (tick%180) * Math.PI / 90;
            result[i] = (float)((.53 + .24*Math.sin(t*4 + i*.27) + .18*Math.sin(i*.09-t*11))
                    * (1 - .47*i/count));
        }
        return result;
    }

    public static void lyrics(int style) {
        if (style == 0) classic++;
        else blossom++;
    }
    public static void coverDrawn() { info++; }
    public static void island(int style) {
        if (active != null && active.island != style) wrong++;
        island++;
    }
    public static void spectrum(boolean full) {
        if (active != null && full != (active.spectrum == 0)) wrong++;
        spectrum++;
    }
    public static boolean glass(GlassLook.Surface surface, boolean actual) {
        if (actual) {
            switch (surface) {
                case INFO_CARD -> cardGlass++;
                case DESKTOP_LYRIC -> lyricGlass++;
                case ISLAND -> islandGlass++;
                default -> {}
            }
        }
        return actual;
    }

    static void reset() {
        classic = blossom = info = island = spectrum = cardGlass = islandGlass = lyricGlass = wrong = 0;
        hostFrames = compositionFrames = liveFrames = fallbackFrames = 0;
        lastStatus = null;
    }

    static void frame() {
        if (active == null) return;
        String value = RenderMode.current();
        if (lastStatus != value) {
            lastStatus = value;
            if (value.endsWith("跟随游戏")) route = 0;
            else if (value.contains("本帧含游戏合成图层")) route = 1;
            else if (value.startsWith("DirectComposition") && value.endsWith("720")) route = 2;
            else if (value.startsWith("DirectComposition")) route = 3;
            else throw new AssertionError("Unrecognized presentation path " + value);
        }
        switch (route) {
            case 0 -> hostFrames++;
            case 1 -> fallbackFrames++;
            case 2 -> liveFrames++;
            case 3 -> compositionFrames++;
        }
    }

    static void report(String name, int samples) throws Exception {
        if (active == null) return;
        String header = "osd,card,island,spectrum,theme,classic_draws,blossom_draws,cover_draws,island_draws,"
                + "spectrum_draws,card_frost,island_frost,lyric_frost,host_frames,fallback_frames,live_frames,independent_frames";
        String values = active.osd+","+active.card+","+active.island+","+active.spectrum+","+active.theme.name()+","
                +classic+","+blossom+","+info+","+island+","+spectrum+","+cardGlass+","+islandGlass+","+lyricGlass+","
                +hostFrames+","+fallbackFrames+","+liveFrames+","+compositionFrames;
        Files.writeString(Path.of(name+"-hud.csv"), header+"\n"+values+"\n");
        System.out.println("BENCH-HUD " + name + " " + values);
        if (hostFrames+fallbackFrames+liveFrames+compositionFrames != samples || wrong != 0
                || DownloadDynamicIsland.getStyle().getId() != active.island || NCMTheme.getCurrent() != active.theme)
            throw new AssertionError("HUD identity changed " + wrong);
        if ((active.osd == 0 ? classic == 0 || blossom != 0 : blossom == 0 || classic != 0)
                || info == 0 || spectrum == 0 || island == 0)
            throw new AssertionError("incomplete HUD workload");
        if (active.card == 1 && (cardGlass == 0 || islandGlass == 0 || active.osd == 1 && lyricGlass == 0))
            throw new AssertionError("glass did not sample the live backdrop");
    }
}

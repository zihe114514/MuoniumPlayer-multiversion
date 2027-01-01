package com.muoniumplayer.render;

import java.util.Arrays;
import com.muoniumplayer.player.AudioSpectrumAnalyzer;
import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.player.cover.CoverThemePalette;
import com.muoniumplayer.player.model.Music;
import com.muoniumplayer.settings.PlayerConfig;
import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.ui.player.PlayerTheme;
import com.muoniumplayer.ui.player.WindowAdaptiveScale;
import com.muoniumplayer.render.rendersystem.RenderSystem;
import com.muoniumplayer.render.skija.SkijaGfx;

/** Theme-aware final-mix frequency ribbon; completely independent of island notification ownership. */
public final class MusicSpectrumRenderer {
    private static final int BANDS=AudioSpectrumAnalyzer.BANDS;
    private static final float[] TARGET=new float[BANDS], DISPLAY=new float[BANDS];
    private static final SpectrumRibbon PLAYER=new SpectrumRibbon();
    private static final SpectrumRibbon FULLSCREEN_LEFT=new SpectrumRibbon(), FULLSCREEN_RIGHT=new SpectrumRibbon();
    private static final SpectrumFullWidth FULLSCREEN_FULL=new SpectrumFullWidth();
    private static AudioSpectrumAnalyzer.Frame observed;
    private static Music observedMusic;
    private static long lastFrame,lastPaletteCheck;
    private static float reveal;
    private static int colorA,colorB,coverA,coverB,paletteVersion=-1,colorMode=-1;
    private static boolean lightPalette,failed;

    private MusicSpectrumRenderer() { }
    public static void renderPlayer(double x,double y,double width,double height,float alpha) {
        if(!PlayerConfig.spectrumEnabled || !PlayerConfig.spectrumInPlayer || failed || alpha<.04f || width<90 || height<12) return;
        try {
            if(!tick()) return;
            float ribbonWidth=(float)Math.min(width*.62,360.0);
            float high=(float)Math.min(10.0,height*.18)*heightScale();
            PLAYER.draw(SkijaGfx.canvas(),DISPLAY,0,BANDS,(float)(x+(width-ribbonWidth)*.5),
                    (float)(y+height-2.0),ribbonWidth,high,opacity()*alpha*reveal,colorA,colorB);
        } catch(Throwable failure) { fail(failure); }
    }
    /** Fullscreen lyric-player spectrum. The split style adapts to two adjacent halves, never HUD-style wings. */
    public static void renderFullscreen(double x,double y,double width,double height,float alpha) {
        if(!PlayerConfig.spectrumEnabled || !PlayerConfig.spectrumInPlayer || failed || alpha<.02f || width<90 || height<80) return;
        try {
            if(!tick()) return;
            float bottom=(float)(y+height-2.0);
            float scale=heightScale();
            float amount=opacity()*alpha*reveal*.74f;
            if(PlayerConfig.spectrumFullscreenStyle==1) {
                float half=(float)width*.5f;
                float high=Math.min(34f,(float)height*.085f)*scale;
                // Map bass to the left half and treble to the right half. Unlike HUD wings there is no center gap.
                FULLSCREEN_LEFT.draw(SkijaGfx.canvas(),DISPLAY,0,BANDS/2,(float)x,bottom,half,high,amount,colorA,colorB);
                FULLSCREEN_RIGHT.draw(SkijaGfx.canvas(),DISPLAY,BANDS/2,BANDS/2,(float)x+half,bottom,
                        (float)width-half,high,amount,colorB,colorA);
            } else {
                float high=Math.min(116f,(float)height*.235f)*scale;
                FULLSCREEN_FULL.draw(SkijaGfx.canvas(),DISPLAY,(float)x,(float)width,bottom,high,
                        amount*.88f,colorA,colorB,160);
            }
        } catch(Throwable failure) { fail(failure); }
    }
    private static boolean tick() {
        if(!SkijaGfx.active() || SkijaGfx.canvas()==null) return false;
        long now=System.nanoTime();
        double elapsed=lastFrame==0L?1.0/60.0:(now-lastFrame)/1e9;
        if(elapsed>.25) {Arrays.fill(DISPLAY,0f);reveal=0f;}
        double dt=Math.max(0,Math.min(.10,elapsed)); lastFrame=now;
        CloudMusic.PlaybackSnapshot playback=CloudMusic.getSnapshot();
        boolean audible=playback.player!=null && playback.playing && playback.player.isUsable() && playback.player.isPlaying();
        if(audible) {
            AudioSpectrumAnalyzer.Frame frame=AudioSpectrumAnalyzer.requestFrame(now);
            if(now-frame.capturedAt<250_000_000L && frame.capturedAt>0L) {
                if(frame!=observed) {frame.copyTo(TARGET);observed=frame;}
            } else Arrays.fill(TARGET,0f);
        } else {Arrays.fill(TARGET,0f);AudioSpectrumAnalyzer.suspend();}
        // 同一帧的所有频带共用两个系数，不在逐带循环内重复求指数。
        float attack=(float)Math.exp(-dt*23.0),release=(float)Math.exp(-dt*9.0);
        reveal=SpectrumVisualMath.ease(reveal,audible?1f:0f,attack,release);
        float max=0f;
        for(int i=0;i<BANDS;i++) {DISPLAY[i]=SpectrumVisualMath.ease(DISPLAY[i],TARGET[i],attack,release);max=Math.max(max,DISPLAY[i]);}
        if(max<.008f || reveal<.01f) return false;
        colors(playback.music,now,dt);
        return true;
    }
    private static void colors(Music music,long now,double dt) {
        int mode=PlayerConfig.spectrumColorSource==1?1:0;
        int a=PlayerTheme.getAccentColor()&0xFFFFFF;
        int b=PlayerTheme.getColor(PlayerScreen.ColorType.ACCENT_HOVER)&0xFFFFFF;
        if(mode==1 && (now-lastPaletteCheck>200_000_000L || mode!=colorMode || music!=observedMusic)) {
            lastPaletteCheck=now;
            int version=CoverThemePalette.version(); boolean light=PlayerTheme.isLightPreset();
            if(version!=paletteVersion || music!=observedMusic || light!=lightPalette || mode!=colorMode) {
                // A new track with no artwork must use the current theme, not the previous track's colors.
                int[] colors=SpectrumVisualMath.coverColors(music==null?null:music.getCoverPalette(),light,a);
                coverA=colors[0];coverB=colors[1];paletteVersion=version;lightPalette=light;
            }
        }
        observedMusic=music;
        if(mode==1) {a=coverA;b=coverB;}
        if(colorMode<0) {colorA=a;colorB=b;}
        float amount=(float)(1.0-Math.exp(-dt*5.0));
        colorA=SpectrumVisualMath.mix(colorA,a,amount);colorB=SpectrumVisualMath.mix(colorB,b,amount);
        colorMode=mode;
    }
    private static float opacity() {return Float.isFinite(PlayerConfig.spectrumOpacity)?Math.max(.15f,Math.min(.85f,PlayerConfig.spectrumOpacity)):.58f;}
    private static float heightScale() {return Float.isFinite(PlayerConfig.spectrumHeight)?Math.max(.5f,Math.min(1.5f,PlayerConfig.spectrumHeight)):1f;}
    private static void fail(Throwable failure) {
        failed=true;AudioSpectrumAnalyzer.suspend();
        try { PLAYER.close();FULLSCREEN_LEFT.close();FULLSCREEN_RIGHT.close();FULLSCREEN_FULL.close(); } catch(Throwable ignored) { }
        System.err.println("[Muonium/Spectrum] Visualization disabled; playback unaffected: "+failure);
    }
}

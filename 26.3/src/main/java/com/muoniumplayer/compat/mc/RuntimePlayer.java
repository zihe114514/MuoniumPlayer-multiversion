package com.muoniumplayer.compat.mc;

import com.muoniumplayer.MuoniumPlayerClient;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.input.MusicKeyActions;
import com.muoniumplayer.core.input.MusicKeybindDispatch;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.screens.onboarding.OnboardingManager;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.DxSession;
import com.muoniumplayer.render.skija.GgtuFrame;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.muoniumplayer.render.skija.SkijaNatives;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import repackage.processing.sound.Engine;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * 26.3 runtime entry for an already initialized game. The normal mod entry never
 * calls this class. One set of host callbacks is reused until the game exits.
 */
public final class RuntimePlayer {
    private static final System.Logger LOG = System.getLogger("MuoniumPlayer/Runtime");
    private static final int[] KEYS = {Keyboard.KEY_RSHIFT, Keyboard.KEY_PRIOR, Keyboard.KEY_NEXT,
            Keyboard.KEY_ADD, Keyboard.KEY_SUBTRACT, Keyboard.KEY_MULTIPLY, Keyboard.KEY_F, Keyboard.KEY_RMENU};
    private static final boolean[] pressed = new boolean[KEYS.length];
    private static boolean initialized, callbacks, active, closed, broken, irc;
    private static Method ircTick, ircStop, ircOpen;
    private static Screen previous, ircPrompt;
    private static Localized language;
    private static BiFunction<Language,Map<String,String>,Localized> makeLanguage;
    private static String locale;
    private static Map<String,String> strings=Map.of();
    private static CompletableFuture<String> firstFrame;
    private static long generation;
    private static int frames;
    private static SkijaVulkanLayer vulkan;
    private static boolean windowClosed;
    private RuntimePlayer() {}

    public static boolean active() { return active; }

    /** Keep vanilla, user resource packs and every other mod's strings intact. */
    public static class Localized extends Language {
        protected final Language base;
        protected final Map<String,String> extra;
        private volatile boolean enabled=true;
        public Localized(Language base,Map<String,String> extra){this.base=base;this.extra=extra;}
        @Override public String getOrDefault(String key,String fallback) {
            if(enabled && extra.containsKey(key) && !base.has(key)) return extra.get(key);
            return base.getOrDefault(key,fallback);
        }
        @Override public boolean has(String key){return base.has(key) || (enabled && extra.containsKey(key));}
        @Override public boolean isDefaultRightToLeft(){return base.isDefaultRightToLeft();}
        @Override public FormattedCharSequence getVisualOrder(FormattedText text){return base.getVisualOrder(text);}
    }
    private static void language(Minecraft mc){
        var actual=Language.getInstance();
        String selected=mc.getLanguageManager().getSelected();
        if(actual==language && selected.equals(locale))return;
        if(language!=null){
            language.enabled=false;
            if(actual==language)actual=language.base;
        }
        if(!selected.equals(locale)){
            var entries=new HashMap<String,String>();
            load(entries,"en_us");
            if(!selected.equals("en_us") && selected.matches("[a-z0-9_]{2,24}"))load(entries,selected);
            strings=Map.copyOf(entries);
            locale=selected;
        }
        language=makeLanguage.apply(actual,strings);
        Language.inject(language);
    }
    private static void load(Map<String,String> entries,String locale){
        for(String namespace:new String[]{"muonium","muonium_irc"}){
            try(var input=RuntimePlayer.class.getResourceAsStream("/assets/"+namespace+"/lang/"+locale+".json")){
                if(input!=null)Language.loadFromJson(input,(key,value)->{
                    if(key.startsWith("muonium.") || key.startsWith("key.muonium.") ||
                            key.startsWith("key.category.muonium") || key.startsWith("atomchat.")) entries.put(key,value);
                });
            }catch(java.io.IOException e){LOG.log(System.Logger.Level.WARNING,"Cannot load "+namespace+" language",e);}
        }
    }
    private static void restoreLanguage(){
        if(language==null)return;
        language.enabled=false;
        if(Language.getInstance()==language) Language.inject(language.base);
        language=null;
    }

    public static CompletableFuture<String> control(String command, String loader, String version,
            Path config, Predicate<String> mods, BiFunction<Language,Map<String,String>,Localized> factory, Runnable attach) {
        var result = new CompletableFuture<String>();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return CompletableFuture.completedFuture("not_ready");
        mc.execute(() -> {
            try {
                if (closed || broken) { result.complete("failed"); return; }
                if ("stop".equals(command)) { stop(mc); result.complete("stopped"); return; }
                if ("status".equals(command)) {
                    result.complete(active ? frames > 0 ? "active" : "starting" : "stopped");
                    return;
                }
                if (!"open".equals(command) || !mc.isGameLoadFinished()) {
                    result.complete("not_ready"); return;
                }
                if (firstFrame != null) { result.complete("starting"); return; }
                makeLanguage=factory;
                language(mc);
                if (!initialized) {
                    if (!SkijaNatives.ensureLoaded()) throw new IllegalStateException(SkijaNatives.failure());
                    MuoniumPlayerClient.setLoaderId(loader);
                    MuoniumPlayerClient.setDeferQuickPlay(false);
                    // The same OpenAPI, settings, player modules, fonts, audio and catalogs as the installed mod.
                    MuoniumPlayerClient.getInstance().init();
                    initialized = true;
                }
                if (!callbacks) { attach.run(); callbacks = true; }
                if (!active) {
                    if (Engine.isCreated() && !Engine.isOutputRunning()) Engine.restartSynthIfStopped();
                    startIrc(mc,config,mods,loader,version);
                    for (int i=0;i<KEYS.length;i++) pressed[i]=Keyboard.isKeyDown(KEYS[i]);
                    active = true;
                }
                var screen = mc.gui.screen();
                if (!ours(screen)) previous = screen;
                firstFrame = result;
                long expected = ++generation;
                if (!MusicKeybindDispatch.isPlayerUi(screen)) OnboardingManager.openPlayerEntry();
                // Acknowledge only after submission through the main player's renderer.
                CompletableFuture.delayedExecutor(25, TimeUnit.SECONDS).execute(() -> mc.execute(() -> {
                    if (generation==expected && firstFrame==result) fail(mc,new IllegalStateException("No player frame submitted"));
                }));
            } catch (Throwable e) { fail(mc,e); result.complete("failed"); }
        });
        return result;
    }

    private static void startIrc(Minecraft mc, Path config, Predicate<String> mods, String loader, String version) {
        // IRC is an optional nested library; the player still runs without it.
        try {
            ClassLoader cl=RuntimePlayer.class.getClassLoader();
            Class<?> type=Class.forName("com.muoniumplayer.irc.IrcClient",true,cl);
            ircTick=type.getMethod("tick",Minecraft.class);
            ircStop=type.getMethod("stop");
            var chat=Class.forName("com.muoniumplayer.chat.ChatRuntime",true,cl);
            chat.getMethod("enableRuntimeUi").invoke(null);
            ircOpen=chat.getMethod("openScreen");
            type.getMethod("initialize",Path.class,Path.class,Predicate.class,String.class,String.class)
                    .invoke(null,config,mc.gameDirectory.toPath(),mods,loader,version);
            irc=true;
        } catch (ClassNotFoundException missing) {
            LOG.log(System.Logger.Level.INFO,"Optional IRC is absent");
        } catch (Throwable failure) {
            LOG.log(System.Logger.Level.WARNING,"Could not initialize optional IRC",failure);
            stopIrc();
        }
    }
    private static void stopIrc() {
        irc=false;
        if(ircStop!=null)try {ircStop.invoke(null);}catch(ReflectiveOperationException e){
            LOG.log(System.Logger.Level.WARNING,"IRC close failed",e);
        }
    }

    public static void tick(Minecraft mc) {
        if (!active) return;
        try {
            language(mc);
            var open=mc.gui.screen();
            if (open!=ircPrompt) ircPrompt=null;
            boolean accept=mc.isWindowActive() && !MusicKeybindDispatch.suppressesHotkeys(open);
            for (int i=0;i<KEYS.length;i++){
                boolean down=Keyboard.isKeyDown(KEYS[i]);
                boolean edge=down && !pressed[i];
                pressed[i]=down;
                if(!accept || !edge) continue;
                if(i==0){
                    if(!ours(open)){previous=open;OnboardingManager.openPlayerEntry();}
                    continue;
                }
                if(i==7 && irc && (open==null || open instanceof TitleScreen)){
                    ircOpen.invoke(null);
                    if(mc.gui.screen()!=open && mc.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen)
                        ircPrompt=mc.gui.screen();
                    continue;
                }
                if(open!=null && !MusicKeybindDispatch.isPlayerUi(open)) continue;
                switch(i){
                    case 1 -> MusicKeyActions.previousTrack();
                    case 2 -> MusicKeyActions.nextTrack();
                    case 3 -> MusicKeyActions.volumeUp();
                    case 4 -> MusicKeyActions.volumeDown();
                    case 5 -> MusicKeyActions.togglePause();
                    case 6 -> {if(open==null)MusicKeyActions.quickSearch(true);}
                    default -> { }
                }
            }
            MuoniumPlayerClient.getInstance().onClientTick(mc);
            if (irc) {
                try {ircTick.invoke(null,mc);}
                catch(ReflectiveOperationException failure){LOG.log(System.Logger.Level.WARNING,"IRC tick failed",failure);stopIrc();}
            }
        } catch (Throwable failure) { fail(mc,failure); }
    }

    public static void screen(Screen screen, GuiGraphicsExtractor graphics) {
        if (!active) return;
        try {
            if (!screen.getClass().getName().startsWith("com.muoniumplayer.irc."))
                MuoniumPlayerClient.getInstance().onScreenRendered(screen);
        } catch(Throwable failure){fail(Minecraft.getInstance(),failure);}
    }
    public static void hud(GuiGraphicsExtractor graphics) {
        if (!active) return;
        try { MuoniumPlayerClient.getInstance().onHudRender(); }
        catch(Throwable failure){fail(Minecraft.getInstance(),failure);}
    }
    // Same presentation calls as GlSurfaceMixin and VulkanSurfaceMixin.
    // SkijaHost and SkijaVulkanLayer remain the sole owners of renderer selection.
    public static void glPresent(){
        if(!active || GgtuFrame.handled())return;
        boolean ready=SkijaHost.hasPlayerFrame();
        try {
            SkijaHost.compositeFrame();
            if(ready)submitted();
        }catch(Throwable error){fail(Minecraft.getInstance(),error);}
    }
    public static void vkBlit(Object device,Object encoder,Object color){
        if(!active || GgtuFrame.handled())return;
        try{
            if(vulkan==null)vulkan=new SkijaVulkanLayer((VulkanDevice)device);
            boolean ready=SkijaHost.hasPlayerFrame();
            vulkan.renderUi((VulkanCommandEncoder)encoder,(GpuTextureView)color);
            if(ready)submitted();
        }catch(Throwable error){fail(Minecraft.getInstance(),error);}
    }
    public static void afterPresent(){
        if(!active)return;
        try {
            if(vulkan!=null)vulkan.afterPresent();
            else DxSession.afterSwap();
        }catch(Throwable error){fail(Minecraft.getInstance(),error);}
    }
    private static void submitted(){
        if(!SkijaHost.isAvailable())return;
        frames++;
        var screen=Minecraft.getInstance().gui.screen();
        if(firstFrame!=null && ours(screen)){
            var pending=firstFrame;
            firstFrame=null;
            System.setProperty("muonium.loader.playerActive","true");
            LOG.log(System.Logger.Level.INFO,"Submitted "+screen.getClass().getSimpleName()+" | IRC="+irc);
            pending.complete(irc?"opened":"opened_without_irc");
        }
    }
    public static void closing(){
        if(windowClosed)return;
        windowClosed=true;
        try{
            if(vulkan!=null)vulkan.close();
            else if(initialized)SkijaHost.shutdown();
        }catch(Throwable e){LOG.log(System.Logger.Level.WARNING,"Player window cleanup failed",e);}
        finally{vulkan=null;}
    }

    private static boolean ours(Screen s){
        return s!=null && s.getClass().getClassLoader()==RuntimePlayer.class.getClassLoader()
                && s.getClass().getName().startsWith("com.muoniumplayer.");
    }
    private static void stop(Minecraft mc) {
        active=false;
        System.clearProperty("muonium.loader.playerActive");
        generation++;
        if(firstFrame!=null){firstFrame.complete("stopped");firstFrame=null;}
        Arrays.fill(pressed,false);
        try {
            if(ours(mc.gui.screen()) || (ircPrompt!=null && mc.gui.screen()==ircPrompt))
                mc.gui.setScreen(mc.level==null && previous instanceof TitleScreen ? previous : null);
        } finally {
            previous=null;
            ircPrompt=null;
            stopIrc();
            restoreLanguage();
            try {
                if(initialized){
                    com.muoniumplayer.core.ncm.music.SmtcPublisher.shutdown();
                    com.muoniumplayer.core.ncm.music.ExternalMediaService.stop();
                    com.muoniumplayer.core.ncm.music.ExternalPlayback.forceDetachIfMirroring();
                    CloudMusic.stopPlaybackAndClear(null);
                }
            }
            finally{
                try{Engine.shutdownOutput();}finally{if(initialized&&!windowClosed)SkijaHost.suspendSession();}
            }
        }
    }
    private static void fail(Minecraft mc, Throwable failure){
        LOG.log(System.Logger.Level.ERROR,"Runtime playback stopped",failure);
        broken=true;
        if(firstFrame!=null){firstFrame.complete("failed");firstFrame=null;}
        try{stop(mc);}catch(Throwable cleanup){LOG.log(System.Logger.Level.WARNING,"Cleanup failed",cleanup);}
    }
    public static void shutdown(Minecraft mc){
        if(closed)return;
        closed=true;
        try { stop(mc); }
        finally {
            try { if (initialized) CloudMusic.shutdownPlayback(); }
            finally { closing(); }
        }
    }
}
